# ADR-0046: The iOS app is built on a hosted runner and installed on the developer's own iPhone

- **Status:** accepted
- **Date:** 2026-12-28
- **Deciders:** @AlessioBrillo

## Context and problem

[ADR-0037](0037-android-first-launch.md) put iOS after the launch: there is no Mac, and the Swift code was never compiled with most of its changes. The first use of the app is now the developer's own, with no server, and the developer's phone is an iPhone. With Android first, nobody who is here can use what is built.

## Options considered

1. **Stay with Android first.** Needs a phone that the developer does not have or does not use.
2. **Buy a Mac.** The best loop, for money that is not being spent now.
3. **A hosted macOS runner builds an unsigned app, installed from Windows** (chosen).

## Decision

**Option 3**, for the personal use of the app.

- A GitHub Actions workflow (`ios.yml`) runs the shared tests on the simulator and builds an unsigned `.ipa`. It is a build, not the CI gate, which stays Woodpecker.
- The developer signs and installs it with their own Apple ID. With a free one the app stops opening after 7 days and is installed again; writing to Health is expected not to work.
- The public launch does not change: it is still Android and web first (ADR-0037), and the exit rows of the iOS milestone stay where they are.
- The session zero (S1, S5, S6) may be run on the iPhone. It says nothing about Android.

## Consequences

- Good: the app can be used and its recording tried on a real phone.
- Cost: a slow loop (each Swift error is a run of the runner), and two platforms moving at once.
- Cost: the Android rows of the matrix stay empty until there is an Android phone.

## Revisit when

There is a Mac or a paid developer account, or the runner stops being free for a public repository.
