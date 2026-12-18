// Small host-platform primitives the app's native code uses outside the SDK: a cheap monotonic tick counter for the
// profilers and a yield that lets another core's thread run. Horizon uses libnx; other platforms (Android) use the
// standard library. Do not read cntvct_el0 directly: it traps on Horizon (tools/edition.sh refuses it).
#pragma once

#include <cstdint>

#ifdef __SWITCH__
#include <switch.h>
#else
#include <sched.h>
#include <chrono>
#endif

namespace me::host {

// Monotonic ticks; divide by SystemTickFrequency() for seconds.
inline uint64_t SystemTick() {
#ifdef __SWITCH__
  return armGetSystemTick();  // mrs cntpct_el0
#else
  return uint64_t(std::chrono::steady_clock::now().time_since_epoch().count());
#endif
}

inline uint64_t SystemTickFrequency() {
#ifdef __SWITCH__
  return armGetSystemTickFreq();
#else
  using Period = std::chrono::steady_clock::period;
  return uint64_t(Period::den / Period::num);
#endif
}

// Gives the CPU away so a ready thread can run, also one queued on another core where the OS allows it.
inline void YieldToOtherThreads() {
#ifdef __SWITCH__
  svcSleepThread(YieldType_WithCoreMigration);  // a plain yield only hands over to threads queued on this core
#else
  sched_yield();
#endif
}

}  // namespace me::host
