package org.rexglue.masseffect.ui.ingame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.rexglue.masseffect.data.OverlaySettings

class InGameMenuStateTest {
    private val open = reduce(InGameMenuState(), MenuIntent.Open).state

    private fun InGameMenuState.apply(vararg intents: MenuIntent): InGameMenuState =
        intents.fold(this) { state, intent -> reduce(state, intent).state }

    @Test
    fun openingFocusesResume() {
        assertTrue(open.open)
        assertEquals(MenuItem.RESUME, open.focused)
    }

    @Test
    fun downSkipsFrameGenerationWhenUnavailableAndWraps() {
        val atBattery = open.copy(focused = MenuItem.BATTERY)
        assertEquals(MenuItem.EXIT, reduce(atBattery, MenuIntent.Down).state.focused)
        assertEquals(MenuItem.RESUME, reduce(atBattery.copy(focused = MenuItem.EXIT), MenuIntent.Down).state.focused)
        assertEquals(MenuItem.EXIT, reduce(open, MenuIntent.Up).state.focused)
    }

    @Test
    fun overlayLinesAreSkippedWhileTheOverlayIsOff() {
        val off = open.copy(overlay = OverlaySettings(enabled = false), focused = MenuItem.OVERLAY)
        assertEquals(MenuItem.EXIT, reduce(off, MenuIntent.Down).state.focused)
    }

    @Test
    fun togglingAnOverlayLineReportsTheNewSettings() {
        val update = reduce(open.copy(focused = MenuItem.CPU), MenuIntent.Activate)
        assertFalse(update.state.overlay.cpu)
        assertEquals(MenuEffect.OverlayChanged(update.state.overlay), update.effect)
    }

    @Test
    fun exitNeedsTwoActivationsAndMovingDisarmsIt() {
        val armed = reduce(open.copy(focused = MenuItem.EXIT), MenuIntent.Activate)
        assertTrue(armed.state.exitArmed)
        assertNull(armed.effect)
        assertEquals(MenuEffect.ExitGame, reduce(armed.state, MenuIntent.Activate).effect)
        assertFalse(armed.state.apply(MenuIntent.Up, MenuIntent.Down).exitArmed)
        assertFalse(armed.state.apply(MenuIntent.Close, MenuIntent.Open).exitArmed)
    }

    @Test
    fun frameGenerationSwitchPausesAndResumes() {
        val running = open.copy(frameGeneration = FrameGenerationState.RUNNING, focused = MenuItem.FRAME_GENERATION)
        val paused = reduce(running, MenuIntent.Activate)
        assertEquals(MenuEffect.PauseFrameGeneration(true), paused.effect)
        assertEquals(FrameGenerationState.PAUSED, paused.state.frameGeneration)
        assertEquals(MenuEffect.PauseFrameGeneration(false), reduce(paused.state, MenuIntent.Activate).effect)
    }

    @Test
    fun focusLeavesFrameGenerationWhenItStops() {
        val running = open.copy(frameGeneration = FrameGenerationState.RUNNING, focused = MenuItem.FRAME_GENERATION)
        val failed = reduce(running, MenuIntent.FrameGenerationChanged(FrameGenerationState.UNAVAILABLE)).state
        assertEquals(MenuItem.BATTERY, failed.focused)
    }

    @Test
    fun turningTheOverlayOffKeepsTheFocusOnItsSwitch() {
        val off = reduce(open.copy(focused = MenuItem.OVERLAY), MenuIntent.Activate).state
        assertFalse(off.overlay.enabled)
        assertEquals(MenuItem.OVERLAY, off.focused)
    }

    @Test
    fun selectingADisabledRowDoesNothing() {
        val off = open.copy(overlay = OverlaySettings(enabled = false))
        assertEquals(MenuUpdate(off), reduce(off, MenuIntent.Select(MenuItem.FPS)))
    }

    @Test
    fun selectingResumeCloses() {
        assertFalse(reduce(open.copy(focused = MenuItem.CPU), MenuIntent.Select(MenuItem.RESUME)).state.open)
    }

    @Test
    fun nativeStatesMap() {
        assertEquals(FrameGenerationState.UNAVAILABLE, FrameGenerationState.fromNative(null))
        assertEquals(FrameGenerationState.UNAVAILABLE, FrameGenerationState.fromNative(0))
        assertEquals(FrameGenerationState.RUNNING, FrameGenerationState.fromNative(1))
        assertEquals(FrameGenerationState.PAUSED, FrameGenerationState.fromNative(2))
    }
}
