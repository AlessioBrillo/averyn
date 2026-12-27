#!/usr/bin/env bash
# Builds the signed APK of a tester pre-release (ADR-0039) and what goes with it. It publishes nothing.
#
#   tools/release/build.sh 0.1.0-alpha.1
#
# Run it yourself: it needs the keystore (AVERYN_KEYSTORE_FILE, AVERYN_KEYSTORE_PASSWORD, AVERYN_KEY_ALIAS,
# AVERYN_KEY_PASSWORD; docs/deployment/tester-builds.md), JDK 21 and the Android SDK (ANDROID_HOME).
set -euo pipefail

version="${1:?usage: build.sh <versionName>, e.g. 0.1.0-alpha.1}"
cd "$(git rev-parse --show-toplevel)"
die() { echo "release: $*" >&2; exit 1; }

[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[a-z]+\.[0-9]+)?$ ]] || die "$version is not a version like 0.1.0-alpha.1"
for name in AVERYN_KEYSTORE_FILE AVERYN_KEYSTORE_PASSWORD AVERYN_KEY_ALIAS AVERYN_KEY_PASSWORD ANDROID_HOME; do
  [ -n "${!name:-}" ] || die "$name is not set"
done
[ -z "$(git status --porcelain)" ] || die "the tree has uncommitted changes"
git fetch -q origin main
git merge-base --is-ancestor HEAD origin/main || die "HEAD is not on origin/main: versionCode counts its commits"
[ "$(git rev-parse --is-shallow-repository)" = false ] || die "a shallow clone cannot count the commits"

sha=$(git rev-parse HEAD)
code=$(git rev-list --count HEAD)
./gradlew :apps:android:assembleRelease "-Paveryn.versionCode=$code" "-Paveryn.versionName=$version" "-Paveryn.commit=$sha"

out="build/release/$version"
apk="averyn-$version.apk"
mkdir -p "$out"
cp apps/android/build/outputs/apk/release/android-release.apk "$out/$apk"
# R8 moves the lines of the code: with this file `retrace` finds them again. Keep it with the APK, it is not published.
cp apps/android/build/outputs/mapping/release/mapping.txt "$out/mapping.txt"
apksigner=$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner* | sort -V | tail -n 1)
certificate=$("$apksigner" verify --print-certs "$out/$apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -n 1)
[ -n "$certificate" ] || die "the APK is not signed"
(cd "$out" && sha256sum "$apk" > "$apk.sha256")

cat > "$out/notes.md" <<EOF
A build for the people who test Averyn. **Nothing in it has been verified on a real device yet**: that is what the test
is for. Do not rely on it for an activity you care about.

- Android 8 or later; Android 11 or later to help with the recovery tests.
- How to install it and what to do: [tester kit](https://github.com/AlessioBrillo/averyn/blob/$sha/docs/testing/tester-kit.md)
- It records with no account and sends nothing by itself.

| | |
|---|---|
| Commit | $sha |
| Version code | $code |
| SHA-256 of the file | $(cut -d' ' -f1 "$out/$apk.sha256") |
| SHA-256 of the signing certificate | $certificate |
EOF

echo "built $out"
echo "to publish it, after reading notes.md:"
echo "  gh release create v$version --prerelease --target $sha --title 'Averyn $version (testers)' --notes-file $out/notes.md $out/$apk $out/$apk.sha256"
