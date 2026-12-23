#!/bin/sh
# Gives every person of the identity provider the role that lets them delete their own sign-in (ADR-0038), and nothing
# else: ORG_USER_SELF_MANAGER holds for the person's own user only. Zitadel gives it to nobody, not even to who signs up.
# It runs next to the identity provider with the bootstrap token, so the backend never holds an administrator credential.
# A new person has the role within INTERVAL seconds. Logs hold counts only.
set -eu

issuer="${IDP_ISSUER}"
base="http://idp:${IDP_PORT}/management/v1"
page=500
work=$(mktemp -d)
pat=$(cat /bootstrap/admin.pat)

api() {
  command curl -fsS -H "Host: ${issuer#*://}" -H "Authorization: Bearer ${pat}" -H 'Content-Type: application/json' "$@"
}

# ids <path> <field> <query>: every id of a search, one a line, page after page
ids() {
  offset=0
  while :; do
    api -X POST "${base}/$1" -d "{\"query\":{\"offset\":\"${offset}\",\"limit\":${page},\"asc\":true},\"queries\":[$3]}" > "${work}/page" || return 1
    grep -o "\"$2\":\"[0-9]*\"" "${work}/page" | cut -d'"' -f4 > "${work}/ids" || true
    cat "${work}/ids"
    [ "$(wc -l < "${work}/ids")" -ge "${page}" ] || break
    offset=$((offset + page))
  done
}

pass() {
  # Into files and not pipes: a pipe would hide a call that failed.
  ids users/_search id '{"typeQuery":{"type":"TYPE_HUMAN"}}' > "${work}/a" || return 1
  ids orgs/me/members/_search userId '' > "${work}/b" || return 1
  sort -u "${work}/a" > "${work}/people"
  sort -u "${work}/b" > "${work}/members"
  given=0
  for id in $(comm -23 "${work}/people" "${work}/members"); do
    api -X POST "${base}/orgs/me/members" -d "{\"userId\":\"${id}\",\"roles\":[\"ORG_USER_SELF_MANAGER\"]}" > /dev/null || return 1
    given=$((given + 1))
  done
  [ "${given}" = 0 ] || echo "role given to ${given} new sign-in(s)"
}

while :; do
  pass || echo "the identity provider did not answer as expected: trying again" >&2
  sleep "${INTERVAL:-60}"
done
