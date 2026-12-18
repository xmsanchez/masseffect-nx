package org.rexglue.masseffect.ui

import org.rexglue.masseffect.data.DeviceStats
import org.rexglue.masseffect.data.OverlaySettings
import java.util.Locale

/** Presented frame count at one moment, as polled from the native counter. */
data class FrameSample(val frames: Long, val nanos: Long)

data class FrameRate(val fps: Double, val frameTimeMs: Double)

private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val NANOS_PER_MILLI = 1_000_000.0
private const val MILLIS_PER_SECOND = 1_000.0
private const val MISSING = "--"

/** Average rate between two samples; null when no time passed or the counter went backwards. */
fun frameRateBetween(previous: FrameSample, current: FrameSample): FrameRate? {
    val elapsedNanos = current.nanos - previous.nanos
    val frames = current.frames - previous.frames
    if (elapsedNanos <= 0 || frames < 0) return null
    val fps = frames * NANOS_PER_SECOND / elapsedNanos
    val frameTimeMs = if (frames == 0L) elapsedNanos / NANOS_PER_MILLI else MILLIS_PER_SECOND / fps
    return FrameRate(fps, frameTimeMs)
}

fun FrameRate.label(): String = String.format(Locale.US, "%.1f FPS  %.0f ms", fps, frameTimeMs)

/**
 * With frame generation: "real/shown FPS", e.g. "30.0/60.0 FPS  33 ms  LSFG" (shown = real + generated);
 * without generated frames (off, or not running) the plain [label].
 */
fun FrameRate.labelWithGenerated(generated: FrameRate?): String {
    if (generated == null || generated.fps < MIN_GENERATED_FPS) return label()
    return String.format(Locale.US, "%.1f/%.1f FPS  %.0f ms  LSFG", fps, fps + generated.fps, frameTimeMs)
}

private const val MIN_GENERATED_FPS = 0.5

/** The overlay's text: frame rate (and the Vulkan driver), then the game's CPU load (share of all cores) and temperatures, then the battery. */
/**
 * The overlay's lines, keeping only the [items] shown: "FPS ms driver" / "CPU % °C   GPU % °C" / "BAT % °C W time".
 * Hidden parts and lines left empty are dropped; an empty result means there is nothing to show yet.
 */
fun overlayText(
    rate: FrameRate?,
    stats: DeviceStats?,
    driver: String? = null,
    items: OverlaySettings = OverlaySettings(),
    generated: FrameRate? = null,
): String {
    val fpsLine = listOfNotNull(
        if (items.fps) rate?.labelWithGenerated(generated) ?: "$MISSING FPS" else null,
        if (items.driver) driver else null,
    ).joinToString("  ")
    val loadLine = if (stats == null) "" else listOfNotNull(
        if (items.cpu) "CPU ${percent(stats.cpuPercent)} ${celsius(stats.cpuCelsius)}" else null,
        if (items.gpu) "GPU ${percent(stats.gpuPercent)} ${celsius(stats.gpuCelsius)}" else null,
    ).joinToString("   ")
    val batteryLine = if (stats == null || !items.battery) "" else {
        val power = stats.batteryWatts?.let { String.format(Locale.US, "%.1f W", it) } ?: "$MISSING W"
        "BAT ${percent(stats.batteryPercent?.toDouble())} ${celsius(stats.batteryCelsius)} $power" +
            batteryTime(stats.charging, stats.batteryMinutes)
    }
    return listOf(fpsLine, loadLine, batteryLine).filter { it.isNotEmpty() }.joinToString("\n")
}

private fun percent(value: Double?): String = value?.let { String.format(Locale.US, "%.0f%%", it) } ?: "$MISSING%"

private fun celsius(value: Double?): String = value?.let { String.format(Locale.US, "%.0f°C", it) } ?: "$MISSING°C"

private const val MINUTES_PER_HOUR = 60

/** " ~3h05m left" while discharging, " full in 1h10m" while charging, " charging" without an estimate. */
private fun batteryTime(charging: Boolean, minutes: Long?): String {
    val duration = minutes?.let { String.format(Locale.US, "%dh%02dm", it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }
    return when {
        charging && duration != null -> " full in $duration"
        charging -> " charging"
        duration != null -> " ~$duration left"
        else -> ""
    }
}

private const val DRIVER_SYSTEM = 1
private const val DRIVER_CUSTOM = 2
private const val DRIVER_SYSTEM_FALLBACK = 3

/** Short name of the Vulkan driver in use, from the native state (see MassEffectActivity); null until it is known. */
fun driverTag(state: Int?, customLabel: String?): String? = when (state) {
    DRIVER_SYSTEM -> "System"
    DRIVER_CUSTOM -> customLabel?.takeIf { it.isNotBlank() } ?: "Custom"
    DRIVER_SYSTEM_FALLBACK -> "System (custom failed)"
    else -> null
}
