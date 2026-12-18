# Android Port – Design, Audit & Tracking

Target: `arm64-v8a`, Android NDK (Clang), CMake, Vulkan.

**Target devices: the Retroid Pocket G2 (Adreno 740) and other Adreno devices.** Mali and other GPUs without BC texture support are out of scope; the Pixel 9 Pro is no longer a test target (decided 2026-12-17). Earlier Pixel results below are kept for the record.

Status legend: `[ ]` todo, `[~]` in progress, `[x]` done.

**Current phase:** Milestone 3 done on Adreno 740, SDK presenter included (Turnip pending). Mali is out of scope (Decision 8). Game code generated from the user's European `.iso` (0.0.0.5 executable, `ru` edition path) and **`libmain.so` builds and links for Android** (2026-12-17). A skeleton APK (`android-project/`) runs on the Retroid: with the game folder on the SD card it now starts from its icon and **renders the title screen** (2026-12-17); next: the overexposure defect, `masseffect.toml` for Android, input.

## 0. Untouched vs. ported

| Stays untouched | Abstracted / ported |
|---|---|
| Recompiled C++ codegen (PPC → AArch64) | Horizon/libnx platform layer in `sdk/` and `app/` |
| `app/` game hooks (Scaleform UI, EDRAM, patches) | `mesa-switch` NVK hooks → standard Android Vulkan |
| Offline shader pipeline (`masseffect_shaders.mesp`, `shaders/`) | `sdmc:/switch/masseffect-nx/` paths |

## 1. Repo facts

- `app/generated/` contains only `rexglue.cmake`. Recompiled code is **not** in the repo; it is produced by `tools/codegen.sh` on a PC (~50 MB `.text`).
- No root `CMakeLists.txt`; entry points are `sdk/CMakeLists.txt` and `app/CMakeLists.txt`.
- Third-party deps (SDL3, FFmpeg, fmt, …) are fetched by `tools/fetch_thirdparty.py`; `sdk/thirdparty/` holds only fork-modified files.
- Switch builds use GCC (devkitA64); all other platforms require Clang ≥ 18 (NDK Clang is fine).
- Required float flags to keep: `-ffp-contract=off -fno-strict-aliasing` (app), `-ffp-model=strict` (SDK, Clang).

## 2. SDK platform abstraction (ReXGlue)

Platform detection: `sdk/include/rex/platform.h:27-44`. `__SWITCH__` sets `REX_PLATFORM_SWITCH` **and** `REX_PLATFORM_LINUX`, so the `*_posix.cpp` files already compile on Switch. `__ANDROID__` sets `REX_PLATFORM_ANDROID` + `REX_PLATFORM_LINUX`, but **no build path sets it** (no Android toolchain, preset, or CMake branch).

### Already Android-aware (inherited from Xenia, untested here)
- `core/memory_posix.cpp` (ASharedMemory / ashmem, `:48-100`, `:434-492`), `core/mapped_memory_posix.cpp:124`, `memory/utils.h:53`
- `core/threading_posix.cpp` (~17 `#if REX_PLATFORM_ANDROID` blocks), `include/rex/thread.h:38`
- Vulkan Android surface path: `ui/vulkan/vulkan_presenter.cpp:1157-1169`, `vulkan_instance.cpp`, `ui/vulkan/api.h`, `functions/instance_khr_android_surface.inc`
- `windowed_app.h:27-29` defines `XE_UI_WINDOWED_APPS_IN_LIBRARY` on Android (app built as a library)

### Reusable generic backends
- Audio: `audio/sdl/*` (SDL3, F32); XMA decode is generic (FFmpeg libavcodec/libavutil)
- Input: `input/sdl/sdl_input_driver.cpp` (SDL3 Gamepad); `input/mnk/`, `input/nop/`
- Window: `ui/window_sdl.cpp`, `windowed_app_context_sdl.cpp`, `windowed_app_main_sdl.cpp`, `sdl_virtual_key.cpp`
- Faults/fibers: `exception_handler_posix.cpp` (SIGILL/SIGSEGV/SIGBUS), `seh_posix.cpp`, `fiber_posix.cpp` (uses `ucontext` – **not in bionic**)
- Others: `dynlib_posix.cpp`, `socket_posix.cpp`, `filesystem_posix.cpp`, kernel/system/filesystem devices, Vulkan backend

> **SDL version:** the SDK vendors **SDL3** (not SDL2). Recommendation: use SDL3 (already integrated, Android-capable) rather than adding SDL2.

### Gaps for Android
- No Android branch in `sdk/CMakeLists.txt:145-178` (would fall into the generic Linux branch).
- `ui/CMakeLists.txt:158-171` links `x11-xcb`/`wayland-client` on UNIX → needs an Android branch.
- `thirdparty/CMakeLists.txt`: SDL3 config for Android (X11/Wayland/ALSA/Pulse off); FFmpeg needs `config_android_aarch64.h` (based on `config_linux_aarch64.h`, as `config_switch_aarch64.h` does).
- `vulkan_presenter.cpp:38` includes `<rex/ui/surface_android.h>` which **does not exist** → presenter won't compile. No `ANativeWindow` branch at `window_sdl.cpp:376-420`.
- `gpu_plugin_loader.cpp:57-93`: Switch links `rexgpu-xenos` statically; other platforms `dlopen` it. Decide static vs. shared for Android.
- `rexruntime` is STATIC on Switch, SHARED elsewhere (`src/system/CMakeLists.txt:60-66`).

## 3. Switch/libnx inventory (≈53 files)

Files marked **drop** have no Android equivalent needed.

### Memory
- `sdk/src/core/guest_memory_switch.{cpp,h}` (1195/222) – virtmem reservation, `svcMapProcessCodeMemory`, code aliases, fault-in (`RexGmFaultIn`), ~3.2 GB limit. **Replace with POSIX `memory_posix.cpp`.**
- `memory_switch.cpp`, `mapped_memory_switch.cpp`, `dynlib_switch.cpp`, `switch_libc_supplement.c` – replace/drop.
- `sdk/src/system/xmemory.cpp` – builds guest map (heaps `0x00000000`, `0x40000000`, `0x80000000`, `0x90000000`, mirrors `0xA0000000/0xC0000000/0xE0000000`), reserves `0x120000000`; `virtual_membase_ = mapping_base_`, `physical_membase_ = mapping_base_ + 0x100000000` (`:313-314`). Non-Switch mmap path at `:475`. No libnx calls (generic).
- App: `me_heap_report.{cpp,h}` (`svcGetInfo`, `__libnx_initheap`), `me_packaged.cpp` (`envGetHeapOverrideAddr`, `svcSetHeapSize`), `masseffect_native_textures_pool.*`, `me_ring_partition.h` (`__SWITCH__` branches).

### Exceptions / fibers
- `exception_handler_switch.cpp` (1146, asm `__libnx_exception_entry`, emulates faulting loads/stores via shadow alias, writes `sdmc:/switch/rex_crash.log`), `seh_switch.cpp`, `resume_ctx.h` (x9–x28 + NEON save/restore), `fiber_switch.cpp`, `ui/switch_crash_hooks.c`, `ui/switch_elf_stubs.c` → **replace with POSIX** (signals + `mprotect`).
- Switch runs with codegen `generate_exception_handlers` **off** (faults in SEH scopes fatal); POSIX uses signal SEH. Decision needed for Android (M2).

### Threading / clock
- `threading_switch.{cpp,h}`, `log_nonblocking.cpp`, `filesystem/devices/block_cache.cpp`, `clock_posix.cpp` (`<switch/arm/counter.h>`), `core/rex_decode.h` (`<switch.h>`), `include/rex/sys_counters.h`, `ppc/indirect_dispatch.h`, `ui/switch_thread_snapshot.h`
- App: `masseffect_deferred_recording.cpp`, `me_pgo.cpp`, `me_usb_files.cpp`, `me_physx.cpp`, `me_d3d_trace.cpp`, `me_script_prof.cpp`, `me_hot_guest.cpp`

### Applet / lifecycle (replace with SDL app lifecycle + Android activity)
- `ui/windowed_app_context_switch.cpp`, `windowed_app_main_switch.cpp`, `runtime_switch.cpp`, `rex_app.cpp` (`__libnx_exit`), `app/src/main.cpp` (NRO path), `me_packaged.{h,cpp}` (NSP/NRO, romfs)

### Perf / system services – **drop**
- `ui/switch_perf.cpp` (1725), `switch_apm.*`, `switch_sysclk.*`, `switch_saltynx.*`, `logging.cpp` (`socketInitializeDefault` branches)

### Window / GPU
- `ui/window_switch.cpp`, `include/rex/ui/window_switch.h`, `surface_switch.h`, `vulkan_presenter.cpp` (`nwindow*`), `switch_perf.cpp` `__wrap_nwindow*`; `mesa/` NVK patch (**not used on Android**)

### Audio – replace with `audio/sdl/*`
- `audio/switch/switch_audio_system.cpp` + header (audout)

### Input – replace with `input/sdl/*`
- `input/switch/switch_input_driver.cpp` (pad/hid/touch/vibration; reads `route.tsv`), touch handling documented in `docs/touchscreen.md` (not yet reviewed)

