#!/usr/bin/env bash
# A recording with the virtual Synapse band next to the emulator (ADR-0042, tools/emulator/README.md): what the app
# stored must be, byte for byte, what the band delivered. It is NOT a row of the device matrix: no real radio, no
# firmware and no body are in it.
#
#   band.sh <apk> <device repository> [scenario...]     default: every scenario, about two minutes each
#
# The emulator must be started with `-packet-streamer-endpoint default`. BAND_PYTHON is a Python with the development
# dependencies of the device repository (its .venv). CLEARS THE DATA of the app before each scenario.
set -uo pipefail

apk="${1:?usage: band.sh <apk> <device repository> [scenario...]}"
band_repo="${2:?usage: band.sh <apk> <device repository> [scenario...]}"
shift 2
all=(clean noconsent disconnect restart cp_error indoor indoorkill forgotten simulated)
[ $# -gt 0 ] || set -- "${all[@]}"

. "$(dirname "$0")/lib.sh"
[ -f "$apk" ] || { echo "no such file: $apk" >&2; exit 64; }
band_python="${BAND_PYTHON:-python3}"
out="${BAND_OUT:-$(mktemp -d)}"
command -v cygpath > /dev/null && { band_repo=$(cygpath -m "$band_repo"); out=$(cygpath -m "$out"); }

# What the band remembers of this emulator, which remembers the band too: the two go together from run to run.
keys="${BAND_KEYS:-$HOME/.averyn-band-$ANDROID_SERIAL.json}"
command -v cygpath > /dev/null && keys=$(cygpath -m "$keys")

band_pid=
# start_band <scenario> <log>: the band starts its minute at the first connection.
start_band() {
  "$band_python" -u "$band_repo/scripts/virtual_band.py" --scenario "$1" --transport android-netsim --keys "$keys" --log "$2" > "$2.out" 2>&1 &
  band_pid=$!
  wait_log "$2" '"advertising"' 30
}
stop_band() { [ -z "$band_pid" ] || { kill "$band_pid"; wait "$band_pid"; } 2> /dev/null; band_pid=; }
trap 'stop_band; restore' EXIT
# wait_log <file> <text> <seconds>
wait_log() {
  local _
  for _ in $(seq 1 "$3"); do grep -F "$2" "$1" > /dev/null 2>&1 && return 0; sleep 1; done
  echo "  FAIL no $2 in the log of the band after $3 s" >&2
  return 1
}
back() { adb shell input keyevent BACK; sleep 1; }
# One screen further: half of its height, whatever the size of this phone.
down() {
  local size; size=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
  local x=$((${size%x*} / 2)) y=${size#*x}
  adb shell input swipe "$x" $((y * 3 / 4)) "$x" $((y / 4)) 400; sleep 1
}
# stored <suffix>: that file of the one activity of this scenario; nothing when there is none.
stored() {
  local dir=files/activities name
  [ -z "$rooted" ] || dir=/data/data/$pkg/$dir
  as_app() { if [ -n "$rooted" ]; then adb exec-out "$@"; else adb exec-out run-as "$pkg" "$@"; fi; }
  name=$(as_app ls "$dir" | tr -d '\r' | grep -F "$1" | head -1)
  [ -z "$name" ] || as_app cat "$dir/$name"
}

# encrypted <log>: the link of the picked band; the first time the system asks the person, who accepts.
encrypted() {
  local _
  for _ in $(seq 1 15); do
    grep '"encryption", "on": true' "$1" > /dev/null && return 0
    ui | grep -F '"Pair"' > /dev/null && tap Pair
    sleep 1
  done
  echo "  FAIL the link is not encrypted" >&2
  return 1
}

# on_page <text>: scrolls until the text is on the screen; a row half under the bar is not tapped by mistake.
on_page() { local _; for _ in 1 2 3 4; do ui | grep -F "\"$1\"" > /dev/null && return 0; down; done; }
allow() { local scope; for scope in "$@"; do on_page "$scope"; tap "$scope" || return 1; done; }

run() {
  local scenario=$1 log="$out/$1.jsonl" flags=() play=$1
  fresh || return 1
  case "$scenario" in indoor*)
    play=clean
    local p
    for p in ACCESS_BACKGROUND_LOCATION ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm revoke "$pkg" "android.permission.$p"; done
    launch ;; # taking a permission away ends the process
  esac
  tap Settings || return 1
  if [ "$scenario" = noconsent ]; then
    play=clean flags=(--no-signal-quality --no-raw-signals)
  else
    on_page "Health data from sensors"; tap "Health data from sensors" && allow "Signal quality" "Raw signals of the band" && back || return 1
  fi
  # The person picks the band. Its minute starts with this connection, so the one that is recorded is a new band.
  on_page Sensors
  start_band clean "$out/$scenario.pick.jsonl" && tap Sensors && tap "Synapse virtual" &&
    wait_log "$out/$scenario.pick.jsonl" '"subscribe"' 30 || return 1
  [ "$scenario" = noconsent ] || encrypted "$out/$scenario.pick.jsonl" || return 1
  back && back
  stop_band
  # As after BOOT was held: the phone still knows the band, the band does not know the phone.
  [ "$scenario" != forgotten ] || { play=clean; mv "$keys" "$keys.old"; }
  start_band "$play" "$log" || return 1
  local sport=Run
  case "$scenario" in indoor*) sport=Indoor ;; *) gps 150 ;; esac
  tap "$sport" && wait_log "$log" '"connect"' 60 || return 1
  if [ "$scenario" = indoorkill ]; then
    sleep 20
    kill9
    sleep 12 # the system starts the service again by itself
    launch
    sleep 34
  else
    sleep 66 # the minute of the band, and the last frames
  fi
  # Android may ask to pair again at any reconnection, over the buttons of the app: with the band gone it stops
  # asking, and the minute of heart rate is already recorded.
  if [ "$scenario" = forgotten ]; then
    stop_band
    sleep 3
    ui | grep -F '"Pair"' > /dev/null && tap Cancel
  fi
  finish || return 1
  stop_band
  stored .synapse.bin > "$out/$scenario.features.bin"
  stored .synapse-raw.bin > "$out/$scenario.raw.bin"
  raw > "$out/$scenario.jsonl.activity"
  # Only a band that says it is a `band-sim` board leaves its mark on what was recorded.
  if [ "$scenario" = simulated ]; then
    [ -n "$(stored .simulated)" ] || { echo "  FAIL a simulated recording is not marked" >&2; return 1; }
  elif [ -n "$(stored .simulated)" ]; then
    echo "  FAIL a recording is marked as simulated" >&2; return 1
  fi
  if [ "$scenario" = forgotten ]; then
    # Nobody paired again: the two still go together for the next scenario.
    if [ -s "$keys" ]; then rm -f "$keys.old"; else mv "$keys.old" "$keys"; fi
    [ "$(grep -c '^HR ' "$out/$scenario.jsonl.activity")" -ge 20 ] || { echo "  FAIL the heart rate was lost with the pairing" >&2; return 1; }
    return 0
  fi
  case "$scenario" in indoor*)
    grep -q '^SAMPLE' "$out/$scenario.jsonl.activity" && { echo "  FAIL an indoor recording holds a position" >&2; return 1; } ;;
  esac
  if [ "$scenario" = indoorkill ]; then
    # What the band sent while the process was dead is lost, and the checker only knows contiguous recordings.
    grep '"RECOVERED"' "$out/$scenario.jsonl.activity" > /dev/null || { echo "  FAIL not recovered" >&2; return 1; }
    [ "$(sed '1,/RECOVERED/d' "$out/$scenario.jsonl.activity" | grep -c '^HR ')" -ge 5 ]
    return
  fi
  [ "$scenario" = noconsent ] || grep '"encryption", "on": true' "$log" > /dev/null || { echo "  FAIL the link is not encrypted" >&2; return 1; }
  [ "$(grep -c '^HR ' "$out/$scenario.jsonl.activity")" -ge 40 ] || { echo "  FAIL fewer than 40 heart rates in the recording" >&2; return 1; }
  "$band_python" "$band_repo/scripts/check_phone_capture.py" check --band-log "$log" \
    --features "$out/$scenario.features.bin" --raw "$out/$scenario.raw.bin" "${flags[@]}" > "$out/$scenario.report"
  local verdict=$?
  if [ "$scenario" = noconsent ]; then
    # The checker wants the features subscribed; without the consent the right thing is that they are not.
    grep '"subscribe"' "$log" | grep -v heart_rate_measurement && { echo "  FAIL subscribed to more than the heart rate" >&2; return 1; }
    [ ! -s "$out/$scenario.features.bin" ] && [ ! -s "$out/$scenario.raw.bin" ]
    return
  fi
  grep -v "^note.*subscribed in order" "$out/$scenario.report" | sed 's/^/  /'
  return "$verdict"
}

install_app "$apk"
failed=0
for name in "$@"; do
  [[ " ${all[*]} " == *" $name "* ]] || { echo "unknown scenario: $name (${all[*]})" >&2; exit 64; }
  adb logcat -c
  if run "$name"; then verdict=ok; else verdict=FAIL; fi
  if adb logcat -d -s AndroidRuntime:E ActivityManager:E | grep -E "FATAL EXCEPTION|ANR in $pkg" > /dev/null; then
    adb logcat -d -s AndroidRuntime:E ActivityManager:E | head -n 12; verdict=FAIL
  fi
  stop_band
  restore
  [ "$verdict" = ok ] || failed=1
  echo "BAND $name $verdict"
done
echo "BAND is not a row of the device matrix: no real band has been used. Files: $out"
exit "$failed"
