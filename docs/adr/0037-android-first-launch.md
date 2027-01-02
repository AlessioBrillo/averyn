# ADR-0037: The launch is Android and web first; iOS follows; likes and comments leave the launch

- **Status:** superseded by [ADR-0047](0047-iphone-and-synapse-first.md)
- **Date:** 2026-12-22
- **Deciders:** @AlessioBrillo
- **Supersedes in part:** [ADR-0028](0028-consumer-launch-target.md) (the platforms of MVP-L), [ADR-0036](0036-social-in-the-launch.md) (slice S3 is no longer in the launch)

## Context and problem

[ADR-0028](0028-consumer-launch-target.md) asks for the launch on both phones, with the device matrix green on at least two iPhones. Since 2026-12-21 there is no Mac: the iOS app cannot be compiled, tested or signed. What is left of it is about 2,300 lines of Swift against about 5,600 of Android, no social screens, no shell, no zones screen, and four branches of fixes that were written and never compiled (list in [#141](https://github.com/AlessioBrillo/averyn/issues/141)). Every Android increment widens the gap, and the launch as written cannot be finished: an exit criterion that needs a machine nobody has is not a plan.

The developer is one person. The slowest parts of the launch are not code: the closed test of a new personal Play account (12 testers for 14 days), the legal texts (3 to 5 calendar weeks), the cloud provider, the review of the mockups. Social slice S3 (likes, comments, notifications, [TDD-0020](../design/TDD-0020-likes-comments.md)) adds the most moderation surface per line of code, and it was already the first thing on the cut line.

## Options considered

1. **Keep both platforms in MVP-L and wait for a Mac.** Honest to ADR-0028, but the launch date is then decided by something outside the project, and nothing can be done about it.
2. **Rent a Mac by the hour to compile and sign iOS.** Possible later; a recurring cost and a second platform to prove on two more devices, with one developer.
3. **Android and web first, iOS as the next milestone** (chosen). The launch is what can be proved with the devices and the tools that exist.

## Decision

**Option 3.**

- **MVP-L is the Android app and the web app.** The exit criteria of the [roadmap](../product/roadmap.md#mvp-l-launch) are read for Android: the device matrix on at least two Android devices with a reference strap, the Play data-safety form, the Play closed test. The web is the way in for everyone else: a person with an iPhone can sign in, import a GPX, FIT or archive file, see the history, the analysis, the records, and set the zones. They cannot record. The listing says so.
- **iOS is the milestone after the launch (MVP-I)** with its own exit: a Mac (owned or rented), the four parked branches compiled and reviewed, the experience of Inc 3 ported with a test target (Inc 4), the matrix rows S1 to S28 and the launch rows green on at least two iPhones, an Apple Developer account, TestFlight and the Apple privacy label. Until then, **no new Swift**; new logic goes in `shared/` with `commonTest`, so the iOS work is screens only.
- **Social S3 leaves MVP-L.** The design stays ([TDD-0020](../design/TDD-0020-likes-comments.md), draft; row S58 is not part of the launch). S1 (profiles, follow, visibility, shared link, report) and S2 (feed, title and description) stay in the launch under the gates of ADR-0036. S3 is the next social slice after the launch.
- **Synapse:** a band works as a plain strap on Android (level L0). `SynapseBand.swift` waits for MVP-I.
- **What does not change:** the order of work (campaign, design, experience), the rule that a feature is `verified` only with its matrix row, the "never cut" list, the privacy rules.

## Consequences

- The launch has a path that depends on the owner's accounts and decisions, not on a machine: the Play Console (with the long closed test), the cloud provider ([ADR-0027](0027-managed-cloud-baseline.md)) and the legal texts can start now, in parallel with the code.
- The iOS rows of the matrix stay in the document and stop blocking the launch. The roadmap, the checklist and the tester-builds guide say so.
- Part of the audience is not served at launch. That is a product cost, taken knowingly; the web import is the bridge, not a replacement.
- A later port costs more the longer it waits. The rule "logic in `shared/`" is what keeps that cost down; an Android-only feature with logic in Android code is a defect against this ADR.
- Issues [#124](https://github.com/AlessioBrillo/averyn/issues/124) (Inc 4), [#141](https://github.com/AlessioBrillo/averyn/issues/141) and [#234](https://github.com/AlessioBrillo/averyn/issues/234) (S3) leave the MVP-L milestone.

## Revisit when

A Mac is available and the Android launch rows are green: then MVP-I starts. Or if the store accounts are refused for Android: then this ADR is the first thing to reread.

*Editorial note, 2026-12-31: superseded by [ADR-0047](0047-iphone-and-synapse-first.md).*
