# ADR-0042: The Synapse work reopens, proved on a virtual band until a real one exists

- **Status:** accepted
- **Date:** 2026-12-27
- **Deciders:** @AlessioBrillo
- **Amends:** [ADR-0026](0026-averyn-synapse-link.md) (the `devices` table, L2 and L3)

## Context and problem

On 2026-12-24 the Synapse work was frozen until a prototype exists, and no new feature was allowed before the rows S1, S5 and S6 are green. Three days later there is still no phone and no band. The Android adapter is written and has never exchanged a byte with anything, so its defects stay hidden, and reading the code again found four of them (a full disk could end the recording, frames over the size limit were lost in silence, a second MTU answer could disturb the subscriptions, a corrected wall clock moved the timeline).

The Android emulator has a virtual Bluetooth controller, and the device repository has a virtual band that follows the contract.

## Options considered

1. **Stay frozen.** Nothing new to maintain; the defects are found on the first day with hardware, together with those of the hardware.
2. **Reopen, and prove every change on the virtual band** (chosen).
3. **Reopen iOS too.** There is no Mac: the code could not even be compiled.

## Decision

**Option 2**, for Android, the web, the server and the contract. iOS stays frozen.

- A change to the link with the band is merged with a green run of the virtual band against the app on an emulator, and the pull request says so. This is the rule of the [rehearsal](../testing/device-matrix.md#changes-to-the-recording), applied to the radio.
- That run is **not** a row of the device matrix. It proves the conversation (scan, MTU, subscriptions, control writes, reconnections) and what the phone stores. It says nothing about a real radio, the firmware, the battery or a body.
- An activity keeps the maker, the model and the firmware of its sensor. The `devices` table of ADR-0026 is dropped until something needs it, and with it the hash of the serial number, which would identify a person's device for no use.
- The stress class is neither offered nor shown: the classifier of the device repository reaches 0.655 on real data against a target of 0.80. The scope and the code stay, switched off.
- L2 (FIT fields) and the worker of L3 are not started: the band does not record on its own.

GPS metrics and social features stay frozen until S1, S5 and S6 are green on a phone, and those rows still block the launch.

## Consequences

- Good: the defects of the link are found now, by a run that anyone can repeat.
- Cost: more code that no real device has run. It is named as not verified wherever it is described.

## Revisit when

A real band produces frames: from then on, the rows S29 to S31, S49 and S50 are the evidence.
