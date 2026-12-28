# Shared by rehearse.sh and band.sh: how a script drives the app on an Android emulator. Sourced, not run.
# shellcheck shell=bash

pkg=dev.averyn.app
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# Git Bash on Windows rewrites the paths of the phone, and Python there does not know the ones of Git Bash.
export MSYS_NO_PATHCONV=1
command -v cygpath > /dev/null && here=$(cygpath -m "$here")
python=${PYTHON:-python3}

export ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
case "$ANDROID_SERIAL" in emulator-*) ;; *) echo "not an emulator: $ANDROID_SERIAL" >&2; exit 64 ;; esac
# adb reads stdin: without this it eats the rest of the script.
adb() { command adb "$@" < /dev/null; }
# The old images know the second name only.
[ "$(adb shell "getprop ro.boot.qemu; getprop ro.kernel.qemu" | grep -c 1)" -gt 0 ] || { echo "$ANDROID_SERIAL is not an emulator, or is not up" >&2; exit 64; }

gps_pid=
gps() { "$python" "$here/gps.py" "$@" & gps_pid=$!; }
stop_gps() { [ -z "$gps_pid" ] || kill "$gps_pid" 2>/dev/null; gps_pid=; }
# location on|off: the second setting is the one that counts before API 29, and later ones ignore it.
location() {
  local mode=3 sign=+; [ "$1" = on ] || { mode=0; sign=-; }
  adb shell "settings put secure location_mode $mode; settings put secure location_providers_allowed ${sign}gps" 2> /dev/null
}
restore() { stop_gps; adb shell cmd connectivity airplane-mode disable > /dev/null 2>&1; location on; }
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

# install_app <apk>: a fresh install, and how its files are read (run-as, or adb root for a build not debuggable).
install_app() {
  adb uninstall "$pkg" > /dev/null 2>&1 # a build signed with another key would refuse this one
  adb install -r -t "$1" > /dev/null || { echo "the APK does not install" >&2; exit 1; }
  if ! adb shell run-as "$pkg" true > /dev/null 2>&1; then
    rooted=1
    become_root || { echo "a build that is not debuggable needs an emulator with adb root (an image without Play)" >&2; exit 64; }
  fi
  # On a slow machine the system of the emulator shows "not responding" over the app. Ours is still caught, in the log below.
  adb shell settings put global hide_error_dialogs 1
  if ui | grep '"Wait"' > /dev/null; then tap Wait; fi # one that was already open
}
