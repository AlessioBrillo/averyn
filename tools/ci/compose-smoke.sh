#!/usr/bin/env bash
# The self-hosting stack from a clean machine, in two parts (tools/ci/README.md):
#   http  the generated secrets, the services, a signed-in round trip with a token of the real identity provider,
#         a backup, every volume wiped, a restore, the export and the deletion of the account
#   tls   the TLS overlay: one published edge, the https issuer, HSTS and the CSP
#
#   tools/ci/compose-smoke.sh [http|tls]     default: both, one after the other
#
# It runs on a copy of the tree, as its own Compose project (averyn-smoke) and on its own ports, so an instance on this
# machine is not touched. It deletes the volumes of that project only. Linux (or WSL) with Docker, git, curl, unzip.
set -Eeuo pipefail

root=$(git rev-parse --show-toplevel)
export COMPOSE_PROJECT_NAME=averyn-smoke
idp_port=18081 api_port=18080 web_port=18082 edge_http=18083 edge_https=18443
work=$(mktemp -d "${TMPDIR:-/var/tmp}/averyn-smoke.XXXXXX")
chmod 755 "$work" # the object store reads its identity file as another user

files=(-f docker-compose.yml)
dc() { (cd "$work/repo/infrastructure/compose" && docker compose "${files[@]}" --env-file .env "$@"); }
cleanup() {
  dc down -v --remove-orphans > /dev/null 2>&1 || true
  rm -rf "$work"
}
step=start
fail() {
  echo "SMOKE FAIL at: $step${1:+ ($1)}" >&2
  [ ! -s "$work/out" ] || head -c 600 "$work/out" >&2
  dc logs --no-color --tail 40 >&2 || true
  exit 1
}
trap cleanup EXIT
# Without this a command that fails inside a step would end the script and say nothing.
trap 'fail "line $LINENO"' ERR
# eventually <seconds> <command...>: until it succeeds
eventually() {
  local end=$((SECONDS + $1)); shift
  until "$@" > /dev/null 2>&1; do [ "$SECONDS" -lt "$end" ] || return 1; sleep 2; done
}
has() { grep -q -- "$1" <<< "$2"; }

copy_tree() {
  rm -rf "$work/repo"; mkdir -p "$work/repo"
  git -C "$root" ls-files -z -co --exclude-standard | tar -C "$root" --ignore-failed-read --null -T - -cf - | tar -C "$work/repo" -xf -
  sh "$work/repo/infrastructure/compose/init-env.sh" > /dev/null
  printf 'IDP_PORT=%s\nBACKEND_PORT=%s\nWEB_PORT=%s\n' "$idp_port" "$api_port" "$web_port" >> "$work/repo/infrastructure/compose/.env"
}
# idp_admin <path> <body>: a management call with the bootstrap token, from inside the network
idp_admin() {
  dc run --rm --no-deps --entrypoint /bin/sh idp-init -c \
    'curl -fsS -H "Host: ${IDP_ISSUER#*://}" -H "Authorization: Bearer $(cat /bootstrap/admin.pat)" -H "Content-Type: application/json" -X POST "http://idp:${IDP_PORT}/management/v1/$0" -d "$1"' "$1" "$2"
}
has_role() { idp_admin "users/$1/memberships/_search" '{}' | grep ORG_USER_SELF_MANAGER; }
idp_ready() { dc logs idp-init | grep -q 'identity provider ready: project [0-9]*, client [0-9]*'; }

