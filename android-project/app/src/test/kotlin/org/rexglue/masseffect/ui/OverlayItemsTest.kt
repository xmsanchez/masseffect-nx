package org.rexglue.masseffect.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.rexglue.masseffect.data.DeviceStats
import org.rexglue.masseffect.data.OverlaySettings

class OverlayItemsTest {
    private val stats = DeviceStats(
        cpuPercent = 34.4, cpuCelsius = 52.2, gpuPercent = 61.0, gpuCelsius = 48.0,
        batteryPercent = 87, batteryCelsius = 31.0, batteryWatts = 4.25, charging = false, batteryMinutes = 185,
    )
    private val none = OverlaySettings(fps = false, driver = false, cpu = false, gpu = false, battery = false)
    private val rate = FrameRate(30.0, 33.3)

    @Test
    fun nothingShownIsEmpty() {
        assertEquals("", overlayText(rate, stats, "Turnip", none))
    }

    @Test
    fun driverOnlyNeedsNoFrameRate() {
        assertEquals("Turnip", overlayText(null, null, "Turnip", none.copy(driver = true)))
    }

    @Test
    fun driverOnlyBeforeItIsKnownIsEmpty() {
        assertEquals("", overlayText(null, null, null, none.copy(driver = true)))
    }

    @Test
    fun fpsOnly() {
        assertEquals("30.0 FPS  33 ms", overlayText(rate, stats, "Turnip", none.copy(fps = true)))
    }

    @Test
    fun gpuOnlyDropsTheOtherLines() {
        assertEquals("GPU 61% 48°C", overlayText(rate, stats, "Turnip", none.copy(gpu = true)))
    }

    @Test
    fun cpuOnly() {
        assertEquals("CPU 34% 52°C", overlayText(rate, stats, null, none.copy(cpu = true)))
    }

    @Test
    fun batteryOnly() {
        assertEquals("BAT 87% 31°C 4.3 W ~3h05m left", overlayText(rate, stats, null, none.copy(battery = true)))
    }

    @Test
    fun fpsAndBatterySkipTheEmptyMiddleLine() {
        assertEquals(
            "30.0 FPS  33 ms  System\nBAT 87% 31°C 4.3 W ~3h05m left",
            overlayText(rate, stats, "System", none.copy(fps = true, driver = true, battery = true)),
        )
    }
}

class GeneratedFramesLabelTest {
    @Test
    fun generatedFramesFollowTheFrameRate() {
        assertEquals(
            "30.0/59.8 FPS  33 ms  LSFG  Turnip",
            overlayText(FrameRate(30.0, 33.3), null, "Turnip", generated = FrameRate(29.8, 33.6)),
        )
    }

    @Test
    fun noGeneratedFramesNoLabel() {
        assertEquals("30.0 FPS  33 ms", overlayText(FrameRate(30.0, 33.3), null, null, generated = FrameRate(0.0, 1000.0)))
    }
}
