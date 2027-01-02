# Architecture Decision Records

Format: [MADR](https://adr.github.io/madr/)-style, see [template](template.md). Process: copy the template to `NNNN-slug.md` with status `proposed`, open a PR, set to `accepted` on merge. Accepted ADRs are immutable; to change a decision write a new ADR that supersedes it. Only editorial edits are allowed on an accepted ADR (typos, links, translation, redaction of a brand name), and each one is noted at the bottom of the file with its date.

| # | Title | Status |
|---|---|---|
| [0001](0001-record-decisions-with-adrs.md) | Record decisions with ADRs | accepted |
| [0002](0002-license-agplv3.md) | License: AGPL-3.0-or-later | accepted |
| [0003](0003-monorepo-and-build-tooling.md) | Monorepo with Gradle and npm | accepted |
| [0004](0004-kotlin-multiplatform-shared-native-ui.md) | KMP shared logic, native UI and native tracking | accepted |
| [0005](0005-ktor-modular-monolith.md) | Backend: Ktor modular monolith | accepted |
| [0006](0006-postgres-postgis-s3-storage.md) | PostgreSQL/PostGIS and S3-compatible object storage | accepted |
| [0007](0007-web-stack.md) | Web: React + TypeScript + Vite, admin inside the web app | accepted (admin part superseded by [0035](0035-no-admin-interface-before-moderation.md)) |
| [0008](0008-project-codename.md) | Project name: "Averyn" is a codename | accepted |
| [0009](0009-observability-baseline.md) | Observability baseline | accepted |
| [0010](0010-ecosystem-boundary.md) | Ecosystem boundary: Averyn is the platform, Synapse is an optional integration | accepted |
| [0011](0011-identity-oidc.md) | Identity: Averyn as an OIDC relying party, no shared service-account tokens | accepted |
| [0012](0012-cla-and-store-distribution.md) | Contributor License Agreement, resolving App Store distribution | accepted |
| [0013](0013-health-data-special-category.md) | Health-adjacent metrics are special-category data | accepted |
| [0014](0014-sensor-integration-contract.md) | Sensor integration contract: standards first, vendor extensions native-only | accepted |
| [0015](0015-local-activity-store.md) | Local activity store: append-only file, not a database | accepted |
| [0016](0016-server-raw-activity-storage.md) | Server raw activity storage: the JSONL file is the system of record | accepted |
| [0017](0017-data-deletion-and-retention.md) | Data deletion and retention: hard delete, tombstones, account data only | accepted |
| [0018](0018-tls-edge-and-public-issuer.md) | TLS at one edge proxy, a fixed public issuer, internal OIDC discovery | accepted |
| [0019](0019-crash-reporting-and-tester-builds.md) | Crash reporting and tester builds: store vitals only, no SDK | accepted |
| [0020](0020-sensor-raw-channels.md) | Sensor raw channels: `formatVersion`, HR in-file, RR sidecar | accepted |
| [0021](0021-consent-health-data.md) | Consent for health-adjacent sensor data: server-authoritative, fail-closed device cache | accepted |
| [0022](0022-imported-activity-provenance.md) | Imported activities: the original file is kept next to the canonical one | accepted |
| [0023](0023-activity-analysis-storage.md) | Activity analysis: derived data in PostgreSQL, the raw file stays the source | accepted |
| [0024](0024-personal-records.md) | Personal records: derived rows and a live projection, not a table of records | accepted |
| [0025](0025-device-side-cache-of-server-activities.md) | The server's copy on the device: a bounded cache with an end, not a mirror | accepted |
| [0026](0026-averyn-synapse-link.md) | Averyn–Synapse link: the contract is owned by the device, pinned by Averyn, phased in levels | accepted |
| [0027](0027-managed-cloud-baseline.md) | Managed cloud baseline: one EU host, the self-host stack, off-site backups, self-hosted map tiles | proposed |
| [0028](0028-consumer-launch-target.md) | The launch target: a free, privacy-first consumer app built around three moments, proved on devices first | accepted (platforms amended by [0037](0037-android-first-launch.md)) |
| [0029](0029-upload-keeps-valid-lines.md) | An upload with unusable lines keeps the valid ones and counts the rest | accepted |
| [0030](0030-synapse-contract-v2-1-and-raw-signals.md) | Synapse contract v2.2 (written as v2.1), and the raw signals shown only in Averyn (L1R, scope `raw_signals`) | accepted |
| [0031](0031-social-and-community.md) | Social and community come after the launch, inside one instance, private by default | superseded by [0036](0036-social-in-the-launch.md) |
| [0032](0032-revenue-model.md) | The users' data is never the product; the band is sold in the open; limits only against abuse | accepted |
| [0033](0033-no-federation.md) | The social graph lives inside one instance; no federation for now | accepted |
| [0034](0034-social-scope-and-device-openness.md) | Social scope additions; features follow the signal, never the brand; any device connects through open formats | accepted |
| [0035](0035-no-admin-interface-before-moderation.md) | No admin interface before moderation (MVP-4); the operator uses runbooks and the database | accepted |
| [0036](0036-social-in-the-launch.md) | Social is part of the launch; the order of the community slices; reports kept 6 months | accepted (S3 out of the launch by [0037](0037-android-first-launch.md)) |
| [0037](0037-android-first-launch.md) | The launch is Android and web first; iOS follows; likes and comments leave the launch | superseded by [0047](0047-iphone-and-synapse-first.md) |
| [0038](0038-delete-the-sign-in.md) | A person deletes their own sign-in with the account, with their own token; the backend holds no administrator credential | accepted |
| [0039](0039-tester-builds-on-github.md) | The first tester builds are signed APKs on GitHub Releases; a tester sends the diagnostics only | accepted (in part by [0040](0040-register-the-app-with-android.md)) |
| [0040](0040-register-the-app-with-android.md) | The app is registered with Android through a free account limited to 50 devices | accepted |
| [0041](0041-what-the-raw-file-keeps.md) | The raw file says when, where and with what it was recorded; one rule for the altitude | accepted |
| [0042](0042-synapse-reopened-on-a-virtual-band.md) | The Synapse work reopens, proved on a virtual band until a real one exists | accepted |
| [0043](0043-consent-on-the-phone.md) | A consent can be given on the phone, for data that stays on the phone | accepted |
| [0044](0044-indoor-activities.md) | An indoor activity is recorded from a sensor, with no location | accepted |
| [0045](0045-hrv-computed-in-shared.md) | The heart-rate variability is computed in `shared/`, not by a worker | accepted |
| [0046](0046-ios-on-the-developer-phone.md) | The iOS app is built on a hosted runner and installed on the developer's own iPhone | accepted (amended by [0047](0047-iphone-and-synapse-first.md)) |
| [0047](0047-iphone-and-synapse-first.md) | The goal is one person's iPhone with Synapse; the public launch is parked | accepted |

Open decisions still without an ADR are tracked in [product/roadmap.md](../product/roadmap.md#open-decisions).
