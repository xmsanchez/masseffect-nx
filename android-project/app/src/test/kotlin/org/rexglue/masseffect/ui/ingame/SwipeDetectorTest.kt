package org.rexglue.masseffect.ui.ingame

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDetectorTest {
    private val density = 2f
    private val width = 1920

    private fun swipe(detector: SwipeDetector, vararg points: Triple<Float, Float, Long>): Boolean {
        val (x0, y0, t0) = points.first()
        var fired = detector.onTouch(TouchPhase.DOWN, x0, y0, t0, width)
        for ((x, y, t) in points.drop(1)) fired = detector.onTouch(TouchPhase.MOVE, x, y, t, width) || fired
        return fired
    }

    @Test
    fun rightSwipeFromTheEdgeOpens() {
        assertTrue(swipe(SwipeDetector.openFromLeftEdge(density), Triple(10f, 500f, 0), Triple(200f, 520f, 150)))
    }

    @Test
    fun swipeStartingAwayFromTheEdgeIsIgnored() {
        assertFalse(swipe(SwipeDetector.openFromLeftEdge(density), Triple(300f, 500f, 0), Triple(600f, 500f, 150)))
    }

    @Test
    fun mostlyVerticalOrSlowOrShortSwipesAreIgnored() {
        val detector = SwipeDetector.openFromLeftEdge(density)
        assertFalse(swipe(detector, Triple(10f, 100f, 0), Triple(200f, 500f, 150)))
        assertFalse(swipe(detector, Triple(10f, 500f, 0), Triple(200f, 500f, 900)))
        assertFalse(swipe(detector, Triple(10f, 500f, 0), Triple(100f, 500f, 150)))
    }

    @Test
    fun firesOncePerGesture() {
        val detector = SwipeDetector.openFromLeftEdge(density)
        assertTrue(swipe(detector, Triple(10f, 500f, 0), Triple(200f, 500f, 100)))
        assertFalse(detector.onTouch(TouchPhase.MOVE, 400f, 500f, 150, width))
    }

    @Test
    fun secondFingerCancels() {
        val detector = SwipeDetector.openFromLeftEdge(density)
        detector.onTouch(TouchPhase.DOWN, 10f, 500f, 0, width)
        detector.onTouch(TouchPhase.EXTRA_POINTER, 10f, 500f, 20, width)
        assertFalse(detector.onTouch(TouchPhase.MOVE, 300f, 500f, 100, width))
    }

    @Test
    fun leftSwipeClosesFromAnywhere() {
        assertTrue(swipe(SwipeDetector.closeToTheLeft(density), Triple(900f, 500f, 0), Triple(700f, 480f, 150)))
        assertFalse(swipe(SwipeDetector.closeToTheLeft(density), Triple(700f, 500f, 0), Triple(900f, 500f, 150)))
    }
}
