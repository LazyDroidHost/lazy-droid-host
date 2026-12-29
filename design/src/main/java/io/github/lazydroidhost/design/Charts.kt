package io.github.lazydroidhost.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

// Charts only repeat what is also there as text. So for a screen reader, they are silent or one sentence.

/** A share of something, in its color. */
class Part(val color: Color, val value: Double)

/** How much of something is in use, as a ring around its [symbol], with the number under it. [full] is from 0 to 1. */
@Composable
fun Gauge(symbol: Symbol, full: Double, number: String, detail: String, modifier: Modifier = Modifier, asleep: Boolean = false, size: Dp = 64.dp) = Column(
    modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally,
) {
    val color = if (asleep) palette.asleep else palette.series[0]
    val track = palette.track
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = this.size.width / 9
            val inside = Size(this.size.width - width, this.size.height - width)
            val corner = Offset(width / 2, width / 2)
            drawArc(track, 0f, 360f, false, corner, inside, style = Stroke(width))
            val sweep = 360f * full.coerceIn(0.0, 1.0).toFloat()
            if (sweep > 0) drawArc(color, -90f, max(sweep, 1f), false, corner, inside, style = Stroke(width, cap = StrokeCap.Round))
        }
        SymbolIcon(symbol, Modifier.symbolSize(size * 0.33f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(number, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center)
    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/** How a whole splits up, with the whole in the middle. The parts have to be listed next to it. */
@Composable
fun Donut(parts: List<Part>, number: String, unit: String, size: Dp = 116.dp) = Box(Modifier.size(size), Alignment.Center) {
    val track = palette.track
    Canvas(Modifier.fillMaxSize()) {
        val width = 14.dp.toPx()
        val inside = Size(this.size.width - width, this.size.height - width)
        val corner = Offset(width / 2, width / 2)
        val whole = parts.sumOf { it.value }
        if (whole <= 0) return@Canvas drawArc(track, 0f, 360f, false, corner, inside, style = Stroke(width))
        val shown = parts.filter { it.value > 0 }
        // The gaps between the parts, as an angle.
        val gap = if (shown.size < 2) 0f else Math.toDegrees(2.dp.toPx() / (inside.width / 2.0)).toFloat()
        var from = -90f
        for (part in shown) {
            val sweep = (part.value / whole * 360).toFloat()
            drawArc(part.color, from + gap / 2, max(sweep - gap, 1f), false, corner, inside, style = Stroke(width))
            from += sweep
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(number, style = NumberStyle, maxLines = 1)
        Text(unit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** How a whole splits up, as one bar. What is missing until [whole] stays empty. */
@Composable
fun SplitBar(parts: List<Part>, whole: Double = parts.sumOf { it.value }) {
    val track = palette.track
    Canvas(Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { }) {
        val round = CornerRadius(size.height / 2)
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), round)) }) {
            drawRect(track)
            if (whole <= 0) return@clipPath
            var x = 0f
            val gap = 2.dp.toPx()
            for (part in parts) {
                if (part.value <= 0) continue
                // Something very small is still something.
                val width = max((part.value / whole * size.width).toFloat(), 3.dp.toPx())
                drawRect(part.color, Offset(x, 0f), Size(width, size.height))
                x += width + gap
            }
        }
    }
}

/** A thin bar under a name, to compare it with the longest one. */
@Composable
fun RankBar(share: Double) {
    val color = palette.series[0]
    Canvas(Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics { }) {
        val width = max((size.width * share.coerceIn(0.0, 1.0)).toFloat(), 2.dp.toPx())
        drawPath(rounded(Rect(Offset.Zero, Size(width, size.height)), 3.dp.toPx(), left = false), color)
    }
}

/** The way something went, small and without numbers. */
@Composable
fun Spark(values: List<Long>, color: Color, modifier: Modifier = Modifier) {
    val card = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(38.dp).clearAndSetSemantics { }) {
        if (values.size < 2) return@Canvas
        val side = 6.dp.toPx()
        val most = max(values.max(), 1L)
        val points = values.mapIndexed { i, value ->
            Offset(side + i * (size.width - 2 * side) / (values.size - 1), size.height - side - (value.toFloat() / most) * (size.height - 2 * side))
        }
        area(points, size.height - 1.dp.toPx(), color)
        dot(points.last(), color, card)
    }
}

private fun DrawScope.area(points: List<Offset>, bottom: Float, color: Color) {
    val line = Path().apply { points.forEachIndexed { i, at -> if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) } }
    val under = Path().apply {
        addPath(line)
        lineTo(points.last().x, bottom)
        lineTo(points.first().x, bottom)
        close()
    }
    drawPath(under, color, alpha = 0.12f)
    drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** With a ring in the color of the ground, so that it stays apart from the line. */
private fun DrawScope.dot(at: Offset, color: Color, ground: Color) {
    drawCircle(ground, 6.dp.toPx(), at)
    drawCircle(color, 4.dp.toPx(), at)
}

