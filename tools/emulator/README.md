# Rehearsal of the recording on an emulator

`rehearse.sh` starts, pauses, kills, reboots and recovers a recording on an Android emulator and checks the raw file the app left on the disk. A change to the recording is merged with it green ([the rule](../../docs/testing/device-matrix.md#changes-to-the-recording)). **It is not a row of the device matrix**: it says nothing about the battery, a vendor's process killer or a real GPS.

```sh
./gradlew :apps:android:assembleDebug
tools/emulator/rehearse.sh apps/android/build/outputs/apk/debug/android-debug.apk          # everything
tools/emulator/rehearse.sh apps/android/build/outputs/apk/debug/android-debug.apk kill9    # one scenario
./gradlew :apps:android:assembleCampaign   # the release code, shrunk by R8: before a pre-release
tools/emulator/rehearse.sh apps/android/build/outputs/apk/campaign/android-campaign.apk
```

| Scenario | What it does | Like row |
|---|---|---|
| `finish` | records and stops | S1 |
| `pause` | one pause | S3 |
| `kill9` | the process dies; the system restarts the service, the app is not opened | S5 (b) |
| `forcestop` | the user's "Force stop", then the app is opened | S5 (a) |
| `reboot` | the phone restarts, then the app is opened | S6 |
| `gpsoff` | the location is switched off and on again | S7 |
| `gpsoffstart` | Start with the location off: the app says why and records nothing | S7 |
| `offline` | airplane mode for the whole recording (API 30+) | S9 |
| `signinreturn` | the browser comes back from a sign-in: the app takes it and does not end | S12 |
| `update` | the APK is installed over the running recording | S10 |

The upload is not here: it needs a server and a sign-in.

## With the virtual Synapse band

`band.sh` puts the virtual band of the device repository next to the emulator, on its virtual Bluetooth controller: it picks the band in the Sensors page, records a minute, and compares what the app stored with what the band delivered, byte for byte. A change to the link with the band is merged with it green ([ADR-0042](../../docs/adr/0042-synapse-reopened-on-a-virtual-band.md)). No radio loses a packet there, and no firmware runs: **it is not a row of the device matrix either**.

```sh
emulator -avd <name> ... -packet-streamer-endpoint default   # the other options are below
BAND_PYTHON=../SYNAPSE-24/.venv/bin/python tools/emulator/band.sh <debug or campaign apk> ../SYNAPSE-24 [scenario...]
```

| Scenario | The band | The app must |
|---|---|---|
| `clean` | plays its minute | store every frame, under the consents given on the phone |
| `noconsent` | the same | subscribe to the heart rate only and write no file of the band |
| `disconnect` | leaves for 5 seconds | come back, give it the time again, lose nothing else |
| `restart` | starts its counters over | keep every frame |
| `cp_error` | refuses the first `set_time` | try it once more |
| `forgotten` | has forgotten the phone, as after its BOOT button | keep the heart rate and not end |

The link is encrypted: the script accepts the pairing the first time. What the band remembers is in `~/.averyn-band-<serial>.json` (`BAND_KEYS`), and goes with what the emulator remembers: to delete one, forget the band in the Bluetooth settings of the emulator too.

One virtual band at a time: a second one, left over from a run that was stopped by force, has the same address, and the phone then sees a device with no services.

Both scripts run in Git Bash too, with `PYTHON=python`. `ANDROID_SERIAL` names the emulator when there is more than one.

## The emulator

Any image from API 26 (Android 8.0, the oldest supported), no Google services needed, in English; a change to the map or to what a permission allows is worth a run on 26 too: it has no Vulkan, no OpenGL ES 3 (unless started with `-feature GLESDynamicVersion`) and no Bluetooth. `band.sh` needs API 34. A **debug** build is read with `run-as`; the **campaign** build, the release code a phone runs, needs an image that allows `adb root` (`default` or `google_apis`, not `google_apis_playstore`). Python 3 and `adb` on the `PATH`. The script clears the data of the app before each scenario and refuses to run on a real phone.

```sh
emulator -avd <name> -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 2048
```

On Windows with little memory it runs in a WSL2 distribution (`/dev/kvm` is there), with Docker stopped in it first.
