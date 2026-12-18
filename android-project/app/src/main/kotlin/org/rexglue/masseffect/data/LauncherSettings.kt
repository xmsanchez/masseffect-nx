package org.rexglue.masseffect.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.launcherDataStore by preferencesDataStore(name = "launcher_settings")

/** Launcher choices that persist between runs: the GPU driver, graphics, overlay and frame generation. */
class LauncherSettings(context: Context) {
    private val dataStore = context.applicationContext.launcherDataStore

    /** The selected imported driver's id, or null for the system driver. */
    val selectedDriverId: Flow<String?> = dataStore.data.map { it[SELECTED_DRIVER] }

    val preferences: Flow<LauncherPreferences> = dataStore.data.map(::readPreferences)

    suspend fun selectDriver(id: String?) {
        dataStore.edit { preferences ->
            if (id == null) preferences.remove(SELECTED_DRIVER) else preferences[SELECTED_DRIVER] = id
        }
    }

    /** Applies [transform] to the stored values inside one edit, so quick repeated changes are never lost. */
    suspend fun updateGraphics(transform: (GraphicsSettings) -> GraphicsSettings) {
        dataStore.edit { stored -> writeGraphics(stored, transform(readPreferences(stored).graphics)) }
    }

    suspend fun updateFrameGeneration(transform: (FrameGenerationSettings) -> FrameGenerationSettings) {
        dataStore.edit { stored -> writeFrameGeneration(stored, transform(readPreferences(stored).frameGeneration)) }
    }

    suspend fun updateOverlay(transform: (OverlaySettings) -> OverlaySettings) {
        dataStore.edit { stored -> writeOverlay(stored, transform(readPreferences(stored).overlay)) }
    }

    private companion object {
        val SELECTED_DRIVER = stringPreferencesKey("selected_gpu_driver")
        val RESOLUTION = stringPreferencesKey("graphics_resolution")
        val MSAA = booleanPreferencesKey("graphics_msaa")
        val ANISOTROPY = intPreferencesKey("graphics_anisotropy")
        val SHADOWS = stringPreferencesKey("graphics_shadows")
        val OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled")
        val OVERLAY_ITEMS = intPreferencesKey("overlay_items")
        val FRAMEGEN_ENABLED = booleanPreferencesKey("framegen_enabled")
        val FRAMEGEN_FLOW_SCALE = intPreferencesKey("framegen_flow_scale")
        val FRAMEGEN_PERFORMANCE = booleanPreferencesKey("framegen_performance")

        fun readPreferences(stored: Preferences): LauncherPreferences {
            val defaults = LauncherPreferences()
            return LauncherPreferences(
                graphics = GraphicsSettings(
                    resolution = enumOrDefault(stored[RESOLUTION], defaults.graphics.resolution),
                    msaa = stored[MSAA] ?: defaults.graphics.msaa,
                    anisotropy = anisotropyOrDefault(stored[ANISOTROPY]),
                    shadows = enumOrDefault(stored[SHADOWS], defaults.graphics.shadows),
                ),
                overlay = OverlaySettings.fromMask(
                    (stored[OVERLAY_ITEMS] ?: OVERLAY_ALL) and OVERLAY_ALL,
                    enabled = stored[OVERLAY_ENABLED] ?: defaults.overlay.enabled,
                ),
                frameGeneration = FrameGenerationSettings(
                    enabled = stored[FRAMEGEN_ENABLED] ?: defaults.frameGeneration.enabled,
                    flowScale = flowScaleOrDefault(stored[FRAMEGEN_FLOW_SCALE]),
                    performance = stored[FRAMEGEN_PERFORMANCE] ?: defaults.frameGeneration.performance,
                ),
            )
        }

        fun writeGraphics(stored: MutablePreferences, graphics: GraphicsSettings) {
            stored[RESOLUTION] = graphics.resolution.name
            stored[MSAA] = graphics.msaa
            stored[ANISOTROPY] = graphics.anisotropy
            stored[SHADOWS] = graphics.shadows.name
        }

        fun writeFrameGeneration(stored: MutablePreferences, settings: FrameGenerationSettings) {
            stored[FRAMEGEN_ENABLED] = settings.enabled
            stored[FRAMEGEN_FLOW_SCALE] = settings.flowScale
            stored[FRAMEGEN_PERFORMANCE] = settings.performance
        }

        fun writeOverlay(stored: MutablePreferences, overlay: OverlaySettings) {
            stored[OVERLAY_ENABLED] = overlay.enabled
            stored[OVERLAY_ITEMS] = overlay.toMask()
        }
    }
}
