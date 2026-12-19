# TDD-0020: Likes, comments and in-app notifications (slice S3)

- **Status:** draft (becomes `accepted` in the PR that ships the backend)
- **Version:** 0.1
- **Author:** @AlessioBrillo
- **Date:** 2026-12-10
- **Related:** [ADR-0036](../adr/0036-social-in-the-launch.md), [TDD-0018](TDD-0018-social-graph.md), [TDD-0019](TDD-0019-feed.md), [moderation runbook](../runbooks/moderation.md), issue #234

## 1. Summary

A person can like an activity they can see, and an accepted follower can comment on it. The owner learns about it
from an in-app list with a count, read when the app or the page opens. No push yet. Everything reads through the
visibility check of TDD-0018.

## 2. Goals and non-goals

Goals: one like per person and activity, plain-text comments, an in-app list of what happened on the owner's
activities, report and delete for a comment, the counts on the feed.

Non-goals: several kinds of reaction, replies to a comment, mentions, push notifications (they need a platform push
project; a later slice), likes or comments on a `link` page, iOS screens.

## 3. Functional requirements

| ID | Requirement |
|---|---|
| F1 | A **like** is allowed on an activity the viewer can see now (the one rule) and that is not their own. Liking twice is one like; unliking removes it. |
| F2 | A **comment** is allowed only to the owner and to people with an **accepted** follow of the owner, also on a `public` activity. 1-500 characters, plain text, line breaks kept. |
| F3 | Likes and comments are read by whoever can see the activity. A person blocked in either direction by the viewer is left out of the viewer's lists and counts. A block **deletes** the blocked person's likes and comments on the blocker's activities, for everyone; an unblock does not bring them back. |
| F4 | Comments stay when their author stops following or is removed as a follower: they were allowed when written. The author deletes their own comment; the owner deletes any comment on their activity. A comment can be reported (the S1 report, with the comment as target). |
| F5 | When the activity becomes `private` or `link`, its likes and comments are kept but shown to no one but the owner; when it is deleted they go with it. |
| F6 | The **activity list** of the owner (in-app): likes and comments on their activities and follow requests, newest first, with a count of what is newer than the last time they opened it. Nothing is sent outside the app. |
| F7 | Likes, comments and the in-app list need the age confirmation, like every social action. |
| F8 | A feed item and an activity page carry `likeCount`, `commentCount` and `likedByMe`. |
| F9 | Export: the user's own comments and likes. Account deletion removes them at once. |

## 4. Non-functional requirements

No new dependency, no new infrastructure. Like and comment are behind the outreach rate limit of S1. No health field
in any response. The route guard test of TDD-0018 §4 keeps every read of `activities` in `ActivityAccess`.

## 5. Design

**Tables (`V18__likes_comments.sql`; the `devices` table took `V17`, merged first):**

- `likes (activity_id, user_id, created_at)`, primary key on the pair, both cascade on delete.
- `comments (id, activity_id, author_id, body, created_at)`, cascade on delete of the activity and of the author.
- `reports` gains `target_comment_id`.
- `user_profiles` gains `activity_seen_at`: the count of F6 is what is newer than it. The list itself is a query
  over `likes`, `comments` and `follows`, not a table: what is deleted or hidden disappears from it by itself.

**Endpoints:**

| Route | Purpose |
|---|---|
| `PUT` / `DELETE /v1/users/{id}/activities/{aid}/like` | like, unlike |
| `GET` / `POST /v1/users/{id}/activities/{aid}/comments` | read, write |
| `DELETE /v1/comments/{cid}` | author or activity owner |
| `GET /v1/me/activity` and `POST /v1/me/activity/seen` | the in-app list, mark it read |

The like and comment checks ask `ActivityAccess.activity` first; the comment check also asks the relation for an
active follow. The S1 badge becomes the count of F6 (requests included).

## 6. Test strategy

Backend integration tests: the viewer matrix of TDD-0018 against like, comment and read (stranger, pending,
follower, blocked both ways, owner), `public` with a non-follower who can like but not comment, a visibility change
hiding everything, deletion of activity and account, the count of F6. Device-matrix row S58 before `verified`.

## 7. Rollout and migration

No flag. Existing activities start with no likes and no comments.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Abusive comments | Followers only (F2); owner deletes; report; runbook |
| A blocked person's comments stay under the activity | The block deletes them (F3) |
| A slow list for a popular account | Page size bounds it; measure before adding a table |

## 9. Open questions

None blocking. Decided by the owner on 2026-12-10: a block deletes the blocked person's likes and comments on the blocker's activities; comments stay after an unfollow.
