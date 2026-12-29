package io.github.lazydroidhost.design

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The colored top of a screen: where somebody is, how things are, and the droid. It's grey while what it shows is [asleep].
 * With [back], it has an arrow. [buttons] stand below the words. [art] can take the droid's place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Header(
    title: String,
    detail: String?,
    pose: Pose = Pose.PLAIN,
    asleep: Boolean = false,
    back: (() -> Unit)? = null,
    buttons: (@Composable () -> Unit)? = null,
    art: (@Composable () -> Unit)? = null,
) {
    val colors = palette
    val ground = if (asleep) colors.asleepHead else colors.head
    val head = LocalHead.current
    SideEffect { head?.value = ground }
    Box(Modifier.fillMaxWidth().background(ground).windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
        CompositionLocalProvider(LocalContentColor provides if (asleep) Color.White else colors.onHead) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(start = if (back == null) 20.dp else 4.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (back != null) IconButton(onClick = back) { SymbolIcon(Symbol.BACK, description = "Back") }
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        title, Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (detail != null) Text(
                        detail, style = MaterialTheme.typography.bodyMedium, color = if (asleep) colors.onAsleepMuted else colors.onHeadMuted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (buttons != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                }
                if (art != null) art() else Droid(pose = pose, asleep = asleep)
            }
        }
    }
}

/** A button on a [Header]. The [main] one stands out, even from the grey of a sleeping one. */
@Composable
fun HeaderButton(text: String, symbol: Symbol, main: Boolean = false, enabled: Boolean = true, after: Boolean = false, onClick: () -> Unit) {
    val dark = palette.dark
    val colors = when {
        !main -> ButtonDefaults.buttonColors(Color.White.copy(alpha = 0.16f), Color.White, Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.6f))
        dark -> ButtonDefaults.buttonColors(disabledContainerColor = Color.White.copy(alpha = 0.10f), disabledContentColor = Color.White.copy(alpha = 0.6f))
        else -> ButtonDefaults.buttonColors(Color.White, Color(0xFF3B0F86), Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.7f))
    }
    Button(onClick, enabled = enabled, colors = colors, contentPadding = PaddingValues(start = 14.dp, end = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!after) SymbolIcon(symbol, Modifier.symbolSize(18.dp))
            Text(text, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (after) SymbolIcon(symbol, Modifier.symbolSize(18.dp))
        }
    }
}

/** Tabs under a [Header], each with a symbol. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tabs(tabs: List<Pair<Symbol, String>>, selected: Int, onSelect: (Int) -> Unit) {
    SecondaryTabRow(selected) {
        tabs.forEachIndexed { index, (symbol, title) ->
            Tab(index == selected, { onSelect(index) }, text = { FittingText(title, 13.sp) }, icon = { SymbolIcon(symbol, Modifier.symbolSize(20.dp)) })
        }
    }
}

/**
 * A scrolling page of cards under its [header]. [tabs] stay in place under it. With [columns], the cards stand next to each other
 * where there is room for two, as on an unfolded phone.
 */
@Composable
fun Page(
    header: @Composable () -> Unit,
    scroll: ScrollState = rememberScrollState(),
    columns: Boolean = false,
    tabs: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            Column {
                header()
                tabs()
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Lines of full width would be hard to read on a tablet or an unfolded phone.
            Cards(Modifier.widthIn(max = if (columns) 1100.dp else 720.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp), columns, content)
        }
    }
}

private object Whole : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?) = this@Whole
}

/** On a [Page] with columns: takes the whole width, and everything after it starts below. */
fun Modifier.wholeWidth(): Modifier = this then Whole

/** Below each other, or in two columns of about the same height. A card keeps its side when it grows. */
@Composable
private fun Cards(modifier: Modifier, columns: Boolean, content: @Composable () -> Unit) {
    val sides = remember { Sides() }
    Layout(content, modifier) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val two = columns && constraints.maxWidth >= 620.dp.roundToPx()
        val width = if (two) (constraints.maxWidth - gap) / 2 else constraints.maxWidth
        val whole = measurables.map { it.parentData is Whole }
        val placeables = measurables.mapIndexed { i, one ->
            one.measure(if (two && !whole[i]) Constraints(minWidth = width, maxWidth = width) else Constraints(maxWidth = constraints.maxWidth))
        }
        val side = if (two) sides.of(placeables.map { it.height }, whole, gap) else IntArray(placeables.size)
        val heights = intArrayOf(0, 0)
        val tops = placeables.mapIndexed { i, placeable ->
            if (whole[i]) heights.fill(heights.max())
            val top = heights[side[i]]
            // What is empty for now takes no gap either.
            if (placeable.height > 0) heights[side[i]] = top + placeable.height + gap
            if (whole[i]) heights.fill(heights.max())
            top
        }
        layout(constraints.maxWidth, (heights.max() - gap).coerceAtLeast(0)) {
            placeables.forEachIndexed { i, placeable -> placeable.placeRelative(side[i] * (width + gap), tops[i]) }
        }
    }
}

/** Which card stands on which side. */
internal class Sides {
    private var chosen = IntArray(0)

    /** Each card goes to the shorter side. Asked again for as many cards, the answer stays, or cards would jump across while one grows. */
    fun of(heights: List<Int>, whole: List<Boolean>, gap: Int): IntArray {
        if (chosen.size == heights.size) return chosen
        val columns = intArrayOf(0, 0)
        chosen = IntArray(heights.size) { i ->
            if (whole[i]) columns.fill(columns.max())
            val side = if (columns[1] < columns[0]) 1 else 0
            if (heights[i] > 0) columns[side] += heights[i] + gap
            if (whole[i]) columns.fill(columns.max())
            side
        }
        return chosen
    }
}

/** A card with a title and its symbol. [end] is a short remark next to the title. */
@Composable
fun Section(
    title: String, symbol: Symbol? = null, end: String? = null, tint: Color = MaterialTheme.colorScheme.primary, onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Panel(onClick) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (symbol != null) SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = tint)
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
        if (end != null) Muted(end)
    }
    content()
}

/** The plain card that everything stands on. */
@Composable
fun Panel(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val inside = @Composable { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
    if (onClick == null) Card(Modifier.fillMaxWidth(), shape) { inside() }
    else Card(onClick, Modifier.fillMaxWidth(), shape = shape) { inside() }
}

/** Something set into a card. */
@Composable
internal fun Modifier.inset(corner: Dp = 14.dp): Modifier = clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerLow)
