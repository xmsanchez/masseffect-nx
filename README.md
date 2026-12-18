<h1 align=center>Mass Effect — Android Port</h1>

An ahead-of-time static recompilation of BioWare's **Mass Effect** (Xbox 360, 2007) for **Android handhelds with Adreno
GPUs**. It is a fork of [masseffect-nx](https://github.com/nebadasSwifty/masseffect-nx), NebadasSwifty's Nintendo Switch
port, which closed in December 2026.

The game's PowerPC code in `default.xex` is not emulated: [ReXGlue](https://github.com/rexglue/rexglue-sdk) translates it
to C++, which is compiled to native arm64 code with the Android NDK. The frames are drawn by the port's own Vulkan
renderer, preferably on the open-source Turnip driver.

> [!IMPORTANT]
> **Work in progress.** It runs the game on a Retroid Pocket G2 at a locked 30 FPS (60 FPS shown with LSFG frame
> generation), but there is no prebuilt APK yet: you build it from source with your own copy of the game. The progress
> log, design notes and open items are in [PORTING_ANDROID.md](PORTING_ANDROID.md).

> [!NOTE]
> **Legal game files required.** This repository contains no game assets, audio, video or textures. You must supply your
> own Xbox 360 disc image. See [docs/editions.md](docs/editions.md) for the supported editions and their hashes.

## Status

| | |
|---|---|
| **Tested device** | Retroid Pocket G2 (Snapdragon 8 Gen 2, Adreno 740), Android 15 |
| **Other devices** | Android 13 or later (`minSdk 33`), arm64, Vulkan 1.2, Adreno GPU. Mali and other GPUs without BC texture support are out of scope. |
| **GPU driver** | Turnip (Mesa) is recommended. The stock Qualcomm driver runs the game but shows wrong colours in the new-game menu and loses dialogue text and subtitles. |
| **Edition** | Tested with a European disc whose `default.xex` is version 0.0.0.5 (the `ru` code path). The English Rev 1 build (`en`) has not been tried on Android. |
| **Performance** | Normandy at a locked 30 FPS, about 10 % CPU and 30 % GPU (Medium preset, Turnip); 60 FPS shown with LSFG 2x. |
| **Not done yet** | Touch controls, an in-app game-folder picker, mounting the `.iso` directly, release signing. |

## What you need

- Your Xbox 360 disc image of Mass Effect, and a PC (Linux or WSL) to prepare the game files and build the APK.
- An Android device as above, with enough storage for the game folder (about 9 GB: the 7 GB disc plus a 1 GB shader
  library).
- Optional: a Turnip driver package (an adrenotools-style `.zip` with `meta.json`), and `Lossless.dll` from your own copy
  of Lossless Scaling if you want frame generation.

## Setting up

### 1. Prepare the game folder (on the PC)

The game reads a plain folder. Put it on the SD card or internal storage at `roms/xbox360/masseffect/` or `masseffect/`;
the launcher searches every mounted volume for either:

```text
<volume>/roms/xbox360/masseffect/
  ├── masseffect.toml              (settings: copy app/masseffect_android.toml)
  ├── masseffect_prewarm_list.bin  (pipeline list of your edition: app/prewarm/masseffect_prewarm_list-<edition>.bin)
  ├── masseffect_shaders.mesp      (the game's shaders translated to SPIR-V)
  ├── masseffect_shaders.mesp.idx  (its index)
  └── game_root/                   (your disc's files: default.xex, Layer0/, Layer1/)
```

- **`game_root`:** `python3 tools/extract_iso.py "Mass Effect.iso"` extracts it to `assets/game_root` (7-Zip cannot
  read the Xbox partition).
  `$SystemUpdate/`, `FillerFiles/` and `nxeart` are not needed.
- **Shader library:** built from your disc's packages, as in [docs/building.md](docs/building.md) (step 7). The upstream
  [browser installer](https://nebadasswifty.github.io/masseffect-nx/) also builds it locally: take the `.mesp`, `.mesp.idx`
  and prewarm list from its zip and leave out the `.nro` and its `masseffect.toml`.
- **Settings:** use [app/masseffect_android.toml](app/masseffect_android.toml) as `masseffect.toml`. The Switch file
  turns on Switch-only features.

The edition of the disc must match the edition the APK was built for (see [Building](#building)).

### 2. Install and start

1. Install the APK (`adb install -r app-debug.apk`).
2. Open **Mass Effect** and grant all-files access when the launcher asks for it (it needs it to read the game folder).
3. The launcher finds the folder by itself. Press **Play**.

The first start shows a **PREPARING SHADERS** screen while the driver compiles the game's pipelines (a few minutes on
the Retroid). They are saved in the game folder, so later starts take about two seconds. Changing the driver compiles
them again.

## Launcher settings

The launcher is controlled with the D-pad. Its settings are passed to the game at launch and override `masseffect.toml`.

- **Graphics:** a resolution preset (**Low** 640x352, **Medium** 960x544 (the default), **High** 1280x720, the Xbox 360's
  own), the game's 2x MSAA (only at High), anisotropic filtering (off to 16x) and shadow quality. The game is capped at
  30 FPS like on the Xbox 360; higher displayed rates come from LSFG.
- **Overlay:** an on-screen line with any of FPS, driver, CPU, GPU and battery.
- **Drivers:** import a Turnip `.zip` and choose it, or go back to the system driver. A driver that fails to load falls
  back to the system one, and the overlay says so.
- **LSFG frame generation:** import `Lossless.dll` and turn it on for 2x (30 real frames + 30 generated on a 60 Hz
  screen), with a flow scale of 50, 75 or 100 % and a performance mode. It uses
  [Bloodframe](https://github.com/ducvd89/bloodframe) with the shaders of your own `Lossless.dll`.

## Controls

The device's controller stands in for the Xbox 360 controller, button for button. Rumble is on (`input_rumble`).

**In-game quick settings:** swipe from the middle of the left screen edge to the right. A panel slides in over the game
(which keeps running) with the overlay switches, a frame generation on/off switch (when the game was started with LSFG)
and **Exit the game** (press twice). Use it by touch or with the D-pad, **A** and **B**; while it is open, the
buttons do not reach the game. Swipe left, press **B** or tap outside the panel to close it. Overlay changes are saved
for the next launch; graphics settings still need a restart from the launcher.

| Button | Action |
| :--- | :--- |
| **A** | Interact / Confirm / Take Cover |
| **B** | Cancel / Exit / Storm (Sprint) |
| **X** | Draw & Holster Weapon / Reload |
| **Y** | First Aid (Medi-Gel) |
| **RT** | Fire Weapon / Vehicle Cannon |
| **LT** | Target Lock / Zoom / Vehicle Thruster |
| **RB** | Weapon Wheel (Pause Combat) |
| **LB** | Biotic & Tech Power Wheel (Pause Combat) |
| **Start** | System Menu / Pause |
| **Back / Select** | Codex & Journal / Equipment |
| **Left Stick** | Movement / Mako Steering |
| **Right Stick** | Camera / Turret Aim |
| **L3 / R3** | Crouch / Scope Zoom |
| **D-Pad** | Squad Orders (Attack, Move, Regroup) |

## Performance

What made the difference on the Retroid, in order of effect (details and measurements in
[PORTING_ANDROID.md](PORTING_ANDROID.md)):

- **Turnip** instead of the Qualcomm driver, for correct images.
- **LSFG on its own thread.** Run on the GPU ring thread, its waits serialized the frame: Normandy fell to 15-21 FPS.
  On the presenter's thread it costs no real frames.
- **The fast cores.** The game, render, GPU ring and presenter threads are pinned to the big and prime cores; background
  helpers use the little ones.
- **ARMv8.2-A with LSE atomics** (`-march=armv8.2-a+lse+fp16+dotprod`) instead of baseline ARMv8.0.
- **Android settings:** native LZO decompression, the runtime self-checks off, and a pipeline cache large enough for
  Turnip (about 66 MB).

Logs are written to the app's private folder (`files/masseffect/logs/`) and to logcat (`adb logcat -s rexglue`).

## Building

Linux or WSL, with the Android SDK (NDK 29.0.14206865 and its CMake 3.31.6: the system CMake 3.22 is too old), Python 3,
Ninja, a host C++ compiler for the code generator, and your own `default.xex`. The recompiled game code is generated
from your disc and is specific to its edition.

```sh
export PATH=$HOME/Android/Sdk/cmake/3.31.6/bin:$PATH ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/29.0.14206865

python3 tools/fetch_thirdparty.py                               # SDL3, FFmpeg, fmt... (once)
python3 tools/extract_iso.py "Mass Effect.iso"                  # into assets/game_root (once)
tools/build_host.sh                                             # the code generator
tools/edition.sh ru codegen                                     # or tools/codegen.sh for the English edition (en)

tools/android/build_native.sh sdk Release                       # ReXGlue runtime for arm64
tools/android/build_bloodframe.sh                               # LSFG library, optional
EDITION=ru tools/android/build_native.sh app Release            # libmain.so: the recompiled game

cd android-project
./gradlew assembleDebug testDebugUnitTest lintDebug             # app/build/outputs/apk/debug/app-debug.apk
```

`android-project/gradle.properties` selects which edition's native build goes into the APK (`meEdition=ru` or `en`).
The full steps, including the host tools for the shader library, are in [PORTING_ANDROID.md](PORTING_ANDROID.md)
(Milestone 5) and [docs/building.md](docs/building.md).

| Folder | Contents |
| --- | --- |
| `android-project/` | The APK: launcher (Jetpack Compose), game activity (SDL), driver and LSFG import, overlay |
| `app/` | The game: hooks, native renderer, configuration (`masseffect_android.toml`), CMake project |
| `sdk/` | ReXGlue SDK with the Android (and Horizon) platform layers, Bloodframe and libadrenotools |
| `editions/` | Per-edition overlays and address maps (`ru`) |
| `shaders/` | XenosRecomp with this port's changes and the shader library tools |
| `tools/` | Code generation, build scripts (`tools/android/`), analysis tools |
| `tests/` | Standalone tests of the port's logic |
| `docs/` | Documentation, mostly written for the Switch port |
| `mesa/`, `installer/` | Switch only: the NVK driver patch and the browser installer |

## How it works

- **The game's code is translated, not emulated.** ReXGlue turns every function of `default.xex` into C++ and gives the
  game what it expects from an Xbox 360: its kernel, files, audio and controllers. The Android layer adds memory
  (`ASharedMemory`), threads, crash handling, SDL3 for the window, audio and input, and a Compose launcher.
- **Its own renderer.** The game keeps its Direct3D layer, which writes GPU commands; the port reads them and draws the
  same frame with Vulkan, imitating the Xbox 360's 10 MB of EDRAM. The busiest game functions run as native code.
- **Shaders translated beforehand** with [XenosRecomp](https://github.com/hedge-dev/XenosRecomp) and DXC into one
  library, `masseffect_shaders.mesp`.
- **Custom drivers** are loaded with [libadrenotools](https://github.com/bylaws/libadrenotools).

[docs/README.md](docs/README.md) explains the whole port in six steps and [docs/glossary.md](docs/glossary.md) every
technical word. Most of `docs/` describes the Switch build, but the renderer, shaders, code generation and editions are
shared.

## Nintendo Switch

The Switch and Switch 2 builds come from the upstream project and are still in this tree (`__SWITCH__` code paths,
`mesa/`, `installer/`), but this fork does not build or test them. For the Switch, use
[masseffect-nx](https://github.com/nebadasSwifty/masseffect-nx) and its
[releases](https://github.com/nebadasSwifty/masseffect-nx/releases): its README covers installation, the NSP, controls,
clocks and settings.

## Known issues

- The stock Qualcomm driver has image errors (see [Status](#status)); use Turnip.
- A few seconds of frame drops early in the new-game sequence while pipelines and data load.
- No touch controls yet; a controller is needed.
- Shared with the Switch build (game-side problems): [docs/known-issues.md](docs/known-issues.md).

## Credits & Acknowledgments

- **[NebadasSwifty](https://github.com/nebadasSwifty/masseffect-nx)** — masseffect-nx, the Nintendo Switch port this
  fork is based on: the recompilation setup, the native renderer, the shader pipeline and nearly all the game work.
- **BioWare and Electronic Arts** — Creators of Mass Effect. This is an unofficial, non-commercial fan-made port with no affiliation.
- **[jvankooo](https://github.com/jvankooo/masseffect-cinnamon)** — Mass Effect Cinnamon: the 30 FPS work on stock clocks (no game MSAA, no guest depth prepass, size-based culling, inline texture updates, the shader loading screen, FXAA), real occlusion for lens flares, the black-cutscene motion blur fix, gyro aiming and the Windows build, all merged into the source.
- **[StevensND](https://github.com/StevensND)** — Creator of [NFSMW-NX](https://github.com/StevensND/NFSMW-NX), whose pioneer work on running statically recompiled Xbox 360 games on Nintendo Switch served as foundational inspiration and technical reference. *(StevensND is not affiliated with, endorsing, or responsible for this port.)*
- **[madelrandel-blip](https://github.com/madelrandel-blip/NFSMW-Recompiled)** — NFSMW Recompiled, the recompilation project the Switch port started from.
- **[Tom Clay](https://github.com/rexglue/rexglue-sdk)** — The ReXGlue SDK, built on the research of the **[Xenia](https://xenia.jp)** team.
- **[hedge-dev](https://github.com/hedge-dev/XenosRecomp)** — XenosRecomp, the Xenos shader translator.
- **[bylaws](https://github.com/bylaws/libadrenotools)** — libadrenotools, for loading custom Vulkan drivers.
- **[ducvd89](https://github.com/ducvd89/bloodframe)** — Bloodframe, the LSFG frame generation library (based on lsfg-vk 1.0).
- **[Mesa](https://mesa3d.org)** — Turnip, the open-source Adreno Vulkan driver.
- **[SDL](https://www.libsdl.org)** — window, audio and input on Android.
- All third-party libraries listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Legal

No affiliation with Electronic Arts or BioWare. "Mass Effect" is a trademark of Electronic Arts Inc. This repository
contains no assets or program code from the original game; you must provide your own legally obtained copy, and the
game files are prepared from it on your own computer. Lossless Scaling's `Lossless.dll` is not included either: frame
generation uses your own copy.

Copyright (c) 2026 xmsanchez (Android port), based on masseffect-nx, Copyright (c) 2026 NebadasSwifty
(original Nintendo Switch port). Source code is provided under the GPL-3.0 License (see [LICENSE](LICENSE)), which the
port inherits from the project it started from. The SDK changes are under the SDK's BSD-3-Clause license, and the shader
translator and Mesa changes under MIT, so other ports can reuse them (see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)).
