#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
apk="$(realpath -- "${1:?Usage: bash verify-release.sh APK [TAG]}")"
tag="${2:-}"
cd "$(dirname "$0")"
source ./sdk-env.sh

fail() { echo "$*" >&2; exit 1; }

"$tools_dir/zipalign" -c -p 4 "$apk"
signature="$("$tools_dir/apksigner" verify -Werr --verbose --print-certs "$apk")"
echo "$signature"
grep -Fxq 'Number of signers: 1' <<< "$signature" ||
    fail 'Expected exactly one signing certificate.'
grep -Fxq 'Verified using v3 scheme (APK Signature Scheme v3): true' <<< "$signature" ||
    fail 'Expected a verified APK Signature Scheme v3 signature.'
grep -Fxq "Signer #1 certificate SHA-256 digest: $(<signing/release-cert.sha256)" <<< "$signature" ||
    fail 'Unexpected production signing certificate.'
actual_lineage="$("$tools_dir/apksigner" lineage --in "$apk" --print-certs -v)"
expected_lineage="$("$tools_dir/apksigner" lineage --in signing/waview.lineage --print-certs -v)"
[[ -n "$actual_lineage" && "$actual_lineage" == "$expected_lineage" ]] ||
    fail 'Unexpected signing certificate lineage.'

permissions="$("$tools_dir/aapt2" dump permissions "$apk")"
[[ "$permissions" == $'package: dev.waview.app\nuses-permission: name=\x27android.permission.RECEIVE_BOOT_COMPLETED\x27' ]] ||
    fail 'Unexpected package or requested permissions.'
metadata="$("$tools_dir/aapt2" dump badging "$apk")"
if grep -q '^application-debuggable' <<< "$metadata"; then
    fail 'The release APK is debuggable.'
fi
if [[ -n "$tag" ]]; then
    [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 'Expected a vMAJOR.MINOR.PATCH tag.'
    [[ "${metadata%%$'\n'*}" == *" versionName='${tag#v}' "* ]] ||
        fail 'APK version does not match the release tag.'
fi