### Filesystem / paths
- libnx fs: `filesystem/devices/host_path_listed_switch.cpp`, `me_usb_files.cpp` (also `usbComms*` – drop)
- Hardcoded `sdmc:/switch/masseffect-nx/...`: `host_path_index.cpp`, `core/filesystem_posix.cpp`, `app/src/masseffect_app.h`, `main.cpp`, `me_packaged.*`, `me_pgo.cpp`, `me_shader_dump.cpp`, `switch_input_driver.cpp`, `switch_crash_hooks.c`, `exception_handler_switch.cpp`
- `romfs:` use: `system/runtime.cpp`, `xam/content_manager.cpp`, `me_packaged.cpp`, `masseffect_pipelines_cold_{cvars,members}.inc`
- Pipeline cache / shader lib use `rex::filesystem::GetExecutableFolder()` → needs a writable/base-dir decision

### Build glue (Switch-only)
- `sdk/cmake/rexglue_switch.cmake`, `tools/switch/cmake/switch-devkitA64.cmake`, `sdk/switch_compat/` (`endian.h`, `netinet/ip.h`), Switch branches in `sdk/CMakeLists.txt`, `src/{core,ui,audio,input}/CMakeLists.txt`, `thirdparty/CMakeLists.txt`, `app/CMakeLists.txt:148-196` (LTO, PGO, `function_order.ld`, NRO)
- Switch flags to NOT carry over: `-mtp=soft -ftls-model=local-exec -mtune=cortex-a57 -D__SWITCH__ -DNX`, `--allow-multiple-definition`, `--wrap` libnx hooks, `--whole-archive` NVK link, glslang `set(UNIX 1)` hack, `IMGUI_DISABLE_DEFAULT_SHELL_FUNCTIONS`
- `editions/ru/overlay/...` has Switch-specific overlays of several app files (keep in sync)

## 4. Codegen / AArch64 assumptions

- Generated functions: `void f(PPCContext&, uint8_t* base)` (`include/rex/ppc/func.h`); guest memory = `base + guest_address`. No host register pinning, no x18/TLS use → **generic AArch64, not Switch-specific.**
- SIMD via simde + `arm_neon.h`; FPSCR via `fpcr` mrs/msr (`platform/fpscr.h:54-78`); `fcvtzs` in `diet_ops.h`. All generic.
- Switch-specific asm (isolated): `resume_ctx.h`, `exception_handler_switch.cpp`, `fiber_switch.cpp`. Never read `cntvct_el0` is a Horizon-only caveat.
- Open check: physical-view `+0x1000` per-access offset (`docs/platform-notes.md:73-78`, `REX_PHYS_HOST_OFFSET`) – confirm `memory_posix.cpp` handles it for Android.

## 5. Vulkan audit

Two layers: SDK UI layer (`sdk/src/ui/vulkan/*`: instance, device, presenter) and the **native renderer** (`app/src/native/masseffect/*`, wired from `me_native_system.cpp:810-816`) that does the actual drawing.

- **Loader:** Switch statically links NVK (no volk). Others `dlopen(libvulkan.so)` (`dynlib.h:65`, `vulkan_instance.cpp:97-103`); all other symbols via `vkGet{Instance,Device}ProcAddr` and `.inc` lists.
- **Instance:** requests API 1.3 (falls back to 1.0); all extensions optional; `VK_KHR_android_surface` handled.
- **Swapchain:** RGBA8 preferred on Android/Switch (`:1700-1707`); present modes IMMEDIATE→MAILBOX→FIFO_RELAXED→FIFO; binary semaphores/fences only; Switch-only: `nwindow*` wrappers, dequeue retry, 3-image clamp, un-clamped extent.
- **Device hard rejects (SDK):** `independentBlend`, `fragmentStoresAndAtomics`, `vertexPipelineStoresAndAtomics`, `geometryShader` (cvar `vulkan_require_geometry_shader`), `fillModeNonSolid`, graphics+compute+present queue family.
- **Native renderer hard requirements** (`masseffect_native_draws.cpp:8804-8827`; else "nothing is drawn"): `shaderInt64`, `bufferDeviceAddress`, `runtimeDescriptorArray`, `shaderSampledImageArrayDynamicIndexing`, `descriptorBindingPartiallyBound`, `…SampledImageUpdateAfterBind`, `…UpdateUnusedWhilePending`, `vkGetDescriptorSetLayoutSupport`. Feature structs 1.2/1.3 are only filled if device API ≥ 1.2.
- **Optional:** EDS1/EDS2 (needs 1.3, `:13800-13835`), EDS3 (color blend enable/equation/write mask), `VK_EXT_memory_budget`, `samplerMirrorClampToEdge`, `depthClamp`, pipeline-statistics/occlusion-precise queries, D24S8 vs D32S8, A2B10G10R10 storage.
- **Not used:** timeline semaphores, sync2, transform feedback, depth-clip-enable, rasterization-order attachment access, shader object. Render passes + classic barriers (`dynamicRendering` enabled but passes used).
- **Layout:** 5–6 bound descriptor sets (4 update-after-bind heaps with 4096/16/64/512 capacities, halved until `vkGetDescriptorSetLayoutSupport` passes; set 4 = 3 dynamic UBOs; optional set 5 combined image+sampler) + 24-byte push constants (3×u64 buffer addresses).
- **Shaders:** DXC `vulkan1.2`, `ps_6_6/vs_6_6`, `-fvk-use-dx-layout`, scalar block layout; `vk::RawBufferLoad` (Int64 + PhysicalStorageBuffer64); unbounded texture/sampler arrays; one spec constant `g_SpecConstants`; hand-written GLSL 450 (gl_FragDepth, gl_SampleID, storage images). `.mesp` loader (`masseffect_shader_library.cpp`) is GPU-agnostic (XXH3 lookup, lazy SPIR-V).
- **Formats:** BC1–BC5 used unconditionally; `textureCompressionBC` never enabled/checked.
- **Memory:** upload 3×64 MB host-visible (persistently mapped, device-address), 4 MB shared constants, texture slab pool (relies on NVK offset-binding/64 KiB rounding; disable with `masseffect_native_textures_pool=false`), texture cache cap 128 MB (`masseffect.toml:255`), coherency checked at runtime.
- **NVK couplings:** weak `nvk_switch_set4/draw`, `vk_switch_preload_pipeline` (null-safe off NVK, `draws.cpp:392-446`); env `NVK_SWITCH_STAGE_CACHE`, `MESA_SHADER_CACHE_DISABLE` (`masseffect_app.h:134,141`); timestamp scale `1.627` hardcoded (diagnostic only).

### Adreno / Turnip risk table
(Driver-capability statements are from general knowledge and must be verified on target hardware.)

| # | Risk | Severity | Mitigation |
|---|---|---|---|
| 1 | Device API < 1.2 → 1.2 feature block skipped → renderer refuses to draw | High | Policy: require ≥ 1.2 (prefer 1.3); optionally add extension-based path |
| 2 | `maxBoundDescriptorSets` < 5 (some Adreno report 4) vs 5–6 sets | High | Merge sets (e.g. fold set 4 UBOs / set 5) – touches layout + shaders; Turnip believed OK |
| 3 | No Android surface/window class (`surface_android.h` missing) | High | M3 |
| 4 | BC1–BC5 without feature check | Medium | Enable + check `textureCompressionBC`; transcode fallback |
| 5 | Update-after-bind/partially-bound/BDA/Int64 coverage on Adreno 6xx / older drivers | Medium | Startup probe + clear error; target modern drivers first |
| 6 | Memory budget (≈192 MB upload + caches) vs Android GPU memory limits | Medium | Tune cvars; test on 6–8 GB devices |
| 7 | `geometryShader` / `fillModeNonSolid` required by SDK | Low | Relax cvar (native path draws no GS) |
| 8 | EDS3, custom border color, robustness2 | Low | Optional / SDK path unused |
| 9 | Texture pool NVK assumptions | Low | Standard Vulkan; can disable |

## 6. Guest address space (Milestone 2 notes)

- Model: `memory_posix.cpp` (`mmap` + `MAP_FIXED_NOREPLACE`, `shm_open`/ashmem for physical aliases).
- Total reservation `0x120000000` (≈ 4.5 GB). Needs `MAP_NORESERVE`, check `RLIMIT_AS`, 39- vs 48-bit VA kernels.
- The brief asks to reserve `0x80000000+` early to beat ASLR. In this SDK the guest base is **host-chosen** (`mapping_base_`, `xmemory.cpp:313`) and codegen uses `base + addr`, so a fixed host address is probably unnecessary. Decide in M2 (default: let the kernel pick; reserve very early from `JNI_OnLoad`/before large allocations).
- Fault handling: real `mprotect` + SIGSEGV is available, unlike Horizon. `sigaltstack` needed. `fiber_posix.cpp` uses `ucontext` (absent in bionic) → likely port `fiber_switch.cpp` asm or use a boost-style context switch.

## 7. Roadmap

### Milestone 1 – CMake & toolchain decoupling  `[x]` SDK builds for Android arm64 (app not attempted yet)
Verified with NDK r29 (Clang 21), CMake 3.31.6 + Ninja, `android-33`, Debug: `tools/android/build_native.sh sdk Debug` (or the `android-arm64-debug` preset) configures and links `librexruntimed.so`, `librexgpu-xenosd.so`, `libSDL3d.so`, FFmpeg (`libavcodec`/`libavutil` with NEON) and the rest. All `aarch64` ELF. Nothing has been run on a device, and the Switch build was not rebuilt (my changes keep its code paths, checked by reading only).

