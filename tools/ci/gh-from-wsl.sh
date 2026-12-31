#!/usr/bin/env bash
# The `gh` of Windows, called from WSL. The link to Windows programs can go away or time out on a busy machine: it is
# registered again and the call is tried 8 times. Only for calls that can be repeated (a read, a commit status).
for _ in 1 2 3 4 5 6 7 8; do
  [ -e /proc/sys/fs/binfmt_misc/WSLInterop ] || echo ':WSLInterop:M::MZ::/init:PF' >/proc/sys/fs/binfmt_misc/register
  timeout 60 "${GH_EXE:-/mnt/c/Program Files/GitHub CLI/gh.exe}" "$@" && exit 0
  sleep 15
done
exit 1
