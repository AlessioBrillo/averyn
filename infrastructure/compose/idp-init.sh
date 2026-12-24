#!/bin/sh
# Creates the Averyn project and its public (PKCE) OIDC app in Zitadel, then writes the generated ids to
# /oidc/oidc.env. Idempotent: safe on every `docker compose up`. Runs inside the Compose network.
set -eu

# Zitadel picks its instance from the Host header, so call the service by name and send the issuer's host.
# (Not by IDP_HOST: curl resolves *.localhost to loopback itself and would bypass the Compose network alias.)
# IDP_ISSUER is http://IDP_HOST:IDP_PORT, or https://IDP_HOST behind the TLS edge (ADR-0018).
issuer="${IDP_ISSUER}"
base="http://idp:${IDP_PORT}"
curl() { command curl -H "Host: ${issuer#*://}" "$@"; }
# Development mode lets the apps use plain-HTTP redirect URIs; off as soon as the issuer is https.
case "${issuer}" in https://*) dev_mode=false ;; *) dev_mode=true ;; esac

# One management API call; prints the response body. Right after start the IdP can answer "ready" before its
# projections have caught up with the bootstrap user (so the first calls are refused), hence the retries.
api() {
  attempt=0
  while :; do
    out=$(curl -sS -w '\n%{http_code}' -H "Authorization: Bearer ${pat}" -H 'Content-Type: application/json' "$@" 2>&1) || true
    code=$(printf '%s' "${out}" | tail -n 1)
    case "${code}" in
      2??) printf '%s' "${out}" | sed '$d'; return 0 ;;
    esac
    attempt=$((attempt + 1))
    if [ "${attempt}" -ge 30 ]; then
      echo "identity provider API call failed (HTTP ${code}): $(printf '%s' "${out}" | sed '$d')" >&2
      return 1
    fi
    sleep 2
  done
}
first() { sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" | head -n 1; }

echo "waiting for the identity provider at ${issuer}"
until curl -fsS "${base}/debug/ready" >/dev/null 2>&1 && [ -s /bootstrap/admin.pat ]; do sleep 2; done
pat=$(cat /bootstrap/admin.pat)

# Nobody makes an organization of their own from the sign-in pages. That form ignores AVERYN_OPEN_SIGNUP, and an instance
# first started before 4.23.1 keeps it open until told otherwise.
api -X PUT "${base}/admin/v1/restrictions" -d '{"disallowPublicOrgRegistration":true}' > /dev/null

# Each call is assigned to a variable first: with `set -e` a failed call stops the script (a pipeline would not).
found=$(api -X POST "${base}/management/v1/projects/_search" \
  -d '{"queries":[{"nameQuery":{"name":"averyn","method":"TEXT_QUERY_METHOD_EQUALS"}}]}')
project_id=$(printf '%s' "${found}" | first id)
if [ -z "${project_id}" ]; then
  created=$(api -X POST "${base}/management/v1/projects" -d '{"name":"averyn"}')
  project_id=$(printf '%s' "${created}" | first id)
fi

found=$(api -X POST "${base}/management/v1/projects/${project_id}/apps/_search" \
  -d '{"queries":[{"nameQuery":{"name":"averyn-app","method":"TEXT_QUERY_METHOD_EQUALS"}}]}')
client_id=$(printf '%s' "${found}" | first clientId)
if [ -z "${client_id}" ]; then
  # Native public client: authorization code + PKCE, no secret. The redirect scheme must match the apps' AppAuth config.
  created=$(api -X POST "${base}/management/v1/projects/${project_id}/apps/oidc" -d '{
    "name": "averyn-app",
    "redirectUris": ["dev.averyn.app:/oauth2redirect"],
    "postLogoutRedirectUris": ["dev.averyn.app:/oauth2redirect"],
    "responseTypes": ["OIDC_RESPONSE_TYPE_CODE"],
    "grantTypes": ["OIDC_GRANT_TYPE_AUTHORIZATION_CODE", "OIDC_GRANT_TYPE_REFRESH_TOKEN"],
    "appType": "OIDC_APP_TYPE_NATIVE",
    "authMethodType": "OIDC_AUTH_METHOD_TYPE_NONE",
    "accessTokenType": "OIDC_TOKEN_TYPE_JWT",
    "devMode": '"${dev_mode}"'
  }')
  client_id=$(printf '%s' "${created}" | first clientId)
fi

# The web app (TDD-0003): a public browser client in the same project, so its tokens carry the same audience.
# WEB_ORIGIN is the public URL of the web app; the redirect must match what the SPA sends, character for character.
found=$(api -X POST "${base}/management/v1/projects/${project_id}/apps/_search" \
  -d '{"queries":[{"nameQuery":{"name":"averyn-web","method":"TEXT_QUERY_METHOD_EQUALS"}}]}')
web_client_id=$(printf '%s' "${found}" | first clientId)
if [ -z "${web_client_id}" ]; then
  created=$(api -X POST "${base}/management/v1/projects/${project_id}/apps/oidc" -d '{
    "name": "averyn-web",
    "redirectUris": ["'"${WEB_ORIGIN}"'/callback"],
    "postLogoutRedirectUris": ["'"${WEB_ORIGIN}"'/"],
    "responseTypes": ["OIDC_RESPONSE_TYPE_CODE"],
    "grantTypes": ["OIDC_GRANT_TYPE_AUTHORIZATION_CODE", "OIDC_GRANT_TYPE_REFRESH_TOKEN"],
    "appType": "OIDC_APP_TYPE_USER_AGENT",
    "authMethodType": "OIDC_AUTH_METHOD_TYPE_NONE",
    "accessTokenType": "OIDC_TOKEN_TYPE_JWT",
    "devMode": '"${dev_mode}"'
  }')
  web_client_id=$(printf '%s' "${created}" | first clientId)
fi

# The mail server (SMTP_* in .env): through the API and not the ZITADEL_DEFAULTINSTANCE_SMTPCONFIGURATION_* variables,
# whose user and password this version drops, and so that it can be set or changed on an instance that exists.
if [ -n "${SMTP_HOST:-}" ]; then
  json() { printf '%s' "$1" | sed 's/[\\"]/\\&/g'; }
  if [ -n "${SMTP_USER:-}" ]; then auth='"plain":{"password":"'$(json "${SMTP_PASSWORD:-}")'"}'; else auth='"none":{}'; fi
  mail='{"description":"averyn","host":"'$(json "${SMTP_HOST}")'","user":"'$(json "${SMTP_USER:-}")'","tls":'"${SMTP_TLS:-true}"',
    "senderAddress":"'$(json "${SMTP_FROM:?set SMTP_FROM in .env}")'","senderName":"'$(json "${SMTP_FROM_NAME:-Averyn}")'",'"${auth}"'}'
  # What was set last time, as a digest nobody can guess from: nothing to do when it is the same.
  digest=$(printf '%s%s' "${pat}" "${mail}" | sha256sum | cut -d' ' -f1)
  old=$(cat /oidc/mail.set 2>/dev/null || true)
  if [ "${old%% *}" != "${digest}" ]; then
    added=$(api -X POST "${base}/admin/v1/email/smtp" -d "${mail}")
    mail_id=$(printf '%s' "${added}" | first id)
    api -X POST "${base}/admin/v1/email/${mail_id}/_activate" -d '{}' > /dev/null
    printf '%s %s' "${digest}" "${mail_id}" > /oidc/mail.set
    [ -z "${old}" ] || curl -sS -o /dev/null -X DELETE -H "Authorization: Bearer ${pat}" "${base}/admin/v1/email/${old#* }" || true
    echo "mail server set"
  fi
fi

if [ -z "${project_id}" ] || [ -z "${client_id}" ] || [ -z "${web_client_id}" ]; then
  echo "could not determine project/client id" >&2
  exit 1
fi

# The project id is in every access token's `aud`, so it is the audience the backend checks.
# Single-quoted: the backend entrypoint sources this file with a shell.
printf "AVERYN_OIDC_ISSUER='%s'\nAVERYN_OIDC_AUDIENCE='%s'\nAVERYN_OIDC_CLIENT_ID='%s'\nAVERYN_OIDC_WEB_CLIENT_ID='%s'\n" \
  "${issuer}" "${project_id}" "${client_id}" "${web_client_id}" > /oidc/oidc.env.tmp
# How a person deletes their own sign-in (ADR-0038). It works with the role that idp-roles.sh gives.
printf "AVERYN_IDP_DELETE_URL='%s'\nAVERYN_IDP_DELETE_SCOPE='%s'\n" \
  "${issuer}/auth/v1/users/me" "urn:zitadel:iam:org:project:id:zitadel:aud" >> /oidc/oidc.env.tmp
mv /oidc/oidc.env.tmp /oidc/oidc.env
echo "identity provider ready: project ${project_id}, client ${client_id}, web client ${web_client_id}"
