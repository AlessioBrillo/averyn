# Roadmap

Rule: **vertical slices, GPS validated on real devices first.** The biggest risk is building tracking, analysis, maps, social, watch, self-hosting and cloud at the same time ([report §26](reference-report-v0.1.md)). The table below is the canonical scope; GitHub tracks only the active milestone (`MVP-L`), and issues carry `area/*` labels. No code lands without an issue in the current milestone, and a spec without code and tests in the same increment stays `draft` and off this page.

| Milestone | Goal | Exit criteria |
|---|---|---|
| **MVP-0** Tracking PoC | Prove native tracking is reliable | Record ≥ 3 h outdoor activities on ≥ 2 real Android and ≥ 2 real iOS devices with screen locked; force-kill and reboot recovery loses ≤ 1 sample interval; GPX export validates; diagnostics report shows quality; results logged in the device matrix |
| **MVP-1** Core | Account, sync, backend, web detail page | Activity recorded offline syncs idempotently and is visible on the web with map + basic metrics; self-host via Compose works from a clean machine |
| **MVP-2** Analysis & interop | Import/export and analysis | GPX/FIT import with duplicate detection (TCX after MVP-L); charts, elevation, laps, PRs; BLE HR; HealthKit / Health Connect; versioned metrics |
| **MVP-L** Launch | A free, privacy-first public release built around three moments, proved on real devices ([ADR-0028](../adr/0028-consumer-launch-target.md)) | See [below](#mvp-l-launch) and the live checklist in [mvp-launch.md](mvp-launch.md) |
| **MVP-4** Social & segments | Community, **before MVP-3** since 2026-11-15 ([ADR-0031](../adr/0031-social-and-community.md)) | In this order: profiles and follow with approval, visibility on every read, feed (with title and description), likes, comments and notifications, block, report and moderation, athlete search, gear and goals, photos, groups and clubs, "trained together", segments and leaderboards, challenges, live safety tracking, global heatmap ([TDD-0018](../design/TDD-0018-social-graph.md), draft; additions in [ADR-0034](../adr/0034-social-scope-and-device-openness.md)). Slice S1 ([TDD-0018](../design/TDD-0018-social-graph.md)) is part of the launch and the order of all slices is in [ADR-0036](../adr/0036-social-in-the-launch.md) (it supersedes ADR-0031 on timing); public surfaces open on the cloud only after the DPIA social section, the terms and the age gate |
| **MVP-I** iOS | The launch scope on iPhone ([ADR-0037](../adr/0037-android-first-launch.md)) | A Mac, the parked Swift compiled, Inc 4, matrix rows S1–S28 and the launch rows green on ≥ 2 iPhones, TestFlight, Apple privacy label |
| **MVP-3** Maps & navigation | Route editor, offline maps | Pilot-region routing, offline track following, deviation alerts |

**Devices, after MVP-L** ([ADR-0034](../adr/0034-social-scope-and-device-openness.md)): reading from HealthKit / Health Connect, standard Bluetooth speed, cadence and power profiles, TCX import, and heart-rate, cadence and power from GPX/FIT fields, so any device connects without vendor code. No paywall; a feature tied to the band needs a signal no other source gives accurately.

After MVP-4, one at a time and each with its own ADR or design doc: gym and strength, team sports, coach-athlete, finding training partners (coarse area, opt-in).

Later (Phase 6): standalone smartwatch, training load / fitness-fatigue, challenges, events, public API and plugins, club features, automated cloud deployment.

## MVP-L: launch

**Parked since 2026-12-31** ([ADR-0047](../adr/0047-iphone-and-synapse-first.md)): the goal now is the developer's iPhone with Synapse, and its plan is in [inc-3p.md](inc-3p.md). What follows is kept for when the launch is taken up again.

MVP-L is the first public release: **a free, privacy-first app that is good to use**, built from the slices of MVP-0 to MVP-2 plus what the three moments need ([ADR-0028](../adr/0028-consumer-launch-target.md), which replaced the earlier "managed-cloud, 13 weeks, company" framing). There is **no fixed date**; the order of work and the cut line are the control. Any date in the GitHub milestone or in older planning notes is an internal target, not a commitment. One developer. The apps go to the stores under the owner's own name; the public name is the owner's decision before the listing ([ADR-0008](../adr/0008-project-codename.md)).

Exit criteria (each one is verifiable; the checklist with owners and issues is [mvp-launch.md](mvp-launch.md)):

1. **Reliability.** The device matrix is green on ≥ 2 Android devices with a reference HR strap: every **P0** row of its [launch exit criteria](../testing/device-matrix.md#launch-exit-criteria) (23 of 59 rows); the P1 rows do not block. The iPhone rows belong to the iOS milestone ([ADR-0037](../adr/0037-android-first-launch.md)). No feature is `verified` before its row is green.
2. **The three moments.** Recording (readable, voice cues), the summary right after (with a share card), history and progress (weeks, months, records, calendar). A design system is applied to them on both phones, approved by the owner on mockups first.
3. **Privacy you can see.** Recording and viewing work with no account; private zones hide the start and the end in every view and in the card; export and deletion are in the app.
4. **Data in and out.** GPX and FIT import (single files and an exported archive), full export, write-only HealthKit / Health Connect.
5. **Sensors.** Standard BLE HR on Android (a Synapse band works as a plain strap, level L0). The Synapse feature frame stays a beta that starts when the prototype exists.
6. **Managed cloud.** Open sign-up with email verification, an EU instance, off-site backups proven by a restore, monitoring and alerting, a high published anti-abuse limit per account ([ADR-0032](../adr/0032-revenue-model.md)).
7. **Legal and stores.** Privacy policy and terms, Play data safety (the Apple privacy label comes with the iOS milestone), in-app account deletion, store accounts (personal), the closed test that a new personal Play account requires.
8. **Quality.** The checks of the [CI gate](../../AGENTS.md#ci-gate) are green on the final tree; the signed-in round trip has a recorded run of `tools/ci/compose-smoke.sh`.

Out of MVP-L: the iOS app ([ADR-0037](../adr/0037-android-first-launch.md); the web is the way in for an iPhone), TCX, reading from HealthKit / Health Connect, the Synapse inference worker, laps, offline maps and navigation (MVP-3), segments and the later social slices (MVP-4; the social slices S1 and S2 are in the launch, [ADR-0036](../adr/0036-social-in-the-launch.md); S3, likes and comments, is out of it, [ADR-0037](../adr/0037-android-first-launch.md)).

**Cut line**, in this order, if the effort slips: social slices after S1 (S3 is already out, ADR-0037) → Synapse L1 → voice cues → archive import (single FIT stays) → heart-rate zones. **Never cut:** the device campaign, the three moments, privacy zones, in-app account deletion, backup and restore, the legal texts.

### What is done

Everything below is **code in place, not verified on a device**: the device matrix has no filled row, so none of it is "done".

- **MVP-1 code:** sync, identity, web list and detail ([TDD-0002](../design/TDD-0002-activity-sync.md), [TDD-0003](../design/TDD-0003-web-activity-view.md)), data deletion and export ([TDD-0004](../design/TDD-0004-data-deletion-and-export.md)), self-host hardening ([TDD-0005](../design/TDD-0005-self-host-hardening.md)), field readiness ([TDD-0006](../design/TDD-0006-field-readiness.md)).
- **MVP-2 slices:** heart-rate channel with consent-gated RR ([TDD-0007](../design/TDD-0007-sensor-channels.md)), GPX import ([TDD-0008](../design/TDD-0008-gpx-import.md)), analysis ([TDD-0009](../design/TDD-0009-activity-analysis.md)), personal records ([TDD-0010](../design/TDD-0010-best-efforts.md)), the read path on the phone ([TDD-0011](../design/TDD-0011-mobile-read-path.md)).
- **Launch slices already built:** the profile, heart-rate zones and phone map ([TDD-0012](../design/TDD-0012-profile-zones-phone-map.md)); FIT and archive import ([TDD-0013](../design/TDD-0013-fit-import.md)); HealthKit and Health Connect write ([TDD-0014](../design/TDD-0014-health-platforms.md)); account deletion on the phones; IT/EN; legal links; backup and restore with a drill (`tools/ci/compose-smoke.sh`); a DPIA draft and an incident runbook; the Synapse frame parser and the pinned contract. Since 2026-10-30, also logic without a screen yet: the weekly and monthly totals and the calendar (`shared/client`, `Progress.kt`), the per-kilometre events for the voice cues (`shared/tracking`, `SplitCues.kt`), and the profile kept on the phone, which works with no account. The design of the consumer experience is [TDD-0015](../design/TDD-0015-consumer-ux.md), approved on 2026-12-23.
- **Since 2026-11 (code, not verified on a device):** the social slices S1 and S2 (profiles, follow, visibility, shared link page, report, feed, title and description) on the backend, the web and Android; the privacy zones screens on the web (Account) and Android (Settings), with a confirmation before a public or link share with no zone; the Android activity split into screens; the campaign build that syncs with a test stack. iOS has none of the social or zones screens and is frozen while there is no Mac ([risks](mvp-launch.md#known-risks)).
- **Since 2026-12-25, Inc 3k (code, not verified on a device):** the raw file keeps the time zone, the phone, the accuracies, the pressure and the altitude above the sea ([ADR-0041](../adr/0041-what-the-raw-file-keeps.md)); candidates for `distance-v2` in the diagnostics; a new metric version updates the activity too; the build under test is the one that ships (R8); one export of everything on the phone. The Swift part is not compiled.

### Work order

The social slice S2 was built ahead of this order. S3 (likes, comments, notifications, [TDD-0020](../design/TDD-0020-likes-comments.md)) is out of MVP-L ([ADR-0037](../adr/0037-android-first-launch.md)) and stays a draft.

| Inc | What | Notes |
|---|---|---|
| 1 | Campaign and builds: tester builds by hand (APK; iOS from the Mac), S1–S28, the fixes | Starts now, runs in parallel with everything; a red row in the tracking stops new features |
| 2 | Design system and mockups for the three moments, onboarding and settings | Approved by the owner on 2026-12-23; design doc `TDD-0015` |
| 3 | Experience on Android | Navigation (Record / Activities / Progress / People, Settings from the top bar), the server address under "Advanced", then theme tokens. The structure does not wait for the mockups. Inc 3d (2026-12-21) does it after a **session zero** (S1, S5, S6 on one Android), which since 2026-12-22 is a precondition only of changes to the recording itself: shell, summary, Progress on Android and the web, and the first run are built (Inc 3f, 2026-12-23), not opened on a phone yet. There is no phone, so since 2026-12-23 a change to the recording needs a green [rehearsal on an emulator](../testing/device-matrix.md#changes-to-the-recording) and not the session zero; the look, the recording screen and the voice cues are Inc 3h. With no phone in sight, Inc 3i (2026-12-24) prepares what a remote tester needs and Inc 3j (2026-12-24) starts with a phone of the owner and an instance open by invitation ([list](mvp-launch.md#increments)). The P0 rows still block the launch |
| 4 | Experience on iOS, with a test target | **After the launch** (the iOS milestone, [ADR-0037](../adr/0037-android-first-launch.md)). Same structure |
| 5 | Progress: weekly and monthly totals, calendar | Computed in the shared client from the history, no new endpoint |
| 6 | Privacy zones | Display-only cut, raw samples untouched; [TDD-0016](../design/TDD-0016-privacy-zones.md). Screens done on Android and the web; iOS and the share card left |
| 7 | Share card | Made on the phone, shared by the user's tap |
| 8 | Voice cues | Per-kilometre events from the tracking engine; text-to-speech on both phones |
| 9 | Onboarding and accessibility | Permission explanations, pairing of a strap or band, large text, screen readers |
| 10 | Cloud, legal texts, store listings | Provider, SMTP, open sign-up; closed test on Play; the name |
| 11 | Synapse L1 beta | When the prototype arrives. **Exception (2026-11-07):** the contract, the parsers, the consent scopes, the sidecars and the web history view start now, with the device repository's synthetic fixtures ([ADR-0030](../adr/0030-synapse-contract-v2-1-and-raw-signals.md)): the contract is free to fix only until someone pins it. Nothing is verified on a band; a red row of the campaign still stops this work |

## Synapse track

Optional third-party sensor integration. The rules are [ADR-0010](../adr/0010-ecosystem-boundary.md), [ADR-0014](../adr/0014-sensor-integration-contract.md) and [ADR-0026](../adr/0026-averyn-synapse-link.md); the integration contract is [synapse.md](../integrations/synapse.md). Averyn is the only system of record; Synapse is a BLE sensor and a research SDK.

| Level | What | Averyn code | When |
|---|---|---|---|
| L0 | The band as a standard HR strap (`0x180D`/`0x2A37` with RR, Battery, Device Information) | none | When the prototype arrives: matrix row S29 with the band next to the reference strap |
| L1 | Feature frame v2.2 from the consumer service (heart rate, SQI, motion artifact, stress class; RR/RMSSD/SDNN once real) | **done:** parsers and vectors in `shared/sensors`, the consent scopes, the sidecar store, the summary endpoint and the web view; **written, never run on a band:** the phone adapters (`BleSensor`, `SynapseBand.swift`), the sidecar writer and the upload (rows S30, S31) | MVP-L, beta, first on the cut line |
| L2 | `synapse_*` FIT developer fields read by the FIT import as imported data | field mapping in the FIT decoder | With the FIT import if time allows, otherwise after launch |
| L3 | Job/result plumbing to a stateless worker (sleep; the heart-rate variability is computed in `shared/`, [ADR-0045](../adr/0045-hrv-computed-in-shared.md)) | queue and per-job credentials | After launch, after the DPIA covers it |
| L1R | The research raw streams (ECG 500 Hz, PPG, IMU) shown as signals in Averyn, behind their own scope `raw_signals` ([ADR-0030](../adr/0030-synapse-contract-v2-1-and-raw-signals.md), accepted) | **done:** raw-frame decoder, session account, `<id>.synapse-raw.bin` store, min/max windows and the web viewer with zoom; **written, never run on a band:** the phone adapters; **not done:** a live screen, mobile views | After L1, with the same beta |

## MVP-0 and MVP-1 gates still open

Real-device runs (device matrix S1–S28) take priority over any new feature. [TDD-0006](../design/TDD-0006-field-readiness.md) fixed the defects an audit found on 2026-10-15; what is left is the campaign itself, the tester distribution ([ADR-0019](../adr/0019-crash-reporting-and-tester-builds.md)). The end-to-end run against the real identity provider was written for the GitHub Actions compose smoke test (the signed-in round trip and the restore drill); that workflow is disabled and `tools/ci/compose-smoke.sh` does the same (TDD-0006 Q3). Q4 is the campaign.

MVP-0 work order, from [report §22](reference-report-v0.1.md): requirements → sample model → iOS adapter → Android adapter → local storage → pause/resume/recovery → base metrics → fixtures and tests → real-device validation. Spec: [TDD-0001](../design/TDD-0001-tracking-engine.md).

## Open decisions

Tracked here until they become ADRs (report §24).

- ~~Raw sample internal format and storage; sampling frequency; GPS filtering strategy~~ → resolved, [TDD-0001](../design/TDD-0001-tracking-engine.md), [ADR-0015](../adr/0015-local-activity-store.md)
- ~~Mobile local database~~ → resolved, append-only file not a DB, [ADR-0015](../adr/0015-local-activity-store.md)
- ~~Sports supported in MVP~~ → resolved: run, ride, walk, hike, [TDD-0001 §5.3](../design/TDD-0001-tracking-engine.md)
- **The gap policy of the distance** (`distance-v2`): the metric has none, and the best efforts inherit the limit. It is not guessed: the real-device campaign produces the data that says how long a silence has to be before it is a gap. Until then, the best efforts break on a silence of their own.
- **Final public project name** (the technical identifiers are fixed) → [ADR-0008](../adr/0008-project-codename.md). Gate of the store listing, to decide before it (no fixed date).
- ~~CLA vs DCO~~ → resolved, [ADR-0012](../adr/0012-cla-and-store-distribution.md)
- ~~Default bundled IdP~~ → resolved: Zitadel, [ADR-0011](../adr/0011-identity-oidc.md); passkeys/MFA timing still open
- Cloud provider and region, map tile source for the managed cloud → still open: [ADR-0027](../adr/0027-managed-cloud-baseline.md) is `proposed` and the owner has not chosen yet. The stack takes every one of these decisions from the environment (see "What each decision fills" in the [self-hosting guide](../deployment/self-hosting.md))
- Routing engine (Valhalla vs. GraphHopper), DEM source, pilot region (MVP-3)
- Notification strategy; moderation policy (retention of user data: resolved, [ADR-0017](../adr/0017-data-deletion-and-retention.md))
- Anti-abuse limit thresholds → [business-model.md](business-model.md)
- Device compatibility beyond generic BLE HR → the Synapse track above
