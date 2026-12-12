package app.ratatoskr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

private val Shape = RoundedCornerShape(8.dp)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.section, modifier = modifier.padding(top = 20.dp, bottom = 6.dp))
}

@Composable
fun Note(text: String) {
    Text(text, style = Type.small, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
fun FlatButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(Shape)
            .background(if (active) Palette.Olive else Palette.Surface)
            .border(1.dp, if (active) Palette.Olive else Palette.Line, Shape)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = Type.label.copy(color = if (active) Palette.Pad else Palette.Text))
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, note: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled) { onChange(!checked) }
            .alpha(if (enabled) 1f else 0.45f)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.body)
            if (note != null) Text(note, style = Type.small)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.Pad,
                checkedTrackColor = Palette.Olive,
                checkedBorderColor = Palette.Olive,
                uncheckedThumbColor = Palette.TextDim,
                uncheckedTrackColor = Palette.Pad,
                uncheckedBorderColor = Palette.Line,
            ),
        )
    }
}

@Composable
fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
    steps: Int = 0,
) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.body, modifier = Modifier.weight(1f))
            Text(format(local), style = Type.small)
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local) },
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = Palette.Olive,
                activeTrackColor = Palette.Olive,
                inactiveTrackColor = Palette.Line,
                activeTickColor = Palette.Pad,
                inactiveTickColor = Palette.TextFaint,
            ),
        )
    }
}

@Composable
fun <T> ChoiceRow(
    label: String?,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).alpha(if (enabled) 1f else 0.45f).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != null) Text(label, style = Type.body, modifier = Modifier.weight(1f))
        Segmented(options, selected, onSelect, enabled)
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, enabled: Boolean = true) {
    Row(Modifier.clip(Shape).border(1.dp, Palette.Line, Shape)) {
        options.forEachIndexed { i, (value, text) ->
            if (i > 0) Box(Modifier.width(1.dp).height(36.dp).background(Palette.Line))
            val on = value == selected
            Box(
                Modifier
                    .height(36.dp)
                    .background(if (on) Palette.Olive else Palette.Surface)
                    .clickable(enabled = enabled) { onSelect(value) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text, style = Type.label.copy(color = if (on) Palette.Pad else Palette.Text))
            }
        }
    }
}

@Composable
fun <T> DropdownRow(label: String, current: T, options: List<T>, text: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = Type.body, modifier = Modifier.weight(1f))
        Box {
            Box(
                Modifier
                    .width(220.dp)
                    .clip(Shape)
                    .background(Palette.Surface)
                    .border(1.dp, Palette.Line, Shape)
                    .clickable { open = true }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(text(current), style = Type.label)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(Palette.Surface)) {
                options.forEach { o ->
                    DropdownMenuItem(
                        text = { Text(text(o), style = Type.label.copy(color = if (o == current) Palette.Olive else Palette.Text)) },
                        onClick = { open = false; onSelect(o) },
                    )
                }
            }
        }
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, style = Type.small, modifier = Modifier.width(230.dp))
        Text(value, style = Type.body, modifier = Modifier.weight(1f))
    }
}
