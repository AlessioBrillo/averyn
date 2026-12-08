# Social session: rows S51-S57 in one sitting

The order below runs the social rows of the [device matrix](device-matrix.md) with as few setups as possible. The
pass criteria are the ones in the matrix: this page only says what to prepare and in which order to act. About one
hour. iOS has no social screens yet, so on iOS these rows are run in the web page.

## Prepare

- A server on a self-hosted or test instance (never a public one before the gates of
  [ADR-0036](../adr/0036-social-in-the-launch.md)), built from the commit you will write in the rows.
- The Android app built from the same commit ([tester builds](../deployment/tester-builds.md)).
- Two accounts: **A** (viewer) and **B** (owner). A third signed-out browser for the link page.
- A photo that carries GPS EXIF (check with `exiftool photo.jpg`).
- Four activities of B (real recordings or GPX imports), all starting at the same place, and a privacy zone of B
  around that start.
- A shell on the database host for the SQL of the [moderation runbook](../runbooks/moderation.md).

## Run

| Step | Do | Row |
|---|---|---|
| 1 | B ticks the 16+ box, creates a handle, sets name, bio and the EXIF photo; tries a second handle change and a reserved word. Download the avatar and run `exiftool` on it | S51 |
| 2 | B sets the four activities to `private`, `followers`, `public`, `link`; writes a title and a description on the `followers` one | S53, S57 |
| 3 | A (16+ ticked) opens the feed **before** following: nothing of B. A finds B by handle and requests; B sees the badge and accepts | S52, S57 |
| 4 | A opens the feed: `followers` and `public`, newest first, with title and description; no point of the drawing inside the zone; no heart-rate value | S57 |
| 5 | A, a stranger and the signed-out browser open each of the four activities | S53 |
| 6 | Signed out, open the `link` page; check the `X-Robots-Tag` header; B sets it back to `private` and the old link answers `404` | S56 |
| 7 | A reports B's profile and one activity; read them with the runbook SQL | S55 |
| 8 | A unfollows; follows again and is accepted; B removes the follower | S52 |
| 9 | With A following again, B blocks A: B disappears from A's feed and pages; B unblocks and A still does not follow | S54, S57 |
| 10 | A deletes the account: the report row stays with no reporter | S55 |

## Record

One line per row in the matrix results: date, commit (from the app's Account section), device and OS, pass or fail,
and a note. A row stays empty if any step of it was skipped.
