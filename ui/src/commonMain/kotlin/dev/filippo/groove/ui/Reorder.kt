package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.filippo.groove.subsonic.Song

/** A playlist entry while reordering; [key] stays with it as it moves, since a song can appear twice. */
data class OrderEntry(val key: Int, val song: Song)

/** Track card in edit mode: drag a row by its handle to move it. */
@Composable
fun ReorderCard(entries: SnapshotStateList<OrderEntry>, style: RowStyle, accent: Color, modifier: Modifier = Modifier) {
    var dragged by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    Column(modifier.fillMaxWidth().glassCard(radius = 20.dp).padding(6.dp)) {
        entries.forEachIndexed { i, entry ->
            key(entry.key) {
                val active = dragged == entry.key
                Column(
                    Modifier
                        .onSizeChanged { if (i > 0) rowHeight = it.height }
                        .zIndex(if (active) 1f else 0f)
                        .graphicsLayer { translationY = if (active) offset else 0f },
                ) {
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Ink.hairline))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(if (active) Modifier.shadow(12.dp, RoundedCornerShape(10.dp)) else Modifier)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0xFF26262C) else Color.Transparent)
                            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (style == RowStyle.Artwork) Cover(entry.song.coverArt, Modifier.size(44.dp), size = 120, corner = 6.dp, serverId = LocalApp.current.core.serverIdOf(entry.song.id))
                        Column(Modifier.weight(1f)) {
                            Text(entry.song.title, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            entry.song.artist?.let { Text(it, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        Icon(
                            Icons.Default.DragHandle, "Drag to reorder",
                            Modifier
                                .width(52.dp)
                                .height(44.dp)
                                .pointerInput(entry.key) {
                                    detectDragGestures(
                                        onDragStart = { dragged = entry.key; offset = 0f },
                                        onDragEnd = { dragged = null; offset = 0f },
                                        onDragCancel = { dragged = null; offset = 0f },
                                    ) { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                        val at = entries.indexOfFirst { it.key == entry.key }
                                        // Swap with a neighbour once the row is dragged past half of it.
                                        if (offset > rowHeight / 2f && at < entries.lastIndex) {
                                            entries.add(at + 1, entries.removeAt(at))
                                            offset -= rowHeight
                                        } else if (offset < -rowHeight / 2f && at > 0) {
                                            entries.add(at - 1, entries.removeAt(at))
                                            offset += rowHeight
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            tint = if (active) accent else Ink.secondary,
                        )
                    }
                }
            }
        }
    }
}
