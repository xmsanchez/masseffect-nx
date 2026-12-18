package org.rexglue.masseffect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSettingsTest {
    @Test
    fun defaultsMatchTheAndroidConfig() {
        assertEquals(
            listOf(
                "--masseffect_scene_width=960",
                "--masseffect_scene_height=544",
                "--video_mode_width=960",
                "--video_mode_height=540",
                "--masseffect_anisotropic_native=0",
                "--masseffect_native_shadows_scale=100",
            ),
            gameArguments(GraphicsSettings()),
        )
    }

    @Test
    fun highUsesTheGamesOwnResolutionAndPassesMsaa() {
        val arguments = gameArguments(GraphicsSettings(ResolutionPreset.HIGH, msaa = false, 16, ShadowQuality.MEDIUM))
        assertEquals(
            listOf(
                "--masseffect_scene_width=0",
                "--masseffect_scene_height=0",
                "--video_mode_width=1280",
                "--video_mode_height=720",
                "--masseffect_game_msaa=0",
                "--masseffect_anisotropic_native=16",
                "--masseffect_native_shadows_scale=64",
            ),
            arguments,
        )
    }

    @Test
    fun lowKeepsA16by9VideoModeOfAtLeast480Lines() {
        val arguments = gameArguments(GraphicsSettings(ResolutionPreset.LOW))
        assertTrue("--masseffect_scene_height=352" in arguments)
        assertTrue("--video_mode_height=540" in arguments)
        assertFalse(arguments.any { it.startsWith("--masseffect_game_msaa") })
    }

    @Test
    fun sceneHeightsAreWholeTiles() {
        ResolutionPreset.entries.forEach { assertEquals(0, it.sceneHeight % 32) }
        ResolutionPreset.entries.forEach { assertTrue(it.videoHeight >= 480) }
    }

    @Test
    fun msaaIsOnlyActiveInHd() {
        assertFalse(GraphicsSettings(ResolutionPreset.MEDIUM, msaa = true).msaaActive)
        assertTrue(GraphicsSettings(ResolutionPreset.HIGH, msaa = true).msaaActive)
        assertFalse(GraphicsSettings(ResolutionPreset.HIGH, msaa = false).msaaActive)
    }

    @Test
    fun overlayMaskRoundTrips() {
        for (mask in 0..OVERLAY_ALL) {
            assertEquals(mask, OverlaySettings.fromMask(mask).toMask())
        }
    }

    @Test
    fun overlayWithNoItemsIsNotVisible() {
        assertFalse(OverlaySettings.fromMask(0).visible)
        assertFalse(OverlaySettings(enabled = false).visible)
        assertTrue(OverlaySettings.fromMask(OVERLAY_DRIVER).visible)
    }

    @Test
    fun unknownStoredValuesFallBackToDefaults() {
        assertEquals(ResolutionPreset.MEDIUM, enumOrDefault("ULTRA", ResolutionPreset.MEDIUM))
        assertEquals(ResolutionPreset.HIGH, enumOrDefault("HIGH", ResolutionPreset.MEDIUM))
        assertEquals(ShadowQuality.HIGH, enumOrDefault(null, ShadowQuality.HIGH))
        assertEquals(0, anisotropyOrDefault(3))
        assertEquals(0, anisotropyOrDefault(null))
        assertEquals(8, anisotropyOrDefault(8))
    }
}
