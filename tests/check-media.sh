#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source ./sdk-env.sh
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
compiler=(javac)
if ! command -v javac >/dev/null; then
    compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
fi
mapfile -d '' sources < <(find android/src -name '*.java' -print0)
"${compiler[@]}" -source 8 -target 8 -Xlint:-options -cp "$platform" \
    -d "$work" "${sources[@]}" tests/MediaChecks.java tests/BackupChecks.java
java -cp "$work:$platform" dev.waview.app.MediaChecks
java -cp "$work:$platform" dev.waview.app.BackupChecks
