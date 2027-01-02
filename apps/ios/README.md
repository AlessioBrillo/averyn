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

## TestFlight

The `testflight` job of the `iOS` workflow sends a signed build of `main` to TestFlight (**Actions › iOS › Run workflow** on `main`). It does nothing until the developer has, once:

1. joined the Apple developer programme;
2. created the app record in App Store Connect with the bundle id `dev.averyn.app`;
3. registered the iPhone in the developer account (the archive is signed for development before it is exported);
4. created an App Store Connect API key with the Admin role, and set the repository secrets `ASC_KEY_P8` (the text of the `.p8`), `ASC_KEY_ID`, `ASC_ISSUER_ID` and `APPLE_TEAM_ID`.

**The job has never run**: the first run with a key is its test. A TestFlight build expires after 90 days. Treat it as a new install: export the ZIP from the sideloaded app first, then import it.

Native tracking lives here: `LocationTracker.swift` wraps `CLLocationManager` (background modes; `HealthKitExporter.swift` writes a finished workout to Health at the user's request, TDD-0014; no WatchConnectivity yet, a later milestone) and drives the shared `ActivityRecorder` from `shared/tracking` — see [TDD-0001](../../docs/design/TDD-0001-tracking-engine.md).

Sync: `AuthManager.swift` (server URL, sign-in with the server's identity provider through AppAuth, session in the Keychain) and `SyncService.swift` (runs `shared/sync` in the foreground and as a `BGProcessingTask`) — see [TDD-0002](../../docs/design/TDD-0002-activity-sync.md). The dev stack is plain HTTP, so **Debug** builds allow arbitrary loads (a build step in `project.yml`); Release builds are HTTPS-only.

Sensors: `BleSensor.swift` is the one adapter for straps and bands (ADR-0030, [synapse.md](../../docs/integrations/synapse.md)): the sensor chosen in the Sensors tab and no other, the standard heart-rate service for the recording, and for a band the shared `SynapseRecorder`, which writes the sidecars under the person's consents. **It compiles on the hosted runner and has never been run with a strap or a band.**

Backup and diagnostics: Settings exports everything on the phone as one ZIP, with the crash reports of the system (`CrashReports.swift`) under `diagnostics/`. To bring it back, tap the ZIP in Files to extract it, then use **Import a backup** and pick the folder. The tests of the app (`AverynTests/`) run on the simulator in the `iOS` workflow.