Build setup done:
- [x] `sdk/CMakeLists.txt`: `REXGLUE_PLATFORM_ANDROID` from NDK's `ANDROID`; `REX_PLATFORM=android-arm64` (arm64 only); host tools skipped; install/export rules skipped on Android (they need the host `rexcodegen`/`rexglue` targets)
- [x] `src/core`: no `pthread/rt/dl` on Android, links `log android`; `fiber_switch.cpp` added on Android
- [x] `src/ui`: no `surface_gnulinux.cpp`, no x11/wayland lookups; links `android log`
- [x] `thirdparty`: SDL3 shared on Android (SDLActivity needs `libSDL3.so`), X11/Wayland off
- [x] `CMakePresets.json`: `android-arm64-{debug,release}`; `tools/android/build_native.sh [sdk|app] [Debug|Release]`
- [x] `app/CMakeLists.txt`: SHARED `libmain.so` on Android; Clang gets the FP flags GCC already had. Switch-only LTO/PGO/NRO block was already guarded
- [x] Dependencies fetched with `tools/fetch_thirdparty.py` (18,904 files into `sdk/thirdparty`); NDK + cmake/ninja installed under `~/Android/Sdk` via `sdkmanager` (`ANDROID_NDK_HOME=~/Android/Sdk/ndk/29.0.14206865`)

