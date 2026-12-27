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

pkg=dev.averyn.app
here=$(cd "$(dirname "$0")" && pwd)
apk="${1:?usage: rehearse.sh <apk> [scenario...]}"
shift
all=(finish pause kill9 forcestop reboot gpsoff gpsoffstart offline update signinreturn)
[ $# -gt 0 ] || set -- "${all[@]}"

export ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
case "$ANDROID_SERIAL" in emulator-*) ;; *) echo "not an emulator: $ANDROID_SERIAL" >&2; exit 64 ;; esac
# adb reads stdin: without this it eats the rest of the script.
adb() { command adb "$@" < /dev/null; }
[ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ] || { echo "$ANDROID_SERIAL is not an emulator, or is not up" >&2; exit 64; }
[ -f "$apk" ] || { echo "no such file: $apk" >&2; exit 64; }

gps_pid=
gps() { python3 "$here/gps.py" "$@" & gps_pid=$!; }
stop_gps() { [ -z "$gps_pid" ] || kill "$gps_pid" 2>/dev/null; gps_pid=; }
restore() { stop_gps; adb shell cmd connectivity airplane-mode disable; adb shell settings put secure location_mode 3; }
trap restore EXIT

ui() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 && adb exec-out cat /sdcard/ui.xml | tr '>' '\n'; }
# tap <text> [ms]: the centre of the last node with exactly that text or description (a dialog is after what it covers).
tap() {
  local box x y
  for _ in 1 2 3 4 5 6 7 8; do
    read -ra box < <(ui | grep -F "\"$1\"" | tail -1 | grep -oE 'bounds="[^"]+"' | grep -oE '[0-9]+' | tr '\n' ' ')
    if [ "${#box[@]}" = 4 ]; then
      x=$(((box[0] + box[2]) / 2)) y=$(((box[1] + box[3]) / 2))
      adb shell input swipe "$x" "$y" "$x" "$y" "${2:-60}"
      sleep 1
      return 0
    fi
    sleep 1
  done
  echo "  FAIL no \"$1\" on the screen" >&2
  return 1
}
launch() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$pkg/dev.averyn.android.MainActivity" > /dev/null; }
uptime_ms() { adb shell cat /proc/uptime | awk '{printf "%d", $1 * 1000}'; }
# The raw file of the one activity of this scenario (the sidecars have other names).
raw() {
  if [ -n "$rooted" ]; then adb exec-out "cat /data/data/$pkg/files/activities/*.jsonl"; else
    adb exec-out run-as "$pkg" sh -c 'cat files/activities/*.jsonl'; fi
}
kill9() {
  local pid; pid=$(adb shell pidof "$pkg" | tr -d '\r')
  if [ -n "$rooted" ]; then adb shell kill -9 "$pid"; else adb shell run-as "$pkg" kill -9 "$pid"; fi
}
rooted=
become_root() { adb root > /dev/null; sleep 2; adb wait-for-device; [ "$(adb shell id -u | tr -d '\r')" = 0 ]; }
wait_boot() {
  adb wait-for-device
  for _ in $(seq 1 90); do
    [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && break
    sleep 1
  done
  sleep 20
  [ -z "$rooted" ] || become_root # a restart takes it away
  adb shell wm dismiss-keyguard
}

fresh() {
  adb shell pm clear "$pkg" > /dev/null
  local p
  for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_CONNECT; do
    adb shell pm grant "$pkg" "android.permission.$p" 2> /dev/null
  done
  launch && tap Continue # the welcome page; the others have nothing left to ask
}
record() { gps "${1:-90}"; tap Run && sleep "${2:-15}"; }
# Finish: a short tap asks first (the way of a screen reader), a hold of a second does not.
# Twice, because just after a boot the screen can be too slow to take the first one.
finish() { { ask_finish || ask_finish; } && sleep 2; }
ask_finish() { tap "Hold to finish" && tap Stop; }
hold_finish() { tap "Hold to finish" 1500 && sleep 2; }

start="PREPARING:USER RECORDING:GPS_READY"
end="STOPPING:USER COMPLETED:USER"
back="RECORDING:RECOVERED"

s_finish() { record && hold_finish && raw | python3 "$here/check.py" --expect "$start $end" --min-samples 10 --origin; }
s_pause() {
  record && tap Pause && sleep 5 && tap Resume && sleep 8 && finish &&
    raw | python3 "$here/check.py" --expect "$start PAUSED:USER RECORDING:USER $end" --min-samples 15
}
# The system restarts the service by itself: the app is not opened before the recovery is on disk.
s_kill9() {
  record 120 || return 1
  local at; at=$(uptime_ms)
  kill9
  for _ in $(seq 1 40); do raw | grep '"RECOVERED"' > /dev/null && break; sleep 1; done
  sleep 8; launch; finish &&
    raw | python3 "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at"
}
s_forcestop() {
  record 120 || return 1
  local at; at=$(uptime_ms)
  adb shell am force-stop "$pkg"; sleep 5; launch; sleep 10; finish &&
    raw | python3 "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at"
}
s_reboot() {
  record || return 1
  local at; at=$(uptime_ms)
  stop_gps; adb reboot; sleep 5; wait_boot; gps 60; launch; sleep 15; finish &&
    raw | python3 "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5 --kill-at "$at" --reboot
}
s_gpsoff() {
  record && adb shell settings put secure location_mode 0; sleep 4; adb shell settings put secure location_mode 3; sleep 2
  tap Resume && sleep 10 && finish &&
    raw | python3 "$here/check.py" --expect "$start PAUSED:PROVIDER_DISABLED RECORDING:USER $end" --min-samples 15
}
# Start with the location off says so and records nothing; with the location on again the same button records.
s_gpsoffstart() {
  adb shell settings put secure location_mode 0; sleep 2; tap Run && ui | grep -F '"Location settings"' > /dev/null || return 1
  adb shell settings put secure location_mode 3; sleep 2
  record && finish && raw | python3 "$here/check.py" --expect "$start $end" --min-samples 10
}
s_offline() {
  adb shell cmd connectivity airplane-mode enable; sleep 2
  record && finish && raw | python3 "$here/check.py" --expect "$start $end" --min-samples 10
}
# The browser comes back from a sign-in nobody asked for: the app must take it, not end (the log below is the check).
s_signinreturn() {
  adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "dev.averyn.app:/oauth2redirect?state=x\&code=y" > /dev/null
  sleep 3; launch; sleep 1; tap Record
}
s_update() {
  # The instant the installer ends the process is not known, so the loss is not measured here.
  record 120 && adb install -r -t "$apk" > /dev/null; sleep 3; launch; sleep 10; finish &&
    raw | python3 "$here/check.py" --expect "$start $back $end" --min-samples 15 --min-after 5
}

adb uninstall "$pkg" > /dev/null 2>&1 # a build signed with another key would refuse this one
adb install -r -t "$apk" > /dev/null || { echo "the APK does not install" >&2; exit 1; }
if ! adb shell run-as "$pkg" true > /dev/null 2>&1; then
  rooted=1
  become_root || { echo "a build that is not debuggable needs an emulator with adb root (an image without Play)" >&2; exit 64; }
fi
# On a slow machine the system of the emulator shows "not responding" over the app. Ours is still caught, in the log below.
adb shell settings put global hide_error_dialogs 1
if ui | grep '"Wait"' > /dev/null; then tap Wait; fi # one that was already open
failed=0
for name in "$@"; do
  [ "$(type -t "s_$name")" = function ] || { echo "unknown scenario: $name (${all[*]})" >&2; exit 64; }
  adb logcat -c
  if fresh && "s_$name"; then verdict=ok; else verdict=FAIL; fi
  if adb logcat -d -s AndroidRuntime:E ActivityManager:E | grep -E "FATAL EXCEPTION|ANR in $pkg" > /dev/null; then
    adb logcat -d -s AndroidRuntime:E ActivityManager:E | head -n 12; verdict=FAIL
  fi
  restore
  [ "$verdict" = ok ] || failed=1
  echo "REHEARSAL $name $verdict"
done
echo "REHEARSAL is not a row of the device matrix: no scenario above makes a feature verified."
exit "$failed"
