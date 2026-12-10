#!/usr/bin/env bash
# Shared SDK paths; source from build.sh/setup-sdk.sh.
sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
platform="${WAVIEW_ANDROID_JAR:-$sdk_root/platforms/android-35/android.jar}"
tools_dir="${WAVIEW_BUILD_TOOLS:-$sdk_root/build-tools/35.0.0}"

sdk_ready() {
    [[ -s "$platform" && -d "$tools_dir" ]] || return 1
    local tool
    for tool in aapt2 d8 zipalign apksigner; do
        [[ -x "$tools_dir/$tool" ]] || return 1
    done
}
