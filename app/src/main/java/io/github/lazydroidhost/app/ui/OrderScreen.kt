package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.design.Header
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Page
import io.github.lazydroidhost.design.SiteTile

/** All websites as short rows, to drag them into another order. [move] gets the ID and the new index. */
@Composable
internal fun OrderScreen(sites: List<SiteSettings>, asleep: Boolean, move: (String, Int) -> Unit, back: () -> Unit) {
    // While a row is dragged, the new order is only here.
    var order by remember(sites) { mutableStateOf(sites) }
    var dragged by remember(sites) { mutableStateOf<String?>(null) }
    var offset by remember(sites) { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(0) }

    fun drag(id: String, by: Float) {
        offset += by
        val from = order.indexOfFirst { it.id == id }
        // Halfway over its neighbor, the two change places. A fast finger can pass several at once.
        val steps = Math.round(offset / rowHeight.coerceAtLeast(1)).coerceIn(-from, order.lastIndex - from)
        if (steps == 0) return
        order = order.toMutableList().apply { add(from + steps, removeAt(from)) }
        offset -= steps * rowHeight
    }

    Page({ Header("Order of the websites", "Drag them by the handle, up or down", asleep = asleep, back = back) }) {
        Card(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                order.forEachIndexed { index, site ->
                    key(site.id) {
                        val moves = site.id == dragged
                        Row(
                            Modifier.fillMaxWidth()
                                .zIndex(if (moves) 1f else 0f)
                                .graphicsLayer { translationY = if (moves) offset else 0f }
                                .background(MaterialTheme.colorScheme.run { if (moves) primaryContainer else surfaceContainerHighest })
                                .onSizeChanged { rowHeight = it.height }
                                .semantics(mergeDescendants = true) {
                                    // Nobody can drag with a screen reader.
                                    customActions = listOfNotNull(
                                        CustomAccessibilityAction("Move up") { move(site.id, index - 1); true }.takeIf { index > 0 },
                                        CustomAccessibilityAction("Move down") { move(site.id, index + 1); true }.takeIf { index < order.lastIndex },
                                    )
                                }
                                .padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SiteTile(site.name, index, asleep)
                            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                                // Names often differ only at their end, such as "shop-1" and "shop-2".
                                Text(site.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Muted("Port ${site.port}")
                            }
                            Box(
                                Modifier.clip(MaterialTheme.shapes.small).pointerInput(sites) {
                                    detectVerticalDragGestures(
                                        onDragStart = { dragged = site.id; offset = 0f },
                                        onDragEnd = {
                                            dragged = null
                                            val index = order.indexOfFirst { it.id == site.id }
                                            if (sites.getOrNull(index)?.id != site.id) move(site.id, index)
                                        },
                                        onDragCancel = { dragged = null; order = sites },
                                    ) { change, by ->
                                        change.consume()
                                        drag(site.id, by)
                                    }
                                }.padding(16.dp),
                            ) { Icon(painterResource(R.drawable.ic_drag), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}
