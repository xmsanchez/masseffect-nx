package org.rexglue.masseffect.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateTest {
    @Test
    fun thirtyFramesInOneSecondIsThirtyFps() {
        val rate = frameRateBetween(FrameSample(100, 0), FrameSample(130, 1_000_000_000))!!
        assertEquals(30.0, rate.fps, 1e-9)
        assertEquals(33.333, rate.frameTimeMs, 1e-3)
    }

    @Test
    fun noFramesReportsTheWholeIntervalAsFrameTime() {
        val rate = frameRateBetween(FrameSample(5, 0), FrameSample(5, 500_000_000))!!
        assertEquals(0.0, rate.fps, 1e-9)
        assertEquals(500.0, rate.frameTimeMs, 1e-9)
    }

    @Test
    fun noElapsedTimeOrCounterGoingBackIsIgnored() {
        assertNull(frameRateBetween(FrameSample(5, 10), FrameSample(6, 10)))
        assertNull(frameRateBetween(FrameSample(5, 0), FrameSample(4, 10)))
    }

    @Test
    fun labelUsesDotDecimals() {
        assertEquals("29.5 FPS  34 ms", FrameRate(29.5, 33.9).label())
    }
}

class OverlayTextTest {
    @Test
    fun allValuesOnThreeLines() {
        val stats = org.rexglue.masseffect.data.DeviceStats(
            cpuPercent = 34.4, cpuCelsius = 52.2, gpuPercent = 61.0, gpuCelsius = 48.0,
            batteryPercent = 87, batteryCelsius = 31.0, batteryWatts = 4.25, charging = false, batteryMinutes = 185,
        )
        assertEquals(
            "30.0 FPS  33 ms\nCPU 34% 52°C   GPU 61% 48°C\nBAT 87% 31°C 4.3 W ~3h05m left",
            overlayText(FrameRate(30.0, 33.3), stats),
        )
    }

    @Test
    fun missingValuesShowDashes() {
        assertEquals(
            "-- FPS\nCPU --% --°C   GPU --% --°C\nBAT --% --°C -- W charging",
            overlayText(null, org.rexglue.masseffect.data.DeviceStats(charging = true)),
        )
        assertEquals("29.5 FPS  34 ms", overlayText(FrameRate(29.5, 33.9), null))
    }

    @Test
    fun chargingShowsTimeToFull() {
        val stats = org.rexglue.masseffect.data.DeviceStats(charging = true, batteryMinutes = 70)
        assertEquals(
            "-- FPS\nCPU --% --°C   GPU --% --°C\nBAT --% --°C -- W full in 1h10m",
            overlayText(null, stats),
        )
    }
}

class DriverTagTest {
    @Test
    fun driverTagFollowsTheNativeState() {
        assertNull(driverTag(null, "Turnip 25.1"))
        assertNull(driverTag(0, "Turnip 25.1"))
        assertEquals("System", driverTag(1, null))
        assertEquals("Turnip 25.1", driverTag(2, "Turnip 25.1"))
        assertEquals("Custom", driverTag(2, null))
        assertEquals("System (custom failed)", driverTag(3, "Turnip 25.1"))
        assertEquals("30.0 FPS  33 ms  Turnip 25.1", overlayText(FrameRate(30.0, 33.3), null, "Turnip 25.1"))
    }
}
