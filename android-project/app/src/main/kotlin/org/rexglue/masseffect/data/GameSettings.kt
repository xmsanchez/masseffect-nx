package org.rexglue.masseffect.data

/**
 * Internal render resolution. The scene height stays a multiple of 32 (the Xbox 360's EDRAM tiles). The guest video
 * mode never goes below 960x540: the SDK clamps its height to 480 and up, and a smaller mode would turn 4:3.
 * HIGH passes 0x0, the game's own 1280x720, which leaves the resolution hooks (me_resolution.cpp) off.
 */
enum class ResolutionPreset(
    val sceneWidth: Int,
    val sceneHeight: Int,
    val videoWidth: Int,
    val videoHeight: Int,
) {
    LOW(640, 352, 960, 540),
    MEDIUM(960, 544, 960, 540),
    HIGH(0, 0, 1280, 720),
    ;

    /** The game counts as HD (and keeps its 2x MSAA) only from 1280 wide or 720 tall (xboxkrnl_video.cpp). */
    val isHd: Boolean get() = videoWidth >= 1280 || videoHeight >= 720
}

/** Shadow map size, as a percentage of the Xbox 360's 1600x1600 (masseffect_native_shadows_scale). */
enum class ShadowQuality(val percent: Int) {
    HIGH(100),
    MEDIUM(64),
}

val ANISOTROPY_LEVELS = listOf(0, 2, 4, 8, 16)

data class GraphicsSettings(
    val resolution: ResolutionPreset = ResolutionPreset.MEDIUM,
    /** The game's own 2x MSAA; it only exists in HD video modes, i.e. at [ResolutionPreset.HIGH]. */
    val msaa: Boolean = true,
    val anisotropy: Int = 0,
    val shadows: ShadowQuality = ShadowQuality.HIGH,
) {
    val msaaActive: Boolean get() = msaa && resolution.isHd
}

/** What the in-game overlay shows. Items are stored as a bitmask (see [toMask]). */
data class OverlaySettings(
    val enabled: Boolean = true,
    val fps: Boolean = true,
    val driver: Boolean = true,
    val cpu: Boolean = true,
    val gpu: Boolean = true,
    val battery: Boolean = true,
) {
    fun toMask(): Int =
        (if (fps) OVERLAY_FPS else 0) or (if (driver) OVERLAY_DRIVER else 0) or (if (cpu) OVERLAY_CPU else 0) or
            (if (gpu) OVERLAY_GPU else 0) or (if (battery) OVERLAY_BATTERY else 0)

    /** Whether the game should show an overlay at all. */
    val visible: Boolean get() = enabled && toMask() != 0

    companion object {
        fun fromMask(mask: Int, enabled: Boolean = true) = OverlaySettings(
            enabled = enabled,
            fps = mask and OVERLAY_FPS != 0,
            driver = mask and OVERLAY_DRIVER != 0,
            cpu = mask and OVERLAY_CPU != 0,
            gpu = mask and OVERLAY_GPU != 0,
            battery = mask and OVERLAY_BATTERY != 0,
        )
    }
}

const val OVERLAY_FPS = 1
const val OVERLAY_DRIVER = 2
const val OVERLAY_CPU = 4
const val OVERLAY_GPU = 8
const val OVERLAY_BATTERY = 16
const val OVERLAY_ALL = OVERLAY_FPS or OVERLAY_DRIVER or OVERLAY_CPU or OVERLAY_GPU or OVERLAY_BATTERY

/** Motion estimation resolution choices for frame generation, in percent (framegen_flow_scale). */
val FLOW_SCALE_LEVELS = listOf(50, 75, 100)

/** LSFG frame generation (2x: 30 real + 30 generated frames per second on a 60 Hz screen). */
data class FrameGenerationSettings(
    val enabled: Boolean = false,
    val flowScale: Int = 100,
    val performance: Boolean = false,
)

data class LauncherPreferences(
    val graphics: GraphicsSettings = GraphicsSettings(),
    val overlay: OverlaySettings = OverlaySettings(),
    val frameGeneration: FrameGenerationSettings = FrameGenerationSettings(),
)

/**
 * Game command-line cvars for [graphics]. The command line overrides masseffect.toml (sdk/src/core/cvar.cpp), so
 * these always win over the same keys in the game folder's config. MSAA is only passed in HD modes: below them the
 * game turns it off by itself.
 */
fun gameArguments(graphics: GraphicsSettings): List<String> = buildList {
    val resolution = graphics.resolution
    add("--masseffect_scene_width=${resolution.sceneWidth}")
    add("--masseffect_scene_height=${resolution.sceneHeight}")
    add("--video_mode_width=${resolution.videoWidth}")
    add("--video_mode_height=${resolution.videoHeight}")
    if (resolution.isHd) add("--masseffect_game_msaa=${if (graphics.msaa) 1 else 0}")
    add("--masseffect_anisotropic_native=${graphics.anisotropy}")
    add("--masseffect_native_shadows_scale=${graphics.shadows.percent}")
}

/**
 * Game cvars for frame generation; nothing when it is off or there is no Lossless.dll ([dllPath] null). The
 * swapchain is made FIFO so the generated frame and the real one are each shown for one refresh (MAILBOX
 * would replace the first with the second). Runs presentation on its own thread with the Switch-1 1.5 ms
 * give-up limit disabled so LSFG's blocking waits and FIFO presents do not stall the GPU ring thread.
 */
fun frameGenerationArguments(settings: FrameGenerationSettings, dllPath: String?): List<String> {
    if (!settings.enabled || dllPath.isNullOrEmpty()) return emptyList()
    return listOf(
        "--framegen_lsfg_dll=$dllPath",
        "--framegen_flow_scale=${settings.flowScale}",
        "--framegen_performance=${settings.performance}",
        "--vulkan_allow_present_mode_immediate=false",
        "--vulkan_allow_present_mode_mailbox=false",
        "--vulkan_allow_present_mode_fifo_relaxed=false",
        "--present_own_thread=true",
        "--present_thread_wait_media_max_us=0",
    )
}

/** A stored flow scale, or 100 when it is not one of [FLOW_SCALE_LEVELS]. */
fun flowScaleOrDefault(value: Int?): Int = value?.takeIf { it in FLOW_SCALE_LEVELS } ?: 100

/** Reads a stored enum name; anything unknown (an older or newer app version) gives [default]. */
inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default

/** A stored anisotropy level, or 0 when it is not one of [ANISOTROPY_LEVELS]. */
fun anisotropyOrDefault(value: Int?): Int = value?.takeIf { it in ANISOTROPY_LEVELS } ?: 0
