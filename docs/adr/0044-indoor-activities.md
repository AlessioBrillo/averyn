# ADR-0044: An indoor activity is recorded from a sensor, with no location

- **Status:** accepted
- **Date:** 2026-12-27
- **Deciders:** @AlessioBrillo

## Context and problem

A recording starts with the first good GPS fix, and the sensor starts with the recording. Seated in a room, on a treadmill or on a trainer, no fix comes: nothing is recorded, not even the heart rate of a connected strap. A band that measures an ECG at rest is useless in the one situation where an ECG is good.

## Options considered

1. **A separate measurement next to the activities.** The engine is not touched; a second kind of record needs its own storage, sync, export and deletion.
2. **A fifth kind of activity, `INDOOR`** (chosen).
3. **Any sport with the GPS switched off.** One more switch in every sport, and an empty distance in a run.

## Decision

**Option 2.**

- An indoor activity needs a chosen sensor. Without one there is nothing to measure, and Start says so.
- PREPARING becomes RECORDING at once. The state machine does not change; "GPS ready" is a condition of the outdoor sports only.
- The app does not ask for the location and does not start it. The foreground service is of the connected-device type.
- The duration comes from the state events. There is no distance, pace, split, best effort, map or GPX, and the GPS quality is "not applicable", never "poor".
- The versions of the GPS metrics do not change, because nothing they compute changes.
- The server accepts an activity with no position only when it is indoor. A server older than this decision refuses the sport: the activity stays on the phone and is tried again, never lost.

## Consequences

- Good: a strap and a band can be used at home, and the band can be tried without a satellite.
- Cost: every place that lists the sports or assumes a track is touched.

## Revisit when

A treadmill or a trainer gives a speed over Bluetooth: then an indoor activity has a distance, from a source with its own provenance.
