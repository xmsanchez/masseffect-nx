#!/usr/bin/env bash
# Build the Android platform-layer tests with the NDK, push them to the connected device and run them.
# Usage: tests/android/run_on_device.sh [memory|fault|fiber]    (needs ANDROID_NDK_HOME, adb, ninja)
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK directory}"
adb="${ADB:-adb}"
build="$root/out/android-arm64/tests"

cmake -S "$root/tests/android" -B "$build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Debug
cmake --build "$build" --target rex_android_tests

remote=/data/local/tmp/rex_android_tests
"$adb" shell "mkdir -p $remote"
"$adb" push "$build/rex_android_tests" "$remote/" >/dev/null
find "$root/sdk/out/android-arm64" "$build" -maxdepth 1 -name '*.so' -exec "$adb" push {} "$remote/" \; >/dev/null
"$adb" push "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$remote/" >/dev/null
"$adb" shell "cd $remote && LD_LIBRARY_PATH=$remote ./rex_android_tests ${1:-}"
