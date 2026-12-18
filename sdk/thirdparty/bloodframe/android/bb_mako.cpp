// rexglue: stub of Bloodframe's experimental MAKO-FG backend. The real android/bb_mako.cpp and the mako/
// directory are not vendored: they need a host glslangValidator at build time and run a CC BY-NC 4.0 model,
// and the game only uses the LSFG backend (bb_lsfg_init). bb_lsfg_init_v2 with the MAKO backend fails cleanly.
#include "bb_mako.hpp"

#include <unistd.h>

#include <stdexcept>

namespace BbMako {
LSFG::BackendDiagnostics initialize(const BbLsfgConfig&, const char*, BbLsfgInfo*) {
    throw std::runtime_error("the MAKO-FG backend is not built into this libbloodframe.so");
}
int create(AHardwareBuffer*, AHardwareBuffer*, AHardwareBuffer* const*, uint32_t, uint32_t, uint32_t, int32_t) {
    return -1;
}
void present(int, int input_fd, uint32_t, BbLsfgPresent*) {
    if (input_fd >= 0) close(input_fd);
}
bool syncFd() { return false; }
bool half() { return false; }
std::string reason() { return "MAKO-FG is not built"; }
bool wait(int, uint64_t) { return false; }
void destroy(int) {}
void shutdown() {}
}  // namespace BbMako
