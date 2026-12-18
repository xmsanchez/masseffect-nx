#!/usr/bin/env bash
# Build the swapchain test APK by hand (NDK + aapt2 + apksigner, no Gradle), install it on the connected device (pick
# one with ANDROID_SERIAL), run it and print its logcat verdict. The APK is uninstalled afterwards.
# Needs ANDROID_NDK_HOME, ANDROID_BUILD_TOOLS (build-tools dir) and ANDROID_PLATFORM_JAR (android.jar), adb, keytool.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
: "${ANDROID_NDK_HOME:?}" "${ANDROID_BUILD_TOOLS:?}" "${ANDROID_PLATFORM_JAR:?}"
adb="${ADB:-adb}"
out="$root/out/android-arm64/swapchain_test"
rm -rf "$out"; mkdir -p "$out/lib/arm64-v8a"
toolchain="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
glue="$ANDROID_NDK_HOME/sources/android/native_app_glue"

"$toolchain/aarch64-linux-android33-clang" -c -O1 -I"$glue" "$glue/android_native_app_glue.c" -o "$out/glue.o"
"$toolchain/aarch64-linux-android33-clang++" -std=c++20 -O1 -shared -static-libstdc++ -I"$glue" \
  "$here/swapchain_test.cpp" "$out/glue.o" -o "$out/lib/arm64-v8a/libswapchain_test.so" \
  -landroid -llog -lvulkan -Wl,-u,ANativeActivity_onCreate

"$ANDROID_BUILD_TOOLS/aapt2" link -o "$out/base.apk" -I "$ANDROID_PLATFORM_JAR" --manifest "$here/AndroidManifest.xml"
(cd "$out" && zip -q -r base.apk lib)
"$ANDROID_BUILD_TOOLS/zipalign" -f -p 4 "$out/base.apk" "$out/aligned.apk"
keystore="$out/debug.keystore"
keytool -genkeypair -keystore "$keystore" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 \
  -validity 30 -dname "CN=rex swapchain test" >/dev/null 2>&1
"$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$keystore" --ks-pass pass:android --key-pass pass:android \
  --out "$out/swapchain_test.apk" "$out/aligned.apk"

package=org.rexglue.swapchaintest
"$adb" uninstall $package >/dev/null 2>&1 || true
"$adb" install -r "$out/swapchain_test.apk" >/dev/null
"$adb" logcat -c
"$adb" shell input keyevent KEYCODE_WAKEUP
"$adb" shell wm dismiss-keyguard || true
"$adb" shell am start -n $package/android.app.NativeActivity >/dev/null
for _ in $(seq 1 60); do
  if "$adb" logcat -d -s RexSwapchain:I | grep -q "RESULT:"; then break; fi
  sleep 1
done
"$adb" logcat -d -s RexSwapchain:I | sed 's/^.*RexSwapchain: //'
"$adb" shell am force-stop $package || true
"$adb" uninstall $package >/dev/null 2>&1 || true
"$adb" logcat -d -s RexSwapchain:I | grep -q "RESULT: PASS"
