# Self-hosting

Status: single node. Two modes from the same files: the plain-HTTP **development stack** (default) and the **TLS stack** for an instance others reach ([below](#tls-public-instance), [ADR-0018](../adr/0018-tls-edge-and-public-issuer.md), [TDD-0005](../design/TDD-0005-self-host-hardening.md)).

## Quickstart (single node)

Requirements: Docker with Compose v2.

```sh
cd infrastructure/compose
sh init-env.sh                  # writes .env and the object store's keys with random secrets (once)
docker compose --env-file .env up -d --build
curl http://localhost:8080/health   # {"status":"ok"}
curl http://localhost:8080/ready    # {"status":"ready"} once the DB is migrated
```

Services: `db` (PostgreSQL 18 + PostGIS), `storage` (SeaweedFS, S3 API), `idp` (Zitadel, [ADR-0011](../adr/0011-identity-oidc.md)), `backend` (Ktor), `web` (Caddy, see below). Services start in dependency order and wait for each other's health checks. Flyway migrations run on backend startup. The backend stores each uploaded activity's raw file in `storage` (bucket `averyn`, created on first start) and a summary in PostgreSQL ([TDD-0002](../design/TDD-0002-activity-sync.md)); the S3 credentials are `S3_ACCESS_KEY` / `S3_SECRET_KEY` and must match the object store's identity file, `S3_CONFIG_FILE` (`init-env.sh` generates both, and there are no fallback credentials: the stack refuses to start without them). Two one-shot jobs run on every start: `idp-perms` (volume ownership) and `idp-init` (creates the Averyn project and its two public OIDC apps, mobile and web, in the IdP, idempotently).

## Identity provider

The issuer is `http://IDP_HOST:IDP_PORT` (`.env`). The `iss` claim of every token is exactly that URL, so the **phone/browser and the backend must reach the IdP under the same host and port**. Compose gives the backend that name through a network alias.

| Where you sign in from | `IDP_HOST` | Also set |
|---|---|---|
| Browser on the same machine | `idp.localhost` (default; resolves to loopback by itself) | none |
| Physical phone on the LAN | `<host-lan-ip>.nip.io` | `AVERYN_BIND=0.0.0.0` |
| Android emulator | `10.0.2.2.nip.io` | `AVERYN_BIND=0.0.0.0` |

The console is at `http://IDP_HOST:IDP_PORT/ui/console`, login name `admin@zitadel.<IDP_HOST>` with the password from `.env`. Users are created there (self-registration is off). Changing `IDP_HOST` after the first start requires `docker compose down -v`, because the IdP stores its external domain at first start. To use your own OIDC provider instead, drop `idp`/`idp-init` and set `AVERYN_OIDC_ISSUER`, `AVERYN_OIDC_AUDIENCE`, `AVERYN_OIDC_CLIENT_ID` and `AVERYN_OIDC_WEB_CLIENT_ID` on the backend.

## Web app

The `web` service serves the web app at `http://localhost:8082` (`WEB_PORT`) and forwards `/v1/*` to the backend, so the browser talks to one origin. Sign in with a user created in the IdP console; the list shows synced activities and each opens with its track, its metrics and its analysis: the automatic splits, the profile of the altitude and the heart rate ([TDD-0003](../design/TDD-0003-web-activity-view.md), [TDD-0009](../design/TDD-0009-activity-analysis.md)).

- **`WEB_ORIGIN`** is the exact URL you open the web app at (default `http://localhost:${WEB_PORT}`). `idp-init` registers the browser app's redirect with it **the first time the stack starts**; if you later change it, sign-in fails with a redirect mismatch. Fix it in the console (Averyn project, app `averyn-web`) or recreate the IdP volume.
- **`AVERYN_OPEN_SIGNUP`** (default `false`) decides whether the sign-in page offers self-service registration. Closed by default: an instance is private until its operator says otherwise, and users are created in the IdP console. It is read when the IdP is first created; on an existing instance change it in the console (Settings, Login Behavior). `/ready` is served by the web service for an external uptime check.
- **Basemap:** `AVERYN_MAP_STYLE_URL` is a MapLibre style URL. Unset, the app uses a demo world style that is fine to try things out. Whoever serves the tiles learns which areas your users look at (the track itself is drawn in the browser and is never sent to them), so a real instance should point this at a tile service it trusts, or its own. Set **`AVERYN_MAP_ORIGINS`** with it: the origins the style, tiles, glyphs and sprites come from (space-separated); the web app's Content-Security-Policy blocks every other host, and the map then stays blank (the browser console names the blocked host).
- **Security headers:** a strict Content-Security-Policy (scripts from the app's own origin only), `frame-ancestors 'none'`, `Referrer-Policy: no-referrer` ([TDD-0005](../design/TDD-0005-self-host-hardening.md)); in the TLS stack also HSTS.
- The container writes no access log, because request paths contain activity ids.

## The apps and the versions

The apps read `GET /v1/client-config` (public, no token) before signing in: it says which identity provider to use and which versions are in play ([TDD-0011](../design/TDD-0011-mobile-read-path.md)).

- **`AVERYN_PRIVACY_POLICY_URL`** and **`AVERYN_TERMS_URL`** are optional: where you publish your privacy notice and your terms of service, as `http` or `https` URLs. The web app and the apps show a link to each, in the footer and in the account section. Averyn does not provide the texts: whoever runs an instance is the controller of its users' data and writes them (a managed service needs them before launch, see the [DPIA](../privacy/dpia.md)). A value that is not an `http(s)` URL is ignored and logged.
- **`AVERYN_MIN_CLIENT_VERSION`** is optional: the oldest app version this instance supports (for example `0.2.0`). An app below it still works — it shows a warning that says the app should be updated — because the contract of `/v1` is additive inside a version. Unset, there is no minimum.
- The server also publishes `apiVersion`, the version of the contract it speaks. An app that does not understand it warns too, in the other direction.
- The copy of the server that the apps keep on the device (the activities that were opened) is bounded, is not part of the backup of the phone and disappears when the session ends ([ADR-0025](../adr/0025-device-side-cache-of-server-activities.md)).

- **What the instance offers** (`.env`): `AVERYN_SOCIAL=false` takes away profiles, people, feed and shared links, for everyone and on every client; what was shared before is kept, and is visible again if you turn it back on. `AVERYN_CONSENT_SCOPES` names the sensor consents people can give (`none` for none): this is health data, and a consent you no longer offer counts as not given, but can still be withdrawn. An instance open to people you do not know needs its own terms and its own assessment first ([ADR-0036](../adr/0036-social-in-the-launch.md)).
- **Inviting someone:** send them `https://AVERYN_DOMAIN/join`. Opened on the phone, it proposes the address of this instance to the app, which asks before it changes anything. It needs the TLS stack: the app refuses a plain-HTTP invitation. It does not create an account.

## TLS (public instance)

The overlay `docker-compose.tls.yml` puts Caddy in front of everything: it is the only service publishing ports (80, redirected, and 443), serves the web app and `/v1` on `AVERYN_DOMAIN` and the identity provider on `IDP_HOST`, and obtains certificates automatically. **Decide the two names before the first start:** the issuer becomes `https://IDP_HOST` and is fixed from then on; moving an existing plain-HTTP instance to TLS, or to other names, is not supported (ADR-0018).

1. Two DNS names pointing at the machine, e.g. `averyn.example.org` and `auth.averyn.example.org`; ports 80 and 443 reachable from the internet (certificate issuance).
2. In `.env`: `AVERYN_DOMAIN=averyn.example.org`, `IDP_HOST=auth.averyn.example.org` (leave `IDP_PORT` as is: it is now internal only).
3. Start with both files:

   ```sh
   docker compose -f docker-compose.yml -f docker-compose.tls.yml --env-file .env up -d --build
   ```

4. Web app: `https://AVERYN_DOMAIN`. Console: `https://IDP_HOST/ui/console`. Apps: server URL `https://AVERYN_DOMAIN`.

The backend reaches the identity provider inside the network (`AVERYN_OIDC_INTERNAL_URL`) and still checks that it publishes the issuer `https://IDP_HOST`. The OIDC apps are registered without development mode, so only `https` redirects are accepted for the web app.

**Trying it locally:** `AVERYN_DOMAIN=averyn.localhost` and `IDP_HOST=auth.averyn.localhost` work without DNS; Caddy then issues certificates from its own local CA. Export its root with `docker compose ... cp web:/data/caddy/pki/authorities/local/root.crt .` and trust it in the browser (or the phone) you test with.

## Syncing from a phone

1. In `.env` set `IDP_HOST=<host-lan-ip>.nip.io` (Android emulator: `10.0.2.2.nip.io`) and `AVERYN_BIND=0.0.0.0`, then `docker compose down -v && docker compose up -d --build` (the IdP stores its host at first start).
2. In the console (`http://<IDP_HOST>:8081/ui/console`, see above) create a user.
3. In the app, under *Settings › Advanced*, save the server URL `http://<host-lan-ip>:8080` (the `BACKEND_PORT`; on iOS it is in the account section), go back to Settings, tap **Sign in**, log in as that user in the browser sheet, and finish an activity (or tap **Sync now**): the status line shows `READY` once the server has it.

Debug builds allow plain HTTP for this; release builds need the TLS stack (server URL `https://AVERYN_DOMAIN`, no port). The `campaign` build also needs TLS but trusts a user-installed CA: the LAN recipe is in [tester-builds.md](tester-builds.md#by-hand-before-any-store-account-campaign-start).

## Security notes

- Development stack: the IdP is bound to `127.0.0.1` unless you set `AVERYN_BIND`, and speaks plain HTTP: never expose it; use the TLS stack instead.
- The S3 credentials and the object store's identity file are generated by `init-env.sh`; the repository ships **no default credentials** and the stack refuses to start without them. Storage is not published to the host by default.
- The backend is bound to `127.0.0.1` (host port `BACKEND_PORT`, default 8080; `AVERYN_BIND=0.0.0.0` also exposes the unauthenticated `/metrics`, so only use it on a trusted LAN). In the TLS stack it publishes no port at all and Caddy does not proxy `/metrics`.
- Keep `.env` out of version control.

## Deleting data and backups

Users can delete an activity, delete their account's data and download an export from the web app ([ADR-0017](../adr/0017-data-deletion-and-retention.md)). Deleting the account deletes the person's sign-in at the bundled identity provider too, after they sign in once more ([ADR-0038](../adr/0038-delete-the-sign-in.md)). The `idp-roles` service makes it possible: it gives each new person, within a minute, the role to delete their own user and nobody else's. With an identity provider of your own, `AVERYN_IDP_DELETE_URL` and `AVERYN_IDP_DELETE_SCOPE` name the same function if it has one (an address on the origin of the issuer that takes a `DELETE` with the person's token); without them the apps say that the sign-in stays, and you close it yourself. Deletion is immediate in the database and object store, but **your backups still hold the data**: make them expire within a retention period you choose and state to your users (we suggest at most 35 days). After restoring a backup, delete again whatever users deleted since it was taken.

The export of an account holds the analysis of every activity too (`analysis/<id>.json`): the splits, the elevation and the heart rate of the activity, next to the raw file they come from ([TDD-0009](../design/TDD-0009-activity-analysis.md)). It is derived data, so it can be recomputed, but it is part of what the user has stored.

## The analysis of the activities

Every activity is analysed when it is stored: the automatic splits, the elevation, the series the web app draws and the best efforts ([TDD-0009](../design/TDD-0009-activity-analysis.md) and [TDD-0010](../design/TDD-0010-best-efforts.md)). An activity that was stored before the analysis existed, or one whose algorithms changed, is analysed the first time somebody opens it, and the answer is kept.

To have the whole instance up to date at once — after an upgrade, or before the first user asks for the numbers — run the backfill. It reads the same environment variables as the server and it is safe to run more than once:

```sh
docker compose run --rm --entrypoint java backend \
  -cp "/opt/backend/lib/*" dev.averyn.backend.analysis.BackfillAnalysisKt
```

From a checkout it is `./gradlew :backend:backfillAnalysis`. The command prints how many activities it analysed and how many it could not: a failure is per activity, and the other ones are still analysed.

**After an upgrade, run it.** When a metric has a new version, an activity keeps its old distance in the list until it is analysed again, so the totals mix two ways of measuring. Also, the personal records of the accounts are the best efforts of their activities, and the activities stored before the records existed have none until they are analysed again. The Records page says how many activities of an account are still pending, so the list is never quietly incomplete.

## The personal records

The Records page shows the fastest kilometre, the fastest five and the fastest ten of the account, with the activity that holds them. A record is the fastest eligible effort of the account: an activity holds one when it finished, when it comes from Averyn or from an imported GPX file, and when its quality is not `POOR` (the platform says the distance of such an activity is not reliable). The records are not stored: they are read from the best efforts of the activities, so deleting the activity that holds a record promotes the next one by itself.

## What each decision fills

The stack does not depend on a provider or a region ([ADR-0027](../adr/0027-managed-cloud-baseline.md) is still `proposed`): every decision of the owner lands in one variable or one hook, none in the code.

| Decision | Where it goes | State |
|---|---|---|
| The host and its region | nowhere: any machine with Docker runs the stack | nothing to prepare |
| The public names | `AVERYN_DOMAIN` and `IDP_HOST` in `.env`, then the [TLS overlay](#tls-public-instance) | ready |
| The off-site backup target | `BACKUP_UPLOAD_CMD` of `backup.sh` (any command that sends the directory away, for example `restic` or `rclone`); `restore.sh` reads the same directory | ready; the restore drill on the real host is #73 |
| The map tiles | `sh map.sh`, then `-f docker-compose.map.yml` ([below](#a-map-of-your-own)); or `AVERYN_MAP_STYLE_URL` and `AVERYN_MAP_ORIGINS` for a map served by someone else | ready |
| The privacy notice and the terms | `AVERYN_PRIVACY_POLICY_URL` and `AVERYN_TERMS_URL` (the apps link to them) | ready; the texts are #74 |
| Open sign-up | `AVERYN_OPEN_SIGNUP=true` (closed by default; checked on a fresh instance: the login policy of the IdP follows it) | ready; email verification needs the next row |
| The mail server (SMTP) for verification and password reset | `SMTP_HOST`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` in `.env` | ready; applied by `idp-init` at every start when they changed. `tools/ci/compose-smoke.sh mail` proves the sign-up, the verification and the password reset on a fresh instance |
| The limits per account | `AVERYN_USER_QUOTA_BYTES`, `AVERYN_RATE_LIMIT_PER_MINUTE` | ready (anti-abuse, [ADR-0032](../adr/0032-revenue-model.md)) |

## A map of your own

The default map is a demonstration with no streets, served by a third party. In `infrastructure/compose`:

```sh
sh map.sh      # Italy, zoom 14: about 2.3 GB to download and keep; MAP_BBOX and MAP_MAXZOOM for another area
docker compose -f docker-compose.yml -f docker-compose.map.yml --env-file .env up -d   # add -f docker-compose.tls.yml in TLS mode
```

The instance then serves the tiles, the style, the fonts and the icons itself, under `/tiles`: no other host sees which places your users look at. The data are from OpenStreetMap, and the map says so. Outside the area only the background is drawn, and a route is always drawn. Run the script again for a newer map, then `docker compose ... restart tiles web`. The map is not part of the backup: it can be made again.

If you change the public address of the instance, run the script again: the style holds absolute addresses.

## Logs

Each container keeps at most 30 MB of logs (three files of 10 MB), so they cannot fill the disk. What you want to keep longer goes to a log service of yours.

## Backups and upgrades

Runbooks: [back up](../runbooks/backup-database.md), [restore](../runbooks/restore-database.md), [upgrade](../runbooks/upgrade-self-hosted.md). Back up before every upgrade: migrations only go forward.

## Not yet available (tracked)

Secret rotation · troubleshooting.
