package org.rexglue.masseffect.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File

/** One reading of the device's load and temperatures. A null field could not be read on this device. */
data class DeviceStats(
    val cpuPercent: Double? = null,
    val cpuCelsius: Double? = null,
    val gpuPercent: Double? = null,
    val gpuCelsius: Double? = null,
    val batteryPercent: Int? = null,
    val batteryCelsius: Double? = null,
    val batteryWatts: Double? = null,
    val charging: Boolean = false,
    /** Discharging: minutes until empty at the recent average drain. Charging: Android's minutes until full. */
    val batteryMinutes: Long? = null,
)

/**
 * Reads the game process's CPU load (/proc/self/stat), the CPU and GPU temperatures (the hottest "cpu-*" and
 * "gpuss-*" thermal zones) and the battery (BatteryManager). Every source is optional: a file the app may not read
 * just leaves its field null. System-wide CPU load (/proc/stat) and the Adreno kgsl files (GPU load) are denied to
 * apps on the Retroid (Android 15), although `run-as` can read them: GPU load comes from the game's own GPU
 * timestamps instead ([gpuBusyNanos]). Not thread-safe: call [read] from one thread.
 */
class DeviceStatsReader(
    private val context: Context,
    /** GPU busy nanoseconds since startup, from the game's own GPU timestamps; null while unavailable. */
    private val gpuBusyNanos: () -> Long? = { null },
) {
    private val batteryManager = context.getSystemService(BatteryManager::class.java)
    private val cpuThermalZones: List<File> = findThermalZones { it.startsWith("cpu-") }
    private val gpuThermalZones: List<File> = findThermalZones { it.startsWith("gpuss-") }
    private val ticksPerSecond = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(0L)
    private val cores = Runtime.getRuntime().availableProcessors()
    private var previousTicks: Long? = null
    private var previousNanos = 0L
    private var previousGpuNanos: Long? = null
    private var previousGpuWallNanos = 0L
    private var averageDrainMicroAmps: Double? = null

    fun read(): DeviceStats {
        val now = SystemClock.elapsedRealtimeNanos()
        val ticks = readText(PROC_SELF_STAT)?.let(::parseProcessCpuTicks)
        val cpuPercent = previousTicks?.let { previous ->
            ticks?.let { processCpuPercent(it - previous, now - previousNanos, ticksPerSecond, cores) }
        }
        if (ticks != null) {
            previousTicks = ticks
            previousNanos = now
        }
        val gpuNanos = gpuBusyNanos()
        val gpuPercent = previousGpuNanos?.let { previous ->
            gpuNanos?.let { gpuBusyPercent(it - previous, now - previousGpuWallNanos) }
        }
        if (gpuNanos != null) {
            previousGpuNanos = gpuNanos
            previousGpuWallNanos = now
        }
        val battery = readBatteryIntent()
        val voltage = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val current = batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Long.MIN_VALUE }
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return DeviceStats(
            cpuPercent = cpuPercent,
            cpuCelsius = hottest(cpuThermalZones),
            gpuPercent = gpuPercent,
            gpuCelsius = hottest(gpuThermalZones),
            batteryPercent = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 },
            batteryCelsius = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.takeIf { it != Int.MIN_VALUE }?.let(::tenthsCelsius),
            batteryWatts = if (current != null && voltage != null) batteryWatts(current, voltage) else null,
            charging = charging,
            batteryMinutes = batteryMinutes(charging, current),
        )
    }

    private fun batteryMinutes(charging: Boolean, currentMicroAmps: Long?): Long? {
        if (charging) {
            averageDrainMicroAmps = null
            return batteryManager?.computeChargeTimeRemaining()?.takeIf { it > 0 }?.let { it / MILLIS_PER_MINUTE }
        }
        val drain = currentMicroAmps?.let { kotlin.math.abs(it).toDouble() } ?: return null
        averageDrainMicroAmps = smoothed(averageDrainMicroAmps, drain)
        val charge = batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it > 0 && it != Long.MIN_VALUE } ?: return null
        return averageDrainMicroAmps?.let { minutesUntilEmpty(charge, it) }
    }

    // A sticky broadcast: registering a null receiver only returns the last battery state.
    private fun readBatteryIntent(): Intent? = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
    }.getOrNull()

    private companion object {
        val PROC_SELF_STAT = File("/proc/self/stat")
        const val MILLIS_PER_MINUTE = 60_000L
        val THERMAL_ROOT = File("/sys/class/thermal")

        fun readText(file: File): String? = runCatching { file.readText() }.getOrNull()

        fun hottest(zones: List<File>): Double? =
            zones.mapNotNull { zone -> readText(File(zone, "temp"))?.let(::milliCelsius) }.maxOrNull()

        fun findThermalZones(typeMatches: (String) -> Boolean): List<File> =
            THERMAL_ROOT.listFiles { file -> file.name.startsWith("thermal_zone") }.orEmpty()
                .filter { zone -> readText(File(zone, "type"))?.trim()?.let(typeMatches) == true }
    }
}
