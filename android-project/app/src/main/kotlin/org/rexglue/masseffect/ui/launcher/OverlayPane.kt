package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.data.OverlaySettings

@Composable
fun OverlayPane(overlay: OverlaySettings, onUpdate: ((OverlaySettings) -> OverlaySettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(stringResource(R.string.section_overlay), Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.overlay_enabled), overlay.enabled,
                hint = stringResource(R.string.overlay_enabled_hint)) { on -> onUpdate { it.copy(enabled = on) } }
        }
        Panel(stringResource(R.string.overlay_items), Modifier.fillMaxWidth()) {
            val on = overlay.enabled
            SwitchRow(stringResource(R.string.overlay_fps), overlay.fps, on) { v -> onUpdate { it.copy(fps = v) } }
            SwitchRow(stringResource(R.string.overlay_driver), overlay.driver, on) { v ->
                onUpdate { it.copy(driver = v) }
            }
            SwitchRow(stringResource(R.string.overlay_cpu), overlay.cpu, on) { v -> onUpdate { it.copy(cpu = v) } }
            SwitchRow(stringResource(R.string.overlay_gpu), overlay.gpu, on) { v -> onUpdate { it.copy(gpu = v) } }
            SwitchRow(stringResource(R.string.overlay_battery), overlay.battery, on,
                hint = stringResource(R.string.overlay_battery_hint)) { v -> onUpdate { it.copy(battery = v) } }
        }
    }
}
