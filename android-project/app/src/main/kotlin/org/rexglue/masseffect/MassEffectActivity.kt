package org.rexglue.masseffect

import android.os.Bundle
import android.os.Process
import android.system.Os
import org.libsdl.app.SDLActivity
import org.rexglue.masseffect.data.DeviceStatsReader
import org.rexglue.masseffect.data.OVERLAY_ALL
import org.rexglue.masseffect.data.OverlaySettings
import org.rexglue.masseffect.data.locateGameFolder
import org.rexglue.masseffect.data.validateGpuDriverSelection
import org.rexglue.masseffect.ui.FpsOverlay
import org.rexglue.masseffect.ui.LauncherViewModel
import org.rexglue.masseffect.ui.driverTag

/**
 * Hosts the recompiled game: SDLActivity loads libSDL3.so and libmain.so (whose NEEDED entries pull in
 * librexruntime.so and libc++_shared.so from the same native library folder) and runs its SDL_main.
 * Runs in its own process (":game"), which ends with the activity: see onDestroy.
 */
class MassEffectActivity : SDLActivity() {
    private var fpsOverlay: FpsOverlay? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The SDK's GetUserFolder() reads XDG_DATA_HOME: point it at app-private storage (config, cache, logs)
        // before SDL_main starts.
        Os.setenv("XDG_DATA_HOME", filesDir.absolutePath, true)
        // The game's own files (game_root/, shaders, masseffect.toml, cache/) come from the game folder:
        // me::packaged::AppFolder() reads this variable. Unset, the game falls back to the executable folder and
        // an explicit --game_data_root in the "args" extra still works.
        val gameFolder = intent?.getStringExtra(EXTRA_GAME_FOLDER) ?: locateGameFolder(this)?.absolutePath
        if (!gameFolder.isNullOrBlank()) {
            Os.setenv(GAME_FOLDER_VARIABLE, gameFolder, true)
        }
        // Mesa (Turnip) keeps its shader disk cache under XDG_CACHE_HOME.
        Os.setenv("XDG_CACHE_HOME", cacheDir.absolutePath, true)
        exportGpuDriver()
        super.onCreate(savedInstanceState)
        val layout = mLayout
        val overlay = OverlaySettings.fromMask(
            intent?.getIntExtra(EXTRA_OVERLAY_ITEMS, OVERLAY_ALL) ?: OVERLAY_ALL,
            enabled = intent?.getBooleanExtra(EXTRA_SHOW_FPS, false) == true,
        )
        if (overlay.visible && layout != null) {
            // The device sensors are only read when one of their lines is shown.
            val deviceStats = if (overlay.cpu || overlay.gpu || overlay.battery) {
                DeviceStatsReader(applicationContext, ::gpuBusyNanosOrNull)
            } else {
                null
            }
            val driverLabel = intent?.getStringExtra(EXTRA_GPU_DRIVER_LABEL)
            fpsOverlay = FpsOverlay(
                ::presentedFramesOrNull,
                deviceStats?.let { it::read },
                readDriverTag = { driverTag(vulkanDriverStateOrNull(), driverLabel) },
                items = overlay,
                generatedFrames = ::generatedFramesOrNull,
            ).also { it.attach(layout) }
        }
    }

    /**
     * Hands the launcher's driver to the SDK (vulkan_instance.cpp opens it with libadrenotools). Set before
     * SDL_main starts, so no other thread reads the environment yet; cleared for the system driver or an invalid
     * request, since the process may have been started by an earlier launch.
     */
    private fun exportGpuDriver() {
        val selection = validateGpuDriverSelection(
            LauncherViewModel.gpuDriversRoot(applicationContext),
            intent?.getStringExtra(EXTRA_GPU_DRIVER_DIR),
            intent?.getStringExtra(EXTRA_GPU_DRIVER_LIBRARY),
        )
        if (selection != null) {
            Os.setenv(DRIVER_DIR_VARIABLE, selection.dir.absolutePath, true)
            Os.setenv(DRIVER_NAME_VARIABLE, selection.libraryName, true)
        } else {
            Os.unsetenv(DRIVER_DIR_VARIABLE)
            Os.unsetenv(DRIVER_NAME_VARIABLE)
        }
    }

    override fun onResume() {
        super.onResume()
        fpsOverlay?.start()
    }

    override fun onPause() {
        fpsOverlay?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        // SDL_main cannot run twice in one process (guest memory and statics stay set up): end the process so the
        // next launch starts clean instead of Android reusing the cached one.
        if (isFinishing) {
            Process.killProcess(Process.myPid())
        }
    }

    override fun getLibraries(): Array<String> = arrayOf("SDL3", "main")

    override fun getArguments(): Array<String> = parseLaunchArguments(intent?.getStringExtra(EXTRA_ARGUMENTS))

    companion object {
        const val EXTRA_ARGUMENTS = "args"
        const val EXTRA_SHOW_FPS = "show_fps"
        /** Bitmask of the overlay items (OVERLAY_* in GameSettings.kt); all of them when absent. */
        const val EXTRA_OVERLAY_ITEMS = "overlay_items"
        const val EXTRA_GAME_FOLDER = "game_folder"
        const val EXTRA_GPU_DRIVER_DIR = "gpu_driver_dir"
        const val EXTRA_GPU_DRIVER_LIBRARY = "gpu_driver_library"
        const val EXTRA_GPU_DRIVER_LABEL = "gpu_driver_label"
        private const val GAME_FOLDER_VARIABLE = "MASSEFFECT_GAME_FOLDER"
        private const val DRIVER_DIR_VARIABLE = "REX_VULKAN_DRIVER_DIR"
        private const val DRIVER_NAME_VARIABLE = "REX_VULKAN_DRIVER_NAME"

        /** Which Vulkan driver the game opened (me_android_jni.cpp): 0 not yet, 1 system, 2 custom, 3 fallback. */
        @JvmStatic
        private external fun nativeVulkanDriverState(): Int

        private fun vulkanDriverStateOrNull(): Int? =
            try {
                nativeVulkanDriverState()
            } catch (_: UnsatisfiedLinkError) {
                null
            }

        /** Presented guest frames, counted in libmain.so (me_android_jni.cpp). */
        @JvmStatic
        private external fun nativePresentedFrames(): Long

        /** GPU busy nanoseconds measured with the renderer's timestamps (me_android_jni.cpp). */
        @JvmStatic
        private external fun nativeGpuBusyNanos(): Long

        private fun gpuBusyNanosOrNull(): Long? =
            try {
                nativeGpuBusyNanos()
            } catch (_: UnsatisfiedLinkError) {
                null
            }

        /** Frames made by frame generation that were presented (me_android_jni.cpp); 0 while it is off. */
        @JvmStatic
        private external fun nativeGeneratedFrames(): Long

        private fun generatedFramesOrNull(): Long? =
            try {
                nativeGeneratedFrames()
            } catch (_: UnsatisfiedLinkError) {
                null
            }

        // Null until SDLActivity has loaded libmain.so (or when it failed to load).
        private fun presentedFramesOrNull(): Long? =
            try {
                nativePresentedFrames()
            } catch (_: UnsatisfiedLinkError) {
                null
            }
    }
}
