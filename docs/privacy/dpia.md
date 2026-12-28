# Data protection impact assessment (DPIA) — managed Averyn service

> **Draft for the future controller - not legal advice and not a public
> compliance statement.** The controller identity and the legal review are not
> public: they belong to whoever runs the managed service (the owner as a natural
> person until a company exists, ADR-0028) and must be completed before it opens. This page is the technical basis that the final
> DPIA will use.

- **Status:** draft v0.1 — the technical part, written from what the system does today. It is **not** legal advice and it is not final: the items marked **[controller]** need decisions and signatures of the controller (the owner as a natural person until a company exists, [ADR-0028](../adr/0028-consumer-launch-target.md)), and the legal basis, the retention periods and the conclusion need review by a data protection professional before the managed service processes anyone's data ([ADR-0013](../adr/0013-health-data-special-category.md): the DPIA is a release gate).
- **Date:** 2026-10-26
- **Scope:** the managed cloud described in [ADR-0027](../adr/0027-managed-cloud-baseline.md) and the apps and web of the launch ([MVP-L](../product/mvp-launch.md)). Self-hosters are their own controllers; they get the same mechanisms.
- **Related:** [data classification](data-classification.md), [threat model](threat-model.md), [ADR-0011](../adr/0011-identity-oidc.md), [ADR-0013](../adr/0013-health-data-special-category.md), [ADR-0017](../adr/0017-data-deletion-and-retention.md), [ADR-0021](../adr/0021-consent-health-data.md), [ADR-0025](../adr/0025-device-side-cache-of-server-activities.md), [ADR-0026](../adr/0026-averyn-synapse-link.md)

## 1. What is processed, why, and where it goes

