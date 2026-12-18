# On-device tests of the Android platform layer (Milestone 2: guest memory, fault handling, fibers).
# Built with the NDK and run through adb: see run_on_device.sh and tests/README.md.
cmake_minimum_required(VERSION 3.25)
project(rex_android_tests LANGUAGES C CXX ASM)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(REXGLUE_ENABLE_TRACY OFF CACHE BOOL "" FORCE)
set(REXGLUE_ENABLE_PERF_COUNTERS OFF CACHE BOOL "" FORCE)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../sdk" rexglue-sdk)

add_executable(rex_android_tests
    test_main.cpp
    test_guest_memory.cpp
    test_fault_handling.cpp
    test_fibers.cpp
    test_vulkan_device.cpp)
target_link_libraries(rex_android_tests PRIVATE rex::runtime)
target_compile_options(rex_android_tests PRIVATE -O1 -g)
target_include_directories(rex_android_tests PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../sdk/thirdparty/renderdoc")
