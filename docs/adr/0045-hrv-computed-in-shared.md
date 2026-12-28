# ADR-0045: The heart-rate variability is computed in `shared/`, not by a worker

- **Status:** accepted
- **Date:** 2026-12-27
- **Deciders:** @AlessioBrillo
- **Amends:** [ADR-0026](0026-averyn-synapse-link.md) (level L3, for the heart-rate variability only)

## Context and problem

The raw ECG of the band and the RR intervals of any strap are recorded and no feature uses them. The device repository computes RMSSD and SDNN from the raw file in Python (`hrv-trends-py-v2`), and ADR-0026 planned to run it as a stateless worker with a credential per job. Neither the credentials nor the queue exists, and a person with no account would never get a result.

## Options considered

1. **The worker.** The algorithm exists; it needs a service, a queue and credentials, and works only online.
2. **A Kotlin implementation in `shared/`** (chosen). One code on the phone and on the server, offline.
3. **The values of the band.** Its firmware leaves them "not available" until they are validated.

## Decision

**Option 2**, as the versioned metric `hrv-v1`.

- Two sources: the ECG of a band, and the RR intervals of any strap. The feature follows the signal and not the brand ([ADR-0034](0034-social-scope-and-device-openness.md)).
- It needs the scope `hrv_analysis` and the scope of its source (`raw_signals` or `rr_recording`).
- A window with too little signal or too much motion has no value and says why. It is never filled in.
- **It is shown only if it passes limits written before the code:** a sensitivity and a positive predictivity of at least 99.5 % on the MIT-BIH beats, and an RMSSD within 5 ms, on average, of `hrv-trends-py-v2` on the same files. Below them the code may be merged and the screen may not.
- The datasets stay outside the repository; the gate runs synthetic signals only.
- Wellness wording ([ADR-0013](0013-health-data-special-category.md)): a number and its trend, no diagnosis, no judgement.

## Consequences

- Good: it works with no account, and for whoever owns any good strap.
- Cost: a beat detector to maintain in Kotlin, next to the Python one.
- The worker stays the plan for what cannot run on a phone, sleep first of all.

## Revisit when

A signal of a real band gives results far from those of the reference strap, or the detector costs too much on a phone.
