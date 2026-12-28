#!/usr/bin/env python3
"""gps.py <seconds> [offset]: one fix a second to the running emulator, about 5 m/s along a rounded loop.

The place (45.0 N 9.0 E) and the route are made up: never put a real trace here.
"""
import math
import os
import pathlib
import socket
import sys
import time

seconds = int(sys.argv[1])
offset = int(sys.argv[2]) if len(sys.argv) > 2 else 0

port = int(os.environ.get("ANDROID_SERIAL", "emulator-5554").rsplit("-", 1)[1])
console = socket.create_connection(("127.0.0.1", port))
console.recv(4096)
token = (pathlib.Path.home() / ".emulator_console_auth_token").read_text().strip()
console.sendall(f"auth {token}\n".encode())
time.sleep(0.3)
console.recv(4096)

start = time.time()
for i in range(seconds):
    angle = 2 * math.pi * (i + offset) / 260
    radius_m = 200 + 40 * math.sin(3 * angle)
    lat = 45.0 + radius_m * math.sin(angle) / 111195
    lon = 9.0 + radius_m * math.cos(angle) / (111195 * math.cos(math.radians(45)))
    console.sendall(f"geo fix {lon:.7f} {lat:.7f} 100 10\n".encode())
    time.sleep(max(0, start + i + 1 - time.time()))