http() {
  files=(-f docker-compose.yml)
  local api="http://127.0.0.1:$api_port" web="http://127.0.0.1:$web_port" issuer="http://idp.localhost:$idp_port"
  local headers config token person
  step="http: start from a clean machine"; copy_tree; dc up -d --build --wait --quiet-pull > "$work/up.log" 2>&1 || { tail -n 20 "$work/up.log" >&2; fail up; }
  step="http: ready, with PostGIS"
  eventually 60 curl -fsS "$api/ready"
  dc exec -T db psql -U averyn -d averyn -tAc 'select postgis_version()' > /dev/null
  step="http: identity provider and its apps"
  eventually 60 idp_ready
  has "\"issuer\":\"$issuer\"" "$(curl -fsS "$issuer/.well-known/openid-configuration")"
  step="http: client configuration, and activities need a session"
  config=$(curl -fsS "$api/v1/client-config")
  has "\"issuer\":\"$issuer\",\"clientId\":\"[0-9]" "$config"
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$api/v1/activities")" = 401 ]
  step="http: the web app, its headers, no metrics and no ids in its log"
  has '<div id="root">' "$(curl -fsS "$web/")"
  has '<div id="root">' "$(curl -fsS "$web/activities/00000000-0000-0000-0000-000000000000")"
  headers=$(curl -sSI "$web/activities/x")
  has "[Cc]ontent-[Ss]ecurity-[Pp]olicy: default-src 'none'; script-src 'self';.*connect-src 'self' $issuer .*frame-ancestors 'none'" "$headers"
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$web/v1/activities")" = 401 ]
  ! has '^# HELP' "$(curl -fsS "$web/metrics")" || fail "metrics are public"
  ! dc logs --no-color web | grep -q activities || fail "an activity path is in the web log"

  step="http: a new person gets the role to delete their own sign-in"
  has "\"identityDeletion\":{\"url\":\"$issuer/auth/v1/users/me\"" "$config"
  idp_admin 'users/human/_import' '{"userName":"smoke","profile":{"firstName":"S","lastName":"M"},"email":{"email":"smoke@example.org","isEmailVerified":true},"password":"Smoke-1-Smoke-1"}' > "$work/out"
  person=$(sed -n 's/.*"userId":"\([0-9]*\)".*/\1/p' "$work/out")
  [ -n "$person" ] || fail "no test person"
  eventually 100 has_role "$person"

  step="http: signed-in import and list"
  token=$(dc run --rm --no-deps -v ./e2e-token.sh:/e2e-token.sh:ro --entrypoint /bin/sh idp-init /e2e-token.sh 2> /dev/null)
  [ -n "$token" ] || fail "no token"
  call() { curl -sS -o "$work/out" -w '%{http_code}' -H "Authorization: Bearer $token" "$@"; }
  [ "$(call -X POST -H 'Content-Type: application/gpx+xml' --data-binary "@$root/tests/gps-fixtures/straight-line-1km/track.gpx" "$api/v1/imports/gpx?sport=RUN")" = 201 ]
  [ "$(call "$api/v1/activities")" = 200 ]
  grep -q '"RUN"' "$work/out"
  # The restore drill (ADR-0027): back up, wipe every volume, restore; the same token still reads the data.
  step="http: backup"
  (cd "$work/repo/infrastructure/compose" && sh backup.sh "$work/backup") > "$work/up.log" 2>&1 || { tail -n 20 "$work/up.log" >&2; fail backup; }
  dc down -v > /dev/null 2>&1
  step="http: restore"
  (cd "$work/repo/infrastructure/compose" && sh restore.sh "$work/backup") > "$work/up.log" 2>&1 || { tail -n 20 "$work/up.log" >&2; fail restore; }
  eventually 120 curl -fsS "$api/ready"
  step="http: the data after the restore"
  [ "$(call "$api/v1/activities")" = 200 ]
  grep -q '"RUN"' "$work/out"
  step="http: export after the restore"
  [ "$(curl -sS -o "$work/export.zip" -w '%{http_code}' -H "Authorization: Bearer $token" "$api/v1/me/export")" = 200 ]
  unzip -l "$work/export.zip" | grep 'original/' > /dev/null
  step="http: the account is deleted, and stays deleted"
  [ "$(call -X DELETE "$api/v1/me")" = 204 ]
  [ "$(call "$api/v1/activities")" = 403 ]
  dc down -v > /dev/null 2>&1
  echo "SMOKE http ok"
}

tls() {
  files=(-f docker-compose.yml -f docker-compose.tls.yml -f smoke.yml)
  local site=averyn.localhost idp=auth.averyn.localhost published
  step="tls: start"; copy_tree
  printf 'IDP_HOST=%s\nAVERYN_DOMAIN=%s\n' "$idp" "$site" >> "$work/repo/infrastructure/compose/.env"
  printf 'services:\n  web:\n    ports: !override\n      - "127.0.0.1:%s:80"\n      - "127.0.0.1:%s:443"\n' "$edge_http" "$edge_https" \
    > "$work/repo/infrastructure/compose/smoke.yml"
  dc up -d --build --wait --quiet-pull > "$work/up.log" 2>&1 || { tail -n 20 "$work/up.log" >&2; fail up; }
  step="tls: only the edge publishes ports"
  published=$(dc ps --format '{{.Service}} {{.Ports}}' | grep -- '->' | grep -v '^web ' || true)
  [ -z "$published" ]
  step="tls: the certificate of the local CA"
  eventually 60 dc cp web:/data/caddy/pki/authorities/local/root.crt "$work/root.crt"
  # The names keep their public ports (443, 80), as the issuer needs; only the connection goes to the ports of this test.
  s() { curl --cacert "$work/root.crt" --connect-to "::127.0.0.1:$edge_https" "$@"; }
  step="tls: the https issuer"
  eventually 120 s -fsS "https://$idp/.well-known/openid-configuration"
  has "\"issuer\":\"https://$idp\"" "$(s -fsS "https://$idp/.well-known/openid-configuration")"
  eventually 60 idp_ready
  step="tls: web and API over https only"
  has "\"issuer\":\"https://$idp\"" "$(s -fsS "https://$site/v1/client-config")"
  has '<div id="root">' "$(s -fsS "https://$site/")"
  has '[Ss]trict-[Tt]ransport-[Ss]ecurity: max-age=' "$(s -sSI "https://$site/")"
  has "[Cc]ontent-[Ss]ecurity-[Pp]olicy: .*connect-src 'self' https://$idp " "$(s -sSI "https://$site/")"
  [ "$(s -s -o /dev/null -w '%{http_code}' "https://$site/v1/activities")" = 401 ]
  [ "$(curl -s --connect-to "::127.0.0.1:$edge_http" -o /dev/null -w '%{http_code} %{redirect_url}' "http://$site/")" = "308 https://$site/" ]
  ! has '^# HELP' "$(s -fsS "https://$site/metrics")" || fail "metrics are public"
  dc down -v > /dev/null 2>&1
  echo "SMOKE tls ok"
}

case "${1:-all}" in
http) http ;;
tls) tls ;;
all) http; tls ;;
*) echo "usage: compose-smoke.sh [http|tls]" >&2; exit 64 ;;
esac
