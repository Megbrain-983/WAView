#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source ./sdk-env.sh
sdk_ready
adb_cmd=(adb)
if [[ -n "${1:-}" && "$1" != --benchmark ]]; then
    adb_cmd+=(-s "$1")
    shift
fi
if (( $# > 1 )) || [[ -n "${1:-}" && "$1" != --benchmark ]]; then
    printf 'Usage: bash tests/check-device-media.sh [serial] [--benchmark]\n' >&2
    exit 2
fi
mkdir -p build
work="$(mktemp -d "$PWD/build/.probe.XXXXXX")"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex"
javac -source 8 -target 8 -Xlint:-options -cp "$platform" -d "$work/classes" \
    android/src/dev/waview/app/*.java tests/probe/*.java
"$tools_dir/aapt2" compile --dir android/res -o "$work/resources.zip"
"$tools_dir/aapt2" link -I "$platform" --manifest tests/probe/AndroidManifest.xml "$work/resources.zip" \
    -o "$work/unsigned.apk"
(cd "$work/classes" && zip -q -r "$work/classes.jar" .)
"$tools_dir/d8" --lib "$platform" --min-api 30 --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -0 "$work/unsigned.apk" classes*.dex)
"$tools_dir/zipalign" -f -p 4 "$work/unsigned.apk" "$work/aligned.apk"
probe_key="$PWD/build/probe-signing.p12"
if [[ ! -f "$probe_key" ]]; then
    (umask 077; keytool -genkeypair -keystore "$probe_key" -storetype PKCS12 \
        -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 \
        -validity 10000 -dname 'CN=WAView Synthetic Media Probe')
fi
"$tools_dir/apksigner" sign --ks "$probe_key" --ks-key-alias probe --ks-pass pass:android \
    --out "$work/probe.apk" "$work/aligned.apk"
"${adb_cmd[@]}" install -r "$work/probe.apk"
if [[ "${1:-}" == --benchmark ]]; then
    python3 tests/benchmark-device.py "${adb_cmd[@]}"
    exit
fi
result="$("${adb_cmd[@]}" shell am instrument -w -r dev.waview.probe/dev.waview.app.MediaProbe)"
printf '%s\n' "$result"
[[ "$result" == *"Media probe passed:"* && "$result" == *"INSTRUMENTATION_CODE: -1"* ]]
"${adb_cmd[@]}" shell am force-stop dev.waview.probe
result="$("${adb_cmd[@]}" shell am instrument -w -r -e restart true dev.waview.probe/dev.waview.app.MediaProbe)"
printf '%s\n' "$result"
[[ "$result" == *"Media probe restart passed."* && "$result" == *"INSTRUMENTATION_CODE: -1"* ]]
