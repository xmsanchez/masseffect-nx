package org.rexglue.masseffect.ui.ingame

import android.view.KeyEvent

/** What a pressed key does while the menu is open. */
sealed interface KeyRoute {
    /** Left to the system and the game, as SDLActivity does (volume, camera, zoom). */
    data object System : KeyRoute
    data class Menu(val intent: MenuIntent) : KeyRoute
    /** Swallowed: no game button may act behind the menu. */
    data object Consumed : KeyRoute
}

private val SYSTEM_KEYS = setOf(
    KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_MUTE,
    KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_ZOOM_IN, KeyEvent.KEYCODE_ZOOM_OUT,
)

/**
 * Routes a key press (ACTION_DOWN) while the menu is open. Up and Down repeat while held; Activate and Close only
 * act on the first press, so holding A cannot arm and confirm Exit, nor flicker a switch.
 */
fun routeKeyDown(keyCode: Int, repeatCount: Int): KeyRoute {
    if (keyCode in SYSTEM_KEYS) return KeyRoute.System
    val intent = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> MenuIntent.Up
        KeyEvent.KEYCODE_DPAD_DOWN -> MenuIntent.Down
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
            MenuIntent.Activate.takeIf { repeatCount == 0 }
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DPAD_LEFT ->
            MenuIntent.Close.takeIf { repeatCount == 0 }
        else -> null
    }
    return intent?.let { KeyRoute.Menu(it) } ?: KeyRoute.Consumed
}

/**
 * A D-pad reported as hat axes (AXIS_HAT_X/Y, -1..1): only a change of direction navigates, so the stream of
 * motion events a held pad (or a stick moved at the same time) sends does not repeat the move every frame.
 */
class HatNavigator {
    private var lastX = 0
    private var lastY = 0

    /** The menu intent of this hat position, or null when the direction did not change. */
    fun onHat(x: Float, y: Float): MenuIntent? {
        val signX = sign(x)
        val signY = sign(y)
        val intent = when {
            signY != lastY && signY == -1 -> MenuIntent.Up
            signY != lastY && signY == 1 -> MenuIntent.Down
            signX != lastX && signX == -1 -> MenuIntent.Close
            else -> null
        }
        lastX = signX
        lastY = signY
        return intent
    }

    fun reset() {
        lastX = 0
        lastY = 0
    }

    private fun sign(value: Float): Int = when {
        value <= -HAT_THRESHOLD -> -1
        value >= HAT_THRESHOLD -> 1
        else -> 0
    }

    private companion object {
        const val HAT_THRESHOLD = 0.5f
    }
}
