# Back up a self-hosted instance

- **When to use:** on a schedule (daily is a sensible default), and always before an upgrade.
- **Impact / downtime:** the backend and web app are stopped for the few minutes the copy takes, so the database and the object store are captured in a consistent state. The identity provider stays up.
- **Prerequisites:** shell on the host, in `infrastructure/compose`; the same Compose command you start the stack with (add `-f docker-compose.tls.yml` in TLS mode). Below, `dc` stands for it, e.g. `dc() { docker compose --env-file .env "$@"; }`.

What a backup contains: both databases (Averyn and the identity provider, with their roles), the raw activity files, the identity provider's bootstrap and OIDC client volumes, the certificates (TLS mode), `.env` and `seaweedfs-s3.local.json`. Users' data is **Restricted** ([data classification](../privacy/data-classification.md)): store backups encrypted and expire them within the retention period you state to your users (ADR-0017 suggests at most 35 days).

## On a schedule

`infrastructure/systemd/averyn-backup.service` and `.timer` run the script every night, and `averyn-alert@.service` tells you when it fails. Copy the three to `/etc/systemd/system/`, change the paths and the Compose command to yours, then:

```sh
systemctl daemon-reload && systemctl enable --now averyn-backup.timer
systemctl start averyn-backup.service && journalctl -u averyn-backup -n 20   # the first one, now
```

- `BACKUP_KEEP=14` keeps the last 14 on the host and deletes the older ones, only after the new one is complete and sent. It touches only directories that the script itself named (`<UTC time>`) next to the new one. The copies off site need a retention of their own.
- Off site: put `BACKUP_UPLOAD_CMD=...` in `/etc/averyn-backup.env`, readable by root only.
- **A backup that fails must reach you.** Put `ALERT_URL=...` in the same file: an address that takes a POST and reaches your phone. It gets the name of the unit, nothing else. Prove it once: `systemctl start averyn-alert@test.service`.
- **So must a backup that never ran** (the host was off, the timer is not enabled): `BACKUP_PING_URL=...`, an address of a service that expects a call every day and tells you when none came.

## Steps

The script `infrastructure/compose/backup.sh [directory]` runs all of the steps below (run it from `infrastructure/compose`; with no directory it writes to `~/averyn-backups/<UTC time>`, outside the repository; `COMPOSE`, `COMPOSE_PROJECT_NAME` and `ENV_FILE` name your Compose command, project and env file). Set `BACKUP_UPLOAD_CMD` to a command that sends `$B` off site, for example `restic backup "$B"` or `rclone copy "$B" remote:averyn-backups/$(basename "$B")`: encrypt there, the backup holds secrets and the data of every user. The restore drill is part of `tools/ci/compose-smoke.sh`, run before a release.

1. Pick a directory outside the repository, readable only by you:

   ```sh
   B=/srv/averyn-backups/$(date -u +%Y%m%dT%H%M%SZ); mkdir -p "$B" && chmod 700 "$B"
   ```

2. Stop the writers: `dc stop web backend`.
3. Dump both databases with their roles: `dc exec -T db pg_dumpall -U averyn | gzip > "$B/db.sql.gz"` (use your `POSTGRES_USER`).
4. Stop the object store so its files are at rest: `dc stop storage`.
5. Copy the volumes (the Compose project is named `averyn`, so the volumes are `averyn_<name>`):

   ```sh
   for v in storage-data idp-bootstrap oidc-config caddy-data; do
     docker volume inspect "averyn_$v" >/dev/null 2>&1 || continue   # caddy-data exists in TLS mode only
     docker run --rm -v "averyn_$v:/v:ro" -v "$B:/b" alpine tar czf "/b/$v.tgz" -C /v .
   done
   ```

6. Copy the configuration: `cp .env "$B/"; [ -f seaweedfs-s3.local.json ] && cp seaweedfs-s3.local.json "$B/"`.
7. Start again: `dc up -d`.

## Verify

- `ls -l "$B"` shows `db.sql.gz`, `storage-data.tgz`, `idp-bootstrap.tgz`, `oidc-config.tgz` (and `caddy-data.tgz` in TLS mode), none empty; `gunzip -t "$B/db.sql.gz"` succeeds.
- `dc ps` shows every service running (healthy where it has a health check).
- A backup you never restored is a hope: run [restore-database](restore-database.md) on a spare machine from time to time.

## Rollback

Nothing to roll back: if a step fails, `dc up -d` brings the stack back as it was.
