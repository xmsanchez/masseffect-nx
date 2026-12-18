package org.rexglue.masseffect.ui

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.TextView
import android.view.View
import org.rexglue.masseffect.data.DeviceStats
import org.rexglue.masseffect.data.OverlaySettings

/**
 * A plain Android label over the game surface. It is drawn by the system compositor, outside the game's Vulkan
 * renderer, so unlike an ImGui overlay it does not change how the game presents frames. Sampling (the native frame
 * counter and the device's sysfs files) runs on its own background thread; only the finished text reaches the UI.
 * The items can change while the game runs ([update], from the in-game menu); call everything but the readers on
 * the UI thread. [readDeviceStats] is only called while a CPU, GPU or battery line is shown.
 */
class FpsOverlay(
    private val presentedFrames: () -> Long?,
    private val readDeviceStats: (() -> DeviceStats)? = null,
    private val readDriverTag: () -> String? = { null },
    initialItems: OverlaySettings = OverlaySettings(),
    private val generatedFrames: () -> Long? = { null },
) {
    /** Written on the UI thread, read by the sampler thread. */
    @Volatile
    private var items: OverlaySettings = initialItems
    /** Between [start] and [stop]: the activity is in the foreground. */
    private var active = false
    private var sampler: HandlerThread? = null
    private var samplerHandler: Handler? = null
    private var label: TextView? = null
    private var previous: FrameSample? = null
    private var previousGenerated: FrameSample? = null

    private val tick = object : Runnable {
        override fun run() {
            sample()
            samplerHandler?.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    fun attach(parent: ViewGroup) {
        val view = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setPadding(12, 4, 12, 4)
            // Hidden until there is text, so no empty dark box shows before the first sample.
            visibility = View.GONE
        }
        // SDL's layout is a RelativeLayout: a child without rules sits at the top-left corner.
        parent.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        label = view
    }

    /** Shows [newItems] from now on: sampling stops while nothing is visible and resumes when something is. */
    fun update(newItems: OverlaySettings) {
        items = newItems
        if (!newItems.visible) {
            stopSampling()
            label?.visibility = View.GONE
        } else if (active && sampler == null) {
            startSampling()
        }
    }

    fun start() {
        active = true
        stopSampling()
        if (items.visible) startSampling()
    }

    fun stop() {
        active = false
        stopSampling()
    }

    private fun startSampling() {
        previous = null
        previousGenerated = null
        val thread = HandlerThread("PerfOverlay").also { it.start() }
        sampler = thread
        samplerHandler = Handler(thread.looper).also { it.post(tick) }
    }

    private fun stopSampling() {
        samplerHandler?.removeCallbacks(tick)
        samplerHandler = null
        sampler?.quitSafely()
        sampler = null
    }

    private fun sample() {
        val shown = items
        val rate = if (shown.fps) sampleFrameRate() else null
        val generated = if (shown.fps) sampleGeneratedRate() else null
        val stats = if (shown.cpu || shown.gpu || shown.battery) readDeviceStats?.invoke() else null
        val text = overlayText(rate, stats, readDriverTag(), shown, generated)
        if (text.isEmpty()) return
        label?.let { view ->
            view.post {
                // The overlay may have been turned off since this sample was taken.
                if (!items.visible) return@post
                view.text = text
                view.visibility = View.VISIBLE
            }
        }
    }

    /** Generated frames per second since the previous sample; null on the first sample or when unknown. */
    private fun sampleGeneratedRate(): FrameRate? {
        val frames = generatedFrames() ?: return null
        val current = FrameSample(frames, SystemClock.elapsedRealtimeNanos())
        val rate = previousGenerated?.let { frameRateBetween(it, current) }
        previousGenerated = current
        return rate
    }

    /** Frames per second since the previous sample; null on the first sample or before the game reports frames. */
    private fun sampleFrameRate(): FrameRate? {
        val frames = presentedFrames() ?: return null
        val current = FrameSample(frames, SystemClock.elapsedRealtimeNanos())
        val rate = previous?.let { frameRateBetween(it, current) }
        previous = current
        return rate
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1000L
    }
}