Source changes needed to compile (the real Android gaps; all marked for later verification on device):
- [x] `rex/chrono/chrono.h`: NDK libc++ lacks `clock_time_conversion`/`clock_cast`, like Apple; the Apple fallback now also applies to `__ANDROID__`
- [x] New `rex/ui/surface_android.h` (`AndroidNativeWindowSurface`) and an Android branch in `ui/window_sdl.cpp` (surface from SDL's `SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER`) – was missing, presenter did not compile. Swapchain test is still M3
- [x] New `rex/main_android.h` with `GetAndroidApiLevel()` (via `android_get_device_api_level()`), needed by `memory_posix.cpp`/`threading_posix.cpp`
- [x] Fibers: bionic has no `makecontext/swapcontext`. `fiber.h` now selects the hand-written AArch64 switch (`fiber_switch.cpp`, written for Horizon, no libnx calls) for Switch **and** Android via `REX_FIBER_ASM`; `fiber_posix.cpp` is empty on Android. **Untested on device (M2).** Android's x18 platform register is not touched by the saved set
- [x] `threading_posix.cpp`: bionic has no robust mutexes (`PTHREAD_MUTEX_ROBUST`, `pthread_mutex_consistent`); Android uses plain mutexes (`REX_HAS_ROBUST_MUTEX`). Consequence: a wait whose owner thread died can no longer recover
- [x] `filesystem_posix.cpp`: `IsAndroidContentUri` / `OpenAndroidContentFileDescriptor` were declared but never defined; now recognise `content://` and refuse to open it (we use plain paths with all-files access)

Still open from M1:
- [ ] `sdk` writes its outputs to `sdk/out/android-arm64/` inside the source tree (SDK's own output dir); add to `.gitignore` when the project gets its own repo
- [ ] `rexgpu-xenos` stays SHARED on Android (loaded with `dlopen`); verify packaging/lookup in M5
- [x] ~~Stub guest TU compile~~: the real game code compiles and links (see below)

#### Host code generator and game executable (2026-12-17)
- **Game executable:** a European XGD2 `.iso` (English data: `Engine/Localization/INT`, `Language=English (International)`). Its `default.xex` (version 0.0.0.5, Media ID `572BA75D`, entry `0x82812A00`, SHA-256 `4beb5825…`) is **byte-identical to the one listed as the Russian edition**, so it goes through `editions/ru` (`tools/edition.sh ru codegen`; the overlay is tied to the executable's addresses, not the language). The English "USA, Europe (Rev 1)" executable (`db14a72a…`) is a different build. Risk to watch at run time: `ru` overlay files about text and audio (`me_switch_text.cpp`, `me_audio_hooks.cpp`) may assume Russian data files.
- The `.xex` is extracted from the ISO with `tools/extract_iso.py ISO --xex-only -o …` into `assets/game_root-ru/default.xex`; the ISO stays outside the project.
- [x] `tools/android/build_host_ndk.sh`: builds the host `rexglue` with the **NDK's clang 21 and its host libc++** (Ubuntu 22.04's clang 14 / libstdc++ 11 lack C++23 pieces such as `std::byteswap`), with CMake/ninja from the Android SDK. The NDK ships host `libc++.so` (ABI `std::__1`) but only Android libc++ headers (`__config_site` says `__ndk1`); the script puts a copy of `__config_site` with `__1` first in the include path. Missing x11-xcb/wayland headers are fetched with `apt-get download` into `out/hostdeps/` when the system lacks them.
- [x] `rex/chrono/chrono.h`: the `clock_cast` fallback now keys on `_LIBCPP_VERSION` (libc++ has no `clock_time_conversion` on any platform), not only Apple/Android.
- [x] `sdk/CMakeLists.txt`: `-msse4.1` for every x86-64 target; rexcore's byte-swap copies use `_mm_shuffle_epi8` and only app targets got the flag, so the Linux host build failed.
- [x] Host libc++ without LLVM's unwinder: the NDK's host `libc++.so` bundles libc++abi **and** libunwind. glibc's `pthread_exit` (used by `threading_posix.cpp:1269`, `:1938`) always unwinds with `libgcc_s`, whose call into the bundled personality routine then uses the bundled `_Unwind_*` on libgcc's context: `rexglue` crashed (SIGSEGV, jump into the thread's TCB) in a worker thread right after writing the code. A 20-line test reproduces it. `build_host_ndk.sh` now relinks `out/hostdeps/libcxx-host/libc++.so.1` from the NDK's `libc++.a` minus the `Unwind*`/`libunwind` objects, against `libgcc_s`.
- [x] **Codegen of the 0.0.0.5 executable done** (`tools/edition.sh ru codegen`, ~90 s): 414 files (~190 MB) in `out/edition-ru/app/generated/default/`, all post-codegen patches applied and verified (`verify_pch`, 144,294 direct calls, 541 hooks), register-use checks ok.
- [x] `tools/android/build_native.sh`: `EDITION=<id>` builds `out/edition-<id>/app` (output `out/android-arm64/app-<id>-<config>`), `JOBS=<n>` limits parallel jobs; refuses to configure the app before codegen.
- [x] `glslangValidator` (the app's ~40 EDRAM/resolve shaders) built from the SDK's bundled glslang into `out/hostdeps/glslang-build/StandAlone/glslangValidator` (no `glslang-tools` package needed); passed with `EXTRA_CMAKE_ARGS=-DMASSEFFECT_GLSLANG_VALIDATOR=…`.

#### First Android build of the game: `libmain.so` links (2026-12-17)
`EDITION=ru JOBS=8 tools/android/build_native.sh app Release` → `out/android-arm64/app-ru-Release/libmain.so` (100 MB with `-g1` line tables, ~30 MB `.text`), `librexgpu-xenos.so` (44 MB); the SDK side is `sdk/out/android-arm64/librexruntime.so` (87 MB) and `libSDL3.so`. `SDL_main` is exported, LOAD segments are 16 KiB aligned. **All 180 generated game-code files compiled with NDK clang without a change.** Build dir ~0.9 GB. Fixes needed, all guarded so the Switch build is unchanged:
- SDK `cmake/rexglue_helpers.cmake` (`rexglue_configure_target`, SDL path): imgui and renderdoc include paths for the title (rexruntime links them privately; the Switch path already did this for imgui).
- SDK `rex/ui/windowed_app.h`: Android no longer uses Xenia's several-apps-in-one-library mode (`XE_UI_WINDOWED_APPS_IN_LIBRARY`, picked by a Java activity); one app per `libmain.so` like the other SDL platforms. `ui/windowed_app_main_sdl.cpp` includes `<SDL3/SDL_main.h>` on Android so `main` becomes the exported `SDL_main` SDLActivity calls.
- SDK `core/threading_switch.h`: a `__linux__` branch for title code shared with Switch. `RexSwitchCurrentCore()` = `sched_getcpu()`; the core/priority setters change nothing and return "not accepted" (Horizon core numbers and priority bands do not map to a big.LITTLE phone; callers already log it and carry on).
- SDK `ui/platform_perf_fallback.cpp` (non-Switch only): no-op `RexSwitchPerf*` hooks, `RexSwitchLogDir()` = app internal storage on Android (`SDL_GetAndroidInternalStoragePath()`; M4 replaces it with the configurable base dir), and the `input_xbox_layout` cvar the title's text/minigame code reads.
- App: new `src/me_host_platform.h` (tick counter = `steady_clock`, yield = `sched_yield` off Switch; never `cntvct_el0`) used by `me_d3d_trace.cpp`, `me_physx.cpp`, `me_script_prof.cpp` (English and `editions/ru/overlay` copies kept in step; `edition_drift.py` still 24 files); `masseffect_deferred_recording.cpp` worker is a `std::thread` off Switch (feature off by default); `app/CMakeLists.txt` links `xxhash` off Switch (`me_frame_coherence.h` calls `XXH3_64bits`, which a shared rexruntime does not export).
- Not run yet: nothing has been loaded on the device. Next: package `libmain.so` + `librexruntime.so` + `libSDL3.so` + `libc++_shared.so` (+ the Xenos plugin) in an SDLActivity APK (M5 skeleton) and see how far start-up gets; M4 (base dir, audio, input) after that.
- ~~Known app-side blockers~~ resolved 2026-12-17: `me_usb_files.cpp`, `me_heap_report.cpp`, `me_packaged.cpp`, `me_pgo.cpp` already guarded their libnx parts; the unguarded ones and the `SDL_main` entry are fixed (see "First Android build" below). Whether those Switch-only features behave sensibly when off is untested.
- Warnings: the build emits warnings (not triaged); fiber/exception code uses non-portable asm so run on device before trusting

### Milestone 2 – Memory & fault handling  `[x]` verified on a device
Tested on a Pixel 9 Pro (Android 17 / API 37, kernel 6.1, Mali GPU, 16 GB RAM, **4 KiB pages, 39-bit user address space**). Run: `tests/android/run_on_device.sh [memory|fault|fiber]` (needs `ANDROID_NDK_HOME`, `adb`, ninja). 15/15 pass. The runner pushes the test binary and the SDK `.so` files (~200 MB) to `/data/local/tmp/rex_android_tests/`.

Findings and changes:
- **Guest arena works as is, no fixed address needed.** The existing Linux path in `xmemory.cpp` tries bases `1<<32 … 1<<63`; on this device `1<<32` succeeds (virtual base `0x100000000`, physical base `0x200000000`). Reserves up to `1<<38` fit the 39-bit space. The guest's `0x80000000` is guest-side only. Decision 7 (kernel chooses) is confirmed; no early `mmap` trick is needed.
- **Shared memory: `AndroidInitialize()` was never called**, so `CreateFileMappingHandle` would have fallen back to `/dev/ashmem`, which apps targeting API 29+ cannot open. `memory_posix.cpp` now calls `ASharedMemory_create` directly (minSdk is 33); the `dlopen` hooks and ashmem fallback are gone, as is the same indirection for `pthread_getname_np` in `threading_posix.cpp`. A 4.5 GB `ASharedMemory` region, aliased views and the physical mirrors (`0xA0000000`/`0xC0000000`/`physical_membase`) are coherent on device.
- **Whole console RAM is usable:** 480 MiB of the physical heap touched, +479 MiB shared-resident, no OOM.
- **Guest heaps never give host memory back on free** (`BaseHeap::Release/Decommit` only edit page tables, upstream design), so the arena can grow to the touched high-water mark (≤ ~0.5 GB physical + virtual heaps). Not changed.
- **Fault handler bug fixed (all POSIX):** when no registered handler claimed a fault, `ExceptionHandlerCallback` just returned, so the instruction re-faulted forever (a hang with no crash report; on Android it also bypassed ART/debuggerd). It now restores the previous handler so the re-fault goes to it (`ChainToOriginalHandler`). Negative control: with the call removed the new test fails (child spins until the alarm). Handlers are also installed with `SA_ONSTACK` (bionic gives every thread an alternate stack).
- **SIGSEGV watching works:** write fault on a read-only page and read fault on `PROT_NONE` are reported with the right direction (via the ESR register), handled, and the access is retried; 100 consecutive faults fine; a fault taken **on a fiber stack** (where guest code runs) is handled.
- **Fibers verified on device:** the AArch64 assembly switch (`fiber_switch.cpp`, reused from Horizon) passes 1000 ping-pong switches, callee-saved `x19-x21`/`d8-d9` preserved across a switch that clobbers `x19-x28`/`d8-d15`, 200-frame recursion on a fiber stack, and 32 fibers round-robin. Android's reserved `x18` is not touched.
- **SEH:** `generate_exception_handlers` defaults to false (`codegen/config.cpp:125`) and the app manifest does not set it, so no SEH macros are generated and `seh_posix.cpp` (which would throw from a signal handler and fight `ExceptionHandler` over SIGSEGV) is unused. Decision: keep it **off** on Android, like Switch.
- **Known limitation:** no robust pthread mutexes on bionic (see M1); waiting on an object whose owner thread died cannot recover.

Not covered / still open:
- [ ] Re-run the M2 tests (`run_on_device.sh memory|fault|fiber`) on the Retroid Pocket G2: M2 was verified only on the Pixel, which is no longer a target.
- [ ] **16 KiB-page devices** (Android 15+ can run a 16 KiB kernel; this Pixel is 4 KiB). Guest pages are 4 KiB; the heap code has `reconcile_host_pages` paths but they were not exercised here.
- [ ] The `0xE0000000` physical view and its `+0x1000` host offset (`docs/platform-notes.md:73-78`) were not tested.
- [ ] Guest write-watch (`TriggerPhysicalMemoryCallbacks` / MMIO) was not exercised end to end; only the underlying mechanism is.
- [ ] Behaviour under Android's low-memory killer / `onTrimMemory`, and app-in-background pauses (M5).
- [ ] Release build (`-O3`) of the tests/fibers; only Debug was run.

### Milestone 3 – Vulkan surface & swapchain  `[~]` verified on Adreno 740 + Mali-G715; Turnip and the SDK presenter not yet
Devices (both connected over adb; select with `ANDROID_SERIAL`): **Retroid Pocket G2** (Snapdragon 8 Gen 2, **Adreno 740**, Android 15, Vulkan 1.3.128, 4 KiB pages) and **Pixel 9 Pro** (**Mali-G715**, Android 17, Vulkan 1.4). No Turnip device yet.

Tools added:
- `tests/android/run_probe.sh` – headless capability probe (`vulkan_probe.cpp`): every feature, limit, format and extension the renderer and SDK depend on, one verdict line each.
- `tests/android/swapchain_test/run_swapchain_test.sh` – hand-built NativeActivity APK (NDK + aapt2 + apksigner, no Gradle; installed, run and uninstalled): `VK_KHR_android_surface`, swapchain chosen as the SDK presenter chooses it, 300 clear+present frames, one swapchain recreation. Needs `ANDROID_BUILD_TOOLS` and `ANDROID_PLATFORM_JAR`.
- `tests/android/test_vulkan_device.cpp` (`run_on_device.sh vulkan`) – the SDK's real `VulkanProvider::Create(true, true)` with `vulkan_native_shader_features` on, as the native renderer calls it.

Measured results:

| | Adreno 740 (Retroid) | Mali-G715 (Pixel) |
|---|---|---|
| Hard requirements of the renderer | all met | **BC1-BC5 not supported**, `vertexPipelineStoresAndAtomics` missing |
| `maxBoundDescriptorSets` / push constants | 7 / 256 B | 7 / 256 B |
| update-after-bind limits | 16 M descriptors | large |
| `geometryShader` / `fillModeNonSolid` | yes / yes | geometry yes, **fill mode non-solid no** |
| BDA, descriptor indexing, Int64, D32S8, A2B10G10R10 storage | yes | yes |
| EDS3, `VK_EXT_memory_budget`, fragment interlock | no | no |
| Swapchain | RGBA8 (format 37) first, MAILBOX/FIFO, 3..64 images, 300 frames OK | same formats, MAILBOX/FIFO, 5..64 images, OK |
| Present with IDENTITY pre-transform | **SUBOPTIMAL on every frame** (panel is mounted rotated: `currentTransform` = ROTATE_90); harmless, see below | 0 SUBOPTIMAL |
| Native renderer verdict | would run | stops at start-up with a clear message (no BC) |

Changes made:
- `vulkan_device.cpp` / `device.h`: `textureCompressionBC` is now **enabled when supported** (it was never enabled, which the spec requires for BC formats even though desktop and Adreno drivers tolerate it) and exposed in `Properties`, with `maxBoundDescriptorSets` and `maxPushConstantsSize`.
- With `vulkan_native_shader_features` (native renderer owns rendering), `vertexPipelineStoresAndAtomics`, `geometryShader` and `fillModeNonSolid` are **no longer required** for device selection: the native renderer never writes from the vertex stage (memexport draws are refused), only uses `VK_POLYGON_MODE_FILL` and has no geometry shaders. They are still required for the SDK's own GPU emulation. Before this, Mali would have been rejected by the SDK before the renderer even started (found by the new device test).
- `masseffect_native_draws.cpp` `Initialize()` (**not compiled yet, the app does not build until M4**): logs device, API, descriptor-set count and BC support; checks `textureCompressionBC`, `maxBoundDescriptorSets >= 5` and `maxPushConstantsSize >= 24` together with the existing feature list, reports every missing item, then stops with one clear line naming the device and API version.
- `masseffect_ps_descriptors_members.inc`: set 5 (combined heap) is switched off when the device binds fewer than 6 sets, the layout already supports 5.

Findings that change earlier assumptions:
- **Risk "Adreno reports only 4 bound sets" did not materialise** on Adreno 740 (7). Descriptor-set merging is therefore **not implemented**; revisit only if a real device reports < 5 (the renderer now says so explicitly).
- **Pre-transform:** the presenter always asks for IDENTITY (compositor rotates). On the Retroid that makes every present return `VK_SUBOPTIMAL_KHR`. This is fine: `Presenter::PaintAndPresent` only turns suboptimal into "outdated" if the surface was optimal before, so a suboptimal-from-the-start surface never causes swapchain churn.
- **Vulkan < 1.2 is not supported.** The device code enables the renderer's features only through core 1.2 structures; the extension-based path for 1.1 drivers was not written because no available device can test it (the renderer also calls the core `vkGetBufferDeviceAddress`). Policy: require Vulkan API >= 1.2 and say so at start-up. Both test devices are >= 1.3.
- **Mali (BC):** every DXT/BC texture would need decoding to RGBA8 / R8 / RG8 on the CPU or in a compute shader. Not implemented and not planned: Mali is out of scope (Decision 8).

Still open for M3:
- [ ] A Turnip device (or Mesa Turnip build) for the probe and swapchain test.
- [x] The SDK presenter (`VulkanPresenter`) on a real window: verified on the Retroid with the skeleton APK (1920x1080, MAILBOX, 2026-12-17). Presenting game frames is untested until the game runs.
- [ ] Pipeline cache / shader library locations (`GetExecutableFolder()`), and the `.mesp` read on device (M4).
- [ ] Full-frame GPU work (render passes, EDRAM shaders, 64-bit address push constants) is exercised only once the game runs.

#### Game data on the device (ISO vs prepared files) – notes for M4
- At run time the game reads a plain folder, `game_root/` (`HostPathDevice`; `masseffect_app.h` `OnConfigurePaths`). The SDK also contains an XDVDFS `DiscImageDevice` (from Xenia) but this port does not wire it, so today the `.iso` must be extracted. Mounting the ISO directly would save ~7 GB and fits how handhelds keep their library (`roms/xbox360/*.iso`); it is untested here and needs a plain XDVDFS `.iso` (CCI/GOD/ZAR must be converted first). Two-disc editions (Russian) need the installer's per-file "best copy" merge, which a direct mount would not do. Candidate stretch item for M4, after the folder path works.
- Not derivable from the ISO at run time: `masseffect_shaders.mesp` + `.idx` (about 31,000 Xenos shader containers from the ~2,200 `.xxx` packages translated to SPIR-V, built by the browser installer or `shaders/` tools), `masseffect_prewarm_list.bin`, `masseffect.toml`. The recompiled game code in `libmain.so` is built from the same disc's `default.xex` (`tools/codegen.sh`, on a PC) and is edition specific. So some preparation is always needed once; the existing installer on a PC produces it today (its zip minus the `.nro`).
- Doing the shader step on the phone would mean building XenosRecomp + DXC for aarch64 and an importer UI; not planned unless wanted.
- Seen on the Retroid (read-only look): `/storage/51F8-9E49/roms/xbox360/` has other Xbox 360 `.iso` images, and a Windows (PC) Mass Effect for Winlator. The PC version cannot be used by this project; no Xbox 360 Mass Effect image was found there.

#### Game data and shader package prepared on the PC (2026-12-17)
- **`game_root`:** `tools/extract_iso.py <iso> -o "/mnt/e/ISOs/Xbox 360/Mass Effect 1/game_root"` (7-Zip cannot read the XDVDFS partition). 4,508 files, 6.9 GB, about 3 min from WSL to the Windows drive; `--check-packages`: 1,809 compressed packages, 0 cut short. On the device leave out `$SystemUpdate/`, `FillerFiles/`, `nxeart`.
- **Shader package** (`docs/building.md` step 7), built in WSL:
  - `ue3_shader_scan` over the `.xxx` packages (2 min from E:): 30,135 containers into `run/shaders/`; plus the 298 `shaders/runtime_containers/*.bin` (UI/Scaleform, not on the disc) copied in: 30,433 in all.
  - `ALLOW_FAILURES=1 shaders/tools/build_shader_spirv.sh run/shaders run/shaderlib`: 0 translation failures, 0 DXC failures, 3 min 37 s. Result `run/shaderlib/masseffect_shaders.mesp` (926 MB, 30,204 shaders: 281 vertex, 29,923 pixel) and `.mesp.idx` (48.6 MB).
  - Checks: `validate_shader_package.sh` invalid=0; the index rebuilt by `me_index_shaders.sh` is byte-identical; `test_shader_index --all` OK.
- **Tools, all local to `out/hostdeps/` (no system packages):**
  - DXC v1.8.2502 (Microsoft's Linux release). The project pins commit `75a029d95` (`shaders/wasm/dxc_web.cpp`), which lies 22 commits past v1.8.2502; releases from 2026 need glibc 2.38 and do not run on Ubuntu 22.04.
  - `spirv-val` and `libSPIRV-Tools.a` built from `sdk/thirdparty/spirv-tools` into `out/hostdeps/spirv-tools-build`; `out/hostdeps/pkgconfig/SPIRV-Tools.pc` lets `validate_shader_package.sh` find them.
  - Environment: `XXHASH_DIR=sdk/thirdparty/xxHash FMT_DIR=sdk/thirdparty/fmt/include DXC=out/hostdeps/dxc/bin/dxc SPIRV_VAL=out/hostdeps/spirv-tools-build/tools/spirv-val PKG_CONFIG_PATH=out/hostdeps/pkgconfig`.
- **On Android, paths still to solve in M4:**
  - `masseffect.toml` (`ReXApp::SetupEnvironment`) and the shader package (`me::packaged::DataFile`) are looked up in the executable folder, which on Android is the APK's read-only native library folder.
  - The package can be pointed elsewhere already with `MASSEFFECT_SHADER_LIBRARY`; the config cannot.

### Milestone 4 – Audio, input, file I/O
- [ ] Audio via `audio/sdl`; Input via `input/sdl` + touch mapping (`docs/touchscreen.md`)
- [~] **Game folder found by itself (2026-12-17)**; the in-app folder picker (Decision 5) is still to do.
  - Native: `me::packaged::AppFolder()` (`app/src/me_packaged.{h,cpp}`). On the Switch it is the executable folder, unchanged. Elsewhere it is `MASSEFFECT_GAME_FOLDER` if set, else the executable folder.
  - These now come from it: the `game_root` default (`masseffect_app.h`, plus its `ru` overlay copy), `masseffect.toml` (non-Switch `ConfigurePaths` keeps the file name and changes the folder), `DataFile` (shader package + `.idx`), `ShippedFile`, and the pipeline cache and its legacy files (`masseffect_native_draws.cpp`).
  - The GPU plugin still loads from the executable folder. One `[paths]` log line shows what was chosen.
  - Not moved: the SDK's opt-in debug dumps (`audio_output.wav`, XMA/audio dumps), which still use the executable folder.
  - Android:
    - `LauncherActivity` is the new home-screen entry: Compose Material 3, `LauncherViewModel` with one `StateFlow<LauncherUiState>`, stateless `ui/LauncherScreen.kt`.
    - It checks all-files access (button to the system setting), then `data/GameFolderLocator`: on every mounted volume, `roms/xbox360/masseffect` then `masseffect`, a folder that has `game_root/default.xex`.
    - If it finds one, it starts `MassEffectActivity` with the `game_folder` extra and closes. Otherwise it lists the folders it searched, with a retry button, and checks again on every resume.
    - `MassEffectActivity` sets `MASSEFFECT_GAME_FOLDER` from the extra, or from the locator when started from adb; it leaves it unset if neither gives a folder.
  - Gradle: AndroidX on, Compose BOM 2025.06.01, activity-compose 1.10.1, lifecycle 2.9.1, Kotlin Compose plugin. No Hilt: one ViewModel with two lambdas.
  - Debug APK 52 MB (unminified Compose dex ~25 MB).
  - Plan review with `agy`: 2 rounds, approved in round 2. Round 1 blockers, both verified and fixed: `android.useAndroidX=false` would break Compose; a null folder passed to `Os.setenv` would crash. Suggestions adopted: stage with `tools/edition.sh ru stage`, log paths through REXLOG (stderr is lost on Android), mounted volumes only, one-shot start.
  - Tests: 11 unit tests (locator, launch state, launch arguments), lint clean.
  - **On the Retroid (from the launcher, nothing passed by adb):** the folder is found, `masseffect.toml` is looked up there (none yet), the shader package loads from the SD card, audio plays, and **the title screen ("Press START") renders**.
  - Visible defect: a large overexposed (white) wedge over the planet. Not investigated yet; candidates are the Switch-tuned defaults without a `masseffect.toml`, and EDS3 being unavailable (the log says "phase 2 is not used").

- [ ] Remove usbComms/romfs/NSP packaging from the Android path; scoped-storage plan
- **Accept:** audio plays, gamepad + touch work, game_root/toml/.mesp load.

### Milestone 5 – Gradle/APK wrapper
- [x] **Skeleton APK (2026-12-17)**, `android-project/`: Kotlin DSL + version catalog, Gradle wrapper 8.14.3, AGP 8.13.0, Kotlin 2.2.0, compile/target SDK 36, minSdk 33, build-tools 35.0.0, NDK 29.0.14206865, arm64-v8a only. Plan reviewed with `agy` (2 rounds; blockers found in round 1: log file setup throwing on the read-only binary folder, early logs invisible, d/rd library postfixes).
  - Native code stays in CMake: `collectNativeLibs` (Sync) copies `libmain.so` + `librexgpu-xenos.so` (`out/android-arm64/app-<meEdition>-<meNativeConfig>/`), `librexruntime.so` + `libSDL3.so` (`sdk/out/android-arm64/`) and the NDK's `libc++_shared.so` into `app/build/generated/jniLibs`. `gradle.properties`: `meEdition=ru`, `meNativeConfig=Release` (only Release for now). Fails with the `build_native.sh` command if a library is missing.
  - Java: SDL's own `org.libsdl.app` sources from `sdk/thirdparty/sdl3/android-project` (same tree as `libSDL3.so`). `MassEffectActivity : SDLActivity` (package/applicationId `org.rexglue.masseffect`): loads `SDL3` + `main`; sets `XDG_DATA_HOME` = `filesDir` before `SDL_main` (user dir, config, cache, logs); arguments from the intent extra `args` (`parseLaunchArguments`, 4 JVM unit tests).
  - Manifest: Vulkan 1.2 required, landscape, `isGame`, `largeHeap`, `MANAGE_EXTERNAL_STORAGE` (granted by `appops` for now), no backup, placeholder vector icon, `useLegacyPackaging` (libraries extracted to `nativeLibraryDir`). No Compose/MVVM yet: there is no UI; the M4 settings/folder screen will be Compose.
  - Lint: clean; `app/lint-baseline.xml` holds only SDL's vendored Java (103 upstream findings). Version-nag checks and ChromeOS ABI are disabled (pinned versions, arm64-only).
  - Debug APK: 28 MB (AGP strips the libraries: `libmain.so` 46 MB, `librexruntime.so` 8 MB inside).
- SDK changes for it (Android-only unless noted): logcat sinks (`android_sink_mt`, tag `rexglue`) for the early and the console logger; log folder = `user_dir/logs` on Android; **all platforms:** an unwritable log folder or file no longer throws out of `InitLogging` (falls back to console with one warning); `GetExecutablePath()` on Android = the `.so` holding the SDK (`dladdr`), i.e. `nativeLibraryDir`, so the GPU plugin is found.
- [x] **First run on the Retroid (2026-12-17, no game data, Android 15):** install + `appops` grant + start. SDLActivity loads `libSDL3.so` and `libmain.so` (NEEDED libs resolve from the native lib dir), runs `SDL_main`; SDK logs reach logcat (`rexglue`) and `files/masseffect/logs/masseffect_001.log`; SDL video driver `android`; Vulkan instance 1.3 (`VK_KHR_android_surface`); device Adreno, API 1.3.128, proprietary driver 0762.31; native graphics system up ("no Xenos emulation"); **`VulkanPresenter` creates a real 1920x1080 swapchain (format 37, MAILBOX, 4 images)**; then the expected clean stop: `--game_data_root was not provided.`, `Finished main function`, activity destroyed. No crash.
- [x] **First run with game data (2026-12-17):** `--es args "'--game_data_root=/storage/51F8-9E49/roms/xbox360/masseffect/game_root'"` (the disc copied to the SD card, no shader package, no `masseffect.toml`).
  - **SIGILL** about 3 s in: no tombstone (the device writes none for apps); the cause was found from `dumpsys activity exit-info` (status 4) plus a new fault log line.
  - Cause: `masseffect_native_targets.cpp` (frame interval > 45 ms) read `cntpct_el0` directly, for the Switch hitch profiler. Linux/Android only let apps read `cntvct_el0`. Now under `#ifdef __SWITCH__`; that was the only unguarded system-register read (`me_ring_partition.h` was already guarded).
  - **After the fix the game runs:** it reads the disc from the SD card, plays the logo movies, loads `EntryMenu.xxx` and presents frames steadily (about 2.5 cores, 740 MB RSS). The screen stays black because there is no shader package ("nothing will be drawn").
  - `exception_handler_posix.cpp`: on Android, a fault nobody claims is logged (`F/rexglue unclaimed signal N ... pc libmain.so+0x...`) before it is handed on; symbolise with `llvm-symbolizer --obj=out/android-arm64/app-ru-Release/libmain.so <offset>`.
  - A screen that turns off pauses the game (SDL `onStop`); wake it (`adb shell input keyevent KEYCODE_WAKEUP`) before a timed test.
  - Launching from the icon still stops at once: the app does not know the game folder yet (M4).
- [x] Process reuse: `MassEffectActivity` runs in its own process (`:game`) and ends it in `onDestroy` when finishing, so a new launch never re-runs `SDL_main` in a used process (2026-12-17; the exit path has not been tested on the device yet, since the game has no quit option on the title screen).
- [x] Storage permission flow: the launcher sends the user to the all-files access setting.
- [~] **FPS counter (2026-12-18):** an Android `TextView` over SDL's layout (`ui/FpsOverlay.kt`), drawn by the compositor and not by the game's Vulkan renderer: on the Switch an ImGui dialog alone halved presentation (`rex_app.cpp`, achievements comment), so the SDK's F3 overlay is not used. On Android `RexSwitchPerfCount(0)` (once per presented frame, `TargetsVulkan::Present`) feeds an atomic counter (`platform_perf_fallback.cpp`, `RexPerfPresentedFrames`), read every 500 ms over JNI (`app/src/me_android_jni.cpp`, `MassEffectActivity.nativePresentedFrames`). Shown when the intent extra `show_fps` is true (the launcher's Overlay section, see below). Unit tests: `FrameRateTest`. Not yet seen on the device.
- [~] **Performance:** about 3-5 FPS on the title screen (2026-12-17) with the GPU at about 24 ms a frame: CPU-bound. `simpleperf record --app org.rexglue.masseffect -p <pid> --call-graph fp` (2026-12-18) found two Android-only busy loops:
  - GPU ring thread, 92 %: `NativeDrawExtentEstimator` asked `rex::memory::QueryProtect` about every draw's index and vertex memory, and on Linux that parses all of `/proc/self/maps`. Non-Switch builds now read the guest physical heap's page table (`PhysicalRangeReadable`, `QueryRangeAccess`); the Switch keeps `svcQueryMemory`.
  - SDL thread, 100 %: SDL 3.5's Android `SDL_WaitEventTimeoutNS` pushes a poll sentinel on every pass, and each push sent a lifecycle WAKE that ended the wait at once. Patched in the vendored `SDL_events.c` (no wakeup for the sentinel alone).
  - Result: the title screen reaches the game's 30 FPS cap, with occasional half-second stalls. The ring thread is still at about 90 % and the render thread no longer shows up. The Switch `masseffect.toml` tuning followed (next item).
- [x] **Android config (2026-12-18):** `app/masseffect_android.toml` = the Switch build's `app/masseffect.toml` with the Switch-only lines changed (Switch text and minigame layout off, no core pinning, no NVK cache, `present_effect = "bilinear"` because the FSR/CAS shaders are not built for Android). Pushed to the game folder as `masseffect.toml`. With it the title screen holds 30 FPS at about 1.3 cores in total (was 2.6), the ring thread at 11 % (was 92 %), and the D3D ring wait sleeps instead of spinning.
  - Shader prewarm and preload threads ask for a priority below the guest's (`0x3C`-`0x3F`). On Linux/Android `RexSwitchSetCurrentThreadPriorityOk` now accepts those (nice +3 per band, `threading_switch.h`) instead of refusing every request, which had disabled both. Higher priorities are still refused, and the guest threads' setter is unchanged.
- [x] **Overlay: CPU, temperatures, battery (2026-12-18):** `data/DeviceStats.kt` shows the game process's CPU as a share of all cores (`/proc/self/stat`), the CPU and GPU temperatures (the hottest `cpu-*` / `gpuss-*` thermal zone) and the battery (`BatteryManager`: %, temperature, power = |current| × voltage). It samples every second on its own thread. Denied to the app on the Retroid, although `run-as` reads them: `/proc/stat` (system CPU) and the kgsl files (GPU load), so GPU load comes from the renderer's own GPU timestamps instead: `me::native::GpuBusyNanos()` (summed per submission in `masseffect_native_targets.cpp`, JNI `nativeGpuBusyNanos`) ÷ wall time; about 35 % on the title screen. Battery time: while discharging, `CHARGE_COUNTER` ÷ the smoothed current (moving average, weight 0.1 per second); while charging, `computeChargeTimeRemaining()`. The `[hitch]` log's ×1.627 GPU scale (NVK) now applies only on the Switch. Unit tests: `DeviceStatsParsingTest`, `OverlayTextTest`.
- [x] **Graphical defects (reported 2026-12-18):** new-game menu options all the same colour, dialogue text missing (only the replies show), no subtitles, overexposed planet on the title screen. The driver has no EDS3, but without it blend and colour-mask state is baked into the pipelines (the normal path), so that alone does not explain them. Not investigated yet: an A/B test with Turnip would separate Qualcomm driver bugs from renderer bugs. **Resolved by Turnip (user test, 2026-12-18):** with the Turnip driver all of these are gone, so they were Qualcomm proprietary driver bugs; Turnip is the recommended driver. A few seconds of frame drops early in the new-game sequence remain (pipeline compiles / loading).
- [x] **Startup movies skipped (2026-12-18):** `tools/coalesced.py no-startup-movies` on the user's own `Layer0/MEInit/Coalesced.ini` (3 lines removed). The edited file is in the SD card's `game_root` (the original is kept beside it as `Coalesced.ini.orig`), and its SHA-1 is in the SD card's `masseffect.toml` (`masseffect_coalesced_sha1`). `PatchCoalescedHashForLocalTesting` wrote into the image's read-only data and crashed on Android (SEGV_ACCERR): it now opens the page with `rex::memory::Protect` and restores it afterwards. "Press START" appears within 10 s. `coalesced.py` also runs on Python 3.10 now.
- [~] **Custom Vulkan drivers (Turnip), 2026-12-18.** Plan reviewed with `agy` in 2 rounds. Round 1 blockers, all accepted:
  - a cross-thread `setenv` race (now an atomic plus a JNI getter);
  - replacing a non-empty folder with `rename` (now a backup swap);
  - zip checks: the size cap counts the bytes actually written, `libraryName` is a flat file name, and `minApi` is enforced.

  Round 2 approved; its suggestion of canonical-path containment was adopted.
  - **Native:** `sdk/thirdparty/libadrenotools` (commit 8fae8ce plus linkernsbypass, unmodified; see `REXGLUE_VENDOR.md`), Android only. The static `adrenotools` library is linked into rexui. The four hook `.so` files have no d/rd postfix and are packaged by `collectNativeLibs`.
  - `vulkan_instance.cpp`: when `REX_VULKAN_DRIVER_DIR`/`REX_VULKAN_DRIVER_NAME` are set, it calls `adrenotools_open_libvulkan(RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, …, hookLibDir = nativeLibraryDir, …)` and hands the handle to `DynamicLibrary::Adopt`. If that fails it falls back to the system `libvulkan.so`. `RexVulkanDriverState()` is exposed over JNI as `nativeVulkanDriverState`.
  - **Kotlin:** `data/GpuDriverPackage.kt` checks the zip and `meta.json`. `GpuDriverRepository` keeps drivers in `files/gpu_drivers/<id>`, installs through `.tmp-`/`.old-` folders and serializes operations with a Mutex. `LauncherSettings` (DataStore) remembers the selected driver.
  - **Launcher:** it no longer starts the game by itself. It shows Play, the driver list (system driver plus imported ones), Import (`OpenDocument`) and Remove. It stays open under the game.
  - `MassEffectActivity` only passes a driver whose folder is inside `files/gpu_drivers`, and clears the variables otherwise. It also sets `XDG_CACHE_HOME`. The overlay names the driver (System / label / "System (custom failed)").
  - Tests: `GpuDriverPackageTest` (10), `DriverTagTest`.
  - Verified on the Retroid with the system driver: the launcher shows Play and the driver section, the game runs at 30 FPS, and the overlay says "System". **A Turnip driver has not been imported or run yet.**
- [x] **Launcher redesign and settings (2026-12-18).** One Compose screen (`ui/launcher/`) with a section rail (Home, Graphics, Overlay, Drivers), an original dark navy/cyan style with chamfered panels (`LauncherTheme.kt`, `LauncherComponents.kt`: no game logo, art or fonts), and every control reachable with the D-pad (Play takes focus first). Settings persist in DataStore (`data/LauncherSettings.kt`, updates applied atomically inside `edit {}`); the models and their mapping are pure (`data/GameSettings.kt`).
  - **Graphics** are passed as `--cvar=value` launch arguments (the `args` extra), which override `masseffect.toml` (`sdk/src/core/cvar.cpp`: config < environment < command line). Presets: Low = scene 640x352, Medium (default, same as the Android toml) = 960x544, High = 0x0 (the game's own 1280x720). The guest video mode is 960x540 for Low and Medium and 1280x720 for High: the SDK clamps the height to at least 480 (`window.cpp:54`, `xboxkrnl_video.cpp:73`), so a smaller mode would turn 4:3. The game's 2x MSAA exists only in HD video modes (`is_hi_def`, `xboxkrnl_video.cpp:242`), so the MSAA switch is only enabled, and `masseffect_game_msaa` only passed, at High. Also anisotropic filtering (off/2/4/8/16, `masseffect_anisotropic_native`) and shadows (High 100 % = Xbox 1600 px, Medium 64 % = PC size). The frame rate stays at the game's 30 FPS (user decision); higher displayed rates are left to LSFG.
  - **Overlay:** on/off plus items (FPS, driver, CPU, GPU, battery), sent as `show_fps` + an `overlay_items` bitmask (all items when absent, e.g. `am start` without the launcher). No overlay when nothing is shown; the sensors are not read unless a CPU/GPU/battery line is shown; the frame counter is only polled for the FPS line; the label stays hidden until it has text.
  - Plan reviewed with `agy` in 2 rounds. Round 1 blockers, all accepted: a 640x360 video mode is clamped to 640x480 (4:3); MSAA is a no-op below 720p; the overlay broke with no items or driver-only. Round 2 approved.
  - Verified on the Retroid: tests (52) and lint pass; the sections work with D-pad keys; High + MSAA off + shadows Medium + CPU hidden gave `game MSAA and predicated tiling off`, 1280x720 D3D calls and an overlay without the CPU line, at 29.8 FPS on Turnip.
- [x] **LSFG frame generation (2026-12-18).** 2x (30 real + 30 generated frames per second on the 60 Hz panel), with the shaders of the player's own `Lossless.dll` (launcher: Drivers & LSFG → Import Lossless.dll, copied to `files/lsfg/`). Library: [Bloodframe](https://github.com/ducvd89/bloodframe) (MIT, based on lsfg-vk 1.0; current lsfg-vk v2 is CC BY-NC-ND 4.0 and is not used), vendored in `sdk/thirdparty/bloodframe` without its MAKO backend (stubbed; see `REXGLUE_VENDOR.md`) and built separately by `tools/android/build_bloodframe.sh` into `libbloodframe.so`, which Gradle packages when present.
  - **Game side:** `sdk/src/ui/vulkan/frame_generation.{h,cpp}` (`FrameGenerator`, Android only) dlopens the library, starts it with the instance's `vkGetInstanceProcAddr` (Turnip's when loaded) and the device/driver UUIDs, and shares three RGBA8 AHardwareBuffers (2 inputs, 1 output) with Bloodframe's own VkDevice (`VK_ANDROID_external_memory_android_hardware_buffer` + `VK_EXT_queue_family_foreign`, requested in `vulkan_device.cpp` only when `framegen_lsfg_dll` is set). Per new game frame: blit the guest output (A2B10G10R10) into the next input, `bb_lsfg_present` (count 0 on the first frame after a context is made), wait for its sync files, blit the output into one of two generated guest-output images. Ownership: inputs first from UNDEFINED, afterwards acquired from `VK_QUEUE_FAMILY_EXTERNAL` in GENERAL; the output always acquired from EXTERNAL; all released to EXTERNAL in GENERAL. Everything is CPU-synchronized; any failure turns frame generation off for the session.
  - **Presenter:** `GuestOutputProperties::sequence` marks new frames; `PaintAndPresentImpl` → `PaintWithFrameGeneration` takes the mailbox frame and, when it is new, paints the generated frame and then the real one (`PaintAndPresentImplInner` takes an optional source). Paint descriptor refs grew to `kGuestOutputPaintRefCount` (mailbox + 2 generated). UI-thread paints are never doubled. With frame generation the launcher forces a FIFO swapchain (`vulkan_allow_present_mode_*=false`) so each of the two frames is shown for one refresh.
  - **Cvars:** `framegen_lsfg_dll`, `framegen_flow_scale` (25-100 %, launcher 50/75/100), `framegen_performance`. Overlay: `real/shown FPS ... LSFG` from `RexPerfGeneratedFrames` (`nativeGeneratedFrames`).
  - Plan reviewed with `agy` in 3 rounds. Round 1 blockers: `vkCmdBlitImage` is not in the device function table (loaded with `vkGetDeviceProcAddr`), gating on the extensions, first-use ownership barriers and state reset on resize, error propagation of the double present, no doubling of UI-thread paints, generated-image lifetime. Rebutted with source evidence: `count = 0` is supported and advances the input alternation (`framegen/v3.1_src/context.cpp:441-460, 534`). Round 2: the output must always be acquired from EXTERNAL in GENERAL. Round 3 approved.
  - Verified on the Retroid (Turnip 26.3.1, the user's Lossless.dll): Bloodframe runs the dll's half-precision SPIR-V (`ahb_transport=direct-storage`), context 1280x720, FIFO swapchain. A/B on the same start-up sequence: 29.6-30.7 real FPS with LSFG (shown 59.2-60.4) and 29.6-30.7 without, so generation costs no real frames there; GPU about 24-30 %. Image quality and latency in real gameplay are still to be judged by the user.
- [x] **Gameplay performance pass (2026-12-18).** Normandy with LSFG on averaged 21 FPS (frames of 64-90 ms) although the GPU drew a frame in 12-18 ms: `PaintWithFrameGeneration` ran on the GPU ring thread and its three CPU waits (input blit, Bloodframe sync files, output blit) plus two FIFO presents serialized the whole pipeline.
  - **LSFG off the ring thread:** with LSFG on the launcher passes `--present_own_thread=true --present_thread_wait_media_max_us=0` (`GameSettings.kt`), so the waits and presents run on the presenter's paint thread.
  - **big.LITTLE pinning:** `rex::thread::PinCurrentThreadToPerformanceCores(bool)` (`threading_posix.cpp`) splits the cores once by `cpu_capacity` (fallback `cpuinfo_max_freq`). The guest threads (`XThread::Execute`), the ring (`RingLoop`), the deferred recorder and the presenter's paint thread use the big + prime cores (0xF8 on the Retroid); low-priority helpers (`RexSwitchSetCurrentThreadPriorityOk` above the guest band) use the little cores. The blocking shader prewarm ("PREPARING SHADERS") stays on the big cores with `hardware_concurrency() - 2` threads (3-6) instead of 3 (`masseffect_native_draws.cpp`, `PrewarmedLoop`): it took 235 s on the little cores.
  - **ISA:** Android builds use `-march=armv8.2-a+lse+fp16+dotprod` (LSE atomics) instead of `armv8-a` (`sdk/CMakeLists.txt`, `rexglue_helpers.cmake`). `MASSEFFECT_INDIRECT_DISPATCH` stays 0: its 32-bit offsets from `librexruntime.so` to `libmain.so` are not guaranteed under ASLR.
  - **Config** (`app/masseffect_android.toml`): the v0.3.0 settings (`masseffect_hot_lzo`, `masseffect_dle_visible_every = 2`, blocking prewarm, shadow-size INI override), every runtime verification cvar at 0, and `masseffect_native_pipelines_save_cache_cap_mb = 512`: Turnip's cache for the shipped list is about 66 MB, above the Switch's 64 MB cap, so it was not saved and every launch compiled the shaders again.
  - Verified on the Retroid (Turnip, `masseffect_042.log`): Normandy at 30.1 real FPS (60 shown with LSFG) with 371k draws per 10 s, no presenter waits, about 10 % CPU and 30 % GPU (user's overlay). With the cache saved, shader loading takes about 2 s on later launches (user test, 2026-12-18).
- [x] **Launcher icon (2026-12-18):** an original emblem (diagonal bars, broken ring, cyan core, orange marker; no game logo) as an adaptive icon: `res/mipmap-anydpi/ic_launcher{,_round}.xml` with a solid background colour, the vector foreground and a monochrome layer for themed icons. Both vectors are generated by `tools/android/make_launcher_icon.py` (`uv run`), which also renders PNG previews; edit the script, not the XML. The old placeholder `drawable/ic_launcher.xml` is gone.
- [x] **Quiet cutscene dialogue (reported 2026-12-18):** in some cutscenes the voices were almost inaudible while other sounds were fine. Every log showed `audio endpoint ... 6 ch ...; submitting 6 ch`: SDL opens the AAudio stream with the larger of the request and the device default, so asking for the game's 5.1 got a 6-channel stream, the driver's stereo fold (`sdl_audio_driver.cpp`, `obtained_spec.channels <= 2`) never ran, and Android's handling of the 5.1 stream lost most of the centre channel, where cutscene dialogue is panned. On Android the driver now always asks for stereo and folds the 5.1 itself (`StereoFold`: centre and surround at -3 dB, as on the Switch). Verified: `masseffect_047.log` says `2 ch ...; submitting 2 ch`; the cutscene itself is still to be checked by ear.
- [x] **In-game quick settings (2026-12-18):** a swipe from the left edge opens a Compose panel over the running game: overlay on/off and items, a frame generation pause (only when the game was started with LSFG) and Exit (two presses). Graphics and LSFG parameters are not there: all of them are read once at start (`kInitOnly` cvars, the anisotropy `static`, the shadow scale at target creation).
  - **Kotlin (`ui/ingame/`):** `InGameMenuState.kt` (state + pure `reduce`), `SwipeDetector.kt` (left-edge open: start within max(32 dp, 4 % width), 72 dp, mostly horizontal, < 700 ms; a left swipe closes), `GamepadMenuInput.kt` (key routing, edge-triggered hat), `InGameMenu.kt` (stateless composable, slide-in panel and scrim), `InGameMenuController.kt` (ComposeView on SDL's layout, input routing, `OnBackInvokedCallback` while open, a 200 dp gesture-exclusion band on the left edge), `ComposeHostOwner.kt` (lifecycle + saved state owners: `SDLActivity` is a plain `Activity`). `MassEffectActivity` routes `dispatchTouchEvent`/`dispatchKeyEvent`/`dispatchGenericMotionEvent` through the controller. While open, presses go to the menu (except volume/camera/zoom) and releases still reach SDL, so no game button stays held; a centred hat and the sticks also pass through.
  - **Overlay:** `FpsOverlay` is always created now and reconfigured with `update()` (items `@Volatile`, read once per sample; sampling stops while nothing is shown; the device-stats reader is created on first use). Changes are saved by an explicit broadcast to the non-exported `data/OverlaySettingsReceiver`, which writes the DataStore in the launcher's process (DataStore has one writer per file; the game runs in `:game`), one write at a time.
  - **Native:** `frame_generation.cpp` keeps `g_framegen_running` (set after a successful start, cleared on failure and destruction) and `g_framegen_paused`; `RexFrameGenerationSetPaused`/`RexFrameGenerationState` (0 off, 1 generating, 2 paused) through `me_android_jni.cpp`. `VulkanPresenter::PaintAndPresentImpl` paints real frames alone while paused and calls `FrameGenerator::RestartHistory()` when it resumes, so the first frame after a pause only primes the history instead of interpolating against a stale frame.
  - Plan reviewed with `agy` in 2 rounds. Round 1 blockers, all accepted: `onBackPressed` is not called with predictive back at targetSdk 36 (now `OnBackInvokedCallback` + consuming `KEYCODE_BACK`; lint also rejects the override), overlay items read across threads and a stale post re-showing a hidden label, controller edge cases (key repeat arming Exit, unmapped buttons leaking to the game, hat events repeating), saved-state restore before `ON_CREATE`, and the native rebuild missing from verification. Round 2 approved.
  - Verified on the Retroid (Android 15, gesture navigation, Turnip): the edge swipe opens the panel at the title screen; D-pad + A toggled the FPS line off live; B, a left swipe and the scrim close it; Exit asks once and returns to the launcher; the change was saved (the launcher showed the overlay without FPS). With LSFG: 29.6/59.3 FPS → paused 30.6 FPS (power 4.1 → 3.2 W) → resumed 29.6/59.2, no framegen errors. 22 new unit tests (`InGameMenuStateTest`, `SwipeDetectorTest`, `GamepadMenuInputTest`); `testDebugUnitTest`, `lintDebug` and `assembleDebug` pass. Not tried yet: a physical controller's hat D-pad, and gameplay input around opening and closing the menu.
- [ ] Release signing (`local.properties`, keystore outside the repo); Debug/RelWithDebInfo native configs; R8 for release.

Build and run (the NDK's CMake 3.31.6 must come first on `PATH`: the system one is 3.22):
```
export PATH=$HOME/Android/Sdk/cmake/3.31.6/bin:$PATH ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/29.0.14206865
tools/android/build_native.sh sdk Release
tools/android/build_bloodframe.sh                                     # libbloodframe.so (LSFG); optional
EDITION=ru JOBS=8 EXTRA_CMAKE_ARGS="-DMASSEFFECT_GLSLANG_VALIDATOR=$PWD/out/hostdeps/glslang-build/StandAlone/glslangValidator" \
  tools/android/build_native.sh app Release
cd android-project && ./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set org.rexglue.masseffect MANAGE_EXTERNAL_STORAGE allow
adb shell am start -n org.rexglue.masseffect/.LauncherActivity        # finds <volume>/roms/xbox360/masseffect by itself
# or, bypassing the launcher: am start -n org.rexglue.masseffect/.MassEffectActivity --es game_folder /storage/<card>/…/masseffect
adb logcat -s rexglue SDL SDL/APP
```
- **Accept:** APK installs and reaches first frame.

### Cross-cutting
- Keep the Switch build compiling (guard with existing `__SWITCH__`, don't delete).
- Drop Switch-only perf/apm/sysclk/saltynx on Android; `mesa/` untouched.
- Update this doc after every milestone.

## 8. Decisions

| # | Topic | Decision |
|---|---|---|
| 1 | Media/input library | **SDL3** (already vendored) – confirmed |
| 2 | Min Android | **Android 13 (API 33)**, `minSdk=33` – confirmed |
| 3 | Vulkan policy | Instance/device API **>= 1.1** accepted; Vulkan 1.3 preferred. Features that the renderer needs (BDA, descriptor indexing, Int64, EDS) must be enabled via core 1.2/1.3 *or* the equivalent KHR/EXT extensions on 1.1 devices. Unsupported required features -> clear startup error listing what is missing. (Leaves Android 13 Adreno 6xx drivers with 1.1 viable.) |
| 4 | GPU drivers | **Adreno (proprietary) and Turnip both supported** in v1. Requires descriptor-set merging for devices with `maxBoundDescriptorSets` < 5, a `textureCompressionBC` check + fallback, and the extension-based feature path above. |
| 5 | Game files location | **Browseable from in-app settings, on both internal storage and SD card.** Plan: an in-app folder picker over all-files access (`MANAGE_EXTERNAL_STORAGE`), because the engine needs POSIX paths and heavy streaming (SAF `content://` URIs cannot be used with `fopen`/`mmap`). Selected path persisted in app settings; SD card at `/storage/<UUID>/`. Fallback default: `/sdcard/Android/data/<pkg>/files/`. Writable data (pipeline cache, logs, shader dump) always goes to app-specific storage. To validate in M4. |
| 6 | Build tooling | **Plain `cmake` + `gradlew`**; no Docker/Makefile for this port |
| 8 | Mali / no-BC GPUs | **Unsupported – confirmed 2026-12-17.** Target is the Retroid Pocket G2 and other Adreno devices; the Pixel 9 Pro (Mali-G715) is dropped as a test device. No BC decode fallback; the renderer refuses to start without `textureCompressionBC` with a clear message. |
| 7 | Guest base address | **Kernel chooses** the host base (no fixed `0x80000000`); reserve early, `MAP_NORESERVE`. M2 verifies no absolute guest pointers are baked in. |

Open for later: Play-store policy for `MANAGE_EXTERNAL_STORAGE` (sideload-only is fine for now); exact feature-fallback list to be confirmed by the M3 capability probe.

## 9. Audit caveats

- Not read in full: `docs/vulkan-frame-time.md`, `docs/touchscreen.md`, other long docs.
- No code was built or run; Adreno/Turnip statements are unverified general knowledge.
- Recompiled game code is absent from the repo, so guest-code compile behaviour under NDK Clang is untested.
