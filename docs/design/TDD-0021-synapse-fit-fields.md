# TDD-0021: The Synapse fields of a FIT file (level L2)

- **Status:** withdrawn (2026-12-31): the band no longer writes FIT files or computes a stress class (its MVP-3.7); nothing of this design is built
- **Version:** 0.1
- **Author:** @AlessioBrillo
- **Date:** 2026-12-11
- **Related:** [ADR-0026](../adr/0026-averyn-synapse-link.md) (L2), [ADR-0030](../adr/0030-synapse-contract-v2-1-and-raw-signals.md), [ADR-0021](../adr/0021-consent-health-data.md), [ADR-0013](../adr/0013-health-data-special-category.md), [ADR-0022](../adr/0022-imported-activity-provenance.md), [TDD-0013](TDD-0013-fit-import.md) Q2, [TDD-0017](TDD-0017-synapse-signal-views.md), [`synapse.md`](../integrations/synapse.md), issue #71

## 1. Summary

A FIT file written by a Synapse band (or by its SDK's exporter) carries eight `synapse_*` developer fields per record: stress class, signal quality, motion artifact, ECG quality, sleep stage, RMSSD, SDNN and LF/HF. The FIT import skips them today and counts them as `developer_data_fields`. This design reads them, keeps only what the user's consents allow, and shows them in the existing Synapse view of the activity, labelled as imported.

## 2. Goals and non-goals

Goals: read the fields only when the file declares them as Synapse's; keep each field under its consent scope; store them with the lifecycle of the other Synapse sidecars (revocation deletes them); show them with "via Synapse, imported" provenance.

Non-goals: fields of any other vendor (still counted, never read); the sleep stage (no consent scope exists for sleep, ADR-0013: it is counted as `synapse_sleep_stage`, never stored); recomputing anything from the values (they are the producer's, like the live frame's); the phone's FIT import (the phones do not import FIT files).

## 3. Functional requirements

| # | Requirement |
|---|---|
| F1 | A field is Synapse's only when the file's `developer_data_id` (message 207) carries the application id `SYNAPSE24FIT0001` and its `field_description` (message 206) gives a field number and a name that both match `fit_developer_fields.json` 1.0 (vendored and hashed like the GATT contract). A mismatch of name, number or base type: the fields of that developer are counted (`synapse_fields_unrecognised`) and not read. |
| F2 | The value equal to a field's `invalid` is null, never zero; a value out of the contract's range is null too. |
| F3 | Consent per field, read at import time on the server: `synapse_sqi`, `synapse_map`, `synapse_ecg_quality` need `signal_quality`; `synapse_stress` needs `stress_monitoring`; `synapse_rmssd`, `synapse_sdnn`, `synapse_lf_hf` need `hrv_analysis`. A field without its consent is stored as null, the same masking as the live frame (`maskSynapseFeatureFrame`). With none of the three scopes nothing is stored, and the import report says how many records carried Synapse fields. |
| F4 | Storage: one sidecar of a new kind `fit-fields` per activity, in `activity_synapse_sidecars`, the record framing of the other sidecars (`u16 length \| i64 t_ns \| payload`), the payload being the eight fields in contract order, little endian (5 × u8 + 3 × u16 = 11 bytes; the sleep stage slot is always 255). `t_ns` counts from the activity's first record. |
| F5 | Revoking a scope deletes the `fit-fields` sidecars it covers, with the tombstone of the other sidecars (ADR-0021); account deletion and export include them like the other sidecars. |
| F6 | `GET /v1/activities/{id}/synapse` gains a `source` of `band` or `fit-import` per series; the web view says "via Synapse, imported from a FIT file". No new endpoint. |

## 4. Non-functional requirements

Privacy: the values are health-adjacent (ADR-0013); never logged; not in any non-owner response (the public activity has no health field). Cost: 11 bytes a record, under 50 kB for a 3-hour file at 1 Hz. The parser stays allocation-light: the field descriptions are read once per file.

## 5. Design

- `FitParser`: parse messages 206 and 207 into a small map `(developer index, field number) → contract field`; while reading a record, the developer bytes are already skipped by size: read them instead when the map has the field, otherwise skip as today.
- `shared/sensors`: `SynapseFitFields` (the vendored descriptor as constants, checked by `SynapseContractPinTest`), and the 11-byte payload encoder and decoder, pure Kotlin.
- Backend: `SynapseKind.FIT_FIELDS` (`fit-fields`), written by the import after the activity row exists, in the same transaction as the other import objects; the consent read is the one the Synapse PUT uses.
- Web: `SynapseSignals` reads the new series with the existing chart; the provenance line comes from `source`.

## 6. Test strategy

- A FIT fixture written by the device SDK's exporter (`sdk/python/synapse_device/fit.py`), vendored with its sha256, with known values, invalid values and an out-of-range value; a second fixture where another vendor uses the same field numbers.
- `FitParserTest`: recognised, unrecognised, partial descriptor, sentinels.
- Backend (Testcontainers): masking per consent, nothing stored with no consent, revocation deletes, export carries it.
- `check_averyn_pin.py` in SYNAPSE-24 learns the new vendored file in the paired pull request.

## 7. Rollout and migration

A migration is needed: `activity_synapse_sidecars.kind` and `deleted_synapse.kind` have a `CHECK` that accepts `features` and `raw` only (corrected 2026-12-28). Files imported before this change are not re-read (the original FIT is kept: a later re-import can add them).

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Another vendor's fields read as Synapse's | F1 needs the application id and name and number to match |
| A value shown as a medical measure | Wellness wording (ADR-0013), "via Synapse", the existing view's notice |
| Sleep data slipping in later without consent | The slot is always 255 here; a sleep scope needs its own ADR |

## 9. Open questions

| # | Question | Owner |
|---|---|---|
| Q1 | A `sleep` consent scope, so the sleep stage can be imported | @AlessioBrillo, an ADR extending ADR-0021 |
| Q2 | Should the band's FIT exporter write a real application UUID instead of the ASCII `SYNAPSE24FIT0001`? | SYNAPSE-24 |
