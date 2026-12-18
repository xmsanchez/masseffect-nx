package org.rexglue.masseffect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceStatsParsingTest {
    @Test
    fun processTicksAreUserPlusSystem() {
        val stat = "1234 (Main Thread (F8) R 1 2 3 0 -1 4194304 545 0 0 0 700 300 0 0 20 0 1 0 1467014"
        assertEquals(1000L, parseProcessCpuTicks(stat))
        assertNull(parseProcessCpuTicks("garbage"))
        assertNull(parseProcessCpuTicks("1 (x) R 1 2"))
    }

    @Test
    fun processCpuIsAShareOfAllCores() {
        // 200 ticks at 100 Hz = 2 s of CPU in 1 s of wall time, on 8 cores: 25 %.
        assertEquals(25.0, processCpuPercent(200, 1_000_000_000, 100, 8)!!, 1e-9)
        assertNull(processCpuPercent(200, 0, 100, 8))
        assertNull(processCpuPercent(-1, 1_000_000_000, 100, 8))
    }

    @Test
    fun temperatureFormats() {
        assertEquals(32.4, milliCelsius("32400\n")!!, 1e-9)
        assertEquals(27.0, tenthsCelsius(270), 1e-9)
    }

    @Test
    fun batteryWattsIgnoreTheCurrentSign() {
        assertEquals(1.0, batteryWatts(-250_000, 4000), 1e-9)
        assertEquals(1.0, batteryWatts(250_000, 4000), 1e-9)
    }

    @Test
    fun gpuBusyIsCappedAtHundred() {
        assertEquals(40.0, gpuBusyPercent(400_000_000, 1_000_000_000)!!, 1e-9)
        assertEquals(100.0, gpuBusyPercent(1_200_000_000, 1_000_000_000)!!, 1e-9)
        assertNull(gpuBusyPercent(1, 0))
    }

    @Test
    fun smoothingMovesATenthOfTheWay() {
        assertEquals(1000.0, smoothed(null, 1000.0), 1e-9)
        assertEquals(1100.0, smoothed(1000.0, 2000.0), 1e-9)
    }

    @Test
    fun minutesUntilEmptyFromChargeAndDrain() {
        // 4000 mAh at 2000 mA: 2 hours.
        assertEquals(120L, minutesUntilEmpty(4_000_000, 2_000_000.0))
        assertNull(minutesUntilEmpty(4_000_000, 1_000.0))
        assertNull(minutesUntilEmpty(0, 2_000_000.0))
    }
}
