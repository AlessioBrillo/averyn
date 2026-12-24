#!/bin/sh
# Restores an instance from a backup made by backup.sh (the directory given as the first argument).
# This is docs/runbooks/restore-database.md as a script. Run it from infrastructure/compose, at the same version of the
# repository that made the backup. COMPOSE, COMPOSE_PROJECT_NAME and ENV_FILE are as in backup.sh.
#
# It does NOT repeat the deletions made after the backup (ADR-0017): that is step 6 of the runbook, and it is yours.
set -eu

dc() { ${COMPOSE:-docker compose --env-file .env} "$@"; }
env_file="${ENV_FILE:-.env}"
project="${COMPOSE_PROJECT_NAME:-averyn}"
B="${1:?the directory of the backup}"
B=$(cd "$B" && pwd)
[ -s "$B/db.sql.gz" ] || { echo "$B is not a backup (no db.sql.gz)" >&2; exit 1; }
# A corrupt dump would only show halfway through the load below, where the pipe hides gunzip's exit code (POSIX sh has
# no pipefail): check it before anything is touched.
gunzip -t "$B/db.sql.gz" || { echo "$B/db.sql.gz is corrupt" >&2; exit 1; }
db_user=$(sed -n 's/^POSTGRES_USER=//p' "$B/.env" | head -n 1)
db_user="${db_user:-averyn}"

# Unpacking over a volume that has data would mix two states of the instance: restore onto an empty host, or say so.
# Checked before the containers are created: creating them seeds a volume from the image (the storage one is never
# empty after that), and a volume that does not exist yet is empty by definition.
for v in storage-data idp-bootstrap oidc-config caddy-data; do
  [ -f "$B/$v.tgz" ] || continue
  docker volume inspect "${project}_$v" >/dev/null 2>&1 || continue
  if [ -n "$(docker run --rm -v "${project}_$v:/v:ro" alpine ls -A /v)" ] && [ "${RESTORE_FORCE:-}" != 1 ]; then
    echo "volume ${project}_$v is not empty: restore onto a new host, or RESTORE_FORCE=1 to overwrite it" >&2
    exit 1
  fi
done
# The database comes from the dump, not from a volume archive, so the loop above skips it: a cluster that already holds
# data would take the dump on top (table collisions hide behind the "already exists" filter below).
if docker volume inspect "${project}_db-data" >/dev/null 2>&1 &&
  [ -n "$(docker run --rm -v "${project}_db-data:/v:ro" alpine ls -A /v)" ] && [ "${RESTORE_FORCE:-}" != 1 ]; then
  echo "volume ${project}_db-data is not empty: restore onto a new host, or RESTORE_FORCE=1 to load the dump over it" >&2
  exit 1
fi
# Only now is the current .env replaced: a refused restore (above) must leave the instance's secrets as they were.
cp "$B/.env" "$env_file"
[ -f "$B/seaweedfs-s3.local.json" ] && cp "$B/seaweedfs-s3.local.json" .
dc up --no-start
for v in storage-data idp-bootstrap oidc-config caddy-data; do
  [ -f "$B/$v.tgz" ] || continue
  docker run --rm -v "${project}_$v:/v" -v "$B:/b:ro" alpine sh -c "tar xzf /b/$v.tgz -C /v"
done
dc up -d db
for _ in $(seq 1 60); do
  [ "$(dc ps --format '{{.Health}}' db)" = healthy ] && break
  sleep 2
done
[ "$(dc ps --format '{{.Health}}' db)" = healthy ] || { echo "the database did not become healthy in 2 minutes" >&2; exit 1; }
# "already exists" errors for the roles the image created itself are expected; any other error is a failed restore.
err=$(mktemp)
gunzip -c "$B/db.sql.gz" | dc exec -T db psql -q -U "$db_user" -d postgres >/dev/null 2>"$err" || { cat "$err" >&2; rm -f "$err"; exit 1; }
if grep 'ERROR:' "$err" | grep -v 'already exists' >&2; then
  echo "the dump did not load cleanly (errors above)" >&2
  rm -f "$err"
  exit 1
fi
rm -f "$err"
dc up -d --wait
echo "restored from $B; now repeat the deletions made since (runbook step 6)"
