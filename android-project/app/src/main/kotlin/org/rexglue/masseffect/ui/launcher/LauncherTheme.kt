package org.rexglue.masseffect.ui.launcher

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The launcher's own look: deep navy panels with cyan accents (an original style, no game artwork or fonts). */
object LauncherColors {
    val Background = Color(0xFF060B14)
    val Panel = Color(0xFF0C1524)
    val PanelRaised = Color(0xFF12203A)
    val Accent = Color(0xFF46C8EE)
    val AccentDim = Color(0x8046C8EE)
    val Text = Color(0xFFE3EEF7)
    val TextMuted = Color(0xFF8DA2B8)
    val Warning = Color(0xFFF0B35A)
}

private val launcherColorScheme = darkColorScheme(
    primary = LauncherColors.Accent,
    onPrimary = LauncherColors.Background,
    secondary = LauncherColors.AccentDim,
    background = LauncherColors.Background,
    onBackground = LauncherColors.Text,
    surface = LauncherColors.Panel,
    onSurface = LauncherColors.Text,
    surfaceVariant = LauncherColors.PanelRaised,
    onSurfaceVariant = LauncherColors.TextMuted,
    outline = LauncherColors.AccentDim,
)

private val base = Typography()

private val launcherTypography = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Light, letterSpacing = 6.sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp),
)

/** Section headers: small, spaced capitals. */
val SectionTitleStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 3.sp)

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = launcherColorScheme, typography = launcherTypography, content = content)
}
