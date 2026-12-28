# iOS app

SwiftUI app. The Xcode project is **generated** from `project.yml` and not committed.

```sh
brew install xcodegen
cd apps/ios && xcodegen
open Averyn.xcodeproj    # the pre-build script builds the Kotlin `Shared` framework via Gradle
```

Requires macOS and Xcode 16+, and a JDK 21 (the pre-build script runs Gradle; see [tester-builds](../../docs/deployment/tester-builds.md) for installing the app on a phone). The `Shared` framework comes from `shared/ios-umbrella`, which re-exports `domain`, `tracking`, `metrics`, `sensors`, `sync`, `analysis`, `api` and `client`.

## On your iPhone without a Mac ([ADR-0046](../../docs/adr/0046-ios-on-the-developer-phone.md))

1. On GitHub, **Actions › iOS › Run workflow** (a push to a `feat/ios-*` or `fix/ios-*` branch starts it too). Download the `Averyn-ipa` artifact of a green run and unzip it.
2. On Windows, install [Sideloadly](https://sideloadly.io/) and iTunes from Apple's site, connect the iPhone by cable, drag `Averyn.ipa` in and sign in with your Apple ID. It is a third-party tool that receives the Apple ID: a separate one is safer.
3. On the iPhone: Settings › General › VPN & Device Management, trust the developer; turn on Developer Mode under Privacy & Security.
4. With a free Apple ID the app stops opening after 7 days. Install the same or a newer `.ipa` over it, **do not delete the app**: its recordings are on the phone only. Export them now and then.

Native tracking lives here: `LocationTracker.swift` wraps `CLLocationManager` (background modes; `HealthKitExporter.swift` writes a finished workout to Health at the user's request, TDD-0014; no WatchConnectivity yet, a later milestone) and drives the shared `ActivityRecorder` from `shared/tracking` — see [TDD-0001](../../docs/design/TDD-0001-tracking-engine.md).

Sync: `AuthManager.swift` (server URL, sign-in with the server's identity provider through AppAuth, session in the Keychain) and `SyncService.swift` (runs `shared/sync` in the foreground and as a `BGProcessingTask`) — see [TDD-0002](../../docs/design/TDD-0002-activity-sync.md). The dev stack is plain HTTP, so **Debug** builds allow arbitrary loads (a build step in `project.yml`); Release builds are HTTPS-only.

SYNAPSE band: `SynapseBand.swift` is the iOS half of the band adapter (ADR-0030, [synapse.md](../../docs/integrations/synapse.md)): the standard heart-rate service for the recording, the consumer and research services into the shared `SynapseRecorder`, which writes the two sidecars under the user's consents. The band replaces the strap when the user chooses it in the settings (`BandPrefs`). **It compiles (2026-12-28, on the hosted runner) and has never been run with a band**: build it (`xcodegen`, `xcodebuild -scheme Averyn -destination 'generic/platform=iOS Simulator'`) before trusting it.
