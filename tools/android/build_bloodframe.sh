#!/usr/bin/env bash
# Builds libbloodframe.so (LSFG frame generation, sdk/thirdparty/bloodframe) for Android arm64-v8a.
# It is a separate CMake project with its own flags (exceptions, RTTI, hidden symbols); the game dlopens it
# only when frame generation is on (sdk/src/ui/vulkan/frame_generation.cpp). Gradle packages it if present.
# Usage: tools/android/build_bloodframe.sh
# Needs ANDROID_NDK_HOME (NDK r27+), cmake >= 3.18 and ninja.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK directory}"
toolchain="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake"
[[ -f "$toolchain" ]] || { echo "missing $toolchain" >&2; exit 1; }
llvm="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"

source_dir="$root/sdk/thirdparty/bloodframe/android"
build_dir="$root/out/android-arm64/bloodframe-Release"
out_dir="$root/sdk/out/android-arm64/bloodframe"

cmake -S "$source_dir" -B "$build_dir" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$toolchain" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF
cmake --build "$build_dir" --target bloodframe ${JOBS:+-j "$JOBS"}

mkdir -p "$out_dir"
"$llvm/bin/llvm-strip" --strip-debug -o "$out_dir/libbloodframe.so" "$build_dir/libbloodframe.so"
exported=$("$llvm/bin/llvm-nm" -D --defined-only "$out_dir/libbloodframe.so" | awk '{print $3}' | grep -v '^_' | tr '\n' ' ')
echo "built $out_dir/libbloodframe.so (exports: $exported)"
