# Tester builds

How a build reaches the people running the [device matrix](../testing/device-matrix.md). Decisions: [ADR-0019](../adr/0019-crash-reporting-and-tester-builds.md) (store vitals only, no crash SDK), [ADR-0008](../adr/0008-project-codename.md) (technical ids fixed, display name "Averyn Beta"). Design: [TDD-0006 §5.8](../design/TDD-0006-field-readiness.md).

**Until the store account opens**, tester builds are signed APKs in a GitHub pre-release ([ADR-0039](../adr/0039-tester-builds-on-github.md)): [below](#a-pre-release-for-testers). After that, tester builds go to Play **internal testing** and the **closed test** (and to **TestFlight** with the iOS milestone, [ADR-0037](../adr/0037-android-first-launch.md)), never to a public listing. The application id and bundle id are `dev.averyn.app` and are permanent: they do not follow the public name, which is only the label.

## What a build carries

- A version (`versionName` and a monotonic `versionCode` chosen when the build is made) and the **commit id** it was built from. The commit id is part of every exported diagnostics report (`device.buildId`), so a device-matrix row and a store crash report can be matched to the same build.
- The display name "Averyn Beta".

## Android

There is **no release automation today**: the GitHub Actions workflows are disabled and the Woodpecker gate does not sign builds. The signed bundle is built by hand with the keystore environment below; the old `.github/workflows/release.yml.disabled` is kept only as history and cannot run.

A release is built by hand, from a clean checkout of a commit of `main`. `versionCode` is the number of commits (`git rev-list --count HEAD`), so it only grows as long as every release comes from `main` with its full history; the commit id goes into the diagnostics.

```sh
export AVERYN_KEYSTORE_FILE=/path/to/upload.jks AVERYN_KEYSTORE_PASSWORD=... AVERYN_KEY_ALIAS=... AVERYN_KEY_PASSWORD=...
version="-Paveryn.versionCode=$(git rev-list --count HEAD) -Paveryn.versionName=0.1.0-alpha.1 -Paveryn.commit=$(git rev-parse HEAD)"
./gradlew :apps:android:bundleRelease $version
./gradlew :apps:android:assembleRelease $version
# the bundle (for Play):  apps/android/build/outputs/bundle/release/android-release.aab
# the APK (for testers):  apps/android/build/outputs/apk/release/android-release.apk
apksigner verify --print-certs apps/android/build/outputs/apk/release/android-release.apk   # build-tools of the SDK
adb install -r apps/android/build/outputs/apk/release/android-release.apk
```

### A pre-release for testers

With the same environment, and `ANDROID_HOME` set:

```sh
tools/release/build.sh 0.1.0-alpha.1
```

It refuses a tree with changes and a commit that is not on `main`, checks the signature, and writes the APK, its checksum and the notes in `build/release/<version>/`. It publishes nothing: it prints the `gh release create` command for you to run after reading the notes. What the tester does with it is the [tester kit](../testing/tester-kit.md).

### Before the first tester: the registration

Once, by the owner ([ADR-0040](../adr/0040-register-the-app-with-android.md)): open a **limited distribution** account in the [Android Developer Console](https://developer.android.com/developer-verification/guides/limited-distribution) (free, no identity document, up to 50 devices), and register `dev.averyn.app` with an APK signed with the upload key. Then authorise the phone of each tester with the link or the code the console gives. An install over USB needs none of this.

### Notes on the build

The two builds are separate commands on purpose: on 2026-12-22, with a 1 GB Gradle heap, both in one run failed in `packageRelease` with no cause in the log, and the APK alone then built with the same settings.

Without `AVERYN_KEYSTORE_FILE` there is no release signing configuration: the APK comes out unsigned and does not install (a developer build is unaffected). R8 shrinks and optimises this build, and does not rename anything (`apps/android/proguard-rules.pro`). The `campaign` build runs the same code, the gate assembles it on every change, and the rehearsal can run it: what a phone tests is what ships. Keep the `mapping.txt` that `build.sh` puts next to the APK: without it the line numbers of a crash are not the ones of the source.

The upload keystore: `keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 9125`. Keep it **outside the repository and the working folder**, with a second copy offline (a USB key, a password manager's file store): without it a build signed this way cannot be updated over an installed one. With Play App Signing a lost upload key can be reset, but only for builds that Play delivers.

**Moving a tester from the hand-installed APK to Play can lose data.** Android updates an app only when the signing key is the same. If Play signs with a key of its own, the tester has to uninstall first, and that deletes every recording that was not synced or exported. Before the first upload, choose in the Play Console whether the app signing key is this one or a new one; if it is new, ask the testers to sync or export first (Settings › What is stored, *Export everything on this phone*; the ZIP cannot be put back in the app, its GPX files can be imported on the web). The same holds between the `campaign` build (debug key) and a release build.

**One-time setup, done by the owner** (it needs accounts and keys this repository must never hold; the account also needs [a physical phone](#which-phone)):

1. A Google Play Console app with the id `dev.averyn.app`, an internal testing track and the testers' addresses.
2. The upload keystore above, kept offline. The build reads `AVERYN_KEYSTORE_FILE`, `AVERYN_KEYSTORE_PASSWORD`, `AVERYN_KEY_ALIAS` and `AVERYN_KEY_PASSWORD` from the environment; none of them is ever committed. (`AVERYN_KEYSTORE_BASE64` in the disabled workflow was the base64 form of the same file.)
3. Upload the downloaded `.aab` to the internal track in the Play Console.

## Play: what the closed test and the listing ask for

The longest wait of the launch is not code: a new personal Play account must run a closed test (12 testers opted in, 14 days) before it can ask for production. The list below is **from the policy as last known, not read from the console**: check each item there before relying on it, the rules change.

1. **A privacy policy at a public URL** (the app handles location and health data). Texts: the legal row of [mvp-launch.md](../product/mvp-launch.md).
2. **The data safety form**: precise location (on the phone; sent only with a signed-in sync), heart rate and the Health Connect write, the sign-in email, activity data; encryption in transit; deletion in the app and a web address to ask for it.
3. **Background location**: a declaration of why the app needs it, usually with a short video of the recording that shows it. The one-sentence reason is in [TDD-0001](../design/TDD-0001-tracking-engine.md); the permission is asked only after the explanation ([TDD-0015](../design/TDD-0015-consumer-ux.md) U6).
4. **The foreground service of type location**: the Console asks for a declaration and a video.
5. **Health Connect**: the data types declared in the manifest, the rationale screen (HealthRationaleActivity) and the policy link.
6. **Account deletion**: in the app and at a public address (the app creates accounts).
7. **The rest of the forms**: content rating, no ads, target API level, app signing by Play.

### Draft answers

Written from [data-classification.md](../privacy/data-classification.md) and the manifest; compare them with the wording of the form.

| Question | Answer |
|---|---|
| Precise location | Collected. On the phone always; sent to the server only with a signed-in sync. Purpose: app functionality. Also collected with the app closed, only while an activity is recording |
| Health and fitness | Heart rate and activities, collected the same way. Intervals between beats and the signals of a band only with a consent for each kind |
| Personal information | The email of the sign-in, at the identity provider; the handle, name and bio if the user writes them |
| Photos | Only the picture the user picks for the profile |
| Shared with third parties | No sale and no advertising. The providers that host the service process data for it **[owner: list them]** |
| Encrypted in transit | Yes for the managed service |
| Can the user ask for deletion | Yes, in the app and on the web: the data, and the sign-in with its email ([ADR-0038](../adr/0038-delete-the-sign-in.md)) |
| Why location all the time | "Averyn records the route of a run, ride or walk that the user starts. If the phone closes the app or restarts during the activity, location all the time lets the recording resume by itself. It is not used when no activity is recording, and the app works without it." |
| Foreground service, location | Records the route while the screen is off; started by the user with Start, shown by a notification, ended with Stop |
| Foreground service, connected device | Receives the heart rate of the strap or band during the same recording |
| Health Connect | Write only: exercise, route, heart rate, distance; only when the user asks to save an activity |

The video shows: the first-run page on the location, the system prompt, Start, the screen off, the notification, Stop, the summary.

The order that does not wait: the owner opens the account (identity check takes days) and finds the 12 testers while the texts of the first two items are written.

## iOS (the iOS milestone, after the launch)

Built on a Mac, then uploaded to TestFlight (App Store Connect):

1. An App Store Connect app with the bundle id `dev.averyn.app`, an Apple Developer team and the testers added to TestFlight.
2. `xcodegen` in `apps/ios`, set the team in Xcode, then archive. To record the commit in the diagnostics: `xcodebuild archive ... AVERYN_COMMIT=$(git rev-parse HEAD) CURRENT_PROJECT_VERSION=<n> MARKETING_VERSION=<x.y.z>`.
3. Upload with Xcode's Organizer (or Transporter).

A CI job for this is deliberately not written yet: it cannot be tested without the signing material, and untested signing automation is worse than the checklist above.

## Which phone

One phone starts the campaign and opens the store account; the launch rows need a second one, of another vendor (a tester's is fine).

- **Android 10 or later, not rooted**: what Google asks to [verify a new personal Play account](https://support.google.com/googleplay/android-developer/answer/14316361?hl=en). Android 13 or later is better: the notification and background-location rules the app has to survive are the current ones.
- **A Pixel or a Samsung first**, then a vendor with an aggressive process killer (Xiaomi, OnePlus): see [Devices](../testing/device-matrix.md#devices).
- **A battery in good health**: S2, S8 and S11 measure the drain, and a worn battery makes the figure useless.
- **A barometer** (look for "pressure sensor" in the specifications): the raw file keeps the air pressure ([ADR-0041](../adr/0041-what-the-raw-file-keeps.md)), and only a phone that has the sensor can calibrate the climb.
- **A heart-rate strap with the standard Bluetooth service** (`0x180D`) that can export a FIT file: S15 compares with it.

## By hand, before any store account (campaign start)

The first campaign ([ADR-0028](../adr/0028-consumer-launch-target.md)) does not wait for the stores. Both builds below carry the commit id, so a matrix row names its build exactly as a store build would.

**Android** (the `campaign` build type installed over USB; enable *USB debugging* in the developer options of the phone). It is the release code, not debuggable, signed with the debug key: the battery and background figures of a debug build are not evidence, and this needs no keystore. It has the same application id as the other builds, so uninstall one to install the other.

```sh
# JAVA_HOME must point at JDK 21; adb is in <sdk.dir>/platform-tools (sdk.dir is in local.properties)
./gradlew :apps:android:assembleCampaign -Paveryn.versionName=0.1.0-dev.1 -Paveryn.commit=$(git rev-parse HEAD)
adb devices          # the phone must be listed as "device", not "unauthorized"
adb install -r apps/android/build/outputs/apk/campaign/android-campaign.apk
```

With several phones, run `adb -s <serial> install -r apps/android/build/outputs/apk/campaign/android-campaign.apk` once per phone. The code is the release code, shrunk by R8 like the signed APK, so no row has to be run again on another build.

**iPhone** (from the Mac; a free Apple ID is enough, the profile lasts 7 days and the app must be re-installed after that):

1. `brew install xcodegen` and a JDK 21 (`brew install --cask temurin@21`: the build runs Gradle to make the `Shared` framework, in a script phase of the target, and fails without a JDK), then in `apps/ios`: `xcodegen`.
2. Open `Averyn.xcodeproj`, select the target, *Signing & Capabilities*: choose your Apple ID team and let Xcode manage signing (to keep the team across `xcodegen` runs, write `DEVELOPMENT_TEAM = <your team id>` once in `apps/ios/Config/Local.xcconfig`, which is git-ignored: a team chosen only in Xcode is forgotten when the project is regenerated). Change the bundle id only for this local install if Xcode refuses `dev.averyn.app`, and note it in the matrix row.
3. Select the iPhone as the destination and run. For the diagnostics to carry the commit: *Edit Scheme → Run → Arguments* is not enough; build with `xcodebuild ... AVERYN_COMMIT=$(git rev-parse HEAD)` or set `AVERYN_COMMIT` in the target's build settings before running.
4. On the phone: *Settings → General → VPN & Device Management* → trust the developer profile.

HealthKit and the background location mode need a real device and the capability enabled for your team; if Xcode reports a missing capability, enable it in *Signing & Capabilities* and note it.

**The server for S12–S14 and later rows** (S25 too, for its last step: after the upload the numbers of the server must match). The phone must reach a backend over TLS. Two ways:

- **On the LAN, for the campaign (no host to rent).** The `campaign` build trusts a CA the tester installs on the phone (the release build does not), so the Compose stack on the development PC is enough:
  1. In `infrastructure/compose/.env` of a **new** stack (the issuer is fixed at the first start): `AVERYN_DOMAIN=<lan-ip-with-dashes>.nip.io` (e.g. `192-168-1-20.nip.io`), `IDP_HOST=auth.<lan-ip-with-dashes>.nip.io` and `AVERYN_LOCAL_CERTS=local_certs` (Caddy then signs both names with its local CA instead of asking ACME, which cannot reach a LAN address).
  2. `docker compose -f docker-compose.yml -f docker-compose.tls.yml --env-file .env up -d --build`. Allow ports 80 and 443 in the PC's firewall for the private network.
  3. Export the root: `docker compose -f docker-compose.yml -f docker-compose.tls.yml --env-file .env cp web:/data/caddy/pki/authorities/local/root.crt .`, copy it to the phone and install it under *Settings → Security → Encryption & credentials → Install a certificate → CA certificate* (the path varies by vendor). Remove it after the campaign.
  4. Create the test user in the IdP console (`https://auth.<…>.nip.io/ui/console`, [self-hosting.md](self-hosting.md)), and in the app, under *Settings › Advanced*, save the server URL `https://<lan-ip-with-dashes>.nip.io` (no port).

  A router that filters DNS answers pointing to private addresses ("DNS rebinding protection") breaks `nip.io`: then use a resolver on the phone that does not, or add an exception for `nip.io`. Rows run this way say "LAN stack" in their notes.
- **A public host**, with the [TLS overlay](self-hosting.md#tls-public-instance) and two public names with working certificates: needed for iOS (no user CA in the by-hand build) and for the launch. This needs the owner's choice of host ([ADR-0027](../adr/0027-managed-cloud-baseline.md)).

S1–S11 and S25 need no server. The address goes in the app under *Settings › Advanced*.

**Order of the first run (the session zero).** One phone: S1, S5 and S6 first, then S2. If the recording itself is wrong, nothing else matters. Fill a row the same day, with the exported diagnostics, in a private folder.

## After installing

Run the scenarios of the device matrix. In the app, **History** exports the GPX, the `diagnostics-v10` report and the raw file of any stored activity; attach the diagnostics to the results row together with its `buildId`.

**Filling the row by machine.** `tools/campaign` reads the exported diagnostics and prints the row for the Results table of the [device matrix](../testing/device-matrix.md), then each criterion with `ok` / `FAIL` / `?` (`?` = an input it needs was not given):

```sh
# from the repository root, JDK 21; the file names are the ones you exported
./gradlew -q :tools:campaign:run --args="evaluate /path/diagnostics.json --row S15 --ref /path/strap.fit"
```

| Row | Inputs besides the diagnostics | Decided by number |
|---|---|---|
| S1 | `--gpx activity.gpx` if you have it (checked against the GPX 1.1 schema) | grade, GPX validity (without the file, the check the app made itself) |
| S59 | `--ref-distance-m <m>`, the length of the course | a course of at least 2 km, distance within 2 %; it also prints the error of each candidate for `distance-v2`, which decides nothing |
| S2 | none | at least 1 h; a gap over 10 s is `?` (the matrix excludes known signal loss, a person decides) |
| S3 | `--paused-s <s>` (the pauses you timed) | paused time recorded, `pausedMs` within 2 s of the sum |
| S4 | none | POOR_ACCURACY or a gap counted, the track continues |
| S5 | none when the report names exactly one end of the process (Android 11+); otherwise `--kill-at <instant>`: the epoch milliseconds that `tools/campaign/adb-kill.sh force-stop` (or `kill9`) prints, or an ISO instant | recovered, first recovery gap: last stored sample within 1 s of the kill |
| S6 | none (`adb-kill.sh reboot` for the reboot) | recovered, reboot detected, samples after it, no `NON_MONOTONIC_TIME` burst (at most 3) |
| S7 | none | a `PERMISSION_*` pause in the timeline (iOS); the banner is read by hand |
| S8 | none | battery drain per hour and the saver state are in the report |
| S10 | none | recovered, no stored record lost |
| S11 | `--gpx activity.gpx` | at least 3 h, GPX valid, battery drain present |
| S15 | `--ref strap.fit` (the strap's own FIT export) | at least 10 min, average and maximum within 5 bpm, no dropout over 30 s |
| S19 | none | at least 30 min, heart-rate coverage at least 95 % |
| S29 | `--ref strap.fit` | the numbers of S15; the name of the band, the reconnect and the permissions are `?` (read by hand), so it never prints PASS alone |

The paths of the files you give are relative to the repository root (the command runs there). Any other row prints `MANUAL`. Exit code: 0 PASS, 1 FAIL, 2 MANUAL. The strap's file must be a FIT file: a GPX with heart-rate extensions is not read yet.
