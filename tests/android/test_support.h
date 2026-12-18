#pragma once

#include <cstdio>

namespace android_tests {

inline int& failure_count() {
  static int count = 0;
  return count;
}

}  // namespace android_tests

#define CHECK(condition)                                                           \
  do {                                                                             \
    if (!(condition)) {                                                            \
      std::printf("    FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);         \
      ++android_tests::failure_count();                                            \
    }                                                                              \
  } while (0)

using TestFunction = void (*)();
void RunTest(const char* name, TestFunction function);

void RunGuestMemoryTests();
void RunFaultHandlingTests();
void RunFiberTests();
void RunVulkanDeviceTests();
