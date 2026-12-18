package org.rexglue.masseffect.ui.ingame

import org.rexglue.masseffect.data.OverlaySettings

/** Frame generation as the game reports it (RexFrameGenerationState in frame_generation.cpp). */
enum class FrameGenerationState {
    /** Not started for this session (off in the launcher, no Lossless.dll), unavailable or failed. */
    UNAVAILABLE,
    RUNNING,
    PAUSED,
    ;

    companion object {
        /** 1 generating, 2 paused; anything else (0, or null before libmain.so is loaded) is unavailable. */
        fun fromNative(value: Int?): FrameGenerationState = when (value) {
            1 -> RUNNING
            2 -> PAUSED
            else -> UNAVAILABLE
        }
    }
}

/** The menu's rows, top to bottom. */
enum class MenuItem { RESUME, OVERLAY, FPS, DRIVER, CPU, GPU, BATTERY, FRAME_GENERATION, EXIT }

private val OVERLAY_LINES = setOf(MenuItem.FPS, MenuItem.DRIVER, MenuItem.CPU, MenuItem.GPU, MenuItem.BATTERY)

data class InGameMenuState(
    val open: Boolean = false,
    val focused: MenuItem = MenuItem.RESUME,
    val overlay: OverlaySettings = OverlaySettings(),
    val frameGeneration: FrameGenerationState = FrameGenerationState.UNAVAILABLE,
    /** Exit was activated once: the next activation leaves the game. */
    val exitArmed: Boolean = false,
) {
    /** The rows that can be focused and activated, in order. */
    val enabledItems: List<MenuItem> get() = MenuItem.entries.filter(::isEnabled)

    fun isEnabled(item: MenuItem): Boolean = when (item) {
        in OVERLAY_LINES -> overlay.enabled
        MenuItem.FRAME_GENERATION -> frameGeneration != FrameGenerationState.UNAVAILABLE
        else -> true
    }

    /** A switch row's value; false for the rows that are not switches. */
    fun isChecked(item: MenuItem): Boolean = when (item) {
        MenuItem.OVERLAY -> overlay.enabled
        MenuItem.FPS -> overlay.fps
        MenuItem.DRIVER -> overlay.driver
        MenuItem.CPU -> overlay.cpu
        MenuItem.GPU -> overlay.gpu
        MenuItem.BATTERY -> overlay.battery
        MenuItem.FRAME_GENERATION -> frameGeneration == FrameGenerationState.RUNNING
        MenuItem.RESUME, MenuItem.EXIT -> false
    }
}

sealed interface MenuIntent {
    data object Open : MenuIntent
    data object Close : MenuIntent
    data object Up : MenuIntent
    data object Down : MenuIntent
    /** The focused row's action (the controller's A). */
    data object Activate : MenuIntent
    /** A row was tapped: focus it and run its action. */
    data class Select(val item: MenuItem) : MenuIntent
    data class FrameGenerationChanged(val state: FrameGenerationState) : MenuIntent
}

/** What the activity must do after a change: the state itself is applied by [reduce]'s caller. */
sealed interface MenuEffect {
    data class OverlayChanged(val overlay: OverlaySettings) : MenuEffect
    data class PauseFrameGeneration(val paused: Boolean) : MenuEffect
    data object ExitGame : MenuEffect
}

data class MenuUpdate(val state: InGameMenuState, val effect: MenuEffect? = null)

fun reduce(state: InGameMenuState, intent: MenuIntent): MenuUpdate = when (intent) {
    MenuIntent.Open -> MenuUpdate(state.copy(open = true, focused = MenuItem.RESUME, exitArmed = false))
    MenuIntent.Close -> MenuUpdate(state.copy(open = false, exitArmed = false))
    MenuIntent.Up -> MenuUpdate(state.moveFocus(-1))
    MenuIntent.Down -> MenuUpdate(state.moveFocus(1))
    MenuIntent.Activate -> state.activate(state.focused)
    is MenuIntent.Select ->
        if (state.isEnabled(intent.item)) {
            val focused = if (intent.item == state.focused) state else state.copy(focused = intent.item, exitArmed = false)
            focused.activate(intent.item)
        } else {
            MenuUpdate(state)
        }
    is MenuIntent.FrameGenerationChanged -> MenuUpdate(state.copy(frameGeneration = intent.state).withValidFocus())
}

/** Moves to the next enabled row in [direction], wrapping around; a move disarms Exit. */
private fun InGameMenuState.moveFocus(direction: Int): InGameMenuState {
    val items = enabledItems
    val index = items.indexOf(focused)
    val next = if (index < 0) items.first() else items[(index + direction).mod(items.size)]
    return copy(focused = next, exitArmed = false)
}

/** A row that just became disabled loses the focus to the next enabled row above it (Resume is always there). */
private fun InGameMenuState.withValidFocus(): InGameMenuState {
    if (isEnabled(focused)) return this
    val fallback = MenuItem.entries.take(focused.ordinal).lastOrNull(::isEnabled) ?: MenuItem.RESUME
    return copy(focused = fallback)
}

private fun InGameMenuState.activate(item: MenuItem): MenuUpdate {
    if (!isEnabled(item)) return MenuUpdate(this)
    return when (item) {
        MenuItem.RESUME -> MenuUpdate(copy(open = false, exitArmed = false))
        MenuItem.EXIT ->
            if (exitArmed) MenuUpdate(this, MenuEffect.ExitGame) else MenuUpdate(copy(exitArmed = true))
        MenuItem.FRAME_GENERATION -> {
            val pause = frameGeneration == FrameGenerationState.RUNNING
            val next = if (pause) FrameGenerationState.PAUSED else FrameGenerationState.RUNNING
            MenuUpdate(copy(frameGeneration = next), MenuEffect.PauseFrameGeneration(pause))
        }
        else -> {
            val overlay = overlay.toggled(item)
            MenuUpdate(copy(overlay = overlay).withValidFocus(), MenuEffect.OverlayChanged(overlay))
        }
    }
}

private fun OverlaySettings.toggled(item: MenuItem): OverlaySettings = when (item) {
    MenuItem.OVERLAY -> copy(enabled = !enabled)
    MenuItem.FPS -> copy(fps = !fps)
    MenuItem.DRIVER -> copy(driver = !driver)
    MenuItem.CPU -> copy(cpu = !cpu)
    MenuItem.GPU -> copy(gpu = !gpu)
    MenuItem.BATTERY -> copy(battery = !battery)
    else -> this
}
