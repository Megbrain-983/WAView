#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source ./sdk-env.sh

setup=0
release=0
for option in "$@"; do
    case "$option" in
        --setup) setup=1 ;;
        --release) release=1 ;;
        -h|--help)
            printf 'Usage: bash build.sh [--setup] [--release]\n'
            exit 0 ;;
        *) echo "Unknown option: $option" >&2; exit 2 ;;
    esac
done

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

output="$PWD/build"
if (( release )); then
    : "${WAVIEW_RELEASE_KEYSTORE:?Set WAVIEW_RELEASE_KEYSTORE to the production keystore path.}"
    : "${WAVIEW_RELEASE_STORE_PASSWORD:?Set WAVIEW_RELEASE_STORE_PASSWORD.}"
    [[ -f "$WAVIEW_RELEASE_KEYSTORE" ]] || { echo "Production keystore not found." >&2; exit 1; }
    output="$PWD/build/release"
    signing=(--ks "$WAVIEW_RELEASE_KEYSTORE" --ks-key-alias waview
        --ks-pass env:WAVIEW_RELEASE_STORE_PASSWORD
        --lineage signing/waview.lineage --rotation-min-sdk-version 28
        --v1-signing-enabled false --v2-signing-enabled false --v4-signing-enabled false)
    if [[ -n "${WAVIEW_RELEASE_KEY_PASSWORD:-}" ]]; then
        signing+=(--key-pass env:WAVIEW_RELEASE_KEY_PASSWORD)
    fi
else
    keystore="${WAVIEW_KEYSTORE:-${XDG_DATA_HOME:-$HOME/.local/share}/waview/debug.p12}"
    if [[ ! -f "$keystore" ]]; then
        [[ -z "${WAVIEW_KEYSTORE:-}" ]] || { echo "Development keystore not found." >&2; exit 1; }
        echo "Creating a local development signing key."
        mkdir -p "$(dirname "$keystore")"
        (umask 077; keytool -genkeypair -keystore "$keystore" -storetype PKCS12 \
            -storepass android -keypass android -alias waview -keyalg RSA -keysize 2048 \
            -validity 10000 -dname "CN=WAView Development")
    fi
    signing=(--ks "$keystore" --ks-key-alias waview --ks-pass pass:android --key-pass pass:android)
fi

# Stage the new package privately. Preserve any older successful build if a
# later compilation, signing or verification step fails.
mkdir -p "$output"
work="$(mktemp -d "$output/.work.XXXXXX")"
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
"$tools_dir/apksigner" sign "${signing[@]}" --out "$work/WAView.apk" "$work/aligned.apk"
echo "[5/5] Verifying signed APK..."
if (( release )); then
    bash ./verify-release.sh "$work/WAView.apk"
else
    "$tools_dir/apksigner" verify --verbose "$work/WAView.apk"
fi
mv -f -- "$work/WAView.apk" "$output/WAView.apk"
if [[ -f "$work/WAView.apk.idsig" ]]; then
    mv -f -- "$work/WAView.apk.idsig" "$output/WAView.apk.idsig"
else
    rm -f -- "$output/WAView.apk.idsig"
fi
echo "APK ready: $output/WAView.apk"
