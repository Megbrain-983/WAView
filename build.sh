#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source ./sdk-env.sh

setup=0
case "${1:-}" in
    "") ;;
    --setup) setup=1; shift ;;
    -h|--help)
        printf 'Usage: bash build.sh [--setup]\n--setup installs missing Android SDK components before building.\n'
        exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
esac
[[ "$#" -eq 0 ]] || { echo "Unexpected arguments." >&2; exit 2; }

for tool in java keytool zip; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Missing $tool. On Ubuntu run: sudo apt install openjdk-21-jdk unzip zip curl" >&2
        exit 1
    fi
done
if command -v javac >/dev/null 2>&1; then
    compiler=(javac)
elif java -m jdk.compiler/com.sun.tools.javac.Main -version >/dev/null 2>&1; then
    compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
else
    echo "A JDK is required. On Ubuntu run: sudo apt install openjdk-21-jdk" >&2
    exit 1
fi

if ! sdk_ready; then
    if (( setup )); then
        bash ./setup-sdk.sh
    else
        echo "Required Android SDK components are missing." >&2
        echo "Expected platform: $platform" >&2
        echo "Expected tools:    $tools_dir" >&2
        echo "To install them and build in one command, run: bash build.sh --setup" >&2
        exit 1
    fi
fi
sdk_ready || { echo "SDK setup incomplete." >&2; exit 1; }

# Reuse the same signing key for updates. Never create a key at an explicitly
# specified path: a typo must not silently generate a different identity.
if [[ -n "${WAVIEW_KEYSTORE:-}" ]]; then
    keystore="$WAVIEW_KEYSTORE"
    [[ -f "$keystore" ]] || { echo "Signing key not found: $keystore" >&2; exit 1; }
elif [[ -f "$PWD/WAView-dev-signing.p12" ]]; then
    keystore="$PWD/WAView-dev-signing.p12"
elif [[ -f "$HOME/Downloads/WAView-dev-signing.p12" ]]; then
    keystore="$HOME/Downloads/WAView-dev-signing.p12"
else
    keystore="${XDG_DATA_HOME:-$HOME/.local/share}/waview/debug.p12"
fi

if [[ ! -f "$keystore" ]]; then
    echo "Creating a local development signing key (for new installations only)."
    echo "To update a previously downloaded APK, use its original signing key instead."
    mkdir -p "$(dirname "$keystore")"
    (umask 077; keytool -genkeypair -keystore "$keystore" -storetype PKCS12 \
        -storepass android -keypass android -alias waview -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=WAView Development")
fi
echo "Signing with: $keystore"

# Stage the new package privately. Preserve any older successful build if a
# later compilation, signing or verification step fails.
mkdir -p build
work="$(mktemp -d "$PWD/build/.work.XXXXXX")"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex"

echo "[1/5] Compiling Android resources..."
"$tools_dir/aapt2" compile --dir android/res -o "$work/resources.zip"
"$tools_dir/aapt2" link -I "$platform" --manifest android/AndroidManifest.xml \
    -o "$work/unsigned.apk" "$work/resources.zip"
echo "[2/5] Compiling Java..."
mapfile -d '' sources < <(find android/src -name '*.java' -print0)
[[ "${#sources[@]}" -gt 0 ]] || { echo "No Java source files found." >&2; exit 1; }
"${compiler[@]}" -source 8 -target 8 -classpath "$platform" \
    -Xlint:-options -d "$work/classes" "${sources[@]}"
(cd "$work/classes" && zip -q -r "$work/classes.jar" .)
echo "[3/5] Converting Java bytecode to DEX..."
"$tools_dir/d8" --lib "$platform" --min-api 30 --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -0 "$work/unsigned.apk" classes*.dex)
echo "[4/5] Aligning and signing APK..."
"$tools_dir/zipalign" -f -p 4 "$work/unsigned.apk" "$work/aligned.apk"
"$tools_dir/apksigner" sign --ks "$keystore" --ks-key-alias waview \
    --ks-pass pass:android --key-pass pass:android --out "$work/WAView.apk" "$work/aligned.apk"
echo "[5/5] Verifying signed APK..."
"$tools_dir/apksigner" verify --verbose "$work/WAView.apk"
[[ -s "$work/WAView.apk" ]] || { echo "APK file missing or empty." >&2; exit 1; }
mv -f -- "$work/WAView.apk" build/WAView.apk
if [[ -f "$work/WAView.apk.idsig" ]]; then
    mv -f -- "$work/WAView.apk.idsig" build/WAView.apk.idsig
else
    rm -f -- build/WAView.apk.idsig
fi
echo "APK ready: $PWD/build/WAView.apk"
