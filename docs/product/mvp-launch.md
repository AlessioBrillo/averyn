# MVP-L: launch checklist

Status: living document, rewritten 2026-10-29 for [ADR-0028](../adr/0028-consumer-launch-target.md). The goal and the exit criteria are in the [roadmap](roadmap.md#mvp-l-launch); this page is the checklist behind them. A row is closed when its evidence exists, not when its code merges. There is no fixed date; the estimates are in weeks of work for one developer.

Legend: ✅ in place · 🟡 partly · ⬜ not started · 🔒 needs something only the owner can do.

## Gap analysis

| Area | State | Missing | Estimate | Evidence that closes it |
|---|---|---|---|---|
| Device validation | 🟡 protocol ready, **0 of 58 scenarios run**; the `campaign` Android build and `tools/campaign` (fills S1, S2, S5, S6, S15, S29 from the export) exist | **a tester with their own phone** (the owner has none and will not soon, 2026-12-24): a signed pre-release ([ADR-0039](../adr/0039-tester-builds-on-github.md)) and a [kit with no cable](../testing/tester-kit.md) are ready for S1, S5 and S6; then the 22 **P0** rows on ≥ 2 Android with a reference strap ([priorities](../testing/device-matrix.md#launch-exit-criteria)) (iPhone rows: the iOS milestone, ADR-0037); the fixes the campaign finds; `distance-v2` from the data | 3–4 weeks, in parallel | Filled rows in the [device matrix](../testing/device-matrix.md) |
| Experience: recording | 🟡 the readable screen, the look and the voice cues are built (Inc 3h, seen on an emulator, not on a phone yet; the voice was never heard) | the proof on a phone | with the campaign | S44, S47 |
| Experience: summary | 🟡 detail, splits, curves, map exist; the summary right after the activity and the share card on Android (seen on an emulator, not on a phone yet) | the look | in the same 3 weeks | S43 |
| Experience: history and progress | 🟡 list, offline copy, records exist; the totals and the calendar are computed in `shared/client` and shown by the Progress tab on Android (seen on an emulator, not on a phone yet; no personal record there) and by the Progress page on the web | iOS, a clearer list | 2 weeks | S45 |
| Privacy features | 🟡 deletion, export, consents exist; the privacy zones ([TDD-0016](../design/TDD-0016-privacy-zones.md): the cut, `V13`, the API, the phone's local-first store, and since 2026-12-21 the screens that set a zone on Android and the web, with a confirmation before a public or link share with no zone) | the iOS screen | 2 weeks | S42, S46 |
| Onboarding and accessibility | 🟡 the first run on Android explains each permission before it is asked (seen on an emulator, not on a phone yet) | the first run on iOS, pairing of a strap or band, large text, screen readers | 1 week | S46, S48 |
| Distribution | 🟡 Android signing wired, never run | by hand first (APK); then the Play Console account 🔒 (personal), Play internal, the closed test. The [checklist of what Play asks for](../deployment/tester-builds.md#play-what-the-closed-test-and-the-listing-ask-for); TestFlight and the signing team in `project.yml` are the iOS milestone | 2–3 days + store waits (new personal Play account: closed test, 12 testers, 14 days) | A build installed from Play |
| CI | 🟡 one pipeline (Woodpecker, run locally with `tools/ci/ci-local.sh`, which writes its result on the commit as `ci/local`). The GitHub Actions runs failed within seconds (the billing lock, not the code) and are disabled, so iOS changes stay drafts until a Mac compiles them (#185, and the Swift of Inc 1e); there is no iOS, compose or round-trip job | shared tests that run on iOS (`commonTest` now holds `tracking` 12 of 15 test files, `client` 7 of 7, `sync` 1 of 1; what stays `jvmTest` needs the JVM: XML schema validation and the fixtures) | 1.5 weeks | A green PR check |
| Mobile | 🟡 sign-in, sync, history, detail, HR, profile and units, zones, map, IT/EN, account deletion, health write | the experience rows above; store declarations for the health permissions; tests of the service and the recovery (Android has 14 files of JVM tests; the [rehearsal on an emulator](../testing/device-matrix.md#changes-to-the-recording) covers the rest); the profile (units, maximum heart rate) now works with no account (kept on the phone, sent when there is a session) | with the experience rows | Matrix rows S32–S41 |
| Web | 🟡 list, detail, map, analysis, zones, records, GPX / FIT / archive import, account, profile, IT/EN | tests for the list, detail, account and auth pages; sign-up page (needs the IdP on the cloud) | 1.5 weeks | Page checks + web tests |
| Backend | 🟡 ingest, analysis, records, consents, quotas, export, deletion, FIT and archive import, profile | likes and comments (`V18`, [TDD-0020](../design/TDD-0020-likes-comments.md)), if S3 ships; the privacy zones (`V13`), the social tables (`V15`) and title and description (`V16`) are done, and the `devices` table is `V17` | 1 week | Backend tests (Testcontainers) |
| Sensors | 🟡 standard HR on both platforms; the Synapse frame parser and pinned contract are in place; the phone adapters (`SynapseBleAdapter`, `SynapseBand.swift`) are written and wired but have never run on a band | S29 (band as a strap); adapter unit tests; L1 adapters wait for the prototype and the handoff | 1.5 weeks after the prototype | S15, S16, S29–S31 |
| Social (S1) | 🟡 [ADR-0036](../adr/0036-social-in-the-launch.md) accepted; [TDD-0018](../design/TDD-0018-social-graph.md) v0.3; backend, `shared/client` calls and the web profile, people, follow, block, visibility, shared link page and report and the Android tab (profile, people, visibility, report) done; none of it run on a device | rows S51–S56 on devices; the DPIA social section, terms and the age gate before public surfaces open 🔒 | 3–4 weeks | Rows S51–S56 |
| Managed cloud | 🟡 Compose stack with TLS, runbooks, `backup.sh` / `restore.sh` with a drill and a signed-in round trip (both in `tools/ci/compose-smoke.sh`, outside the gate) | EU VM 🔒, off-site target 🔒, a restore drill on the real host, uptime checks and alerts, SMTP 🔒, open sign-up in the IdP, map tiles; controller liability reviewed before opening | 1.5 weeks | Restore drill log; alert fired in a test |
| Maps | 🟡 MapLibre on web and phones | tile source for the cloud | in [ADR-0027](../adr/0027-managed-cloud-baseline.md) | Tiles load on the cloud instance |
| Legal | 🟡 [ADR-0013](../adr/0013-health-data-special-category.md), data classification, threat model, [DPIA draft](../privacy/dpia.md) (technical part), [drafts of the notice and the terms](../legal/privacy-notice.md) | the controller's decisions in the DPIA (the owner, as a natural person, until a company exists), the review of the privacy notice and the terms by a professional, hosting DPA, store labels, a trademark check on the chosen name 🔒 | outside the code: 3–5 calendar weeks | Texts published, store forms accepted |
| Support and ops | 🟡 [incident runbook](../runbooks/incident.md) | support mailbox, status page | 2 days | Runbook in `docs/runbooks/` |
| Synapse (separate repository) | 🟡 the handoff of [ADR-0026](../adr/0026-averyn-synapse-link.md) is not done | RR in `0x2A37`, the layout and sentinels in the contract JSON, vectors from the SDK encoder, the interface document rewritten, the Woodpecker typo | in the Synapse repository, [#72](https://github.com/AlessioBrillo/averyn/issues/72) | PRs merged there |

## Increments

Each increment lists its files and the matrix rows it needs. The order is in the [roadmap](roadmap.md#work-order).

| Inc | Scope | Main files | Rows |
|---|---|---|---|
| 1 | Campaign and builds | `docs/deployment/tester-builds.md`, `docs/testing/device-matrix.md`, the fixes it finds | S1–S28 |
| 2 | Design system and mockups | `docs/design/TDD-0015-consumer-ux.md` (draft, merged); the mockups are outside the repository until approved | approved by the owner |
| 3 | Experience on Android. 3a to 3c built the shell groundwork and the zones screens; **3d** (2026-12-21, [plan order](roadmap.md#work-order)): the session zero first (S1, S5, S6), then the summary logic in `shared/client`, the four tabs and Settings › Advanced, the recording structure with voice cues, the summary and Progress, Progress on the web, a "what is stored" page. **3f** (2026-12-23) built all of it but the recording structure and the voice cues, which are **3h**, with the look (`ui/theme/`), approved on 2026-12-23; the state is in [TDD-0015](../design/TDD-0015-consumer-ux.md) | `apps/android/.../ui/*`, `LocalSummary.kt`, `TrackingService.kt`, `apps/web/src/` | S43, S44, S45, S47, S48 |
| 3i | **What a tester needs** (2026-12-24): no silent failure at the start and in the recovery; the sync asks before it uploads to another account; Android 17 and the local network; mail, bounded logs, a nightly backup and a map of its own for the server; the signed pre-release and the kit | `ResumePolicy.kt`, `shared/sync`, `LocalNetwork.kt`, `infrastructure/`, `tools/release/` | S1, S5, S6, S12-S14 |
| 3j | **Proved, and open by invitation**: the session zero from the tester's reports, then the P0 rows; the EU host ([ADR-0027](../adr/0027-managed-cloud-baseline.md) accepted) with a restore proved on it; `distance-v2` from the data; screen reader and large text; web tests; R8 | - | the P0 rows |
| 4 | **After the launch** ([ADR-0037](../adr/0037-android-first-launch.md)). Experience on iOS | `ContentView.swift`, `RecorderViewModel.swift`, `TrackMapView.swift`, a test target in `project.yml` | S47, S48 |
| 5 | Progress | `shared/client` (totals, calendar), both apps, web | S45 |
| 6 | Privacy zones | done on Android and the web ([TDD-0016](../design/TDD-0016-privacy-zones.md), no client sends `If-Match`: last writer wins); the share card on Android cuts them too; the iOS screen is left | S42 |
| 7 | Share card | both apps | S43 |
| 8 | Voice cues (the per-km events are in `SplitCues.kt`; the speech and the settings are not) | `shared/tracking`, `TrackingService.kt`, `LocationTracker.swift` | S44 |
| 9 | Onboarding and accessibility | both apps | S46, S48 |
| 10 | Cloud, legal, stores | `infrastructure/compose/`, `docs/privacy/dpia.md`, store listings | beta feedback |
| S1 | Social foundation | `backend/.../social/`, `V15__social.sql`, `shared/api`, `shared/client`, `apps/web`, `apps/android` | S51–S56 |
| S2 | Feed, title and description (#225) | `backend/.../social/`, `V16__activity_details.sql`, `shared/api`, `shared/client`, `apps/web`, `apps/android` | S57 |
| S3 | **Out of MVP-L** ([ADR-0037](../adr/0037-android-first-launch.md)); the design stays a draft. Likes, comments, in-app notifications ([TDD-0020](../design/TDD-0020-likes-comments.md)) | `backend/.../social/`, `V18__likes_comments.sql`, `shared/api`, `shared/client`, `apps/web`, `apps/android` | S58 |
| 11 | Synapse L1 beta | `shared/sensors`, both native adapters, `V17__devices.sql` | S30, S31 |

Already built and waiting for the campaign: the profile, zones and phone map (S32–S34), FIT and archive import (S35, S36), account deletion (S37), HealthKit / Health Connect write (S38, S39), IT/EN (S40, S41).

## Gates only the owner can open

1. The public name, before the store listing ([ADR-0008](../adr/0008-project-codename.md)).
2. Store accounts as a natural person (Play Console now; Apple Developer with the iOS milestone) and the signing secrets. A new personal Play account must also [verify a physical Android phone](https://support.google.com/googleplay/android-developer/answer/14316361?hl=en) (Android 10 or later, not rooted; an emulator does not work) before it can publish.
3. The hosting provider and region ([ADR-0027](../adr/0027-managed-cloud-baseline.md)), SMTP, the off-site backup target.
4. ~~The approval of the design~~ → given on 2026-12-23 ([TDD-0015](../design/TDD-0015-consumer-ux.md) v0.4).
5. A decision on the controller's liability before the cloud opens to the public (a company, or an accepted risk).
6. The Synapse prototype, for L1. Until it arrives, no new Synapse work after contract 2.5.
7. **The devices.** The owner has none and will not soon (2026-12-24). The campaign starts with a tester's phone; the owner finds the tester, keeps the [signing key](../deployment/tester-builds.md#android) and publishes the pre-release. The store account still needs a physical phone of the owner (gate 2), and the P0 rows a second vendor and, for S15, a strap ([what to look for](../deployment/tester-builds.md#which-phone)).

iPhones and a Mac are needed only for the iOS milestone.

## Known risks

- **iOS is out of the launch** ([ADR-0037](../adr/0037-android-first-launch.md)): there is no Mac, and the app is about 2,300 lines of Swift against about 5,600 of Android, with no social screens, no shell and the compiled-never fixes parked as branches (list in [#141](https://github.com/AlessioBrillo/averyn/issues/141)). The gap grows with every Android increment, so new logic goes in `shared/` (tested in `commonTest`) and the iOS work later is screens only. A person with an iPhone can use the web (history, import, analysis, zones) but cannot record: the listing says so. The cost is audience, taken knowingly.
- **The campaign is at 0 of 58** since 2026-11-05. Inc 3d made the session zero (S1, S5, S6) a precondition of every new screen, and it stopped the screens without starting the campaign. On 2026-12-22 it became a precondition only of changes to the recording itself, and with no phone that stopped the first of the three moments for good. Since 2026-12-23 a change to the recording needs a green [rehearsal on an emulator](../testing/device-matrix.md#changes-to-the-recording) instead. The risk taken: code merged on that evidence can still fail on a real phone, so the P0 rows go on blocking the launch.
