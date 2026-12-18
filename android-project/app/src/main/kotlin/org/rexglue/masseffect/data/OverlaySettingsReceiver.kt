package org.rexglue.masseffect.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Saves overlay changes made in the in-game menu. The game runs in its own process (":game"), and DataStore allows
 * one writing process only: the game sends this (non-exported) receiver an explicit broadcast, and it writes in the
 * launcher's process, whose DataStore also updates the launcher's screen.
 */
class OverlaySettingsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SAVE_OVERLAY || !intent.hasExtra(EXTRA_ITEMS)) return
        val overlay = OverlaySettings.fromMask(
            intent.getIntExtra(EXTRA_ITEMS, OVERLAY_ALL) and OVERLAY_ALL,
            enabled = intent.getBooleanExtra(EXTRA_ENABLED, true),
        )
        val settings = LauncherSettings(context)
        val pending = goAsync()
        writes.launch {
            try {
                settings.updateOverlay { overlay }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_SAVE_OVERLAY = "org.rexglue.masseffect.action.SAVE_OVERLAY"
        private const val EXTRA_ITEMS = "overlay_items"
        private const val EXTRA_ENABLED = "overlay_enabled"

        /** One write at a time, in the order received: quick toggles cannot overtake each other. */
        @OptIn(ExperimentalCoroutinesApi::class)
        private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        fun saveIntent(context: Context, overlay: OverlaySettings): Intent =
            Intent(ACTION_SAVE_OVERLAY)
                .setClass(context, OverlaySettingsReceiver::class.java)
                .putExtra(EXTRA_ITEMS, overlay.toMask())
                .putExtra(EXTRA_ENABLED, overlay.enabled)
    }
}
