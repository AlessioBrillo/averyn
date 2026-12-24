# Open the managed instance, by invitation

- **When to use:** once, to install the managed instance of [ADR-0027](../adr/0027-managed-cloud-baseline.md) on its host. It opens for the people you invite: no open sign-up, no social part, no sensor consent.
- **Impact / downtime:** none, it is a new instance. The two names are fixed at the first start ([ADR-0018](../adr/0018-tls-edge-and-public-issuer.md)): changing them later means starting again.
- **Prerequisites:** the provider chosen and written in ADR-0027, with its data processing agreement; a virtual machine in the EU with a current Linux, Docker with Compose v2, 8 GB of memory (the images are built on the host) and 40 GB of disk or more; a domain; an SMTP account; a place off site for the backups, in another region; a phone or a browser to try it. The names, the addresses and the secrets of the host are **never written in this repository**.

## Steps

1. **The host.** Sign in with a key only, no password. Automatic security updates on. The firewall lets in 22 (from your address if you can), 80 and 443, nothing else.
2. **The names.** Two DNS records to the host: one for the web app, one for the identity provider. Check both from another network before the first start.
3. **The version.** `git clone` in `/srv/averyn`, then `git checkout <commit>` of `main` with a green `ci/local`. Write the commit down.
4. **The configuration.** In `infrastructure/compose`: `sh init-env.sh`, then in `.env`:

   ```sh
   AVERYN_DOMAIN=...            # the web app
   IDP_HOST=...                 # the identity provider
   AVERYN_OPEN_SIGNUP=false     # people are invited
   AVERYN_SOCIAL=false          # until the DPIA section, the terms and the age gate exist (ADR-0036)
   AVERYN_CONSENT_SCOPES=none   # until the decision on health data is taken (DPIA, section 3)
   SMTP_HOST=... SMTP_USER=... SMTP_PASSWORD=... SMTP_FROM=...   # one a line
   ```

   Copy `.env` and `seaweedfs-s3.local.json` to your password manager: without the master key a backup cannot be read.
5. **The map.** `sh map.sh` (about 2.3 GB for Italy), so that nobody else sees where people look.
6. **Start:** `docker compose -f docker-compose.yml -f docker-compose.tls.yml -f docker-compose.map.yml --env-file .env up -d --build --wait`. This is `dc` below, and the value of `COMPOSE` in the backup unit.
7. **The backup.** The three units of [backup-database](backup-database.md#on-a-schedule), with `BACKUP_UPLOAD_CMD` (encrypted), `ALERT_URL` and `BACKUP_PING_URL`. Run one now, and `systemctl start averyn-alert@test.service`: the alert must reach your phone.
8. **The outside check.** A service outside the host that asks for `https://<web app>/ready` every few minutes and reaches you when the answer is not `200`. Prove it: `dc stop backend`, wait for the alert, `dc start backend`.
9. **The restore drill.** On a **second**, empty machine: the same commit, the backup taken from the off-site place and not from the host, then [restore-database](restore-database.md). Point the two names at it in the `hosts` file of the machine you try from. Sign in, open an activity, then destroy that machine: it holds the data of real people. Keep the log (date, commit, size, minutes, what failed) in a private place, and write in ADR-0027 only that it was done and when.
10. **The first person.** In the console of the identity provider create them with their address: they get a mail to choose the password. Send them `https://<web app>/join` for the phone.

## Verify

- From another network, only 80 and 443 answer (and 22): `nmap -Pn <host>`.
- `https://<web app>/v1/client-config` says `"social":false` and `"consentScopes":[]`.
- `https://<identity provider>/ui/login/register/org` answers `404`, and the sign-in page offers no registration.
- `https://<web app>/metrics` is not the metrics.
- A password reset arrives by mail, not in the spam folder.
- A phone with the signed app takes the invitation, signs in and uploads an activity (S12).

## Rollback

Before anyone is invited: `dc down -v` and start again. After: [restore-database](restore-database.md).
