package org.rexglue.masseffect.ui.ingame

import android.app.Activity
import android.graphics.Rect
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import org.rexglue.masseffect.data.OverlaySettings
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the menu asks of the game activity. */
interface InGameMenuActions {
    fun frameGenerationState(): FrameGenerationState
    fun pauseFrameGeneration(paused: Boolean)
    fun overlayChanged(overlay: OverlaySettings)
    fun exitGame()
}

/**
 * Owns the in-game menu: its state, its ComposeView on top of SDL's layout, and the input routing. The activity
 * passes every touch, key and motion event through the dispatch* functions (with its super implementation), so the
 * menu sees them before SDL does. A swipe from the left edge opens the menu; while it is open, presses drive the
 * menu and never reach the game, but releases do, so no game button stays held.
 */
class InGameMenuController(
    private val activity: Activity,
    private val parent: ViewGroup,
    initialOverlay: OverlaySettings,
    private val actions: InGameMenuActions,
) {
    private val density = activity.resources.displayMetrics.density
    private val state = MutableStateFlow(InGameMenuState(overlay = initialOverlay))
    private val visibility = MutableTransitionState(false)
    private val openSwipe = SwipeDetector.openFromLeftEdge(density)
    private val closeSwipe = SwipeDetector.closeToTheLeft(density)
    private val hat = HatNavigator()
    private val backCallback = OnBackInvokedCallback { onIntent(MenuIntent.Close) }
    private var backCallbackRegistered = false
    /** The rest of a touch gesture that opened or closed the menu: nobody else sees it. */
    private var swallowingGesture = false
    /** The menu consumed a Back press: its release must not reach SDL, which would leave the game. */
    private var swallowBackRelease = false

    private val composeView = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        visibility = View.GONE
        setContent {
            val menuState by state.collectAsStateWithLifecycle()
            InGameMenu(menuState, this@InGameMenuController.visibility, ::onIntent, onHidden = ::onHidden)
        }
    }

    val isOpen: Boolean get() = state.value.open

    fun attach() {
        // Added last, so it is drawn and hit-tested above SDL's surface and the overlay label.
        parent.addView(
            composeView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // With gesture navigation the system takes edge swipes for Back; keep a band in the middle of the left edge.
        parent.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val edge = SwipeDetector.leftEdgeWidthPx(density, view.width).roundToInt()
            val halfBand = (EXCLUSION_BAND_DP * density / 2).roundToInt()
            val middle = view.height / 2
            view.systemGestureExclusionRects = listOf(Rect(0, middle - halfBand, edge, middle + halfBand))
        }
    }

    fun close() = onIntent(MenuIntent.Close)

    fun dispatchTouch(event: MotionEvent, superDispatch: (MotionEvent) -> Boolean): Boolean {
        val phase = event.touchPhase()
        if (swallowingGesture) {
            if (phase == TouchPhase.END) swallowingGesture = false
            return true
        }
        val detector = if (isOpen) closeSwipe else openSwipe
        if (detector.onTouch(phase, event.x, event.y, event.eventTime, parent.width)) {
            cancelGesture(event, superDispatch)
            swallowingGesture = phase != TouchPhase.END
            onIntent(if (isOpen) MenuIntent.Close else MenuIntent.Open)
            return true
        }
        return superDispatch(event)
    }

    fun dispatchKey(event: KeyEvent, superDispatch: (KeyEvent) -> Boolean): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && swallowBackRelease) {
                swallowBackRelease = false
                return true
            }
            return superDispatch(event)
        }
        if (!isOpen) return superDispatch(event)
        return when (val route = routeKeyDown(event.keyCode, event.repeatCount)) {
            KeyRoute.System -> superDispatch(event)
            KeyRoute.Consumed -> true
            is KeyRoute.Menu -> {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) swallowBackRelease = true
                onIntent(route.intent)
                true
            }
        }
    }

    fun dispatchGenericMotion(event: MotionEvent, superDispatch: (MotionEvent) -> Boolean): Boolean {
        val fromController = event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.isFromSource(InputDevice.SOURCE_GAMEPAD)
        if (!isOpen || !fromController || event.action != MotionEvent.ACTION_MOVE) return superDispatch(event)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        hat.onHat(hatX, hatY)?.let(::onIntent)
        // A centred pad (and the sticks) still reach the game, so a direction held when the menu opened is released.
        val centred = abs(hatX) < HAT_CENTRED && abs(hatY) < HAT_CENTRED
        return if (centred) superDispatch(event) else true
    }

    private fun onIntent(intent: MenuIntent) {
        var current = state.value
        // Taps on the panel while it slides out, or a late callback, must not act on a closed menu.
        if (!current.open && intent != MenuIntent.Open) return
        if (intent == MenuIntent.Open) {
            current = current.copy(frameGeneration = actions.frameGenerationState())
        }
        val update = reduce(current, intent)
        var next = update.state
        when (val effect = update.effect) {
            is MenuEffect.OverlayChanged -> actions.overlayChanged(effect.overlay)
            is MenuEffect.PauseFrameGeneration -> {
                actions.pauseFrameGeneration(effect.paused)
                // The game's own answer wins (e.g. frame generation failed meanwhile).
                next = reduce(next, MenuIntent.FrameGenerationChanged(actions.frameGenerationState())).state
            }
            MenuEffect.ExitGame -> actions.exitGame()
            null -> Unit
        }
        state.value = next
        if (!current.open && next.open) onOpened()
        if (current.open && !next.open) onClosed()
    }

    private fun onOpened() {
        composeView.visibility = View.VISIBLE
        visibility.targetState = true
        if (!backCallbackRegistered) {
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                backCallback,
            )
            backCallbackRegistered = true
        }
    }

    private fun onClosed() {
        visibility.targetState = false
        hat.reset()
        if (backCallbackRegistered) {
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
            backCallbackRegistered = false
        }
    }

    /** The slide-out finished: stop drawing the (empty) view, unless the menu was opened again meanwhile. */
    private fun onHidden() {
        if (!isOpen) composeView.visibility = View.GONE
    }

    /** Whoever had the gesture so far (SDL's surface, or the menu's rows) sees it cancelled. */
    private fun cancelGesture(event: MotionEvent, superDispatch: (MotionEvent) -> Boolean) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        superDispatch(cancel)
        cancel.recycle()
    }

    private companion object {
        /** Height of the left-edge band kept from gesture navigation (the system allows up to 200 dp per edge). */
        const val EXCLUSION_BAND_DP = 200f
        const val HAT_CENTRED = 0.5f
    }
}

private fun MotionEvent.touchPhase(): TouchPhase = when (actionMasked) {
    MotionEvent.ACTION_DOWN -> TouchPhase.DOWN
    MotionEvent.ACTION_MOVE -> TouchPhase.MOVE
    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> TouchPhase.END
    else -> TouchPhase.EXTRA_POINTER
}
