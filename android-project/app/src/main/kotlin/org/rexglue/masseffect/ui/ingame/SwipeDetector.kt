package org.rexglue.masseffect.ui.ingame

import kotlin.math.abs
import kotlin.math.max

/** The parts of a touch gesture the detectors need (MotionEvent's masked actions, single pointer). */
enum class TouchPhase { DOWN, MOVE, END, EXTRA_POINTER }

enum class SwipeDirection { RIGHT, LEFT }

/**
 * Recognizes one quick, mostly horizontal swipe of the first finger. [startsInZone] decides from the touch-down
 * position (x, screen width) whether the gesture counts at all. Fires once per gesture; a second finger cancels it.
 */
class SwipeDetector(
    private val direction: SwipeDirection,
    private val minDistancePx: Float,
    private val startsInZone: (x: Float, screenWidthPx: Int) -> Boolean = { _, _ -> true },
    private val maxDurationMs: Long = MAX_DURATION_MS,
) {
    private var tracking = false
    private var startX = 0f
    private var startY = 0f
    private var startTimeMs = 0L

    /** Feeds one event; true exactly when the swipe is recognized. */
    fun onTouch(phase: TouchPhase, x: Float, y: Float, timeMs: Long, screenWidthPx: Int): Boolean {
        when (phase) {
            TouchPhase.DOWN -> {
                tracking = startsInZone(x, screenWidthPx)
                startX = x
                startY = y
                startTimeMs = timeMs
            }
            TouchPhase.MOVE -> if (tracking) {
                if (timeMs - startTimeMs > maxDurationMs) {
                    tracking = false
                    return false
                }
                val dx = if (direction == SwipeDirection.RIGHT) x - startX else startX - x
                val dy = abs(y - startY)
                if (dx >= minDistancePx && dx > 2 * dy) {
                    tracking = false
                    return true
                }
            }
            TouchPhase.END, TouchPhase.EXTRA_POINTER -> tracking = false
        }
        return false
    }

    companion object {
        const val MAX_DURATION_MS = 700L

        /** The left-edge swipe that opens the menu: starts within max(32 dp, 4 % of the width) of the edge. */
        fun openFromLeftEdge(density: Float) = SwipeDetector(
            SwipeDirection.RIGHT,
            minDistancePx = 72f * density,
            startsInZone = { x, width -> x <= leftEdgeWidthPx(density, width) },
        )

        /** Swiping the open menu back to the left closes it, from anywhere on the screen. */
        fun closeToTheLeft(density: Float) = SwipeDetector(SwipeDirection.LEFT, minDistancePx = 72f * density)

        fun leftEdgeWidthPx(density: Float, screenWidthPx: Int): Float = max(32f * density, 0.04f * screenWidthPx)
    }
}
