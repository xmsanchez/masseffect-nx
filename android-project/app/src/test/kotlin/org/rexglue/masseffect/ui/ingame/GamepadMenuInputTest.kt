package org.rexglue.masseffect.ui.ingame

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamepadMenuInputTest {
    @Test
    fun padAndFaceButtonsDriveTheMenu() {
        assertEquals(KeyRoute.Menu(MenuIntent.Up), routeKeyDown(KeyEvent.KEYCODE_DPAD_UP, 0))
        assertEquals(KeyRoute.Menu(MenuIntent.Down), routeKeyDown(KeyEvent.KEYCODE_DPAD_DOWN, 3))
        assertEquals(KeyRoute.Menu(MenuIntent.Activate), routeKeyDown(KeyEvent.KEYCODE_BUTTON_A, 0))
        assertEquals(KeyRoute.Menu(MenuIntent.Close), routeKeyDown(KeyEvent.KEYCODE_BUTTON_B, 0))
        assertEquals(KeyRoute.Menu(MenuIntent.Close), routeKeyDown(KeyEvent.KEYCODE_BACK, 0))
    }

    @Test
    fun heldActivateOrCloseDoesNotRepeat() {
        assertEquals(KeyRoute.Consumed, routeKeyDown(KeyEvent.KEYCODE_BUTTON_A, 1))
        assertEquals(KeyRoute.Consumed, routeKeyDown(KeyEvent.KEYCODE_BUTTON_B, 2))
    }

    @Test
    fun otherButtonsAreSwallowedAndVolumeIsLeftToTheSystem() {
        assertEquals(KeyRoute.Consumed, routeKeyDown(KeyEvent.KEYCODE_BUTTON_X, 0))
        assertEquals(KeyRoute.Consumed, routeKeyDown(KeyEvent.KEYCODE_BUTTON_START, 0))
        assertEquals(KeyRoute.System, routeKeyDown(KeyEvent.KEYCODE_VOLUME_UP, 0))
    }

    @Test
    fun hatNavigatesOnlyWhenTheDirectionChanges() {
        val hat = HatNavigator()
        assertEquals(MenuIntent.Down, hat.onHat(0f, 1f))
        assertNull(hat.onHat(0f, 1f))
        assertNull(hat.onHat(0f, 0f))
        assertEquals(MenuIntent.Up, hat.onHat(0f, -1f))
        assertEquals(MenuIntent.Close, hat.onHat(-1f, 0f))
    }

    @Test
    fun resetForgetsAHeldDirection() {
        val hat = HatNavigator()
        hat.onHat(0f, 1f)
        hat.reset()
        assertEquals(MenuIntent.Down, hat.onHat(0f, 1f))
    }
}
