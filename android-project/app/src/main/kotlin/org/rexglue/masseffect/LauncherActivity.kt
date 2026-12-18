package org.rexglue.masseffect

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.rexglue.masseffect.data.frameGenerationArguments
import org.rexglue.masseffect.data.gameArguments
import org.rexglue.masseffect.ui.LaunchState
import org.rexglue.masseffect.ui.LauncherUiState
import org.rexglue.masseffect.ui.LauncherViewModel
import org.rexglue.masseffect.ui.launcher.LauncherActions
import org.rexglue.masseffect.ui.launcher.LauncherScreen

/**
 * Entry point from the home screen: checks all-files access and finds the game folder, then offers Play, the graphics
 * and overlay settings and the GPU driver choice (the system driver or an imported one, e.g. Turnip).
 * It stays open under the game, which runs in its own process, so leaving the game comes back here.
 */
class LauncherActivity : ComponentActivity() {
    private val viewModel: LauncherViewModel by viewModels { LauncherViewModel.Factory }

    private val pickDriverZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            viewModel.importDriver { contentResolver.openInputStream(uri) ?: error("Cannot open $uri") }
        }
    }

    private val pickLosslessDll = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            viewModel.importLosslessDll { contentResolver.openInputStream(uri) ?: error("Cannot open $uri") }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            LauncherScreen(
                uiState,
                LauncherActions(
                    onGrantAccess = ::openAllFilesAccessSettings,
                    onRetry = viewModel::refresh,
                    onPlay = ::startGame,
                    onSelectSection = viewModel::selectSection,
                    onUpdateGraphics = viewModel::updateGraphics,
                    onUpdateOverlay = viewModel::updateOverlay,
                    onImportDriver = { pickDriverZip.launch(arrayOf("application/zip", "application/octet-stream")) },
                    onSelectDriver = viewModel::selectDriver,
                    onRemoveDriver = viewModel::removeDriver,
                    // A .dll has no reliable MIME type: any file, checked on import.
                    onImportLosslessDll = { pickLosslessDll.launch(arrayOf("*/*")) },
                    onRemoveLosslessDll = viewModel::removeLosslessDll,
                    onUpdateFrameGeneration = viewModel::updateFrameGeneration,
                ),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun startGame() {
        val state = viewModel.uiState.value
        val ready = state.launch as? LaunchState.Ready ?: return
        val intent = Intent(this, MassEffectActivity::class.java)
            .putExtra(MassEffectActivity.EXTRA_GAME_FOLDER, ready.gameFolder)
            .putExtra(MassEffectActivity.EXTRA_SHOW_FPS, state.preferences.overlay.enabled)
            .putExtra(MassEffectActivity.EXTRA_OVERLAY_ITEMS, state.preferences.overlay.toMask())
            // Plain --name=value tokens: no spaces or quotes, so they survive parseLaunchArguments unchanged.
            .putExtra(MassEffectActivity.EXTRA_ARGUMENTS, launchArguments(state).joinToString(" "))
        state.selectedDriver?.let { driver ->
            intent.putExtra(MassEffectActivity.EXTRA_GPU_DRIVER_DIR, driver.dir.absolutePath)
                .putExtra(MassEffectActivity.EXTRA_GPU_DRIVER_LIBRARY, driver.meta.libraryName)
                .putExtra(MassEffectActivity.EXTRA_GPU_DRIVER_LABEL, driver.label)
        }
        startActivity(intent)
    }

    private fun launchArguments(state: LauncherUiState): List<String> =
        gameArguments(state.preferences.graphics) +
            frameGenerationArguments(state.preferences.frameGeneration, state.losslessDll?.file?.absolutePath)

    private fun openAllFilesAccessSettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", packageName, null)),
        )
    }
}
