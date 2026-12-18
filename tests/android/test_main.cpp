#include <cstdio>
#include <cstring>

#include "test_support.h"

void RunTest(const char* name, TestFunction function) {
  const int failures_before = android_tests::failure_count();
  function();
  std::printf("[%s] %s\n", android_tests::failure_count() == failures_before ? " ok " : "FAIL",
              name);
  std::fflush(stdout);
}

int main(int argc, char** argv) {
  const char* only = argc > 1 ? argv[1] : nullptr;
  if (!only || !std::strcmp(only, "memory")) RunGuestMemoryTests();
  if (!only || !std::strcmp(only, "fault")) RunFaultHandlingTests();
  if (!only || !std::strcmp(only, "fiber")) RunFiberTests();
  if (!only || !std::strcmp(only, "vulkan")) RunVulkanDeviceTests();
  std::printf("%d failure(s)\n", android_tests::failure_count());
  return android_tests::failure_count() == 0 ? 0 : 1;
}
