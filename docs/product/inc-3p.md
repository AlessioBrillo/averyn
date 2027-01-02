# Inc 3p: install it, prove it, see the sensor

Status: started 2027-01-02. The only document of this increment. The goal is in [ADR-0047](../adr/0047-iphone-and-synapse-first.md); the work is tracked in #368, the owner's rows in #367.

## Why

No row of the device matrix has run. The limit is not the amount of code: nothing is proved. This increment holds only what is needed to install the app in a stable way, to run the rows and to see that the sensor is there. It is the one exception to "no new feature until S1, S5 and S6 are green", chosen by the owner, who runs the rows in parallel.

## What only the developer can do

1. Install the latest build and run [S1, S5, S6, S2, S59 and S65](../testing/device-matrix.md#personal-use-on-iphone). A red row goes before everything else.
2. Join the Apple developer programme and put an App Store Connect API key in the repository secrets.
3. Buy an ESP32-S3 DevKitC-1 N8R8 and flash `band-sim`.

## In this increment

| What | Why |
|---|---|
| The iPhone rows in the right order | S2 needs no strap; the distance (S59) was missing |
| Icon, privacy manifest, iPhone only, encryption declaration, build number | App Store Connect asks for them |
| Signing and upload to TestFlight in `ios.yml` | The sideloaded build expires after seven days |
| The state of the sensor on the recording screen | Today nothing says whether the strap or the band is connected |
| Bluetooth restoration | A start cancels the connection iOS has just handed back: read in the code, to be reproduced on the board |

## Exit

The iPhone rows green, the build installed from TestFlight, and `band-sim` for 10 minutes indoors at 75 ± 1 bpm with nothing lost.

## After

- **3q, daily use** (starts with the rows green): voice at each kilometre, a notice after a kill, totals, charts with axes, Apple's map, the variability from the beat intervals, indoor activities to Health, the server screens hidden, "allow all" for the sensor consents.
- **3r, the band in the app:** raw signals in parts, the losses and the health of the band on screen, the lock-screen activity.
- **After a board with sensors has run:** in the device repository, raw signals in the product firmware, the firmware update over the radio, recording by the band alone. Design only until then.
