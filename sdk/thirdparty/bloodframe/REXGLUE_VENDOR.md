# Bloodframe (vendored)

LSFG 3.1 frame generation for native Android Vulkan apps: one shared library, `libbloodframe.so`, with the C API
of `android/bb_lsfg.h`. The game dlopens it only when frame generation is on
(`sdk/src/ui/vulkan/frame_generation.cpp`). The shaders are read at run time from the player's own
`Lossless.dll`; nothing of Lossless Scaling is in this tree or in the build.

- Source: https://github.com/ducvd89/bloodframe, commit `f4ac713aef58d9403a136e179b3b0d163d85eb66`
  (Bloodframe 2.0). Submodules: pe-parse `31ac596`, volk `be3dbd4`; dxbc is vendored upstream.
- Licence: MIT (`LICENSE.md`; lsfg-vk 1.0 by PancakeTAS, Bloodframe changes by Cid). Linked in: dxbc
  (zlib, `thirdparty/dxbc/LICENSE.md`), pe-parse (MIT, `thirdparty/pe-parse/LICENSE`), volk (MIT,
  `thirdparty/volk/LICENSE.md`). Current lsfg-vk (v2, lsfg-vk.dev) is CC BY-NC-ND 4.0 and is NOT used.
- Built by `tools/android/build_bloodframe.sh` as its own CMake project (`android/CMakeLists.txt`), not as part
  of the SDK build, so its flags (exceptions, RTTI, hidden visibility) stay its own.

## Kept

`android/`, `framegen/`, `include/`, `src/extract/`, `thirdparty/{dxbc,pe-parse,volk}`, `LICENSE.md`, `README.md`.

## Not vendored / changed (rexglue)

- The experimental MAKO-FG backend: `mako/` is not vendored (its build needs a host glslangValidator and it
  runs a CC BY-NC 4.0 model). `android/bb_mako.cpp` is replaced by a stub that reports the backend as not
  built; `android/CMakeLists.txt` no longer adds `mako/` or links `bloodframe-mako`, and the MAKO smoke test
  option is removed. `bb_lsfg_init` (the LSFG backend) is unchanged.
- Dropped: the Vulkan layer, UI, docs, scripts, tests (`android/tests`, `framegen/tests`, pe-parse's Python
  bindings, examples and tests), toml11.
