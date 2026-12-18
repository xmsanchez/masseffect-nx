package org.rexglue.masseffect.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Chamfered corners: the launcher's panel and control shape. */
val PanelShape = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp)
val ControlShape = CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp)

@Composable
fun Panel(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .background(LauncherColors.Panel, PanelShape)
            .border(1.dp, LauncherColors.AccentDim, PanelShape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title != null) Text(title.uppercase(), style = SectionTitleStyle, color = LauncherColors.Accent)
        content()
    }
}

/** A rail entry: a cyan bar and brighter text when selected, an outline when focused with the gamepad. */
@Composable
fun RailItem(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (focused) LauncherColors.Accent else Color.Transparent, ControlShape)
            .background(if (selected) LauncherColors.PanelRaised else Color.Transparent, ControlShape)
            .selectable(selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(3.dp).height(20.dp)
                .background(if (selected) LauncherColors.Accent else Color.Transparent),
        )
        Text(
            label.uppercase(),
            modifier = Modifier.padding(start = 14.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) LauncherColors.Text else LauncherColors.TextMuted,
        )
    }
}

/** One of a row of exclusive choices (a segmented control that the D-pad can walk). */
@Composable
fun ChoiceChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .background(if (selected) LauncherColors.Accent else LauncherColors.PanelRaised, ControlShape)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) LauncherColors.Text else LauncherColors.AccentDim,
                ControlShape,
            )
            .selectable(selected, enabled = enabled, interactionSource = interaction, indication = null,
                role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) LauncherColors.Background else LauncherColors.Text,
        )
    }
}

@Composable
fun ChoiceRow(label: String, hint: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        if (hint != null) Hint(hint)
    }
}

/** A labelled switch; the whole row toggles (and takes gamepad focus). */
@Composable
fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, hint: String? = null, onChange: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .border(1.dp, if (focused) LauncherColors.Accent else Color.Transparent, ControlShape)
            .toggleable(checked, enabled = enabled, interactionSource = interaction, indication = null,
                role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Hint(hint)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.focusable(false))
    }
}

@Composable
fun Hint(text: String, color: Color = LauncherColors.TextMuted) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}
