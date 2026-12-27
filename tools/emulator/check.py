#!/usr/bin/env python3
"""Checks the raw file of one recorded activity (stdin) after a rehearsal. Prints counts, never a coordinate.

--expect "PREPARING:USER RECORDING:GPS_READY ..."  the events in order (state:reason)
--min-samples N       samples in the whole file
--min-after N         samples after the last RECOVERED event
--kill-at MS          the phone's uptime at the kill: the last sample before RECOVERED is at most 2 s older
--origin              the file says when and with what it was recorded, and the altitude is above the sea
--reboot              the RECOVERED event carries a clock offset (a new boot was detected)
Exit 0 when everything holds.
"""
import argparse
import json
import sys

# One interval of the fixes (1 s) plus the time adb takes to run the kill.
MAX_LOSS_MS = 2000

parser = argparse.ArgumentParser()
parser.add_argument("--expect", required=True)
parser.add_argument("--min-samples", type=int, default=1)
parser.add_argument("--min-after", type=int)
parser.add_argument("--kill-at", type=int)
parser.add_argument("--reboot", action="store_true")
parser.add_argument("--origin", action="store_true")
args = parser.parse_args()

events, samples, before, after, broken = [], 0, None, 0, 0
meta, separations, pressures = {}, [], 0
for line in sys.stdin:
    kind, _, body = line.partition(" ")
    if kind == "META":
        meta = json.loads(body)
    if kind not in ("SAMPLE", "EVENT"):
        continue
    try:
        record = json.loads(body)
    except json.JSONDecodeError:
        broken += 1  # the line a kill cut: counted by the app too
        continue
    if kind == "EVENT":
        events.append(record)
        if record["reason"] == "RECOVERED":
            after = 0
    else:
        samples += 1
        pressures += "pressureHpa" in record
        if "mslAltitudeM" in record:
            separations.append(record["altitudeM"] - record["mslAltitudeM"])
        after += 1
        if not any(e["reason"] == "RECOVERED" for e in events):
            before = record["elapsedRealtimeMs"]

seen = " ".join(f'{e["state"]}:{e["reason"]}' for e in events)
recovered = [e for e in events if e["reason"] == "RECOVERED"]
checks = [
    ("events", seen == args.expect, seen),
    ("samples", samples >= args.min_samples, f"{samples} (at least {args.min_samples})"),
    ("cut lines", broken <= len(recovered), f"{broken} for {len(recovered)} recovery(ies)"),
]
if args.min_after is not None:
    checks.append(("samples after the recovery", bool(recovered) and after >= args.min_after, str(after)))
if args.kill_at is not None:
    loss = None if before is None else args.kill_at - before
    checks.append(("lost at the kill", loss is not None and loss <= MAX_LOSS_MS, f"{loss} ms (at most {MAX_LOSS_MS})"))
if args.reboot:
    offsets = [e.get("clockOffsetMs", 0) for e in recovered]
    checks.append(("reboot detected", any(offsets), f"{len(offsets)} recovery(ies)"))
if args.origin:
    missing = [k for k in ("timeZone", "deviceModel", "osVersion", "appVersion", "buildId", "altitudeDatum") if k not in meta]
    checks.append(("origin", not missing, f"missing {missing}" if missing else meta["timeZone"]))
    # The geoid is 40 to 55 m over the ellipsoid in northern Italy, where gps.py walks.
    good = len(separations) > samples / 2 and all(40 < s < 55 for s in separations)
    checks.append(("above the sea", good, f"{len(separations)} of {samples}, separation {separations[-1:]} m"))
    checks.append(("pressure", pressures > samples / 2, f"{pressures} of {samples}"))
for name, ok, detail in checks:
    print(f"  {'ok  ' if ok else 'FAIL'} {name}: {detail}")
sys.exit(0 if all(ok for _, ok, _ in checks) else 1)
