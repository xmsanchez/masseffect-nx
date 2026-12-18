package org.rexglue.masseffect.ui

import android.app.Application
import android.os.Build
import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.rexglue.masseffect.data.FrameGenerationSettings
import org.rexglue.masseffect.data.GameFolderLocator
import org.rexglue.masseffect.data.LosslessDll
import org.rexglue.masseffect.data.LosslessDllImportException
import org.rexglue.masseffect.data.LosslessDllStore
import org.rexglue.masseffect.data.GraphicsSettings
import org.rexglue.masseffect.data.LauncherPreferences
import org.rexglue.masseffect.data.OverlaySettings
import org.rexglue.masseffect.data.GpuDriverImportException
import org.rexglue.masseffect.data.GpuDriverRepository
import org.rexglue.masseffect.data.InstalledGpuDriver
import org.rexglue.masseffect.data.LauncherSettings
import org.rexglue.masseffect.data.mountedVolumeRoots
import java.io.File
import java.io.InputStream

/** The launcher's sections (one screen, a side rail switches between them). */
enum class LauncherSection { HOME, GRAPHICS, OVERLAY, DRIVERS }

data class LauncherUiState(
    val launch: LaunchState = LaunchState.Checking,
    val section: LauncherSection = LauncherSection.HOME,
    val preferences: LauncherPreferences = LauncherPreferences(),
    val drivers: List<InstalledGpuDriver> = emptyList(),
    /** Id of the selected imported driver; null = the system driver. */
    val selectedDriverId: String? = null,
    val importing: Boolean = false,
    /** Result of the last import or removal, shown under the driver list. */
    val driverMessage: String? = null,
    /** The imported Lossless.dll for frame generation; null when there is none. */
    val losslessDll: LosslessDll? = null,
    /** Result of the last Lossless.dll import or removal. */
    val frameGenerationMessage: String? = null,
) {
    /** Frame generation runs only when switched on and a Lossless.dll is there. */
    val frameGenerationActive: Boolean get() = preferences.frameGeneration.enabled && losslessDll != null

    val selectedDriver: InstalledGpuDriver? get() = drivers.firstOrNull { it.id == selectedDriverId }
}

class LauncherViewModel(
    private val hasAllFilesAccess: () -> Boolean,
    private val volumeRoots: () -> List<File>,
    private val drivers: GpuDriverRepository,
    private val settings: LauncherSettings,
    private val losslessDll: LosslessDllStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LauncherUiState())
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settings.selectedDriverId.collect { id -> _uiState.update { it.copy(selectedDriverId = id) } }
        }
        viewModelScope.launch {
            settings.preferences.collect { stored -> _uiState.update { it.copy(preferences = stored) } }
        }
    }

    fun selectSection(section: LauncherSection) {
        _uiState.update { it.copy(section = section) }
    }

    fun updateGraphics(transform: (GraphicsSettings) -> GraphicsSettings) {
        viewModelScope.launch { settings.updateGraphics(transform) }
    }

    fun updateOverlay(transform: (OverlaySettings) -> OverlaySettings) {
        viewModelScope.launch { settings.updateOverlay(transform) }
    }

    fun updateFrameGeneration(transform: (FrameGenerationSettings) -> FrameGenerationSettings) {
        viewModelScope.launch { settings.updateFrameGeneration(transform) }
    }

    /** [open] is null when the picked document could not be opened. Turns frame generation on when it works. */
    fun importLosslessDll(open: (() -> InputStream)?) {
        if (open == null) {
            _uiState.update { it.copy(frameGenerationMessage = "The file could not be opened.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, frameGenerationMessage = null) }
            val message = try {
                losslessDll.import(open)
                settings.updateFrameGeneration { it.copy(enabled = true) }
                "Lossless.dll imported; frame generation is on."
            } catch (error: LosslessDllImportException) {
                error.message
            } catch (error: java.io.IOException) {
                "Import failed: ${error.message}"
            }
            val current = losslessDll.current()
            _uiState.update { it.copy(importing = false, losslessDll = current, frameGenerationMessage = message) }
        }
    }

    fun removeLosslessDll() {
        viewModelScope.launch {
            losslessDll.delete()
            settings.updateFrameGeneration { it.copy(enabled = false) }
            _uiState.update { it.copy(losslessDll = null, frameGenerationMessage = "Lossless.dll removed.") }
        }
    }

    /** Checks permission, storage and drivers again (on every resume: access may have been granted, files copied). */
    fun refresh() {
        viewModelScope.launch {
            val state = withContext(Dispatchers.IO) {
                val access = hasAllFilesAccess()
                val roots = if (access) volumeRoots() else emptyList()
                resolveLaunchState(access, GameFolderLocator.locate(roots), GameFolderLocator.candidates(roots))
            }
            _uiState.update { it.copy(launch = state, losslessDll = losslessDll.current()) }
            reloadDrivers()
        }
    }

    /** [open] is null when the picked document could not be opened. */
    fun importDriver(open: (() -> InputStream)?) {
        if (open == null) {
            _uiState.update { it.copy(driverMessage = "The file could not be opened.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, driverMessage = null) }
            val message = try {
                val installed = drivers.import(open)
                settings.selectDriver(installed.id)
                "Imported ${installed.label} and selected it."
            } catch (error: GpuDriverImportException) {
                error.message
            } catch (error: java.io.IOException) {
                "Import failed: ${error.message}"
            }
            reloadDrivers()
            _uiState.update { it.copy(importing = false, driverMessage = message) }
        }
    }

    fun selectDriver(id: String?) {
        viewModelScope.launch { settings.selectDriver(id) }
    }

    fun removeDriver(id: String) {
        viewModelScope.launch {
            drivers.delete(id)
            if (_uiState.value.selectedDriverId == id) settings.selectDriver(null)
            reloadDrivers()
            _uiState.update { it.copy(driverMessage = "Driver removed.") }
        }
    }

    private suspend fun reloadDrivers() {
        val installed = drivers.list()
        _uiState.update { it.copy(drivers = installed) }
        // A selected driver whose folder is gone (removed outside the app) falls back to the system driver.
        val selected = _uiState.value.selectedDriverId
        if (selected != null && installed.none { it.id == selected }) settings.selectDriver(null)
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as Application
                LauncherViewModel(
                    hasAllFilesAccess = Environment::isExternalStorageManager,
                    volumeRoots = { mountedVolumeRoots(application) },
                    drivers = GpuDriverRepository(gpuDriversRoot(application), Build.VERSION.SDK_INT),
                    settings = LauncherSettings(application),
                    losslessDll = LosslessDllStore(losslessDllRoot(application)),
                )
            }
        }

        /** Where imported drivers live (also checked by MassEffectActivity before it hands a driver to the game). */
        fun gpuDriversRoot(application: android.content.Context): File = File(application.filesDir, "gpu_drivers")

        /** Where the imported Lossless.dll lives (app-private: the game reads it from there). */
        fun losslessDllRoot(application: android.content.Context): File = File(application.filesDir, "lsfg")
    }
}
