package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.data.GraphicsSettings
import org.rexglue.masseffect.data.OverlaySettings
import org.rexglue.masseffect.ui.LaunchState
import org.rexglue.masseffect.ui.LauncherUiState

@Composable
fun HomePane(state: LauncherUiState, launch: LaunchState.Ready, actions: LauncherActions) {
    val playFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // Only composed once the game is Ready, so the button exists when focus is requested.
    LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Button(
            onClick = actions.onPlay,
            shape = PanelShape,
            interactionSource = interaction,
            colors = ButtonDefaults.buttonColors(containerColor = LauncherColors.Accent),
            modifier = Modifier
                .focusRequester(playFocus)
                .border(2.dp, if (focused) LauncherColors.Text else Color.Transparent, PanelShape)
                .width(320.dp)
                .height(72.dp),
        ) {
            Text(stringResource(R.string.launcher_play).uppercase(), style = MaterialTheme.typography.headlineMedium)
        }
        Panel(stringResource(R.string.home_status), Modifier.fillMaxWidth()) {
            StatusLine(stringResource(R.string.home_game_folder), launch.gameFolder)
            StatusLine(
                stringResource(R.string.home_driver),
                state.selectedDriver?.label ?: stringResource(R.string.launcher_system_driver),
            )
            StatusLine(stringResource(R.string.home_graphics), graphicsSummary(state.preferences.graphics))
            StatusLine(stringResource(R.string.home_overlay), overlaySummary(state.preferences.overlay))
            StatusLine(
                stringResource(R.string.home_framegen),
                stringResource(if (state.frameGenerationActive) R.string.home_framegen_on else R.string.home_framegen_off),
            )
        }
        Hint(stringResource(R.string.home_hint))
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.width(140.dp), style = MaterialTheme.typography.bodyMedium,
            color = LauncherColors.TextMuted)
        Text(value, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun graphicsSummary(graphics: GraphicsSettings): String {
    val resolution = stringResource(graphics.resolution.labelRes())
    val msaa = stringResource(if (graphics.msaaActive) R.string.graphics_msaa_on else R.string.graphics_msaa_off)
    val anisotropy = anisotropyLabel(graphics.anisotropy)
    val shadows = stringResource(graphics.shadows.labelRes())
    return stringResource(R.string.home_graphics_summary, resolution, msaa, anisotropy, shadows)
}

@Composable
private fun overlaySummary(overlay: OverlaySettings): String {
    if (!overlay.visible) return stringResource(R.string.home_overlay_off)
    val items = buildList {
        if (overlay.fps) add(stringResource(R.string.overlay_short_fps))
        if (overlay.driver) add(stringResource(R.string.overlay_short_driver))
        if (overlay.cpu) add(stringResource(R.string.overlay_short_cpu))
        if (overlay.gpu) add(stringResource(R.string.overlay_short_gpu))
        if (overlay.battery) add(stringResource(R.string.overlay_short_battery))
    }
    return items.joinToString(" · ")
}
