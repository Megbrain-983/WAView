#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source ./sdk-env.sh
sdk_ready
adb_cmd=(adb)
if [[ -n "${1:-}" && "$1" != --* ]]; then
    adb_cmd+=(-s "$1")
    shift
fi
benchmark=false
from_commit=
case "$#:${1:-}" in
    0:) ;;
    1:--benchmark) benchmark=true ;;
    2:--from-ref) from_commit="$(git rev-parse --verify --end-of-options "$2^{commit}")" ;;
    *)
        printf 'Usage: bash tests/check-device-media.sh [serial] [--benchmark | --from-ref REF]\n' >&2
        exit 2 ;;
esac
printf 'Device %s (Android API %s)\n' \
    "$("${adb_cmd[@]}" shell getprop ro.product.model)" \
    "$("${adb_cmd[@]}" shell getprop ro.build.version.sdk)"
mkdir -p build
work="$(mktemp -d "$PWD/build/.probe.XXXXXX")"
trap 'rm -rf -- "$work"' EXIT

compile_probe() {
    local android_sources="$1"
    local output="$2"
    mkdir -p "$output/classes" "$output/dex"
    javac -source 8 -target 8 -Xlint:-options -cp "$platform" -d "$output/classes" \
        "$android_sources"/src/dev/waview/app/*.java tests/probe/*.java
    "$tools_dir/aapt2" compile --dir "$android_sources/res" -o "$output/resources.zip"
    (cd "$output/classes" && zip -q -r "$output/classes.jar" .)
    "$tools_dir/d8" --lib "$platform" --min-api 30 --output "$output/dex" "$output/classes.jar"
}

compile_probe android "$work/current"
baseline="$work/current"
if [[ -n "$from_commit" ]]; then
    printf 'Upgrade baseline source revision %s\n' "$from_commit"
    mkdir -p "$work/source"
    git archive "$from_commit" android | tar -x -C "$work/source"
    baseline="$work/baseline"
    compile_probe "$work/source/android" "$baseline"
fi

probe_key="$PWD/build/probe-signing.p12"
if [[ ! -f "$probe_key" ]]; then
    (umask 077; keytool -genkeypair -keystore "$probe_key" -storetype PKCS12 \
        -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 \
        -validity 10000 -dname 'CN=WAView Synthetic Media Probe')
fi
installed_version() {
    "${adb_cmd[@]}" shell dumpsys package dev.waview.probe |
        awk '/versionCode=/ && !found {sub(/.*versionCode=/, ""); print $1; found=1}'
}

install_probe() {
    local version="$1"
    local compiled="$2"
    local unsigned="$work/unsigned-$version.apk"
    local aligned="$work/aligned-$version.apk"
    local apk="$work/probe-$version.apk"
    "$tools_dir/aapt2" link -I "$platform" --manifest tests/probe/AndroidManifest.xml \
        --version-code "$version" -A tests/probe/assets "$compiled/resources.zip" -o "$unsigned"
    (cd "$compiled/dex" && zip -q -0 "$unsigned" classes*.dex)
    "$tools_dir/zipalign" -f -p 4 "$unsigned" "$aligned"
    "$tools_dir/apksigner" sign --ks "$probe_key" --ks-key-alias probe --ks-pass pass:android \
        --out "$apk" "$aligned"
    "${adb_cmd[@]}" install -r "$apk"
    [[ "$(installed_version)" == "$version" ]]
}

version="$(installed_version)"
version="${version:-1}"
install_probe "$version" "$baseline"
if "$benchmark"; then
    python3 tests/benchmark-device.py "${adb_cmd[@]}"
    exit
fi
result="$("${adb_cmd[@]}" shell am instrument -w -r dev.waview.probe/dev.waview.app.MediaProbe)"
printf '%s\n' "$result"
[[ "$result" == *"Media probe passed:"* && "$result" == *"INSTRUMENTATION_CODE: -1"* ]]
"${adb_cmd[@]}" shell am force-stop dev.waview.probe
printf 'Updating signed fixture from version %d to %d\n' "$version" "$((version + 1))"
install_probe "$((version + 1))" "$work/current"
result="$("${adb_cmd[@]}" shell am instrument -w -r -e restart true dev.waview.probe/dev.waview.app.MediaProbe)"
printf '%s\n' "$result"
[[ "$result" == *"Media probe restart passed."* && "$result" == *"INSTRUMENTATION_CODE: -1"* ]]
