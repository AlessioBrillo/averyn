# ADR-0043: A consent can be given on the phone, for data that stays on the phone

- **Status:** accepted
- **Date:** 2026-12-27
- **Deciders:** @AlessioBrillo
- **Extends:** [ADR-0021](0021-consent-health-data.md) (the server stays authoritative for everything the server holds)

## Context and problem

[ADR-0021](0021-consent-health-data.md) made the server the only place where a consent for health data exists. So a person with no account cannot record what a band or a strap measures beyond the heart rate, while Averyn promises that recording needs no account. An instance may also offer no consent at all (`AVERYN_CONSENT_SCOPES=none`, the managed one today), and there nobody can.

The reason of ADR-0021 was that a server must be able to prove what it was allowed to process. Data that never leaves the phone is not processed by any server.

## Options considered

1. **Server only, with a screen on the phone.** One source of truth; still useless without an account.
2. **A consent on the phone for recording, and the one of the server for uploading** (chosen).
3. **Phone only.** The server could no longer show what it was allowed to keep.

## Decision

**Option 2.** Each scope is granted and revoked on the phone, one by one, with the text of what is recorded. Recording needs the grant of the phone. Uploading needs the grant of the server too.

| Phone | Server | Recorded | Uploaded | Files on the phone |
|---|---|---|---|---|
| granted | not granted, never was | yes | no | kept |
| granted | granted | yes | yes | kept |
| revoked | any | no | no | deleted; with an account, the revocation is sent to the server too |
| granted | granted before, then revoked | no | no | deleted, and the grant of the phone is withdrawn (ADR-0021) |

- "Never granted" and "revoked" are different answers and the phone must not confuse them: the first keeps the files, the second deletes them. The phone remembers the scopes the server confirmed.
- A revocation made offline is applied to the phone at once and sent when there is a connection. Until it is sent, a refresh does not bring the grant back.
- A grant is never copied from the phone to the server without being asked: signing in does not upload what was recorded before.

## Consequences

- Good: the band and the strap are fully usable with no account and with no server.
- Good: the promise "private by default" now covers the most sensitive data too.
- Cost: two states per scope, and four cases to test.
- The person who loses the phone loses these recordings: the export of the phone is the only copy, and the screen says so.

## Revisit when

iOS starts again (it needs the same rules), or a scope exists that only makes sense on a server.
