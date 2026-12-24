# TDD-0022: Voice cues

- **Status:** implemented on Android, not verified: the matrix row S44 is not run and the voice was never heard on a phone; iOS has nothing
- **Version:** 0.2
- **Author:** @AlessioBrillo
- **Date:** 2026-12-21
- **Related:** [ADR-0028](../adr/0028-consumer-launch-target.md), [TDD-0015](TDD-0015-consumer-ux.md) (U2, U3), [TDD-0001](TDD-0001-tracking-engine.md), [device matrix](../testing/device-matrix.md) row S44, issue #128

## 1. Summary

While an activity is recorded, the phone says a short sentence at the end of every kilometre (or mile): the distance, the time of the split, the pace and, with a strap, the heart rate. The arithmetic of the boundaries exists and is tested (`SplitCueTracker`, `shared/tracking`); this design is the speech, the setting and the failure modes around a service that runs with the screen locked.

## 2. Goals and non-goals

Goals: a cue at each boundary (±50 m) with the screen locked and music playing; the music lowers and comes back; a setting that turns it off and costs nothing when off; the unit, the language and the numbers follow the profile (U3); nothing leaves the phone.

Non-goals: cues by time or by heart-rate zone, coaching text, a choice of voice, a cue on a wearable, iOS in this increment (iOS is frozen, but nothing here is Android-specific except the speech call: the sentence is built in `shared/`).

## 3. Functional requirements

| # | Requirement |
|---|---|
| V1 | The recorder owns the splits (`LiveSplits` around `SplitCueTracker`), with `splitUnitM` from the profile (1000 m or 1609.344 m). A recovery replays the file through the same object, so the activity carries on with the same splits and repeats no boundary: the replay calls nobody, only a live fix calls `onSplit`. |
| V2 | A cue is one sentence built by a pure function in `shared/client` (so both phones say the same thing and it is tested in `commonTest`): the index of the boundary with its unit, the moving time of the activity, the pace of the split per unit (the time of the split is the same number, so it is not said twice), and the average heart rate of the split when there is one. Numbers are words, not `5:12`, which a voice may read as an hour of the day. One sentence per cue; several cues from one gap are said in order, never in parallel. |
| V3 | The speech is the platform text-to-speech in the language of the app (the profile language, not the phone's), through the voice channel that ducks other audio (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) and gives the focus back when the sentence ends. If the language has no voice installed, the cue is skipped and a notice is shown once on the recording screen. |
| V4 | The setting is a device setting ("Voice every 1 km", default **off**), not a field of the synced profile: it is stored in the app's preferences next to the band choice, because the profile goes to the server and a voice choice has no reason to. It is changed in Settings and from the recording screen, and the change applies to the next boundary. |
| V5 | When the setting is off there is no text-to-speech engine started, no audio focus requested and no tracker work beyond the comparison of two numbers. |
| V6 | The text-to-speech engine is created when the first cue is due and released when the recording ends, so a recording with the setting off never loads it. |
| V7 | A paused recording says nothing (the moving time does not advance, so no boundary is crossed); the cue of a boundary crossed in a gap is said when the signal returns, in order. |

## 4. Non-functional requirements

- Privacy: a cue holds no coordinate, no place and no name; the log lines of the feature carry counts and never the sentence.
- Battery: no more than 5 % per hour over S2 (the matrix limit of S44).
- Reliability: a failure of the speech (no engine, no focus, an exception) never touches the recording; it is caught at the call and counted.
- Accessibility: the setting is reachable by a screen reader and labelled with the unit; the sentence is also what a screen reader would read.

## 5. Design

```text
live fix → ActivityRecorder.onSplit(SplitCue, with the average heart rate of the split)
   → cueSentence(cue, language)          [shared/client, pure]
   → VoiceCues.say(sentence, language)   [Android: TextToSpeech + audio focus]
```

- `shared/client`: `CueSentence` (new, small) builds the text from a `SplitCue`, the profile's unit and language, and the split's average heart rate if any; the strings for the two languages are in the same file, as the units are in `UnitFormat`.
- Android: `VoiceCues` owns the engine and the audio focus, with a queue so that two cues never overlap; `TrackingService` calls it from the recorder listener only when the setting is on.
- The heart rate of a split comes from the samples of the snapshot window; with no strap the sentence has no heart-rate part.
- Failure modes: the audio focus refused (a call; from Android 17, a service that the system restarted while the app was not in front): the sentence is not said, and the recording screen tells it until one is heard; no voice for the language (V3), engine slow to start (the first cue is queued, not dropped), the service killed and recovered (V1 restores the boundary), the setting turned on in the middle of a recording (the tracker starts from the current distance, so it does not say the past boundaries).

## 6. Test strategy

- `commonTest` for `CueSentence`: both languages, km and miles, with and without heart rate, a split of under a minute, a split over an hour.
- `SplitCuesTest` already covers the boundaries, the gaps and the recovery start.
- Android JVM test of the wiring that can run without the engine: a fake speaker receives the sentences in order; nothing is created when the setting is off.
- Matrix S44 (a device run) is the proof, and is open.

## 7. Rollout and migration

No migration, no new endpoint, no new permission. The setting is off by default, so the first run changes nothing for a person who does not look for it.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| The speech does not start on a phone with no installed voice | V3: skip and tell the user once; the recording is never affected |
| Another audio app stops instead of lowering | The focus request is "may duck"; S44 checks it with music playing |
| The engine keeps the CPU awake | V6: created on first use, released at the end; S44 measures the battery |
| A recovered activity repeats a boundary | V1 starts the tracker from the replayed state; covered by `SplitCuesTest` |

## 9. Open questions

| Question | Owner | Becomes |
|---|---|---|
| Whether the cue should also be offered every 5 km or by time, for people who find 1 km too frequent | owner | after S44; for now every kilometre (or mile), off by default |

Decided on 2026-12-23, the wording: "Kilometre 3. Time 15 minutes 40. Pace 5 12 per kilometre. Heart rate 148." and "Chilometro 3. Tempo 15 minuti e 40. Passo 5 e 12 al chilometro. Battito 148."; the last sentence only with a strap.
