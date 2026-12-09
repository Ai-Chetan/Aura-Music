package com.aura.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aura.music.data.db.SongEntity
import com.aura.music.ui.player.NowPlayingViewModel
import com.aura.music.ui.theme.AuraRadius
import com.aura.music.ui.theme.AuraSpacing
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Horizontal swipe distance (dp) before it counts as a skip. */
private val SWIPE_THRESHOLD_DP = 48.dp
/** Off-screen fly-out distance (dp) when a swipe commits. */
private val EXIT_DISTANCE_DP = 460.dp

/**
 * Compact mini player: glass bar with art, single-line title,
 * play/pause + next, and a 2dp progress line. Tapping opens the full player.
 *
 * Swiping is a real gesture animation: the card follows the finger in a
 * straight horizontal line, skip hints fade in on the revealed edges, and a
 * committed swipe flings the card off-screen — left for next, right for
 * previous — before the next track slides back in from the opposite edge
 * like a page turn. A short swipe springs back to rest.
 *
 * Collects playback state internally so parents don't recompose on every
 * position tick — only this small subtree redraws while playing.
 */
@Composable
fun MiniPlayer(
    onOpenPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: NowPlayingViewModel = hiltViewModel()
) {
    // Chrome slices for artwork/title/transport; the 2dp progress line reads
    // position in isolation so shell ticks don't recompose parents either.
    val song by remember(viewModel) {
        viewModel.playbackState.map { it.currentSong }
    }.collectAsStateWithLifecycle(initialValue = null)
    val isPlaying by remember(viewModel) {
        viewModel.playbackState.map { it.isPlaying }
    }.collectAsStateWithLifecycle(initialValue = false)
    // Visibility lives here (not in the nav shell): the shell no longer
    // collects the current track just to decide whether to show this bar,
    // so track changes don't recompose the whole Scaffold/NavHost.
    // lastSong keeps the outgoing cover/title alive through the exit.
    var lastSong by remember { mutableStateOf<SongEntity?>(null) }
    SideEffect { if (song != null) lastSong = song }
    val progress by remember(viewModel) {
        viewModel.playbackState.map { it.positionMs to it.durationMs }
    }.collectAsStateWithLifecycle(initialValue = 0L to 0L)
    val (positionMs, durationMs) = progress
    val fraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val density = LocalDensity.current
    val thresholdPx = with(density) { SWIPE_THRESHOLD_DP.toPx() }
    val exitPx = with(density) { EXIT_DISTANCE_DP.toPx() }
    val dragX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // One drag job at a time: each drag event used to launch its own
    // coroutine, so a fast swipe queued a pile of stale snapTo calls.
    var dragJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun launchDrag(block: suspend () -> Unit) {
        dragJob?.cancel()
        dragJob = scope.launch { block() }
    }

    AnimatedVisibility(
        visible = song != null,
        modifier = modifier,
        enter = slideInVertically(
            tween(220, easing = FastOutSlowInEasing)
        ) { it / 2 } + fadeIn(tween(180, easing = FastOutSlowInEasing)),
        exit = slideOutVertically(
            tween(160, easing = FastOutSlowInEasing)
        ) { it / 2 } + fadeOut(tween(140, easing = FastOutSlowInEasing))
    ) {
        val current = lastSong ?: return@AnimatedVisibility
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AuraSpacing.Sm, vertical = AuraSpacing.Xs)
            // Straight horizontal travel only — no rotation/tilt, so the
            // card slides flat out to the side instead of pivoting like a dial.
            .graphicsLayer {
                translationX = dragX.value
            }
            // The card physically rides the finger; release past the
            // threshold flings it out and skips. Tap still reaches the
            // GlassCard's clickable — drags are consumed here first.
            .pointerInput(onNext, onPrevious) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        val target = dragX.value + amount
                        launchDrag { dragX.snapTo(target) }
                    },
                    onDragEnd = {
                        val x = dragX.value
                        when {
                            // Swipe left → next. The skip fires *now* (the
                            // audio switches as the card leaves, not after
                            // it lands), then the incoming card slides in.
                            // Fixed tweens instead of bouncy springs: the
                            // old LowBouncy spring took ~600ms to settle,
                            // which read as the card lagging behind.
                            x <= -thresholdPx -> launchDrag {
                                onNext()
                                dragX.animateTo(
                                    -exitPx,
                                    tween(110, easing = FastOutLinearInEasing)
                                )
                                dragX.snapTo(exitPx)
                                dragX.animateTo(
                                    0f,
                                    tween(240, easing = FastOutSlowInEasing)
                                )
                            }
                            // Swipe right → previous, mirrored.
                            x >= thresholdPx -> launchDrag {
                                onPrevious()
                                dragX.animateTo(
                                    exitPx,
                                    tween(110, easing = FastOutLinearInEasing)
                                )
                                dragX.snapTo(-exitPx)
                                dragX.animateTo(
                                    0f,
                                    tween(240, easing = FastOutSlowInEasing)
                                )
                            }
                            // Short swipe: glide back to rest.
                            else -> launchDrag {
                                dragX.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
                            }
                        }
                    },
                    onDragCancel = {
                        launchDrag {
                            dragX.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
                        }
                    }
                )
            }
    ) {
        // Skip hints on the edges the card slides away from: alpha tracks
        // drag progress so they appear exactly as the card reveals them.
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .graphicsLayer {
                    alpha = (dragX.value / thresholdPx).coerceIn(0f, 1f)
                }
                .padding(start = AuraSpacing.Lg)
        ) {
            Icon(
                imageVector = AppIcons.SkipPrevious,
                contentDescription = "Previous",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .graphicsLayer {
                    alpha = (-dragX.value / thresholdPx).coerceIn(0f, 1f)
                }
                .padding(end = AuraSpacing.Lg)
        ) {
            Icon(
                imageVector = AppIcons.SkipNext,
                contentDescription = "Next",
                tint = MaterialTheme.colorScheme.primary
            )
        }

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(AuraRadius.Lg))
                .clickable(onClick = onOpenPlayer),
            cornerRadius = AuraRadius.Lg
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AuraSpacing.Sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArt(
                        thumbnailPath = current.thumbnailPath,
                        contentDescription = current.title,
                        size = 44.dp,
                        cornerRadius = AuraRadius.Sm,
                        crossfadeMs = 150
                    )
                    Spacer(modifier = Modifier.width(AuraSpacing.Sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = current.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = current.artist?.ifBlank { null } ?: "Unknown",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onPrevious, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = AppIcons.SkipPrevious,
                            contentDescription = "Previous",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onTogglePlay, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = AppIcons.SkipNext,
                            contentDescription = "Next",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
    }
}
