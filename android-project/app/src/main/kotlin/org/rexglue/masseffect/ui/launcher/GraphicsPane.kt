package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.rexglue.masseffect.R
import org.rexglue.masseffect.data.ANISOTROPY_LEVELS
import org.rexglue.masseffect.data.GraphicsSettings
import org.rexglue.masseffect.data.ResolutionPreset
import org.rexglue.masseffect.data.ShadowQuality

@Composable
fun GraphicsPane(graphics: GraphicsSettings, onUpdate: ((GraphicsSettings) -> GraphicsSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(stringResource(R.string.section_graphics), Modifier.fillMaxWidth()) {
            ChoiceRow(stringResource(R.string.graphics_resolution), stringResource(R.string.graphics_resolution_hint)) {
                ResolutionPreset.entries.forEach { preset ->
                    ChoiceChip(stringResource(preset.labelRes()), graphics.resolution == preset) {
                        onUpdate { it.copy(resolution = preset) }
                    }
                }
            }
            SwitchRow(
                stringResource(R.string.graphics_msaa),
                checked = graphics.msaaActive,
                enabled = graphics.resolution.isHd,
                hint = stringResource(
                    if (graphics.resolution.isHd) R.string.graphics_msaa_hint else R.string.graphics_msaa_needs_hd,
                ),
            ) { checked -> onUpdate { it.copy(msaa = checked) } }
            ChoiceRow(stringResource(R.string.graphics_anisotropy), stringResource(R.string.graphics_anisotropy_hint)) {
                ANISOTROPY_LEVELS.forEach { level ->
                    ChoiceChip(anisotropyLabel(level), graphics.anisotropy == level) {
                        onUpdate { it.copy(anisotropy = level) }
                    }
                }
            }
            ChoiceRow(stringResource(R.string.graphics_shadows), stringResource(R.string.graphics_shadows_hint)) {
                ShadowQuality.entries.forEach { quality ->
                    ChoiceChip(stringResource(quality.labelRes()), graphics.shadows == quality) {
                        onUpdate { it.copy(shadows = quality) }
                    }
                }
            }
        }
        Hint(stringResource(R.string.graphics_footer))
    }
}

fun ResolutionPreset.labelRes(): Int = when (this) {
    ResolutionPreset.LOW -> R.string.resolution_low
    ResolutionPreset.MEDIUM -> R.string.resolution_medium
    ResolutionPreset.HIGH -> R.string.resolution_high
}

fun ShadowQuality.labelRes(): Int = when (this) {
    ShadowQuality.HIGH -> R.string.shadows_high
    ShadowQuality.MEDIUM -> R.string.shadows_medium
}

@Composable
fun anisotropyLabel(level: Int): String =
    if (level == 0) stringResource(R.string.anisotropy_off) else stringResource(R.string.anisotropy_level, level)
