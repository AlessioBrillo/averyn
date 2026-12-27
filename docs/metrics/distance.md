# Metric: Distance

- **Status:** implemented (pending device evidence)
- **Current algorithm version:** `distance-v1`

## Definition

Length of the recorded path over ground, summed over consecutive accepted samples while the activity is in a moving (non-paused) state.

## Unit

Meters.

## Formula / method

`distance-v1`: sum of great-circle (haversine) distances between consecutive samples, using mean Earth radius R = 6 371 008.8 m (IUGG). No smoothing. Elevation is ignored (2D distance).

`d = 2R · asin(√(sin²(Δφ/2) + cos φ₁ · cos φ₂ · sin²(Δλ/2)))`

## Required inputs

Ordered `LocationSample`s (latitude, longitude); pause intervals.

## Minimum quality requirements

The function sums whatever list it is given: **the caller passes only accepted samples** (excluding those flagged `DUPLICATE`, `NON_MONOTONIC_TIME`, `JUMP`). `POOR_ACCURACY` samples are included in v1 (a known limitation, addressed in v2).

## Missing-data handling

v1 has no gap policy: a signal gap becomes one straight segment between the last sample before and the first after it. A gap policy (exclude segments over a maximum gap, report in the quality report) is planned for v2 — tracked in the MVP-0 issues.

## Candidates for `distance-v2`

`distance-v1` adds the noise of the positions, more the slower the person goes. Four candidates are computed next to it in `diagnostics-v8` (`DistanceCandidates.kt`) and shown nowhere:

| Name | What it adds up |
|---|---|
| `clean` | the legs of v1 without the fixes with an accuracy over 30 m and the ones that would need more than 50 m/s (v1 counts both) |
| `gated` | `clean`, with a step counted only when it is at least 5 m and the accuracy of the fix |
| `speed` | the speed of the receiver over the time; the clean leg where a speed is missing or the hole is over 10 s |
| `mixed` | `speed` where its accuracy is 1 m/s or better at both ends, the clean leg elsewhere |

**How one is chosen, written on 2026-12-25 before any data.** At least 6 runs of the row S59 of the [device matrix](../testing/device-matrix.md), on at least 2 phones, walking and running both. The candidate with the smallest median absolute error wins, if its worst error is within 2%. If none passes, no version ships and this rule is discussed again with the data at hand. The thresholds in the table are part of the candidates: changing one starts the count again.

## Version history

| Version | Date | Change |
|---|---|---|
| distance-v1 | 2026-09-26 | Initial: haversine sum, no smoothing |

## Reliability level

Derived-reliable. GPS jitter inflates distance for slow movement (typically a few %).

## Known limitations

Ignores altitude (3D distance); jitter at low speed inflates results; not comparable to wheel-sensor distance.

## Reference tests

`shared/metrics` unit tests (hand-computed haversine values). `tests/gps-fixtures/` (`straight-line-1km` expects 1000 m ± 1 m), run against `distance_m` by `shared/tracking`'s `FixtureConformanceTest`.
