package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** The one color of all charts that show one thing. Text never has it. */
internal val ChartColor = Color(0xFF8B6CF0)

/** One column. [value] is null where nothing was measured. */
internal class Bar(val name: String, val shortName: String, val value: Double?)

/**
 * Columns over time. Touching one shows its number in the line above, and [whole] keeps the axis free of half visitors. The
 * same numbers are also there as a list.
 */
@Composable
internal fun ColumnChart(title: String, bars: List<Bar>, whole: Boolean, format: (Double) -> String) {
    var touched by remember(title, bars.size) { mutableStateOf<Int?>(null) }
    var asList by rememberSaveable { mutableStateOf(false) }
    val largest = bars.maxOfOrNull { it.value ?: 0.0 } ?: 0.0
    val end = axisEnd(largest, whole)
    val top = bars.maxByOrNull { it.value ?: 0.0 }
    val chosen = touched?.let(bars::getOrNull)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Always one line, so the chart doesn't move when somebody touches it.
        Text(
            when {
                chosen != null -> "${chosen.name}: ${chosen.value?.let(format) ?: "not measured"}"
                largest <= 0 || top == null -> "Nothing yet"
                else -> "Most: ${format(largest)}, ${top.name}"
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
        )
        val measurer = rememberTextMeasurer()
        val labels = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
        val grid = MaterialTheme.colorScheme.outlineVariant
        val light = MaterialTheme.colorScheme.onSurface
        val description = "$title. " + (if (largest <= 0) "Nothing yet." else "Most: ${format(largest)}, ${top?.name}.")
        val axis = listOf(end, end / 2, 0.0).map { measurer.measure(format(it), labels) }
        val left = axis.maxOf { it.size.width }

        Canvas(
            Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = description }.pointerInput(bars.size) {
                fun at(x: Float): Int? {
                    val start = left + 8.dp.toPx()
                    return ((x - start) / (size.width - start) * bars.size).toInt().coerceIn(0, (bars.size - 1).coerceAtLeast(0)).takeIf { bars.isNotEmpty() }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    touched = at(down.position.x)
                    // Sideways only, so the page still scrolls when a finger starts on the chart.
                    horizontalDrag(down.id) { touched = at(it.position.x) }
                }
            },
        ) {
            val start = left + 8.dp.toPx()
            val lineHeight = axis.first().size.height
            val bottom = size.height - lineHeight - 6.dp.toPx()
            val ceiling = lineHeight / 2f
            axis.forEachIndexed { i, text ->
                val y = ceiling + (bottom - ceiling) * i / 2
                drawLine(grid, Offset(start, y), Offset(size.width, y), 1.dp.toPx())
                drawText(text, topLeft = Offset((left - text.size.width).toFloat(), y - text.size.height / 2f))
            }
            if (bars.isEmpty()) return@Canvas
            val slot = (size.width - start) / bars.size
            val width = (slot - 2.dp.toPx()).coerceIn(1.dp.toPx(), 24.dp.toPx())
            bars.forEachIndexed { i, bar ->
                val value = bar.value ?: 0.0
                if (value <= 0) return@forEachIndexed
                val height = ((value / end).toFloat() * (bottom - ceiling)).coerceAtLeast(2.dp.toPx())
                val x = start + slot * i + (slot - width) / 2
                val round = CornerRadius(minOf(4.dp.toPx(), width / 2, height))
                val shape = Path().apply {
                    addRoundRect(RoundRect(Rect(Offset(x, bottom - height), Size(width, height)), round, round, CornerRadius.Zero, CornerRadius.Zero))
                }
                drawPath(shape, if (i == touched) light else ChartColor)
            }
            // As many names as fit next to each other, always with the newest.
            val names = bars.map { measurer.measure(it.shortName, labels) }
            val every = generateSequence(1) { it + 1 }.first { step -> step >= bars.size || slot * step >= names.maxOf { it.size.width } + 12.dp.toPx() }
            var free = size.width + 8.dp.toPx()
            for (i in bars.indices.reversed().filter { (bars.size - 1 - it) % every == 0 }) {
                val text = names[i]
                val x = (start + slot * (i + 0.5f) - text.size.width / 2f).coerceAtMost(size.width - text.size.width)
                // The newest one may have moved to the left, to stay inside.
                if (x < start - 4.dp.toPx() || x + text.size.width + 8.dp.toPx() > free) continue
                drawText(text, topLeft = Offset(x, size.height - text.size.height))
                free = x
            }
        }
        TextButton(onClick = { asList = !asList }) { Text(if (asList) "Hide numbers" else "Show numbers") }
        if (asList) for (bar in bars.reversed()) NumberRow(bar.name, bar.value?.let(format) ?: "\u2013", null)
    }
}

/** A name on the left and its number on the right. */
@Composable
internal fun NumberRow(name: String, number: String, detail: String?, modifier: Modifier = Modifier, link: Boolean = false) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, color = if (link) MaterialTheme.colorScheme.primary else Color.Unspecified)
            if (detail != null) Muted(detail)
        }
        Text(number, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
    }
}
