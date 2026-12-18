#!/usr/bin/env bash
# Configure and build the SDK (and, once codegen output exists, the app's libmain.so) for Android arm64-v8a.
# Usage: tools/android/build_native.sh [sdk|app] [Debug|Release]
#   EDITION=<id>   build the app of a staged edition (out/edition-<id>/app, made by tools/edition.sh <id> codegen)
#                  instead of the English tree app/; output in out/android-arm64/app-<id>-<config>.
#   JOBS=<n>       parallel compile jobs (default: all CPUs; the generated game code needs ~1 GB per job).
# Needs ANDROID_NDK_HOME (NDK r27+ recommended), cmake >= 3.25 and ninja.
set -euo pipefail

target="${1:-sdk}"
config="${2:-Release}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK directory}"
toolchain="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake"
[[ -f "$toolchain" ]] || { echo "missing $toolchain" >&2; exit 1; }

case "$target" in
  sdk) source_dir="$root/sdk" ;;
  app) source_dir="$root/app" ;;
  *) echo "target must be sdk or app" >&2; exit 2 ;;
esac
build_dir="$root/out/android-arm64/$target-$config"
if [[ -n "${EDITION:-}" && "$EDITION" != en ]]; then
  [[ "$target" == app ]] || { echo "EDITION only applies to the app target" >&2; exit 2; }
  source_dir="$root/out/edition-$EDITION/app"
  build_dir="$root/out/android-arm64/app-$EDITION-$config"
fi
if [[ "$target" == app && ! -f "$source_dir/generated/rexglue.cmake" ]]; then
  echo "missing $source_dir/generated/rexglue.cmake: run tools/codegen.sh (or tools/edition.sh <id> codegen) first" >&2
  exit 1
fi

cmake -S "$source_dir" -B "$build_dir" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$toolchain" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE="$config" \
  -DREXGLUE_ENABLE_TRACY=OFF -DREXGLUE_ENABLE_PERF_COUNTERS=OFF \
  ${EXTRA_CMAKE_ARGS:-}
cmake --build "$build_dir" ${JOBS:+-j "$JOBS"}