| Data | Examples | Purpose | Class | Where it lives | Who can read it |
|---|---|---|---|---|---|
| Identity | the OIDC subject and issuer of the sign-in, the email at the identity provider | to know whose data is whose | Confidential | the identity provider; the Averyn `users` table holds the subject and issuer only | the operator (the provider's admin console), the user |
| Location | the samples of a recording: latitude, longitude, altitude, time, accuracy, air pressure; in the raw file also the time zone, the model and system of the phone and the build of the app | the product itself: tracking, distance, maps, analysis | Restricted | the phone; the object store (the raw file); PostGIS (the track line) | the user; other people only as the visibility the user chose allows, with the privacy zones cut (R11) |
| Social content | handle, display name, bio, avatar, follows, blocks, reports, the title and description of an activity | the community features the user turns on | Confidential | PostgreSQL; the object store (the avatar) | whoever the visibility and the follow allow; the operator, by runbook |
| Heart rate | bpm of a strap, per second | heart-rate numbers and zones | Restricted (health-adjacent) | the raw file; the analysis tables | the user |
| Beat-to-beat intervals (RR) | the intervals between beats | a future HRV metric; stored only with consent | **Health (special category)** | a separate sidecar object per activity | the user; the operator's storage layer |
| Settings | the unit system, the maximum heart rate | to show numbers in the user's units and cut heart-rate zones | Restricted | the `user_profiles` table | the user |
| Imported files | a GPX or FIT file, an archive's files | to bring in the user's history | Restricted | the object store, byte-for-byte | the user |
| Derived data | splits, elevation, series, best efforts, records, zones | the analysis | Restricted | PostgreSQL | the user |
| Consent records | which scope, granted when, revoked when | to prove and honour consent | Internal | the `consents` table | the user, the operator |
| Operational data | request counts, error codes, health checks | to run the service | Internal | logs and metrics: ids and counts only, never coordinates, tokens or content | the operator |
| Health-platform copy | the workout, route, heart rate and distance of an activity, written to Health (iOS) or Health Connect (Android) **only when the user taps save**, write-only | to keep the user's workouts in the platform they chose | Restricted | the platform's own store on the phone, under the user's control there ([TDD-0014](../design/TDD-0014-health-platforms.md)) | the user, and whatever apps the user lets read it in the platform |
| Diagnostics | the report a user exports from the app for a bug or a test run | support | Restricted | the user's device, shared by the user on purpose | whoever the user sends it to |

Not processed: advertising identifiers, contacts, photos other than the avatar, the content of other apps, any third-party analytics SDK (telemetry is off by default and carries no location, [ADR-0009](../adr/0009-observability-baseline.md)). The phone's copy of the server is bounded, excluded from the backup and ends with the session ([ADR-0025](../adr/0025-device-side-cache-of-server-activities.md)); the maximum heart rate never reaches it.

**Recipients and processors [controller]:** the hosting provider (virtual machine, object storage and backups, [ADR-0027](../adr/0027-managed-cloud-baseline.md)), the email provider used by the identity provider for sign-up and verification, the provider of the map tiles if it is not self-hosted. Each one needs a data processing agreement and a place in the register of processing. The identity provider itself runs inside the stack (Zitadel), so it is not a separate recipient. The tile provider sees the area a user looks at: the default of the managed service is self-hosted tiles ([ADR-0027](../adr/0027-managed-cloud-baseline.md)), which removes that recipient.

## 2. Is a DPIA needed, and what makes this one sensitive

Systematic, large-scale processing of location data and health-adjacent data of identifiable people is the kind of processing a DPIA is for. Three things make this service sensitive: a track reveals home, work, routines and absences; heart rate is health-adjacent and the beat-to-beat intervals are health data in the strict sense; and a recording happens in the background, so the user is not looking at the screen when data is collected.

## 3. Necessity and proportionality

| Question | Answer from the design |
|---|---|
| Is each datum needed? | Location and heart rate are the product. RR intervals are not needed by any feature today: they are collected **only** with a specific, revocable consent, and no metric uses them yet. The decision to keep collecting them before `hrv` exists is the controller's **[controller]**: the lowest-risk choice is to not offer the grant at launch (`AVERYN_CONSENT_SCOPES=none`, how the managed instance starts) |
| Legal basis **[controller, counsel]** | For the account and the activities: performance of the contract, or consent. For RR intervals and any other health-class data: explicit consent per scope (Art. 9(2)(a)), already built as a server-authoritative, fail-closed, revocable grant ([ADR-0021](../adr/0021-consent-health-data.md)) |
| Retention | Until the user deletes an activity or the account; then hard delete, immediately, in the object store and in the database ([ADR-0017](../adr/0017-data-deletion-and-retention.md)). Backups are the operator's: they expire within a documented period and are re-applied on restore **[controller: choose the period]** |
| Data subject rights | Access and portability: the export (a ZIP of the raw files, the originals, the analyses, the profile, the consents). Erasure: delete one activity or the account, on the web and in both apps. Rectification: the profile is editable; recordings are not edited (they are measurements). Restriction and objection: revoking a consent stops the processing it covers at once. Withdrawing consent deletes the data it covered |
| Transparency | A privacy notice that says what this table says **[controller, counsel]**; the in-app texts already say what is deleted and what is not |
| Transfers | None by design when hosted in the EU; any processor outside the EU needs its own review **[controller]** |
| Children | Not addressed. The service is not for children; whether to say so or to verify age is a decision of the controller **[controller]** |

## 4. Risks to the people, and what answers them

| # | Risk to the user | Likelihood × impact | Measures in place | Residual / to decide |
|---|---|---|---|---|
| R1 | Someone obtains a user's tracks and learns their home, work and routine | Medium × High | Private by default; per-object access checks on every read, covered by IDOR tests; visibility per activity (R11) when the social slices are on; TLS everywhere; tokens never in logs | The operator's own administrators can read the storage: access is limited to the operator and logged by the host **[controller: access policy]** |
| R2 | A data breach of the object store or the database | Low × High | Encryption in transit; the host's encryption at rest **[controller: confirm with the provider]**; secrets generated, not in the repository; per-user rate limits and quotas | An incident runbook ([incident.md](../runbooks/incident.md)); notification duties to the authority and the users are the controller's |
| R3 | Health-class data (RR) is collected without a valid consent | Low × High | The adapter does not subscribe without a grant (fail-closed); the consent is re-read while recording; revocation stops the stream and deletes what was stored, leaving a tombstone | None identified |
| R4 | A deleted user's data stays somewhere | Medium × Medium | Hard delete of the objects and rows, repeatable if it fails half-way; the export and the deletion are tested; the copy on the phone ends with the session | Backups keep deleted data until they expire (documented, ADR-0017) |
| R5 | A user cannot get their data out or cannot get it removed | Low × Medium | Export and deletion on the web and in both apps, no paywall | None |
| R6 | A file the user imports attacks the server | Low × Medium | Parsers without external entities, bounded, no allocation driven by the file; limits on size, points and entries; one import slot per request ([threat model](threat-model.md)) | A real-world fuzzing pass is not done |
| R7 | The map shows a third party where a user is | Medium × Medium | The style and the tiles are served by the instance; the demo style is a development default only | The managed service must set its own style (ADR-0027) |
| R8 | Wellness estimates (zones, stress classes) are read as medical advice | Medium × Medium | Wellness wording only, no diagnostic claim; the zones are cut from a maximum the user typed | The product copy and the store listings need review by counsel **[counsel]** |
| R9 | A third-party sensor sends more than was agreed | Low × High | The app connects only to the sensor the person picked. Without a consent a band gives its heart rate only: the app subscribes to nothing else. The derived values and the raw streams (ECG, pulse wave, motion) have a scope each ([ADR-0030](../adr/0030-synapse-contract-v2-1-and-raw-signals.md)), and a field without its own scope is blanked before it is written. No cloud of a vendor receives anything ([ADR-0010](../adr/0010-ecosystem-boundary.md)) | Since contract 2.6 what only a band sends needs an encrypted link with a phone it is paired with; the pairing does not prove who holds the phone (no code to compare), and the standard heart rate stays open, as on any strap. **Not yet proved on a real band**: no one but the owner wears one before that. The Synapse integration is a beta |
| R10 | Another process on the phone reads the copy | Low × Medium | The copy is in the app's private storage, excluded from the backup, bounded and cleared with the session | A lost, unlocked phone shows what the user opened |
| R11 | A social surface shows where a person lives or trains | Medium × High | One server function decides every non-owner read and applies the privacy zones; `404` for "not visible" and "not existing"; a test fails if a route skips the function; `link` and `public` pages are never indexed; the share token is random and cleared when the visibility changes ([TDD-0018](../design/TDD-0018-social-graph.md), [ADR-0036](../adr/0036-social-in-the-launch.md)) | A follower can still infer habits from what the owner chose to show: the app says in plain words what each visibility shows **[counsel: wording]** |
| R12 | Free text or an image hosted by the instance is abusive, illegal or identifies a child | Medium × Medium | Report from the first slice; closed reason list; the avatar is re-encoded (no metadata) and counted in the quota; the operator acts by runbook ([moderation.md](../runbooks/moderation.md)); no admin console yet ([ADR-0035](../adr/0035-no-admin-interface-before-moderation.md)) | Response times and the notice-and-action process are the controller's **[controller]**; the console is designed with the groups slice |
| R13 | A minor uses the public features | Medium × High | A handle (the door to the public features) needs a declaration of 16 or older; the terms say so | An age declaration is not verification: whether to verify is the controller's decision **[controller / counsel]** (issue #74) |
| R14 | A block or a report keeps data about a person after they left | Low × Medium | Follows and blocks are deleted with the account; a report keeps no reporter after the reporter's deletion and is deleted after 6 months by the runbook | None |
| R15 | Health-class data kept on the phone alone ([ADR-0043](../adr/0043-consent-on-the-phone.md)) is lost, or read by whoever holds the phone | Medium × Medium | Private storage of the app, out of the backup; the text says the data is on this phone only and that a deletion is final; it is uploaded only if the person asks for that separately and the server confirms the consent; the export of the phone takes it out | A lost, unlocked phone shows it; there is no second copy by design |

## 5. Conclusion and what is still needed before launch

The design answers the risks above with measures that exist in the code and are tested, except where a **[controller]** or **[counsel]** mark says a decision or a review is needed. The DPIA is **not closed** until:

1. The controller is named, with a contact point for data subjects: the owner as a natural person, or a company if one exists by then ([ADR-0028](../adr/0028-consumer-launch-target.md)).
2. The legal basis of each processing, the retention period of the backups and the access policy of the administrators are decided and written here.
3. Data processing agreements exist with the hosting and the email providers, and the register of processing is filled.
4. Counsel has reviewed the privacy notice, the terms and the product wording (R8).
5. A restore drill from an off-site backup has been done and logged ([ADR-0027](../adr/0027-managed-cloud-baseline.md)), and the incident runbook has been read by whoever is on call.
6. The decision on RR intervals at launch (section 3) is taken.
7. **Before any social surface opens on the managed cloud** (R11-R14): the terms with the age gate, the report process and its response time, and counsel's review of what each visibility says to the user.

Reviewed by: **[controller / DPO — name, date]**. Next review: before the first release that processes a new kind of data, and at the latest a year after launch.

## Annex — facts for the privacy notice

What the notice has to be able to say truthfully, from the system as it is:

- Who we are and how to reach us **[controller]**.
- What we collect: the table in section 1, in plain words. What we do not: advertising ids, contacts, third-party analytics.
- Why: to record, show and analyse your activities; nothing else. We do not sell data and there is no profiling for advertising ([ADR-0032](../adr/0032-revenue-model.md)).
- Who sees your data: you. Our hosting and email providers process it for us under agreements **[controller]**. Other users see only what you choose to show: your profile, and the activities you made visible to followers, to everyone or by link, never your heart rate.
- How long: until you delete it; deletion is immediate in our storage; backups expire within **[period]**.
- Your rights and how to use them in the app and on the web: export, delete an activity, delete the account, edit your settings, withdraw a consent.
- Health data: beat-to-beat intervals are stored only if you agree, per purpose, and you can withdraw at any time; withdrawing deletes them.
- The map: the map tiles are served by us **[or the named provider]**.
- Where to complain: the supervisory authority **[controller: which one]**.

The draft of the notice written from this list is [privacy-notice.md](../legal/privacy-notice.md).
