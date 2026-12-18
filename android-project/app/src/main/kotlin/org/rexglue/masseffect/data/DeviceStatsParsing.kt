package org.rexglue.masseffect.data

// Fields after the command name: state is index 0, utime 11 and stime 12 (fields 14 and 15 of proc(5)).
private const val STAT_UTIME_INDEX = 11
private const val STAT_STIME_INDEX = 12
private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val PERCENT = 100.0
private const val MILLI = 1000.0
private const val TENTHS = 10.0
private const val MICRO_TIMES_MILLI = 1_000_000_000.0

/** CPU time this process has used so far, in clock ticks (utime + stime of /proc/self/stat). */
fun parseProcessCpuTicks(stat: String): Long? {
    // The command name (field 2) may hold spaces: count the fields after its closing parenthesis.
    val afterName = stat.substringAfterLast(')', missingDelimiterValue = "").trim()
    val fields = afterName.split(Regex("\\s+"))
    if (fields.size <= STAT_STIME_INDEX) return null
    val user = fields[STAT_UTIME_INDEX].toLongOrNull() ?: return null
    val system = fields[STAT_STIME_INDEX].toLongOrNull() ?: return null
    return user + system
}

/** The process's share of all cores between two samples, 0-100. */
fun processCpuPercent(ticksUsed: Long, elapsedNanos: Long, ticksPerSecond: Long, cores: Int): Double? {
    if (ticksUsed < 0 || elapsedNanos <= 0 || ticksPerSecond <= 0 || cores <= 0) return null
    val busySeconds = ticksUsed.toDouble() / ticksPerSecond
    return busySeconds * NANOS_PER_SECOND / elapsedNanos / cores * PERCENT
}

/** Thermal zone temperatures are in millidegrees Celsius. */
fun milliCelsius(text: String): Double? = text.trim().toLongOrNull()?.let { it / MILLI }

/** The battery broadcast's EXTRA_TEMPERATURE is in tenths of a degree. */
fun tenthsCelsius(value: Int): Double = value / TENTHS

/** Battery power from BATTERY_PROPERTY_CURRENT_NOW (microamps, sign varies by device) and millivolts. */
fun batteryWatts(currentMicroAmps: Long, voltageMilliVolts: Int): Double =
    kotlin.math.abs(currentMicroAmps) * voltageMilliVolts / MICRO_TIMES_MILLI

/** GPU busy share of the wall-clock interval, 0-100 (the GPU can overlap submissions, so it is capped). */
fun gpuBusyPercent(busyNanos: Long, elapsedNanos: Long): Double? {
    if (busyNanos < 0 || elapsedNanos <= 0) return null
    return minOf(PERCENT, busyNanos * PERCENT / elapsedNanos)
}

/** Exponential moving average used to steady the battery current between one-second samples. */
fun smoothed(previous: Double?, sample: Double, weight: Double = CURRENT_SMOOTHING): Double =
    if (previous == null) sample else previous + weight * (sample - previous)

/** Minutes until empty at the given average drain; null when the drain is too small to estimate. */
fun minutesUntilEmpty(chargeMicroAmpHours: Long, drainMicroAmps: Double): Long? {
    if (chargeMicroAmpHours <= 0 || drainMicroAmps < MIN_DRAIN_MICRO_AMPS) return null
    return (chargeMicroAmpHours / drainMicroAmps * MINUTES_PER_HOUR).toLong()
}

private const val CURRENT_SMOOTHING = 0.1
private const val MIN_DRAIN_MICRO_AMPS = 10_000.0
private const val MINUTES_PER_HOUR = 60.0
