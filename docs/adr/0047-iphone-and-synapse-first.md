# ADR-0047: The goal is one person's iPhone with Synapse; the public launch is parked

- **Status:** accepted
- **Date:** 2026-12-31
- **Deciders:** @AlessioBrillo
- **Supersedes:** [ADR-0037](0037-android-first-launch.md) (Android and web first; no new Swift)
- **Amends:** [ADR-0046](0046-ios-on-the-developer-phone.md) (the public launch no longer goes on beside the personal use)

## Context and problem

[ADR-0037](0037-android-first-launch.md) puts the Android and web launch first. [ADR-0046](0046-ios-on-the-developer-phone.md) makes the developer's iPhone the first use and leaves that launch as it was. The two cannot both be first for one developer, and there is no Android phone to prove the launch on. No row of the device matrix has ever been run.

## Options considered

1. **The Android and web launch** (ADR-0037). Needs a phone that is not there and 23 rows on two devices.
2. **Both at once.** Every feature built twice, neither finished.
3. **The iPhone and Synapse first** (chosen).

## Decision

**Option 3.**

- The goal is an app that the developer uses every day on their own iPhone, with a full link to the SYNAPSE band.
- Android, the web, the server and the social part are frozen: security fixes, dependency updates and what a shared change forces, nothing else.
- The public launch ([ADR-0028](0028-consumer-launch-target.md)) is parked, not cancelled. Its rows stay in the matrix and block nothing until it is taken up again.
- The exit is the list of [iPhone rows](../testing/device-matrix.md#personal-use-on-iphone). A red row is fixed before any new feature.
- A paid Apple developer account replaces the seven-day sideloading, with builds sent through TestFlight (they expire after 90 days).
- The Synapse functions still missing are built in this order: a session of the sensor alone, the firmware update from the phone, the download of what the band recorded by itself. The last two start only when a real board and its sensors have run.

## Consequences

- Good: one platform and one device to prove, both at hand.
- Cost: the Android app and the web fall behind, and a later launch has to catch them up.
- Cost: the Apple fee, and Swift is compiled only on the hosted runner.
- The rule that new logic goes in `shared/` stays.

## Revisit when

The iPhone rows are green and the app has been in daily use: then decide whether to take the public launch up again, and on which platforms.
