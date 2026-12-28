# Changelog

All notable changes to this project are documented in this file. The format is
based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the
project aims to follow [Semantic Versioning](https://semver.org/).

There are no tagged releases yet. The first tag will be `v0.1.0` at MVP-L
([ADR-0028](docs/adr/0028-consumer-launch-target.md)). Until then, self-host from
a commit on `main`; the upgrade runbook uses commit ids.

## [Unreleased]

### Added

- Deleting the account deletes the sign-in at the identity provider too, on the web and Android
  ([ADR-0038](docs/adr/0038-delete-the-sign-in.md)). Self-hosters: the stack has a new service, `idp-roles`. Signing out
  also ends the session of the browser at the identity provider.
- `tools/ci/compose-smoke.sh`: the clean start of the self-hosting stack, a signed-in round trip, backup and restore,
  and the TLS edge. `backup.sh` and `restore.sh` follow `COMPOSE_PROJECT_NAME`.
- Android: a voice at every kilometre or mile, off by default.
- Android: a recording screen to read while moving (moving time, distance, pace, heart rate with its zone, the last
  kilometre), with Finish held for a second. The notification shows time and distance.
- Android: the approved look, light and dark, icons for the tabs, and a provisional app icon.
- Synapse band contract 2.5: the green PPG channel (`ppg_green`) is recorded, stored
  and shown with the other raw signals, under the same consent. Android and web;
  iOS does not subscribe to it yet.
- Social, slice S1 ([TDD-0018](docs/design/TDD-0018-social-graph.md)): public profile and handle, follow with
  approval, block, report, per-activity visibility (`private`, `followers`, `public`, `link`), shared link page,
  on web and Android.
- Social, slice S2 ([TDD-0019](docs/design/TDD-0019-feed.md)): a chronological feed of your own activities and
  of the people you follow, with a route drawing cut by your privacy zones; title and description of an activity.
- Design of slice S3, likes, comments and in-app notifications ([TDD-0020](docs/design/TDD-0020-likes-comments.md)).
- `AGENTS.md`, the guide for AI coding agents (`CLAUDE.md` imports it).
- `NOTICE` with the copyright notice and the explicit AGPL-3.0-or-later grant.
- `tools/ci/ci-local.sh` (and the Windows shim) so the Woodpecker gate can be run
  from a clone, without a server.
- Link check (lychee), OpenAPI lint (Spectral) and secret scan in the Woodpecker
  gate.
- `docs/metrics/README.md` and a three-state metric lifecycle (`draft` →
  `implemented` → `stable`).
- Module READMEs for `apps/android`, `apps/web`, `backend` and `shared/`.
- A public security policy with safe harbor and a realistic scope.

### Changed

- The README now states what is in code, what is verified on a device and what is
  still missing; it no longer claims an admin area or that only device evidence
  is missing.
- The self-hosting quickstart is the canonical `init-env.sh` path; the README
  points to it instead of duplicating a different one.
- Woodpecker is the only declared CI gate; the GitHub workflows are inert
  (`.disabled`), disabled in the repository settings too, and marked deprecated.
- Issue templates and CONTRIBUTING use the labels and milestones that actually
  exist.
- Frozen inputs (reference report and strategy files) start with a banner that
  says they are not a source of truth.
- `CLAUDE.md` is sanitized for public consumption; owner-only operations moved
  out of the repository.

### Fixed

- Android: the height above the sea is no longer computed with the correction of another place after a long jump of the
  position (a flight): those fixes have none until the right one is known.
- Android: an activity that ended while another was uploading was not uploaded until the next launch; "Sync now" had no
  effect during the wait after a failure. Starting with a full storage says so instead of closing the app.
- Synapse band contract 2.4: the band restarts its sequence counters at every
  BLE connection and now flags the first frame of each stream (`link_start`).
  A reconnect is a reconnect (a `reconnect` gap on the web view), no longer up
  to a minute of frames thrown away as late, nor a band reboot. The feature
  flag `ecg_signal_absent` is decoded. Android counts and logs control-point
  writes (set_time, start, stop) the band refused.

- The license metadata: `README`, `CONTRIBUTING` and `NOTICE` now agree on
  AGPL-3.0-or-later.
- The OpenAPI document declares its license, servers, tags and contact, and the
  two equivalent `/v1/activities/{...}` path items are merged; Spectral stays an
  error-level gate.
- The contradiction between the roadmap, the GitHub milestones and the MVP-L due
  date.
- The default Compose stack no longer starts with static object-store
  credentials: `init-env.sh` is required and the stack fails closed without it.
