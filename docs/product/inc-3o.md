# Inc 3o: on the phone

Status: in progress, started 2026-12-31. The only document of this increment. The goal is in [ADR-0047](../adr/0047-iphone-and-synapse-first.md).

## Why

Fourteen increments and no row of the device matrix run. The iOS app compiles, and on 2026-12-31 it had not been installed on the phone it is written for.

## What only the developer can do

1. Join the Apple developer programme and put an App Store Connect API key in the repository secrets.
2. Install the build of `main` ([apps/ios](../../apps/ios/README.md)) and never delete the app: its recordings are on the phone only.
3. Run [S1, S5 and S6](../testing/device-matrix.md#personal-use-on-iphone) and export the ZIP.
4. With a strap, 30 minutes with the screen locked. With an ESP32-S3 and the `band-sim` firmware: pairing, 10 minutes indoors at 75 ± 1 bpm with nothing lost, a reconnection by itself.

## Order

1. The gate runs from the repository, and a Swift change needs a green iOS build.
2. The new goal and its exit rows.
3. Signing and TestFlight.
4. A crash report kept in the export, and tests of the app.
5. The export can be imported again.
6. The stress class can no longer be allowed; the FIT fields of the band are not read.

A fix for a red row goes before all of them.

## Exit

S1, S5 and S6 green on the iPhone; the ZIP imported into a clean install gives the same activities; with the board, the `band-sim` run above. Without the board that line stays open.

## After

Daily use (voice at each kilometre, lock screen, totals, a session of the sensor alone, variability from the strap's intervals), then the band for real (recordings longer than five hours, raw signals in the product firmware), then the firmware update, then the download from the band. The last two need a board and sensors that have run.
