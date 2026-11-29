package dev.filippo.groove.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What swiping a row does. */
class SwipeAction(val label: String, val icon: ImageVector, val color: Color, val run: () -> Unit)

/** The action chosen in Settings for a swipe on a track; null for "Nothing". */
@Composable
fun trackSwipe(choice: SwipeChoice, song: Song, accent: Color): SwipeAction? {
    val app = LocalApp.current
    return when (choice) {
        SwipeChoice.Queue -> SwipeAction(choice.label, Icons.AutoMirrored.Filled.QueueMusic, accent) {
            app.core.addToQueue(listOf(song))
            app.showMessage("Added ${song.title} to the queue")
        }
        SwipeChoice.Next -> SwipeAction(choice.label, Icons.AutoMirrored.Filled.PlaylistPlay, accent) {
            app.core.playNext(listOf(song))
            app.showMessage("Playing ${song.title} next")
        }
        SwipeChoice.Favourite -> {
            val starred = app.isStarred(song)
            SwipeAction(if (starred) "Remove from favourites" else "Favourite", if (starred) Icons.Default.FavoriteBorder else Icons.Default.Favorite, Color(0xFFE0457B)) {
                app.toggleStar(song)
            }
        }
        SwipeChoice.Playlist -> SwipeAction(choice.label, Icons.AutoMirrored.Filled.PlaylistAdd, accent) { app.playlistTarget = listOf(song) }
        SwipeChoice.None -> null
    }
}

/** Drag the content sideways past a threshold and let go to run that side's action; the row springs back either way. */
@Composable
fun SwipeToAct(left: SwipeAction?, right: SwipeAction? = null, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    if (left == null && right == null) return Box(modifier, content = content)
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    val offset = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val currentLeft by rememberUpdatedState(left)
    val currentRight by rememberUpdatedState(right)
    val pop by animateFloatAsState(if (armed) 1.2f else 1f, spring(dampingRatio = 0.45f), label = "swipeIcon")
    Box(modifier) {
        val progress = (abs(offset.value) / threshold).coerceIn(0f, 1f)
        val showing = when {
            offset.value < 0f -> currentLeft
            offset.value > 0f -> currentRight
            else -> null
        }
        showing?.let { action ->
            Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(10.dp))
                    .background(action.color.copy(alpha = if (armed) 0.9f else 0.25f + 0.35f * progress)),
                contentAlignment = if (offset.value < 0f) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    action.icon, action.label,
                    Modifier.padding(horizontal = 22.dp).size(24.dp).graphicsLayer { scaleX = pop; scaleY = pop; alpha = progress },
                    tint = Color.White,
                )
            }
        }
        Box(
            Modifier
                .graphicsLayer { translationX = offset.value }
                .then(if (offset.value != 0f) Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF1C1C21)) else Modifier)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (armed) (if (offset.value < 0f) currentLeft else currentRight)?.run?.invoke()
                            armed = false
                            scope.launch { offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                        },
                        onDragCancel = {
                            armed = false
                            scope.launch { offset.animateTo(0f) }
                        },
                    ) { change, amount ->
                        change.consume()
                        // Resists past the threshold, and doesn't move towards a side with no action.
                        var next = offset.value + amount * if (abs(offset.value) > threshold) 0.35f else 1f
                        if (currentLeft == null) next = next.coerceAtLeast(0f)
                        if (currentRight == null) next = next.coerceAtMost(0f)
                        scope.launch { offset.snapTo(next) }
                        val nowArmed = abs(next) > threshold
                        if (nowArmed != armed) {
                            armed = nowArmed
                            if (nowArmed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                },
            content = content,
        )
    }
}
