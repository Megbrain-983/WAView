#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source ./sdk-env.sh

if sdk_ready; then
    printf 'Android SDK already ready: %s\n' "$sdk_root"
    exit 0
fi

for tool in java unzip sha256sum; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Missing $tool. On Ubuntu run: sudo apt install openjdk-21-jdk unzip zip curl" >&2
        exit 1
    fi
done

if [[ -n "${WAVIEW_ANDROID_JAR:-}" || -n "${WAVIEW_BUILD_TOOLS:-}" ]]; then
    echo "Custom SDK paths are incomplete. Fix those paths or unset WAVIEW_ANDROID_JAR and WAVIEW_BUILD_TOOLS." >&2
    exit 1
fi

mkdir -p "$sdk_root/cmdline-tools"
export ANDROID_HOME="$sdk_root"
export ANDROID_SDK_ROOT="$sdk_root"
manager=""
if [[ -x "$sdk_root/cmdline-tools/latest/bin/sdkmanager" ]]; then
    manager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
else
    # Reuse a previously installed, versioned command-line tools package.
    for candidate in "$sdk_root"/cmdline-tools/*/bin/sdkmanager; do
        if [[ -x "$candidate" ]]; then manager="$candidate"; break; fi
    done
fi

if [[ -z "$manager" ]]; then
    # Official Linux package; pin the release and verify its published digest.
    release=15859902
    archive="commandlinetools-linux-${release}_latest.zip"
    sha="4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583"
    url="https://dl.google.com/android/repository/$archive"
    tmp="$(mktemp -d)"
    trap 'rm -rf -- "$tmp"' EXIT
    printf 'Downloading official Android command-line tools (~182 MB)...\n'
    if command -v curl >/dev/null 2>&1; then
        curl --fail --location --retry 2 --connect-timeout 20 --output "$tmp/$archive" "$url"
    elif command -v wget >/dev/null 2>&1; then
        wget --tries=3 --timeout=20 -O "$tmp/$archive" "$url"
    else
        echo "Install curl or wget before downloading the SDK." >&2
        exit 1
    fi
    (cd "$tmp" && printf '%s  %s\n' "$sha" "$archive" | sha256sum --check)
    unzip -q "$tmp/$archive" -d "$tmp"
    [[ -x "$tmp/cmdline-tools/bin/sdkmanager" ]] || {
        echo "Downloaded SDK archive does not have the expected layout." >&2; exit 1;
    }
    destination="$sdk_root/cmdline-tools/$release"
    if [[ -e "$destination" ]]; then
        echo "Incomplete tools directory already exists: $destination. Repair it or choose a different SDK root." >&2
        exit 1
    fi
    mv -- "$tmp/cmdline-tools" "$destination"
    manager="$destination/bin/sdkmanager"
fi

echo "Android SDK location: $sdk_root"
echo "Review and accept the Android SDK licenses when prompted."
"$manager" --sdk_root="$sdk_root" --licenses
"$manager" --sdk_root="$sdk_root" --install "platforms;android-35" "build-tools;35.0.0" "platform-tools"

if ! sdk_ready; then
    echo "SDK installation did not produce the required API 35 platform and build tools." >&2
    echo "Expected: $platform and $tools_dir" >&2
    exit 1
fi
printf 'Android SDK ready: %s\n' "$sdk_root"
