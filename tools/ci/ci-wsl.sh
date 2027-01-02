#!/usr/bin/env bash
# The gate for a Windows checkout, run in a WSL distribution that has its own Docker (see README.md).
#
# Usage, from Git Bash: tools/ci/ci-wsl.sh [--publish] [ref]
#   ref: a commit of this checkout, default HEAD. Only what is committed is run.
#   CI_WSL_DISTRO names the distribution (default: archlinux).
#
# It clones the checkout on the disk of the distribution and runs tools/ci/ci-local.sh there, so the gate that runs
# is the one of the commit under test. --publish writes `ci/local` through the `gh` of Windows.
set -euo pipefail

if [ "${1:-}" != --inside ]; then
  publish=
  if [ "${1:-}" = --publish ]; then publish=--publish; shift; fi
  root=$(git rev-parse --show-toplevel)
  sha=$(git -C "$root" rev-parse --verify "${1:-HEAD}^{commit}")
  repo=$(git -C "$root" remote get-url origin | sed -E 's#.*github\.com[:/]##; s#\.git$##')
  export MSYS_NO_PATHCONV=1
  distro=${CI_WSL_DISTRO:-archlinux}
  in_wsl() { wsl.exe -d "$distro" -u root -- wslpath -u "$1" | tr -d '\r'; }
  # A distribution that was asleep can miss the first call.
  for _ in 1 2 3 4 5; do timeout 60 wsl.exe -d "$distro" -u root -- true >/dev/null 2>&1 && break; done
  exec wsl.exe -d "$distro" -u root -- bash "$(in_wsl "$(cygpath -m "$root/tools/ci/ci-wsl.sh")")" \
    --inside "$(in_wsl "$(cygpath -m "$root")")" "$sha" "$repo" $publish
fi

# From here on: inside the distribution.
source=$2 sha=$3 repo=$4 publish=${5:-}
export PATH=/usr/local/bin:/usr/bin LC_ALL=C
clone=$HOME/averyn
[ -d "$clone" ] || git -c safe.directory='*' clone -q "$source" "$clone"
cd "$clone"
git -c safe.directory='*' fetch -q "$source" "$sha"
git checkout -qf --detach "$sha"
git clean -fdq

# A Docker that was killed leaves raw rules naming a bridge that is gone, and new containers lose the network.
iptables -t raw -S PREROUTING 2>/dev/null | grep -oE 'br-[0-9a-f]{12}' | sort -u | while read -r bridge; do
  [ -e "/sys/class/net/$bridge" ] && continue
  iptables -t raw -S PREROUTING | grep -- "$bridge" | while read -r rule; do
    # shellcheck disable=SC2086
    iptables -t raw ${rule/-A/-D}
  done
done || true

# Short of memory: no container of the pipeline takes more than 4.5 GB, and the disk cache is given back at the start.
sync
echo 3 >/proc/sys/vm/drop_caches || true
(while sleep 8; do
  docker ps -q --filter name=wp_ | xargs -r docker update --memory 4500m --memory-swap 9g >/dev/null 2>&1 || true
done) &
watch=$!
trap 'kill $watch 2>/dev/null || true' EXIT

export CI_LOCAL_REPO=$repo CI_LOCAL_WORKDIR=${CI_LOCAL_WORKDIR:-/var/tmp/ci-averyn}
if [ -n "$publish" ]; then
  export GH=$HOME/gh-from-wsl.sh
  # From beside this script: the commit under test may not have it.
  install -m 755 "$(dirname "$0")/gh-from-wsl.sh" "$GH"
fi
bash tools/ci/ci-local.sh $publish
