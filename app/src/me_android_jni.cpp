/**
 * JNI entry points that the Android activity (org.rexglue.masseffect.MassEffectActivity) calls into libmain.so.
 * Only built for Android: see CMakeLists.txt.
 */

#include <jni.h>

#include <cstdint>

#include "native/me_native_system.h"

extern "C" uint64_t RexPerfPresentedFrames(void);  // sdk/src/ui/platform_perf_fallback.cpp
extern "C" int RexVulkanDriverState(void);          // sdk/src/ui/vulkan/vulkan_instance.cpp
extern "C" uint64_t RexPerfGeneratedFrames(void);  // sdk/src/ui/vulkan/frame_generation.cpp

extern "C" JNIEXPORT jlong JNICALL Java_org_rexglue_masseffect_MassEffectActivity_nativePresentedFrames(JNIEnv*,
                                                                                                       jclass) {
  return static_cast<jlong>(RexPerfPresentedFrames());
}

extern "C" JNIEXPORT jlong JNICALL Java_org_rexglue_masseffect_MassEffectActivity_nativeGpuBusyNanos(JNIEnv*, jclass) {
  return static_cast<jlong>(me::native::GpuBusyNanos());
}

// 0 not opened yet, 1 system driver, 2 custom driver (libadrenotools), 3 system driver after a custom one failed.
extern "C" JNIEXPORT jint JNICALL Java_org_rexglue_masseffect_MassEffectActivity_nativeVulkanDriverState(JNIEnv*,
                                                                                                         jclass) {
  return static_cast<jint>(RexVulkanDriverState());
}

// Frames made by frame generation (LSFG) that reached a present; 0 while it is off.
extern "C" JNIEXPORT jlong JNICALL Java_org_rexglue_masseffect_MassEffectActivity_nativeGeneratedFrames(JNIEnv*,
                                                                                                       jclass) {
  return static_cast<jlong>(RexPerfGeneratedFrames());
}
