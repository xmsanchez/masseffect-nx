package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.data.FLOW_SCALE_LEVELS
import org.rexglue.masseffect.ui.LauncherUiState

@Composable
fun DriversPane(state: LauncherUiState, actions: LauncherActions) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(stringResource(R.string.launcher_gpu_driver), Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(stringResource(R.string.launcher_system_driver), state.selectedDriverId == null) {
                    actions.onSelectDriver(null)
                }
                state.drivers.forEach { driver ->
                    ChoiceChip(driver.label, state.selectedDriverId == driver.id) { actions.onSelectDriver(driver.id) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = actions.onImportDriver, enabled = !state.importing, shape = ControlShape) {
                    Text(stringResource(R.string.launcher_import_driver))
                }
                state.selectedDriver?.let { selected ->
                    OutlinedButton(
                        onClick = { actions.onRemoveDriver(selected.id) },
                        enabled = !state.importing,
                        shape = ControlShape,
                    ) { Text(stringResource(R.string.launcher_remove_driver)) }
                }
                if (state.importing) CircularProgressIndicator()
            }
            state.driverMessage?.let { Hint(it, LauncherColors.Warning) }
            Hint(stringResource(R.string.launcher_driver_hint))
        }
        FrameGenerationPanel(state, actions)
    }
}

@Composable
private fun FrameGenerationPanel(state: LauncherUiState, actions: LauncherActions) {
    val settings = state.preferences.frameGeneration
    val hasDll = state.losslessDll != null
    Panel(stringResource(R.string.framegen_title), Modifier.fillMaxWidth()) {
        Text(
            state.losslessDll?.let { stringResource(R.string.framegen_dll_ready, it.sizeBytes / BYTES_PER_MB) }
                ?: stringResource(R.string.framegen_dll_missing),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = actions.onImportLosslessDll, enabled = !state.importing, shape = ControlShape) {
                Text(stringResource(R.string.framegen_import))
            }
            if (hasDll) {
                OutlinedButton(onClick = actions.onRemoveLosslessDll, enabled = !state.importing, shape = ControlShape) {
                    Text(stringResource(R.string.framegen_remove))
                }
            }
        }
        state.frameGenerationMessage?.let { Hint(it, LauncherColors.Warning) }
        SwitchRow(
            stringResource(R.string.framegen_enabled),
            checked = settings.enabled && hasDll,
            enabled = hasDll,
            hint = stringResource(R.string.framegen_enabled_hint),
        ) { on -> actions.onUpdateFrameGeneration { it.copy(enabled = on) } }
        ChoiceRow(stringResource(R.string.framegen_flow_scale), stringResource(R.string.framegen_flow_scale_hint)) {
            FLOW_SCALE_LEVELS.forEach { level ->
                ChoiceChip("$level %", settings.flowScale == level, enabled = hasDll) {
                    actions.onUpdateFrameGeneration { it.copy(flowScale = level) }
                }
            }
        }
        SwitchRow(
            stringResource(R.string.framegen_performance),
            checked = settings.performance,
            enabled = hasDll,
            hint = stringResource(R.string.framegen_performance_hint),
        ) { on -> actions.onUpdateFrameGeneration { it.copy(performance = on) } }
        Hint(stringResource(R.string.framegen_hint))
    }
}

private const val BYTES_PER_MB = 1L shl 20
