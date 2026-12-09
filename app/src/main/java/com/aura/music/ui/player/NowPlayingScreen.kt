package com.aura.music.ui.player

import com.aura.music.ui.components.AppIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aura.music.playback.PlaybackUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.aura.music.playback.RepeatMode
import com.aura.music.ui.components.AlbumArt
import com.aura.music.ui.components.AmbientBackground
import com.aura.music.ui.components.AudioReactiveWaveform
import com.aura.music.ui.components.AuraToast
import com.aura.music.ui.components.QualityBadge
import com.aura.music.ui.components.collectToast
import com.aura.music.ui.theme.AuraRadius
import com.aura.music.ui.theme.AuraSpacing
import com.aura.music.ui.tour.TourAnchors
import com.aura.music.ui.tour.tourAnchor
import com.aura.music.util.formatDuration
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    viewModel: NowPlayingViewModel = hiltViewModel()
) {
    // Chrome slice from the VM: track + transport + queue only, so the
    // 500ms progress ticks never recompose this screen (only
    // ProgressSection collects those, in isolation).
    val state by viewModel.playerChrome.collectAsStateWithLifecycle()
    val song = state.song
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val savedUrls by viewModel.savedUrls.collectAsStateWithLifecycle()
    val toast = collectToast(viewModel.messages)
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val isStream = (song?.id ?: 0L) < 0L
    val isSaved = song?.sourceUrl?.let { it in savedUrls } == true

    // Horizontal swipe on the artwork block changes the track: the art
    // follows the finger in a straight horizontal line (no rotation), and
    // releasing past the threshold flies it straight off that side while
    // the incoming track slides straight in from the opposite side.
    // Swipe left → next, swipe right → previous (standard convention).
    val trackDragX = remember { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    // One drag job at a time (see MiniPlayer) — no coroutine pile-up per
    // drag event during a fast swipe.
    var dragJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun launchDrag(block: suspend () -> Unit) {
        dragJob?.cancel()
        dragJob = swipeScope.launch { block() }
    }
    val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }

    Box(modifier = Modifier.fillMaxSize()) {
        AmbientBackground(animate = true)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = AuraSpacing.Xl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = AppIcons.ArrowBack,
                    contentDescription = "Back"
                )
            }
            Text(
                text = "Now Playing",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            IconButton(
                onClick = { showQueue = true },
                modifier = Modifier.tourAnchor(TourAnchors.NP_QUEUE)
            ) {
                Icon(
                    imageVector = AppIcons.QueueMusic,
                    contentDescription = "Queue",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        imageVector = AppIcons.MoreVert,
                        contentDescription = "Song options",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false }
                ) {
                    if (isStream) {
                        DropdownMenuItem(
                            text = { Text(if (isSaved) "Remove from Saved" else "Save") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isSaved) AppIcons.Bookmark
                                    else AppIcons.BookmarkBorder,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuOpen = false
                                viewModel.toggleSaveCurrent()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Download offline") },
                            leadingIcon = {
                                Icon(
                                    imageVector = AppIcons.CloudDownload,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuOpen = false
                                viewModel.downloadCurrent()
                            }
                        )
                    } else if (song != null) {
                        DropdownMenuItem(
                            text = { Text("Delete download") },
                            leadingIcon = {
                                Icon(
                                    imageVector = AppIcons.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuOpen = false
                                confirmDelete = true
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(AuraSpacing.Lg))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Straight sideways travel only — translationX, never a
                // rotation, so the block slides flat instead of pivoting.
                .graphicsLayer { translationX = trackDragX.value }
                .pointerInput(swipeThresholdPx, song?.id) {
                    detectHorizontalDragGestures(
                        onDragCancel = {
                            launchDrag {
                                trackDragX.animateTo(
                                    0f,
                                    tween(180, easing = FastOutSlowInEasing)
                                )
                            }
                        },
                        onDragEnd = {
                            // Far enough to clear the block off its side:
                            // the centred content is at most this wide.
                            val exitPx = size.width.toFloat()
                                .takeIf { it > 0f } ?: (swipeThresholdPx * 4f)
                            val x = trackDragX.value
                            when {
                                // Swipe left → next: skip *immediately* so
                                // the audio switches as the block leaves,
                                // then the new track glides in on a short
                                // fixed tween (the old bouncy spring took
                                // ~600ms to settle and read as lag).
                                x <= -swipeThresholdPx -> launchDrag {
                                    viewModel.skipToNext()
                                    trackDragX.animateTo(
                                        -exitPx,
                                        tween(110, easing = FastOutLinearInEasing)
                                    )
                                    trackDragX.snapTo(exitPx)
                                    trackDragX.animateTo(
                                        0f,
                                        tween(240, easing = FastOutSlowInEasing)
                                    )
                                }
                                // Swipe right → previous, mirrored.
                                x >= swipeThresholdPx -> launchDrag {
                                    viewModel.skipToPrevious()
                                    trackDragX.animateTo(
                                        exitPx,
                                        tween(110, easing = FastOutLinearInEasing)
                                    )
                                    trackDragX.snapTo(-exitPx)
                                    trackDragX.animateTo(
                                        0f,
                                        tween(240, easing = FastOutSlowInEasing)
                                    )
                                }
                                // Short swipe: glide straight back to rest.
                                else -> launchDrag {
                                    trackDragX.animateTo(
                                        0f,
                                        tween(180, easing = FastOutSlowInEasing)
                                    )
                                }
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            if (song != null) {
                                val target = trackDragX.value + dragAmount
                                launchDrag { trackDragX.snapTo(target) }
                            }
                        }
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        AlbumArt(
            thumbnailPath = song?.thumbnailPath,
            contentDescription = song?.title,
            size = 264.dp,
            cornerRadius = AuraRadius.Xl,
            elevated = true,
            crossfadeMs = 200
        )

        Spacer(modifier = Modifier.height(AuraSpacing.Md))

        if (song != null) {
            QualityBadge(codec = song.audioFormat, bitrateKbps = song.bitrateKbps)
            Spacer(modifier = Modifier.height(AuraSpacing.Xs))
        }

        AnimatedContent(
            targetState = song?.title ?: "Nothing playing",
            transitionSpec = {
                fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(120, easing = FastOutSlowInEasing))
            },
            label = "trackTitle"
        ) { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }

        if (!song?.artist.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(AuraSpacing.Xxs))
            Text(
                text = song?.artist ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
        }

        Spacer(modifier = Modifier.height(AuraSpacing.Md))

        AudioReactiveWaveform(
            flow = viewModel.waveform,
            isPlaying = state.isPlaying,
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
                .padding(horizontal = AuraSpacing.Xs)
        )

        Spacer(modifier = Modifier.height(AuraSpacing.Sm))

        // Isolated from the screen-wide state: only this section recomposes
        // on the 500ms position ticks; artwork, title and controls stay put.
        // Dragging seeks on release — not on every drag tick.
        ProgressSection(
            playback = viewModel.playbackState,
            onSeek = viewModel::seekTo
        )

        if (state.errorMessage != null) {
            Spacer(modifier = Modifier.height(AuraSpacing.Xs))
            Text(
                text = "Couldn't play: ${state.errorMessage}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(AuraSpacing.Md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { viewModel.setShuffleEnabled(!state.shuffleEnabled) }
            ) {
                Icon(
                    imageVector = AppIcons.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffleEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            IconButton(onClick = { viewModel.skipToPrevious() }) {
                Icon(
                    imageVector = AppIcons.SkipPrevious,
                    contentDescription = "Previous",
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            IconButton(
                onClick = { viewModel.togglePlayPause() },
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(MaterialTheme.colorScheme.primary),
                enabled = song != null
            ) {
                AnimatedContent(
                    targetState = state.isPlaying,
                    transitionSpec = {
                        fadeIn(tween(140, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(100, easing = FastOutSlowInEasing))
                    },
                    label = "playPause"
                ) { playing ->
                    Icon(
                        imageVector = if (playing) {
                            AppIcons.Pause
                        } else {
                            AppIcons.PlayArrow
                        },
                        contentDescription = if (playing) "Pause" else "Play",
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            IconButton(onClick = { viewModel.skipToNext() }) {
                Icon(
                    imageVector = AppIcons.SkipNext,
                    contentDescription = "Next",
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            IconButton(onClick = { viewModel.cycleRepeatMode() }) {
                Icon(
                    imageVector = if (state.repeatMode == RepeatMode.ONE) {
                        AppIcons.RepeatOne
                    } else {
                        AppIcons.Repeat
                    },
                    contentDescription = "Repeat",
                    tint = if (state.repeatMode != RepeatMode.OFF) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(AuraSpacing.Xl))
        }
    }

    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            // Fixed-height sheet: removing songs must not shrink it.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.75f)
            ) {
            Text(
                text = "Queue • ${state.queue.size}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = AuraSpacing.Lg, vertical = AuraSpacing.Xxs)
            )
            Text(
                text = "Tap to play, drag to reorder",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = AuraSpacing.Lg)
            )
            Spacer(modifier = Modifier.height(AuraSpacing.Xxs))
            if (state.queue.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Queue empty — add songs from Library.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = AuraSpacing.Lg)
                    )
                }
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    QueueSheetList(
                        queue = state.queue,
                        currentIndex = state.currentIndex,
                        onPlayAt = viewModel::playAtIndex,
                        onRemove = viewModel::removeFromQueue,
                        onMove = viewModel::moveQueue
                    )
                }
            }
            }
        }
    }

    if (confirmDelete && song != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete?") },
            text = {
                Text("“${song.title}” will be removed from this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        viewModel.deleteCurrent()
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Keep")
                }
            }
        )
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter
    ) {
        AuraToast(
            message = toast,
            modifier = Modifier.padding(bottom = AuraSpacing.Xxl)
        )
    }
}

@Composable
private fun ProgressSection(
    playback: StateFlow<PlaybackUiState>,
    onSeek: (Long) -> Unit
) {
    val progress by remember(playback) {
        playback.map { it.positionMs to it.durationMs }
    }.collectAsStateWithLifecycle(initialValue = 0L to 0L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // Previous tick's target, held outside snapshot state (plain array box)
    // so comparing against it never schedules a recomposition.
    val lastFractionRef = remember { floatArrayOf(0f) }

    val (positionMs, durationMs) = progress
    val targetFraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    // Glide between the 250ms position ticks instead of stepping: the
    // thumb/value tween linearly to each new target, but a big jump
    // (seek / track change) snaps instantly rather than sweeping across.
    val glideFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (kotlin.math.abs(targetFraction - lastFractionRef[0]) > 0.03f) {
            tween(0)
        } else {
            tween(260, easing = androidx.compose.animation.core.LinearEasing)
        },
        label = "progressGlide"
    )
    lastFractionRef[0] = targetFraction
    val shownFraction = dragFraction ?: glideFraction

    Slider(
        value = shownFraction,
        onValueChange = { dragFraction = it },
        onValueChangeFinished = {
            dragFraction?.let { onSeek((it * durationMs).toLong()) }
            dragFraction = null
        },
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.primary,
            activeTrackColor = MaterialTheme.colorScheme.primary,
            inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val shownPosition = dragFraction
            ?.let { (it * durationMs).toLong() }
            ?: positionMs
        Text(
            text = shownPosition.formatDuration(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = durationMs.formatDuration(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun QueueSheetList(
    queue: List<com.aura.music.data.db.SongEntity>,
    currentIndex: Int,
    onPlayAt: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val listState = rememberLazyListState()
    var draggedFrom by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dropTarget by remember { mutableStateOf<Int?>(null) }

    fun resetDrag() {
        draggedFrom = null
        dragOffsetY = 0f
        dropTarget = null
    }

    fun dropTargetFor(from: Int, centerY: Float): Int? {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return null
        return visible
            .filter { it.index != from }
            .minByOrNull { kotlin.math.abs((it.offset + it.size / 2) - centerY) }
            ?.index
    }

    // Keys precomputed once per queue: id + occurrence (stable identity
    // across drags/reorders, distinct when the same song is queued twice).
    // The previous per-item `subList(0, index).count` made key computation
    // O(n²) on every sheet recomposition.
    val rowKeys = remember(queue) {
        val seen = HashMap<Long, Int>()
        queue.map { item ->
            val occurrence = seen.getOrDefault(item.id, 0)
            seen[item.id] = occurrence + 1
            "${item.id}_$occurrence"
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 48.dp)
    ) {
        itemsIndexed(
            items = queue,
            key = { index, _ -> rowKeys[index] },
            contentType = { _, _ -> "queue-row" }
        ) { index, item ->
            val isCurrent = index == currentIndex
            val isDragged = index == draggedFrom
            val isTarget = index == dropTarget && dropTarget != draggedFrom
            val latestIndex by rememberUpdatedState(index)

            // "Up next" divider rides on the first upcoming row — no index
            // shift, so play/remove/reorder indices stay player-accurate.
            if (index == currentIndex + 1 && currentIndex >= 0) {
                Text(
                    text = "Up next",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(
                        start = AuraSpacing.Lg,
                        top = AuraSpacing.Sm,
                        bottom = 2.dp
                    )
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragged) dragOffsetY else 0f
                        shadowElevation = if (isDragged) 12.dp.toPx() else 0f
                        scaleX = if (isDragged) 1.02f else 1f
                        scaleY = if (isDragged) 1.02f else 1f
                    }
                    .clickable { onPlayAt(index) }
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                draggedFrom = latestIndex
                                dragOffsetY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val from = draggedFrom ?: return@detectDragGesturesAfterLongPress
                                dragOffsetY += dragAmount.y
                                val fromInfo = listState.layoutInfo.visibleItemsInfo
                                    .find { it.index == from }
                                    ?: return@detectDragGesturesAfterLongPress
                                val center = fromInfo.offset + dragOffsetY + fromInfo.size / 2
                                dropTarget = dropTargetFor(from, center)
                            },
                            onDragEnd = {
                                val from = draggedFrom
                                if (from != null) {
                                    val fromInfo = listState.layoutInfo.visibleItemsInfo
                                        .find { it.index == from }
                                    if (fromInfo != null) {
                                        val center = fromInfo.offset + dragOffsetY + fromInfo.size / 2
                                        val to = dropTargetFor(from, center)
                                        if (to != null && to != from) onMove(from, to)
                                    }
                                }
                                resetDrag()
                            },
                            onDragCancel = { resetDrag() }
                        )
                    }
                    .background(
                        when {
                            isDragged -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            isTarget -> MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                            isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                            else -> androidx.compose.ui.graphics.Color.Transparent
                        }
                    )
                    .padding(horizontal = AuraSpacing.Sm, vertical = AuraSpacing.Xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = AppIcons.DragHandle,
                    contentDescription = "Drag to reorder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.width(28.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!item.artist.isNullOrBlank()) {
                        Text(
                            text = item.artist!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = item.durationMs.formatDuration(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                IconButton(onClick = { onRemove(index) }) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Remove from queue",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}