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
"${compiler[@]}" -source 8 -target 8 -Xlint:-options -cp "$platform" \
    -d "$work" android/src/dev/waview/app/*.java tests/DashboardQueries.java
java -cp "$work:$platform" dev.waview.app.DashboardQueries > "$work/queries"
python3 tests/check-dashboard.py "$work/queries"
if [[ "${1:-}" == --benchmark ]]; then
    python3 tests/benchmark-queries.py "$work/queries"
fi
