package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.data.FrameGenerationSettings
import org.rexglue.masseffect.data.GraphicsSettings
import org.rexglue.masseffect.data.OverlaySettings
import org.rexglue.masseffect.ui.LaunchState
import org.rexglue.masseffect.ui.LauncherSection
import org.rexglue.masseffect.ui.LauncherUiState

/** Events the launcher screen sends up; the screen itself holds no state. */
data class LauncherActions(
    val onGrantAccess: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPlay: () -> Unit = {},
    val onSelectSection: (LauncherSection) -> Unit = {},
    val onUpdateGraphics: ((GraphicsSettings) -> GraphicsSettings) -> Unit = {},
    val onUpdateOverlay: ((OverlaySettings) -> OverlaySettings) -> Unit = {},
    val onImportDriver: () -> Unit = {},
    val onSelectDriver: (String?) -> Unit = {},
    val onRemoveDriver: (String) -> Unit = {},
    val onImportLosslessDll: () -> Unit = {},
    val onRemoveLosslessDll: () -> Unit = {},
    val onUpdateFrameGeneration: ((FrameGenerationSettings) -> FrameGenerationSettings) -> Unit = {},
)

@Composable
fun LauncherScreen(state: LauncherUiState, actions: LauncherActions) {
    LauncherTheme {
        // The Surface sets the content color, so plain Text is light on the dark background.
        Surface(Modifier.fillMaxSize(), color = LauncherColors.Background) { LauncherContent(state, actions) }
    }
}

@Composable
private fun LauncherContent(state: LauncherUiState, actions: LauncherActions) {
    when (val launch = state.launch) {
        is LaunchState.Ready -> Row(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            SectionRail(state.section, actions.onSelectSection)
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                when (state.section) {
                    LauncherSection.HOME -> HomePane(state, launch, actions)
                    LauncherSection.GRAPHICS -> GraphicsPane(state.preferences.graphics, actions.onUpdateGraphics)
                    LauncherSection.OVERLAY -> OverlayPane(state.preferences.overlay, actions.onUpdateOverlay)
                    LauncherSection.DRIVERS -> DriversPane(state, actions)
                }
            }
        }
        else -> NotReady(launch, actions, Modifier.fillMaxSize())
    }
}

@Composable
private fun SectionRail(selected: LauncherSection, onSelect: (LauncherSection) -> Unit) {
    Column(Modifier.width(220.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.app_name).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            color = LauncherColors.Text,
            modifier = Modifier.padding(bottom = 18.dp, start = 4.dp),
        )
        LauncherSection.entries.forEach { section ->
            RailItem(stringResource(section.titleRes()), selected == section) { onSelect(section) }
        }
    }
}

fun LauncherSection.titleRes(): Int = when (this) {
    LauncherSection.HOME -> R.string.section_home
    LauncherSection.GRAPHICS -> R.string.section_graphics
    LauncherSection.OVERLAY -> R.string.section_overlay
    LauncherSection.DRIVERS -> R.string.section_drivers
}

/** Missing permission or game folder: what to do about it, centered. */
@Composable
private fun NotReady(launch: LaunchState, actions: LauncherActions, modifier: Modifier) {
    Column(
        modifier.padding(32.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.app_name).uppercase(), style = MaterialTheme.typography.headlineMedium)
        when (launch) {
            LaunchState.Checking, is LaunchState.Ready -> CircularProgressIndicator()
            LaunchState.NeedsAllFilesAccess -> {
                Message(stringResource(R.string.launcher_needs_access))
                Button(onClick = actions.onGrantAccess, shape = ControlShape) {
                    Text(stringResource(R.string.launcher_grant_access))
                }
            }
            is LaunchState.FolderMissing -> {
                Message(stringResource(R.string.launcher_folder_missing))
                Message(launch.searchedPaths.joinToString("\n"))
                Button(onClick = actions.onRetry, shape = ControlShape) { Text(stringResource(R.string.launcher_retry)) }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun HomePreview() {
    LauncherScreen(LauncherUiState(LaunchState.Ready("/storage/0000-0000/roms/xbox360/masseffect")), LauncherActions())
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun GraphicsPreview() {
    LauncherScreen(
        LauncherUiState(LaunchState.Ready("/storage/0000-0000/roms/xbox360/masseffect"), LauncherSection.GRAPHICS),
        LauncherActions(),
    )
}
