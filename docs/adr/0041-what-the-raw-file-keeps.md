# ADR-0041: The raw file says when, where and with what it was recorded

- **Status:** accepted
- **Date:** 2026-12-25
- **Deciders:** @AlessioBrillo
- **Extends:** [ADR-0015](0015-local-activity-store.md) and [ADR-0020](0020-sensor-raw-channels.md) (the file and its versions stay as they are)

## Context and problem

Raw samples are immutable, and every metric can be computed again from them. That holds only for what the file keeps. Before the first real recording, an audit found that it does not keep:

- the **time zone**: an activity recorded abroad falls on the wrong day of the calendar once the person is back;
- the **phone and the build**: a server cannot tell which activities a defect of one build touched;
- the **vertical and speed accuracy** the platform reports, which a better distance and a better climb need;
- the **air pressure**, the best source of a climb on a phone that has a barometer.

It also found that the altitude does not mean the same thing everywhere. Android reports the height over the WGS84 **ellipsoid**; iOS, a GPX file and a FIT file give the height above the **sea**. In Italy the two differ by 40 to 50 m. The climb is right, the altitude on the screen and in the exported GPX is not.

None of this can be added later to an activity already recorded.

## Options considered

1. **Record it when a feature needs it.** No work now; the first real activities, the ones that calibrate `distance-v2`, stay poor for good.
2. **Optional fields in the records that exist** (chosen).
3. **New record types and a new format version.** Cleaner for a sensor with its own rate, but a server of today refuses a version it does not know, and the pressure is only needed at the rate of the fixes.

## Decision

**Option 2.** Every field is optional and `formatVersion` stays 2: a reader ignores a key it does not know, so an app and a server of different ages go on working together.

- A `SAMPLE` may carry `mslAltitudeM`, `verticalAccuracyM`, `speedAccuracyMps` and `pressureHpa`.
- `META` may carry `timeZone` (an IANA name), `deviceModel`, `osVersion`, `appVersion`, `buildId` and `altitudeDatum`.
- **The rule of the altitude.** `altitudeM` stays what the platform reported. When `altitudeDatum` is `WGS84`, the altitude everybody reads (analysis, GPX, health platforms) is `mslAltitudeM`; a sample without it has **no** altitude, and never falls back to `altitudeM`: mixing the two would draw a step of more than 40 m. Without `altitudeDatum`, `altitudeM` is read as before.
- On Android the height above the sea comes from the AndroidX altitude converter, on the phone and with no network. When it fails, the field stays empty and the recording goes on.
- The pressure is stored and not used yet: a climb computed from it is a new version of the [elevation](../metrics/elevation.md).

## Consequences

- Good: every activity from the first one on can be computed again with a better algorithm.
- Bad: a sample is about 100 bytes longer. Ten hours stay well under the 32 MB an upload may have.
- Bad: the server now receives the model of the phone and the time zone of an activity. They are in the raw file, which only the owner can read, and in no answer to anybody else ([data classification](../privacy/data-classification.md)).
- Bad: one more dependency on Android, with the data of the geoid in the APK.
- Not covered: activities recorded before this decision keep the height over the ellipsoid. They exist only in development.

## Revisit when

A sensor needs its own rate (cadence, power), or the climb from the barometer is designed.

*Editorial, 2026-12-25: the difference in Italy was written as 45 to 50 m; the converter gives 42 m at 45° N 9° E.*
