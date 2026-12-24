# ADR-0040: The app is registered with Android through a limited distribution account

- **Status:** accepted
- **Date:** 2026-12-24
- **Deciders:** @AlessioBrillo
- **Supersedes in part:** [ADR-0039](0039-tester-builds-on-github.md) (the signed APK alone is enough for a tester; its other rules stay)

## Context and problem

Android asks the developers of apps installed outside a store to be verified. [Google's pages](https://developer.android.com/developer-verification) give 30 September 2026 for the participating stores of four countries and "globally in 2027" for the rest; they say that an app installed directly is not covered **yet**, and give no date for a country of the European Union (read on 2026-12-24). When it is covered, a person who installs an app that is not registered has to turn on the developer mode, restart the phone and wait a day. A tester with no computer will not do that. Installing over `adb` stays exempt.

## Options considered

1. **Nothing.** Works until the day it does not, in the middle of the campaign.
2. **A limited distribution account** (chosen). Free, no identity document, at most 50 devices, each authorised by its owner with a link or a code. It can become a full account later, not the other way round.
3. **A full account.** 25 dollars and an identity check, no limit of devices. Right for a public download outside the store, which is not planned.

## Decision

**Option 2.** The owner opens the account and registers `dev.averyn.app` with the upload key of [tester builds](../deployment/tester-builds.md#android). The APK is still published as ADR-0039 says. A tester's phone is authorised before they are sent the link.

## Consequences

- Good: a tester goes on installing the app as today, whatever the date turns out to be; nobody else can register the name with another key.
- Bad: at most 50 devices, and one more step for each tester. The closed test of the store does not go through here.
- Bad: the key now also proves who owns the name. Losing it costs more: the second copy offline is not optional.
- Not known: whether this registration limits the choice of the signing key when the app goes to the store. To be read in the console before the first upload.

## Revisit when

The store's internal track is open, or more than 50 devices need the app.
