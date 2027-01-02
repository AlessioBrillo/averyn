# Inc 3o: on the phone

Status: the code of this increment is merged (2027-01-02); its exit waits for the rows on the phone. The only document of this increment. The goal is in [ADR-0047](../adr/0047-iphone-and-synapse-first.md).

## Why

Fourteen increments and no row of the device matrix run. The iOS app compiles, and on 2026-12-31 it had not been installed on the phone it is written for.

## What only the developer can do

1. Join the Apple developer programme and put an App Store Connect API key in the repository secrets.
2. Install the latest build of `main` ([apps/ios](../../apps/ios/README.md)) and never delete the app: its recordings are on the phone only.
3. Run [S1, S5 and S6](../testing/device-matrix.md#personal-use-on-iphone) and export the ZIP.
4. With a strap, 30 minutes with the screen locked. With an ESP32-S3 and the `band-sim` firmware: pairing, 10 minutes indoors at 75 ± 1 bpm with nothing lost, a reconnection by itself.

## Done, and not verified on a phone

| What | Where |
|---|---|
| The gate runs from the repository with one command; a Swift change needs a green iOS build | #362 |
| The new goal and its exit rows | #361 |
| Crash reports kept in the export; first tests of the iOS app | #363 |
| The export can be imported again (row S65) | #364 |
| The stress class can no longer be allowed; the FIT fields of the band are not read | #365 |

**Left:** signing and TestFlight, which need the developer programme and its App Store Connect API key. Until then the
unsigned build of the `iOS` workflow is installed by sideloading. A fix for a red row goes before anything else.

## Exit

S1, S5 and S6 green on the iPhone; the ZIP imported into a clean install gives the same activities; with the board, the `band-sim` run above. Without the board that line stays open.

## After

Daily use (voice at each kilometre, lock screen, totals, a session of the sensor alone, variability from the strap's intervals), then the band for real (recordings longer than five hours, raw signals in the product firmware), then the firmware update, then the download from the band. The last two need a board and sensors that have run.
