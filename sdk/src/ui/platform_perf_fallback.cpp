/**
 * Non-Switch stand-ins for the Horizon-only profiler and log-folder API (switch_perf.cpp, switch_crash_hooks.c,
 * switch_input_driver.cpp) that title code shared with the Switch build calls: the frame/hitch counters, report
 * labels and thread-role notes do nothing, and the log folder is a writable per-app directory.
 */

#include <atomic>
#include <cstdint>
#include <string>

#include <rex/cvar.h>
#include <rex/platform.h>

#if REX_PLATFORM_ANDROID
#include <SDL3/SDL_system.h>
#endif

// Read by title code for button glyphs and confirm/back mapping (on Switch it lives in switch_input_driver.cpp).
REXCVAR_DEFINE_BOOL(input_xbox_layout, false, "Input",
                    "Face buttons by position, as on an Xbox pad (the bottom button acts as A). "
                    "false = by letter: A accepts and B goes back");

namespace {

std::string ComputeLogDir() {
#if REX_PLATFORM_ANDROID
  // App-private internal storage (no permission needed). Milestone 4 replaces this with the configurable base dir.
  if (const char* internal = SDL_GetAndroidInternalStoragePath()) {
    return std::string(internal) + "/";
  }
#endif
  return "./";
}

}  // namespace

extern "C" {

// Ends in '/'; computed once, like the Switch version (its fault handler reads it without allocating).
const char* RexSwitchLogDir(void) {
  static const std::string log_dir = ComputeLogDir();
  return log_dir.c_str();
}

namespace {
// Id 0 is counted once per presented guest frame (TargetsVulkan::Present). The Android FPS overlay polls it.
std::atomic<uint64_t> g_presented_frames{0};
}  // namespace

void RexSwitchPerfCount(unsigned id) {
  if (id == 0) {
    g_presented_frames.fetch_add(1, std::memory_order_relaxed);
  }
}

uint64_t RexPerfPresentedFrames(void) {
  return g_presented_frames.load(std::memory_order_relaxed);
}

void RexSwitchPerfHitch(uint64_t start, uint64_t end) {
  (void)start;
  (void)end;
}

void RexSwitchPerfExclusiveCore(int core) {
  (void)core;
}

void RexSwitchPerfSetLabel(const char* label) {
  (void)label;
}

uint32_t RexSwitchPerfReportIndex(void) {
  return 0;
}

void RexSwitchPerfNoteThreadRole(unsigned role) {
  (void)role;
}

}  // extern "C"
