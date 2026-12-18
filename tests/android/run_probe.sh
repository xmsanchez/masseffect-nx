#!/usr/bin/env bash
# Build the headless Vulkan capability probe with the NDK, push it and run it on the connected device.
# Usage: tests/android/run_probe.sh     (needs ANDROID_NDK_HOME, adb and the fetched third-party sources)
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK directory}"
adb="${ADB:-adb}"
out="$root/out/android-arm64/probe"
mkdir -p "$out"

"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang++" \
  -std=c++20 -O1 -static-libstdc++ -I"$root/sdk/thirdparty/vulkan-headers/include" \
  "$root/tests/android/vulkan_probe.cpp" -o "$out/vulkan_probe"
"$adb" push "$out/vulkan_probe" /data/local/tmp/vulkan_probe >/dev/null
"$adb" shell /data/local/tmp/vulkan_probe
