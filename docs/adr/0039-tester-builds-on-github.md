# ADR-0039: The first tester builds are signed APKs on GitHub Releases

- **Status:** accepted
- **Date:** 2026-12-24
- **Deciders:** @AlessioBrillo
- **Supersedes in part:** [ADR-0019](0019-crash-reporting-and-tester-builds.md) (tester builds only through the stores)

## Context and problem

The device campaign has no filled row, and the owner will not have a phone soon. A new personal store account must be verified with a physical phone, so the store tracks of ADR-0019 are closed too. The way left to prove the recording is a tester with their own phone, who needs a build they can install without a cable.

## Options considered

1. **Wait for the store.** No new channel, and no evidence until a phone is bought.
2. **Send the APK by hand.** Nobody else sees it; every version is manual work, and there is no public record of what a result was made with.
3. **A pre-release on GitHub** (chosen). One address, a checksum, the commit next to the file.

## Decision

**Option 3**, for the campaign, until the store tracks open.

- The APK is the release build, signed with the owner's upload key, built with `tools/release/build.sh` from a commit of `main` with a green gate. The owner builds and publishes it; no agent and no CI holds the key.
- It is always marked as a pre-release, and its notes say that nothing is verified on a device.
- **No crash collection**, as in ADR-0019. A sideloaded build has no store vitals either: what is known of a crash is `processExits` in the diagnostics, and what the tester says.
- A tester sends the **diagnostics report only**. It holds no coordinate. The GPX and the raw file hold the route and are never asked for ([tester kit](../testing/tester-kit.md)).

## Consequences

- Good: the campaign can start with any Android phone, anywhere.
- Bad: the file is public, and people who are not testers will find it. The notes say what it is.
- Bad: moving to the store build can need an uninstall, which deletes what was not synced or exported, unless the store signs with this key ([tester builds](../deployment/tester-builds.md)).
- Bad: Android is extending the verification of developers to apps installed outside a store; from 2027 a tester may have more steps to go through.

## Revisit when

The store's internal track is open, or the system no longer lets a tester install the file.
