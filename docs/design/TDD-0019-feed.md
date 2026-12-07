# TDD-0019: Feed, activity title and description (slice S2)

- **Status:** draft (becomes `accepted` in the PR that ships the backend)
- **Version:** 0.1
- **Author:** @AlessioBrillo
- **Date:** 2026-12-08
- **Related:** [ADR-0036](../adr/0036-social-in-the-launch.md), [ADR-0034](../adr/0034-social-scope-and-device-openness.md), [TDD-0018](TDD-0018-social-graph.md), [TDD-0016](TDD-0016-privacy-zones.md), issue #225

## 1. Summary

A chronological feed of the viewer's own activities and of the people they follow, and a title and a description the owner can write on an activity. It reads through the same visibility check and zone cut as S1.

## 2. Goals and non-goals

Goals: one feed endpoint, a web page and an Android tab; a small route drawing in each item; title and description.

Non-goals: likes, comments, push (S3), photos (S6), ranking, any "discover" stream of people the viewer does not follow, heart rate or any health field, iOS screens (later, when a Mac compiles them).

## 3. Functional requirements

| ID | Requirement |
|---|---|
| F1 | The feed holds the viewer's own activities (any visibility) and the activities of the people the viewer follows with an **accepted** follow, newest start first, with a cursor. |
| F2 | For other people only what the viewer may see **now** is listed: the visibility is read at the time of the request, so an activity made `followers` after the follow is shown, and one made `private` disappears. `link` activities of others are never listed. |
| F3 | A block in either direction removes the other person from the feed at once. A deleted account or activity disappears at once. |
| F4 | An item has the owner (id, handle, display name, avatar flag), sport, start, distance, time, pace, title, description and a route drawing of at most 64 points taken **after** the privacy zones are cut. |
| F5 | `title` (1-80 characters) and `description` (at most 1000) are plain text, written only by the owner, follow the activity's visibility and are part of the export. Writing them needs no age confirmation while the activity is `private`: nothing is shown to anyone. A re-upload never changes them. |
| F6 | With no title the client shows one it builds from the sport and the time of day, in the viewer's language. Nothing generated is stored. |

## 4. Non-functional requirements

No new dependency and no new infrastructure. The feed is `noindex`, rate limited per user, and its route is covered by the route guard test of TDD-0018 §4. A page is at most the page size of the activity lists. The route drawing needs no map tiles.

## 5. Design

**Table (`V16__activity_details.sql`; the `devices` table moves to `V17`):** `activities` gains `title` and `description`, with length checks.

**Endpoints:**

| Route | Purpose |
|---|---|
| `GET /v1/feed?limit&after` | the feed |
| `PUT /v1/activities/{id}/details` | the owner writes title and description; an empty value clears one |

**Query.** `ActivityAccess.feed` lives with the other non-owner reads. The set of visibilities of a followed person comes from `Relation.visibleVisibilities()` for an active follow, so the rule stays in one function. The zone cut is the one of TDD-0018.

## 6. Test strategy

Backend integration tests: the viewers of the TDD-0018 matrix against the feed (stranger, pending, follower, blocked both ways, private profile); a followed activity starting inside a zone has no point inside it in the drawing; no health field in the body; deletion; title kept on re-upload. Pure tests for the default title and the drawing projection. Device-matrix row S57 before `verified`.

## 7. Rollout and migration

No flag. Existing activities have no title and keep their visibility, so nothing new becomes visible. The public surfaces keep the gates of ADR-0036.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| The drawing shows a place the zones hide | Sample only the already-cut track; test |
| The feed query gets slow with many follows | Index `(owner_id, started_at)` exists; measure before adding a feed table |
| One track read per item | Page size bounds it; store a simplified line if it is measured slow |
| Abusive text | Report covers activities (S1); runbook |

## 9. Open questions

None blocking.
