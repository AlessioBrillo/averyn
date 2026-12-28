#!/usr/bin/env bash
# The rehearsal of the recording on an Android emulator (tools/emulator/README.md). It is NOT a row of the device
# matrix: an emulator proves nothing about the battery, a vendor's process killer or a real GPS.
#
#   rehearse.sh <apk> [scenario...]           default: every scenario, about a minute each
#
# The debug APK, or the campaign one (the release code): that is not debuggable, so the emulator must allow `adb root`.
#
# It CLEARS THE DATA of the app before each scenario, so it refuses to run on anything that is not an emulator.
set -uo pipefail

apk="${1:?usage: rehearse.sh <apk> [scenario...]}"
shift
all=(finish pause kill9 forcestop reboot gpsoff gpsoffstart offline update signinreturn)
[ $# -gt 0 ] || set -- "${all[@]}"

. "$(dirname "$0")/lib.sh"
[ -f "$apk" ] || { echo "no such file: $apk" >&2; exit 64; }

start="PREPARING:USER RECORDING:GPS_READY"
end="STOPPING:USER COMPLETED:USER"
back="RECORDING:RECOVERED"

s_finish() { record && hold_finish && raw | "$python" "$here/check.py" --expect "$start $end" --min-samples 10 --origin; }
s_pause() {
  record && tap Pause && sleep 5 && tap Resume && sleep 8 && finish &&
    raw | "$python" "$here/check.py" --expect "$start PAUSED:USER RECORDING:USER $end" --min-samples 15
}
# The system restarts the service by itself: the app is not opened before the recovery is on disk.
s_kill9() {
  record 120 || return 1
  local at; at=$(uptime_ms)
  kill9
  for _ in $(seq 1 40); do raw | grep '"RECOVERED"' > /dev/null && break; sleep 1; done
  sleep 8; launch; finish &&
    raw | "$python" "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at"
}
s_forcestop() {
  record 120 || return 1
  local at; at=$(uptime_ms)
  adb shell am force-stop "$pkg"; sleep 5; launch; sleep 10; finish &&
    raw | "$python" "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at"
}
s_reboot() {
  record 120 || return 1
  # The system writes the permissions `fresh` has just given some seconds later: a reboot before that loses them, and
  # the app rightly asks instead of resuming.
  adb shell sync; sleep 20
  local at; at=$(uptime_ms)
  stop_gps; adb reboot; sleep 5; wait_boot; gps 60; launch; sleep 15; finish &&
    raw | "$python" "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at" --reboot
}
s_gpsoff() {
  record && location off; sleep 4; location on; sleep 2
  tap Resume && sleep 10 && finish &&
    raw | "$python" "$here/check.py" --expect "$start PAUSED:PROVIDER_DISABLED RECORDING:USER $end" --min-samples 15
}
# Start with the location off says so and records nothing; with the location on again the same button records.
s_gpsoffstart() {
  location off; sleep 2; tap Run && ui | grep -F '"Location settings"' > /dev/null || return 1
  location on; sleep 2
  record && finish && raw | "$python" "$here/check.py" --expect "$start $end" --min-samples 10
}
s_offline() {
  adb shell cmd connectivity airplane-mode enable; sleep 4
  adb shell dumpsys connectivity | grep -i "active default network: none" > /dev/null || { echo "  FAIL still online (an image before API 30 has no such command)" >&2; return 1; }
  record && finish && raw | "$python" "$here/check.py" --expect "$start $end" --min-samples 10
}
# The browser comes back from a sign-in nobody asked for: the app must take it, not end (the log below is the check).
s_signinreturn() {
  adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "dev.averyn.app:/oauth2redirect?state=x\&code=y" > /dev/null
  sleep 3; launch; sleep 1; tap Record
}
s_update() {
  # The instant the installer ends the process is not known, so the loss is not measured here.
  record 120 && adb install -r -t "$apk" > /dev/null; sleep 3; launch; sleep 10; finish &&
    raw | "$python" "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5
}

install_app "$apk"
failed=0
for name in "$@"; do
  [ "$(type -t "s_$name")" = function ] || { echo "unknown scenario: $name (${all[*]})" >&2; exit 64; }
  adb logcat -c
  if fresh && "s_$name"; then verdict=ok; else verdict=FAIL; fi
  sleep 3 # the summary draws its map after the finish: a crash there comes late
  # The last pattern is a crash in native code, the map's for one: it leaves no Java exception.
  if adb logcat -d -s AndroidRuntime:E ActivityManager:E DEBUG:F | grep -E "FATAL EXCEPTION|ANR in $pkg|>>> $pkg <<<" > /dev/null; then
    adb logcat -d -s AndroidRuntime:E ActivityManager:E DEBUG:F | head -n 12; verdict=FAIL
  fi
  restore
  [ "$verdict" = ok ] || failed=1
  echo "REHEARSAL $name $verdict"
done
echo "REHEARSAL is not a row of the device matrix: no scenario above makes a feature verified."
exit "$failed"