/** Round where the data ends, straight at its base. */
private fun rounded(shape: Rect, radius: Float, left: Boolean): Path {
    val round = CornerRadius(minOf(radius, shape.width / 2, shape.height))
    val none = CornerRadius.Zero
    return Path().apply { addRoundRect(if (left) RoundRect(shape, round, round, none, none) else RoundRect(shape, none, round, round, none)) }
}

/** One moment in a [TimeChart]. [value] is null where nothing was measured. */
class Moment(val name: String, val shortName: String, val value: Double?)

/**
 * Something over time, as columns or as a [line]. The line above shows the newest number, or the one somebody touches. [whole]
 * keeps the axis free of half visitors. The same numbers are also there as a list.
 */
@Composable
fun TimeChart(title: String, moments: List<Moment>, whole: Boolean, line: Boolean = false, format: (Double) -> String) {
    var touched by remember(title, moments.size) { mutableStateOf<Int?>(null) }
    var asList by rememberSaveable { mutableStateOf(false) }
    val largest = moments.maxOfOrNull { it.value ?: 0.0 } ?: 0.0
    val end = axisEnd(largest, whole)
    val top = moments.maxByOrNull { it.value ?: 0.0 }
    val at = touched ?: moments.lastIndex
    val shown = moments.getOrNull(at)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Always one line, so the chart doesn't move when somebody touches it.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Muted(shown?.name ?: "Nothing yet", Modifier.weight(1f))
            if (shown != null) Text(shown.value?.let(format) ?: "not measured", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
        val measurer = rememberTextMeasurer()
        val labels = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
        val grid = MaterialTheme.colorScheme.outlineVariant
        val ground = MaterialTheme.colorScheme.surfaceContainerHighest
        val color = palette.series[0]
        val description = "$title. " + (if (largest <= 0) "Nothing yet." else "Most: ${format(largest)}, ${top?.name}.")
        val axis = listOf(end, end / 2, 0.0).map { measurer.measure(format(it), labels) }
        val left = axis.maxOf { it.size.width }

        Canvas(
            Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = description }.pointerInput(moments.size) {
                fun at(x: Float): Int? {
                    val start = left + 8.dp.toPx()
                    return ((x - start) / (size.width - start) * moments.size).toInt().coerceIn(0, (moments.size - 1).coerceAtLeast(0)).takeIf { moments.isNotEmpty() }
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
            if (moments.isEmpty()) return@Canvas
            val slot = (size.width - start) / moments.size
            fun top(value: Double) = bottom - (value / end).toFloat() * (bottom - ceiling)
            if (line) {
                // It has a hole where nothing was measured.
                var run = mutableListOf<Offset>()
                fun draw() {
                    if (run.size > 1) area(run, bottom, color) else run.firstOrNull()?.let { drawCircle(color, 2.dp.toPx(), it) }
                    run = mutableListOf()
                }
                moments.forEachIndexed { i, moment -> if (moment.value == null) draw() else run += Offset(start + slot * (i + 0.5f), top(moment.value)) }
                draw()
                shown?.value?.let { dot(Offset(start + slot * (at + 0.5f), top(it)), color, ground) }
            } else {
                val width = (slot - 2.dp.toPx()).coerceIn(1.dp.toPx(), 24.dp.toPx())
                moments.forEachIndexed { i, moment ->
                    val value = moment.value ?: 0.0
                    if (value <= 0) return@forEachIndexed
                    val height = (bottom - top(value)).coerceAtLeast(2.dp.toPx())
                    val column = Rect(Offset(start + slot * i + (slot - width) / 2, bottom - height), Size(width, height))
                    drawPath(rounded(column, 4.dp.toPx(), left = true), color, alpha = if (i == at) 1f else 0.5f)
                }
            }
            // As many names as fit next to each other, always with the newest.
            val names = moments.map { measurer.measure(it.shortName, labels) }
            val every = generateSequence(1) { it + 1 }.first { step -> step >= moments.size || slot * step >= names.maxOf { it.size.width } + 12.dp.toPx() }
            var free = size.width + 8.dp.toPx()
            for (i in moments.indices.reversed().filter { (moments.size - 1 - it) % every == 0 }) {
                val text = names[i]
                val x = (start + slot * (i + 0.5f) - text.size.width / 2f).coerceAtMost(size.width - text.size.width)
                // The newest one may have moved to the left, to stay inside.
                if (x < start - 4.dp.toPx() || x + text.size.width + 8.dp.toPx() > free) continue
                drawText(text, topLeft = Offset(x, size.height - text.size.height))
                free = x
            }
        }
        TextButton(onClick = { asList = !asList }) { Text(if (asList) "Hide numbers" else "Show numbers") }
        if (asList) for (moment in moments.reversed()) NumberRow(moment.name, moment.value?.let(format) ?: "\u2013", null)
    }
}
