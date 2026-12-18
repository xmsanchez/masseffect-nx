package org.rexglue.masseffect.ui.ingame

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.ui.launcher.ControlShape
import org.rexglue.masseffect.ui.launcher.LauncherColors
import org.rexglue.masseffect.ui.launcher.LauncherTheme
import org.rexglue.masseffect.ui.launcher.SectionTitleStyle

/**
 * The in-game quick settings: a panel that slides in from the left over the running game (which does not pause).
 * Stateless: [state] comes from the activity, every touch is reported as a [MenuIntent]. [visibility] drives the
 * slide; [onHidden] runs once the closing animation has finished, so the host can stop drawing the view.
 */
@Composable
fun InGameMenu(
    state: InGameMenuState,
    visibility: MutableTransitionState<Boolean>,
    onIntent: (MenuIntent) -> Unit,
    onHidden: () -> Unit,
) {
    LaunchedEffect(visibility.isIdle, visibility.currentState) {
        if (visibility.isIdle && !visibility.currentState) onHidden()
    }
    LauncherTheme {
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(visibility, enter = fadeIn(), exit = fadeOut()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .pointerInput(Unit) { detectTapGestures { onIntent(MenuIntent.Close) } },
                )
            }
            AnimatedVisibility(
                visibility,
                enter = slideInHorizontally { -it },
                exit = slideOutHorizontally { -it },
            ) {
                MenuPanel(state, onIntent)
            }
        }
    }
}

@Composable
private fun MenuPanel(state: InGameMenuState, onIntent: (MenuIntent) -> Unit) {
    Column(
        Modifier
            .width(340.dp)
            .fillMaxHeight()
            .background(LauncherColors.Panel)
            .border(1.dp, LauncherColors.AccentDim)
            // Taps between the rows stay on the panel instead of reaching the scrim (which closes the menu).
            .pointerInput(Unit) { detectTapGestures { } }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            stringResource(R.string.ingame_title).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            color = LauncherColors.Accent,
        )
        Text(stringResource(R.string.ingame_hint), style = MaterialTheme.typography.bodySmall, color = LauncherColors.TextMuted)
        MenuRow(state, MenuItem.RESUME, R.string.ingame_resume, onIntent)

        SectionHeader(R.string.section_overlay)
        MenuRow(state, MenuItem.OVERLAY, R.string.overlay_enabled, onIntent)
        MenuRow(state, MenuItem.FPS, R.string.overlay_fps, onIntent)
        MenuRow(state, MenuItem.DRIVER, R.string.overlay_driver, onIntent)
        MenuRow(state, MenuItem.CPU, R.string.overlay_cpu, onIntent)
        MenuRow(state, MenuItem.GPU, R.string.overlay_gpu, onIntent)
        MenuRow(state, MenuItem.BATTERY, R.string.overlay_battery, onIntent)

        SectionHeader(R.string.home_framegen)
        if (state.frameGeneration == FrameGenerationState.UNAVAILABLE) {
            Text(
                stringResource(R.string.ingame_framegen_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextMuted,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            MenuRow(state, MenuItem.FRAME_GENERATION, R.string.framegen_enabled, onIntent)
        }

        SectionHeader(null)
        val exitLabel = if (state.exitArmed) R.string.ingame_exit_confirm else R.string.ingame_exit
        MenuRow(state, MenuItem.EXIT, exitLabel, onIntent, warning = state.exitArmed)
    }
}

@Composable
private fun SectionHeader(@StringRes title: Int?) {
    Box(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
        if (title != null) {
            Text(stringResource(title).uppercase(), style = SectionTitleStyle, color = LauncherColors.Accent)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuRow(
    state: InGameMenuState,
    item: MenuItem,
    @StringRes label: Int,
    onIntent: (MenuIntent) -> Unit,
    warning: Boolean = false,
) {
    val enabled = state.isEnabled(item)
    val focused = state.open && state.focused == item
    val isSwitch = item != MenuItem.RESUME && item != MenuItem.EXIT
    val bringIntoView = remember { BringIntoViewRequester() }
    // The controller moves the focus: keep the focused row on screen when the panel scrolls.
    LaunchedEffect(focused) { if (focused) bringIntoView.bringIntoView() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .bringIntoViewRequester(bringIntoView)
            .border(1.dp, if (focused) LauncherColors.Accent else Color.Transparent, ControlShape)
            .background(if (focused) LauncherColors.PanelRaised else Color.Transparent, ControlShape)
            .clickable(enabled = enabled, role = if (isSwitch) Role.Switch else Role.Button) {
                onIntent(MenuIntent.Select(item))
            }
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(label),
            modifier = Modifier.weight(1f),
            color = if (warning) LauncherColors.Warning else LauncherColors.Text,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (isSwitch) {
            // Display only: the whole row is the touch target, and the controller acts on the row.
            Switch(checked = state.isChecked(item), onCheckedChange = null, enabled = enabled)
        }
    }
}
