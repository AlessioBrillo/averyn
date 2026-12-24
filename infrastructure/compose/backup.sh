#!/bin/sh
# Backs up an instance into the directory given as the first argument (default: ~/averyn-backups/<UTC time>, outside
# the repository: a backup holds the data of every user and the secrets, and must never be one `git add` away).
# This is docs/runbooks/backup-database.md as a script: it stops the writers for the few minutes the copy takes.
#
#   COMPOSE   the Compose command you start the stack with        (default: docker compose --env-file .env)
#   COMPOSE_PROJECT_NAME  the Compose project, which prefixes the volumes (default: averyn)
#   ENV_FILE  the env file it uses, copied into the backup          (default: .env)
#   BACKUP_UPLOAD_CMD  optional shell command that sends "$B" off site, for example
#                      'restic backup "$B"' or 'rclone copy "$B" remote:averyn-backups/$(basename "$B")'.
#                      Encrypt there: the backup holds secrets and the data of every user.
#   BACKUP_KEEP  optional: how many backups to keep next to this one; older ones with a name this script gives are
#                deleted, only after this one is complete and sent.
set -eu

dc() { ${COMPOSE:-docker compose --env-file .env} "$@"; }
env_file="${ENV_FILE:-.env}"
project="${COMPOSE_PROJECT_NAME:-averyn}"
B="${1:-${HOME}/averyn-backups/$(date -u +%Y%m%dT%H%M%SZ)}"
mkdir -p "$B"
chmod 700 "$B"
B=$(cd "$B" && pwd)
db_user=$(sed -n 's/^POSTGRES_USER=//p' "$env_file" | head -n 1)
db_user="${db_user:-averyn}"

trap 'dc up -d >/dev/null 2>&1 || true' EXIT

dc stop web backend
# POSIX sh has no pipefail: a pg_dumpall that dies half way would leave a valid, truncated gzip behind. The dump goes
# to a file first and its exit status is checked; only then it is compressed.
dc exec -T db pg_dumpall -U "$db_user" > "$B/db.sql" || { echo "pg_dumpall failed: no backup" >&2; rm -f "$B/db.sql"; exit 1; }
grep -q 'PostgreSQL database cluster dump complete' "$B/db.sql" || { echo "the dump is truncated: no backup" >&2; rm -f "$B/db.sql"; exit 1; }
gzip -f "$B/db.sql"
dc stop storage
for v in storage-data idp-bootstrap oidc-config caddy-data; do
  docker volume inspect "${project}_$v" >/dev/null 2>&1 || continue # caddy-data exists in TLS mode only
  docker run --rm -v "${project}_$v:/v:ro" -v "$B:/b" alpine tar czf "/b/$v.tgz" -C /v .
done
cp "$env_file" "$B/.env"
[ -f seaweedfs-s3.local.json ] && cp seaweedfs-s3.local.json "$B/"
dc up -d --wait
trap - EXIT

gunzip -t "$B/db.sql.gz"
for f in "$B"/*.tgz "$B/db.sql.gz"; do
  [ -s "$f" ] || { echo "empty file in the backup: $f" >&2; exit 1; }
done
if [ -n "${BACKUP_UPLOAD_CMD:-}" ]; then
  export B
  sh -c "$BACKUP_UPLOAD_CMD"
fi
if [ -n "${BACKUP_KEEP:-}" ]; then
  # Newest first (the name is the UTC time). Only directories that this script named and filled.
  ls -1r "$(dirname "$B")" | grep -E '^[0-9]{8}T[0-9]{6}Z$' | tail -n +"$((BACKUP_KEEP + 1))" | while read -r old; do
    old="$(dirname "$B")/$old"
    [ ! -f "$old/db.sql.gz" ] || rm -rf "$old"
  done
fi
echo "backup written to $B"
