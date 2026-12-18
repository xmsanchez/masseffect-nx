#!/usr/bin/env bash
# Builds the host code generator (tools/build_host.sh) with the Android NDK's clang and its host libc++, for machines
# whose own clang/libstdc++ are too old for the SDK (C++23: std::byteswap, ...), e.g. Ubuntu 22.04, without sudo.
#
#   tools/android/build_host_ndk.sh [--configure]
#
# Uses: the NDK's clang (ANDROID_NDK_HOME), CMake/ninja from the Android SDK (ANDROID_SDK_CMAKE, default 3.31.6), and
# x11-xcb / wayland-client headers. Missing headers are downloaded with `apt-get download` (no root) and unpacked
# into out/hostdeps/. The NDK's host libc++ uses the std::__1 ABI, but its headers ship an Android __config_site
# (std::__ndk1); a copy with the host namespace goes first in the include path.
#
# The NDK's host libc++.so bundles libc++abi *and* LLVM's libunwind. glibc's pthread_exit always unwinds with
# libgcc_s, which then calls the bundled personality routine; that one calls the bundled _Unwind_* on libgcc's
# context and jumps to garbage (rexglue crashed with SIGSEGV in a worker thread right after codegen). So the
# script relinks libc++.so.1 from the NDK's libc++.a without the unwinder objects, against libgcc_s, as Linux
# distributions ship libc++.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk/29.0.14206865}"
LLVM="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
CMAKE_BIN="${ANDROID_SDK_CMAKE:-$HOME/Android/Sdk/cmake/3.31.6}/bin"
DEPS="$ROOT/out/hostdeps"
LIBCXX_NDK_LIB="$LLVM/lib/x86_64-unknown-linux-gnu"
LIBCXX_LIB="$DEPS/libcxx-host"
LIBCXX_INC="$LLVM/sysroot/usr/include/c++/v1"

[[ -x "$LLVM/bin/clang++" ]] || { echo "error: no NDK clang at $LLVM (set ANDROID_NDK_HOME)" >&2; exit 1; }
[[ -x "$CMAKE_BIN/cmake" && -x "$CMAKE_BIN/ninja" ]] || { echo "error: no cmake/ninja in $CMAKE_BIN (set ANDROID_SDK_CMAKE)" >&2; exit 1; }

provide_linux_window_headers() {
  local pc="$DEPS/root/usr/lib/x86_64-linux-gnu/pkgconfig"
  if ! pkg-config --exists x11-xcb wayland-client 2>/dev/null; then
    if [[ ! -f "$pc/x11-xcb.pc" || ! -f "$pc/wayland-client.pc" ]]; then
      echo "== downloading x11-xcb / wayland headers into $DEPS (no root)"
      mkdir -p "$DEPS/debs"
      (cd "$DEPS/debs" && apt-get download libx11-xcb-dev libwayland-dev libwayland-client0 libwayland-cursor0 \
         libwayland-server0 libwayland-bin)
      for deb in "$DEPS"/debs/*.deb; do dpkg-deb -x "$deb" "$DEPS/root"; done
      sed -i "s#^prefix=/usr\$#prefix=$DEPS/root/usr#" "$pc"/*.pc
      ln -sfn /usr/lib/x86_64-linux-gnu/libX11-xcb.so.1 "$DEPS/root/usr/lib/x86_64-linux-gnu/libX11-xcb.so"
    fi
    export PKG_CONFIG_PATH="$pc${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}"
  fi
}

provide_host_libcxx_config() {
  mkdir -p "$DEPS/libcxx-config"
  sed 's/^#define _LIBCPP_ABI_NAMESPACE __ndk1$/#define _LIBCPP_ABI_NAMESPACE __1/' "$LIBCXX_INC/__config_site" \
    > "$DEPS/libcxx-config/__config_site"
}

provide_host_libcxx_without_llvm_unwinder() {
  [[ -f "$LIBCXX_LIB/libc++.so.1" && "$LIBCXX_LIB/libc++.so.1" -nt "$LIBCXX_NDK_LIB/libc++.a" ]] && return 0
  echo "== relinking libc++.so.1 against libgcc_s into $LIBCXX_LIB"
  rm -rf "$LIBCXX_LIB" && mkdir -p "$LIBCXX_LIB/obj"
  (cd "$LIBCXX_LIB/obj" && "$LLVM/bin/llvm-ar" x "$LIBCXX_NDK_LIB/libc++.a" && rm -f libunwind.cpp.o Unwind*.o)
  "$LLVM/bin/clang++" -shared -nostdlib++ -fuse-ld=lld -Wl,-soname,libc++.so.1 -o "$LIBCXX_LIB/libc++.so.1" \
    "$LIBCXX_LIB"/obj/*.o -lgcc_s -lpthread -ldl -lm -lrt
  ln -sfn libc++.so.1 "$LIBCXX_LIB/libc++.so"
  rm -rf "$LIBCXX_LIB/obj"
}

provide_linux_window_headers
provide_host_libcxx_config
provide_host_libcxx_without_llvm_unwinder

export PATH="$CMAKE_BIN:$PATH"
export CC="$LLVM/bin/clang" CXX="$LLVM/bin/clang++"
export CXXFLAGS="-nostdinc++ -isystem $DEPS/libcxx-config -isystem $LIBCXX_INC ${CXXFLAGS:-}"
export LDFLAGS="-nostdlib++ -L$LIBCXX_LIB -Wl,-rpath,$LIBCXX_LIB -lc++ -lgcc_s ${LDFLAGS:-}"
# CMake reads CXXFLAGS/LDFLAGS only on the first configure: a build folder from another compiler must go.
BUILD_DIR="${BUILD_DIR:-$ROOT/sdk/out/build/host}"
if [[ -f "$BUILD_DIR/CMakeCache.txt" ]] && ! grep -q "CMAKE_CXX_COMPILER:.*=$CXX\$" "$BUILD_DIR/CMakeCache.txt"; then
  echo "== $BUILD_DIR was configured with another compiler: removing it"; rm -rf "$BUILD_DIR"
fi
if [[ -f "$BUILD_DIR/CMakeCache.txt" ]] && ! grep -q 'libcxx-host' "$BUILD_DIR/CMakeCache.txt"; then
  echo "== $BUILD_DIR was configured without the host libc++ flags: removing it"; rm -rf "$BUILD_DIR"
fi
export BUILD_DIR
exec "$ROOT/tools/build_host.sh" "$@"
