# Metric: heart-rate variability

- **Status:** draft: computed and tested, **shown nowhere**, because it does not pass the first of its limits (Accuracy)
- **Current algorithm version:** `hrv-v1`
- **Evidence:** MIT-BIH, outside the repository (below). Pending on a person: no real band or strap has given it a signal

Decision: [ADR-0045](../adr/0045-hrv-computed-in-shared.md). Consent: `hrv_analysis` and the scope of the source, `raw_signals` for an ECG or `rr_recording` for the intervals ([ADR-0043](../adr/0043-consent-on-the-phone.md)).

## Definition

How much the time between two beats changes over five minutes. Two numbers: RMSSD, from one interval to the next, and SDNN, over the whole window. A description, not a diagnosis and not a judgement ([ADR-0013](../adr/0013-health-data-special-category.md)).

## Unit

Milliseconds.

## Formula / method

1. **Beats.** From an ECG (`rPeaks`): the absolute slope averaged over 0.1 s, compared with 1.5 times its average over 0.75 s; in every steep stretch that is long enough, the most prominent maximum; two beats closer than 0.3 s are one; the peak is placed between two samples with a parabola. The signal under 30 Hz is used instead when the noise is over 4 % of the height of the beats and it shows more beats. From a strap or a band that sends intervals: the beats are the running sum of the intervals; when the sum is more than 3 s from the clock of the phone, a beat was lost and a new stretch begins.
2. **Intervals.** Never across a hole. One counts when it is between 250 and 2,500 ms and within 30 % of the median of the window.
3. **RMSSD** = √ mean (RRᵢ₊₁ − RRᵢ)², over two good intervals in a row. **SDNN** = the standard deviation (n − 1) of the good intervals.

Windows of 300 s from the start of the recording; the last one counts only when it is whole.

## Required inputs

The ECG of a band (500 Hz) with its acceleration, or the RR intervals of any strap that sends them.

## Minimum quality requirements

A window has no value when under 90 % of it has a signal, when the spread of the acceleration is over 60 mg, or when under 80 % of its intervals are good. The motion limit is a guess until a person wears a band.

## Missing-data handling

The window is `null` with its reason: too little signal, motion, irregular. Nothing is filled in.

## Version history

| Version | Date | Change |
|---|---|---|
| `hrv-v1` | 2026-12-28 | First version |

## Reliability level

derived-reliable at rest, from an ECG; estimate from the intervals of a strap.

## Accuracy

The limits, written before the code (ADR-0045): sensitivity and positive predictivity of at least 99.5 % on MIT-BIH, and an RMSSD within 5 ms, on average, of `hrv-trends-py-v2` of the device repository on the same files.

Measured on 2026-12-28 on the 48 records (109,494 annotated beats, first channel, 360 Hz):

| | `hrv-v1` | Limit | |
|---|---|---|---|
| Beats, found within 50 ms of the annotation | Se 97.60 %, PPV 97.74 % | 99.5 % | **not passed** |
| Beats, found within 150 ms (the window of the usual test standard) | Se 99.39 %, PPV 99.53 % | 99.5 % | **not passed**, by the sensitivity |
| RMSSD against `hrv-trends-py-v2`, 224 windows of 5 minutes | 0.0 ms on average | 5 ms | passed |

It finds the same beats as the detector of the device repository in all 48 records, so that one does not pass either. The limit is not moved after the measure: no screen shows the number until the detector is better or the owner decides another limit in a new decision.

Not a limit, but what a person would see: against the RMSSD of the annotated beats, over 223 windows, the difference has a median of 1.1 ms, a mean of 5.2 ms and is under 10 ms in 88 % of the windows. MIT-BIH was collected for its irregular rhythms; a healthy heart at rest is an easier case, and it has not been measured.

How to repeat it: write each record as `<name>.<rate>.ecg` (little-endian float64, microvolts) in a folder outside the repository, run `:shared:analysis:jvmTest` with `AVERYN_ECG_DIR` naming it (`RPeaksOnFilesTest` writes the beats next to each file), and compare them with the annotations.

## Known limitations

An irregular rhythm has no value, on purpose. The intervals of a strap are its own detection, which cannot be checked. A walk or a run is not rest: the number is shown for indoor activities only.
