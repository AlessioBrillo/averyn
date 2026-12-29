# Inc 3n: usable on an iPhone, with Synapse on a par with Android

Status: in progress, started 2026-12-29. The only document of this increment. The developer's phone is an iPhone and
there is no server ([ADR-0046](../adr/0046-ios-on-the-developer-phone.md)). The public launch does not change
([ADR-0037](../adr/0037-android-first-launch.md)).

## Decisions

SwiftUI with the logic in `shared/`; install by sideloading; no server; Android, web and social are frozen; heart-rate
variability and the stress class stay hidden; the download of data from the band is designed here and built later; an
ESP32-S3 running the `band-sim` firmware of the device repository is the first real radio.

## Order

1. **Complete data and one export** (iOS): time zone, phone, air pressure, a ZIP of everything. Then S1, S5 and S6 on
   the iPhone. A red row is fixed before anything else.
2. **Four screens**: recording, summary, history, settings. A finished activity is read from the phone, with no server.
3. **Synapse**: one Bluetooth adapter, the chosen sensor only; pairing only with a consent for the band; consents on
   the phone; indoor activities; the band's state and summary; live and recorded signals. Proved on the ESP32-S3, which
   is a simulated band and never evidence for a real one.
4. **Device repository**: the virtual band pull request; the raw service in the product firmware, after the pairing
   passes on a board.

## Exit

S1, S5 and S6 green on the iPhone; a run read on the screen, seen again with map and splits, exported in one ZIP; on the
ESP32-S3, pairing, ten minutes indoors, 75 bpm with nothing lost, and a reconnection by itself.

## Built, and not verified

Written and compiled on the hosted runner: the complete raw data and the ZIP, the four screens, Synapse as on Android.
**Nothing has run on an iPhone or with a band.** The order above asked for S1, S5 and S6 before the screens; on
2026-12-29 the owner asked for the whole increment at once, so those rows are still to be run, and a red one is fixed
before anything else.

Left, waiting for the ESP32-S3 board: the pairing and ten minutes indoors against `band-sim`, then the raw service in
the product firmware (device repository). Left for later: [data recorded by the band alone](../design/band-offload.md).
