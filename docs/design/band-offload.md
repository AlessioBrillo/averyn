# Design note: data recorded by the band alone, and long recordings

Status: draft, nothing is built (Inc 3n, 2026-12-29). The owner asked for the design only. It becomes a TDD and an ADR
when a real band with its memory exists; the byte layouts will belong to the device repository.

## What is missing today

- The band sends what it measures and keeps nothing that a phone can ask for. A dropped link is a hole.
- It writes FIT files to 1.4 MB of its flash; no characteristic transfers them.
- The phone keeps the raw signals of one activity in one file, at most 48 MB: about five hours, and it is read whole.

So a night, or a day without the phone, cannot be recorded.

## Order of work

1. **Long files on the phone**, useful before any new firmware: the raw sidecar in parts of bounded size (for example
   one per 15 minutes), each read alone. The recorder opens the next part; the reader, the export and the upload walk
   the parts. No format change inside a part.
2. **What the band keeps.** A summary at 1 Hz (heart rate, intervals, motion, quality) fits the flash for many nights;
   the raw ECG does not (about 3.6 MB an hour) and stays live only, unless the board gets more memory. This is the first
   decision to take, with the hardware in hand.
3. **The transfer**, a new service of the contract behind the encrypted link: list of records, read from an offset,
   delete only after the phone has stored the record. Resumable after a drop; a record is verified by its length and a
   CRC.
4. **On the phone**: a record becomes an activity of its own ("via Synapse"), or fills the hole of the activity that was
   running, never silently merged with what the phone measured (ADR-0014). The same consents as the live data, applied
   before the file is written.

## Open

- The clock: the band has none until a phone gives it one; a record started before that has only its uptime.
- Sleep needs a consent scope of its own (ADR-0013) before anything about it is shown.
