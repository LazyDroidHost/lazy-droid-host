package io.github.lazydroidhost.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun Modifier.symbolSize(size: Dp): Modifier = this.size(size)

/** For a number that stands alone. In the font of the text: the digits of the titles are hard to read. */
val NumberStyle: TextStyle @Composable get() = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 24.sp)

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Something that needs a look. */
@Composable
fun Wrong(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    SymbolIcon(Symbol.WARNING, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.error)
    Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
}

/** One line for a menu. With very large text, it gets smaller before any of it is cut off. */
@Composable
fun FittingText(text: String, size: TextUnit) =
    Text(text, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = size, stepSize = 0.5.sp))

/** Something that takes a while. Without [percent], nobody knows how long. */
@Composable
fun Working(text: String, percent: Int?) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Muted(text)
    if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
}

/** A symbol on a small tile, at the start of a row. */
@Composable
fun SymbolTile(symbol: Symbol, tint: Color = MaterialTheme.colorScheme.primary) =
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (palette.dark) Color(0xFF272040) else Color(0xFFF1EEF9)), Alignment.Center) {
        SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = tint)
    }

/** The first letter of a website on its color, or on grey while it's [asleep]. On a [Header], it gets a thin edge to stand out. */
@Composable
fun SiteTile(name: String, place: Int, asleep: Boolean = false, size: Dp = 42.dp, onHeader: Boolean = false) {
    val colors = palette
    val shape = RoundedCornerShape(size * 0.31f)
    Box(
        Modifier.size(size).clip(shape).then(if (onHeader) Modifier.border(1.5.dp, Color.White.copy(alpha = 0.4f), shape) else Modifier).background(if (asleep) colors.asleep else colors.tiles.getOrNull(place) ?: colors.rest)
            // The name is always next to it.
            .clearAndSetSemantics { },
        Alignment.Center,
    ) {
        Text(
            (name.firstOrNull(Char::isLetterOrDigit) ?: '?').uppercase(), color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = with(LocalDensity.current) { (size * 0.47f).toSp() },
        )
    }
}

/** A row with its symbol, a title and a [detail]. [end] is what somebody can do with it. */
@Composable
fun SymbolRow(symbol: Symbol, title: String, detail: String?, onClick: (() -> Unit)? = null, tint: Color = MaterialTheme.colorScheme.primary, end: @Composable () -> Unit = {}) = Row(
    (if (onClick == null) Modifier else Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)).fillMaxWidth().heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    SymbolTile(symbol, tint)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Muted(detail)
    }
    end()
}

/** The whole row is one switch, which is easier to hit and reads as one item in a screen reader. */
@Composable
fun SwitchRow(title: String, detail: String, checked: Boolean, symbol: Symbol? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (symbol != null) SymbolTile(symbol)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotEmpty()) Muted(detail)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

/** One radio button of a group. The whole row can be tapped. */
@Composable
fun Choice(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(text)
    }
}

/** One choice in a [Picker], with a second line that says more about it. */
data class Pick<out T>(val value: T, val text: String, val more: String? = null)

/** A list that opens with a tap, and otherwise only shows what is chosen. For choices that decide what stands below, as those may have a list of their own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(label: String, picks: List<Pick<T>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chosen = picks.firstOrNull { it.value == selected }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            chosen?.text.orEmpty(), {}, Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            readOnly = true, singleLine = true, label = { Text(label) }, supportingText = chosen?.more?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        // With an edge: in the dark, it would melt into the card behind it.
        ExposedDropdownMenu(open, { open = false }, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            for (pick in picks) DropdownMenuItem(
                text = {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(pick.text)
                        pick.more?.let { Muted(it) }
                    }
                },
                onClick = {
                    open = false
                    onSelect(pick.value)
                },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
            )
        }
    }
}

/** A few short choices side by side, of which one is on. */
@Composable
fun <T> Segments(choices: List<Pair<T, String>>, selected: T, inset: Boolean = false, onSelect: (T) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(if (inset) scheme.surfaceContainerLow else scheme.surfaceContainerHighest).padding(3.dp).selectableGroup(),
    ) {
        for ((choice, text) in choices) Box(
            Modifier.weight(1f).clip(CircleShape).background(if (choice == selected) scheme.primaryContainer else Color.Transparent)
                .selectable(choice == selected, role = Role.RadioButton) { if (choice != selected) onSelect(choice) }.heightIn(min = 42.dp).padding(horizontal = 4.dp),
            Alignment.Center,
        ) {
            Text(
                text, color = if (choice == selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
            )
        }
    }
}

/** Auto, dark or light. */
@Composable
fun LookRow(look: Look, choose: (Look) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SymbolRow(Symbol.LOOK, "Look", "Auto follows this device")
    Segments(Look.entries.map { it to it.title }, look, inset = true, onSelect = choose)
}

/** A button with a symbol, for example to add something. */
@Composable
fun SymbolButton(text: String, symbol: Symbol, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier, enabled) {
        SymbolIcon(symbol, Modifier.symbolSize(18.dp))
        Text(text, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** A name on the left and its number on the right. */
@Composable
fun NumberRow(name: String, number: String, detail: String?, modifier: Modifier = Modifier, link: Boolean = false, color: Color? = null) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (color != null) Box(Modifier.padding(top = 6.dp).size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Column(Modifier.weight(1f)) {
            Text(name, color = if (link) MaterialTheme.colorScheme.primary else Color.Unspecified)
            if (detail != null) Muted(detail)
        }
        Text(number, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
    }
}

/** How something is: a symbol and a word. Without a [symbol], it's nothing to be proud of. */
@Composable
fun StateMark(text: String, symbol: Symbol?, tint: Color = palette.good) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    if (symbol != null) SymbolIcon(symbol, Modifier.symbolSize(16.dp), tint = tint)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (symbol == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
}
