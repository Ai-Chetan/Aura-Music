package com.aura.music.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aura.music.data.db.SongDao
import com.aura.music.data.db.QueueStateDao
import com.aura.music.data.db.SavedTrackDao
import com.aura.music.data.db.SongEntity
import com.aura.music.data.network.NetworkGate
import com.aura.music.data.recommendations.ListenStatsStore
import com.aura.music.data.stream.StreamResolver
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class Media3PlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioVisualizer: AudioVisualizer,
    private val streamResolver: StreamResolver,
    private val networkGate: NetworkGate,
    private val songDao: SongDao,
    private val queueStateDao: QueueStateDao,
    private val savedTrackDao: SavedTrackDao,
    private val listenStats: ListenStatsStore,
    private val imageLoader: coil.ImageLoader
) : PlaybackController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var positionUpdateJob: Job? = null
    private var recoveryJob: Job? = null
    private var retriedId: Long? = null
    private var recoveryError: String? = null

    private val _playbackState = MutableStateFlow(PlaybackUiState())
    override val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

    override val waveform: StateFlow<FloatArray> = audioVisualizer.buckets

    // Cache of songs currently in the queue, keyed by song ID.
    // LinkedHashMap so trimSongCache can evict insertion-oldest.
    private val songCache = LinkedHashMap<Long, SongEntity>()
    // Last built queue list + the media-id sequence it came from. Player
    // events fire constantly (play/pause/buffer/error) and each one used to
    // rebuild the whole queue list — reused verbatim while the ids match.
    private var cachedQueueIds: List<Long?> = emptyList()
    private var cachedQueueSongs: List<SongEntity> = emptyList()
    private var cachedQueueHasFallback = false
    // Queue play requests until the MediaController connects.
    private var pendingQueue: Pair<List<SongEntity>, Int>? = null

    companion object {
        /** Song-metadata cache cap (queue mapping only — audio bytes live in SimpleCache). */
        private const val SONG_CACHE_MAX = 400
        /** Cold-start head start for the splash/first frame before the player connects. */
        private const val CONNECT_DELAY_MS = 600L
    }

    @OptIn(UnstableApi::class)
    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateState()
            if (isPlaying) startPositionUpdates() else stopPositionUpdates()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // replaceMediaItem also emits a transition. Keep the one-attempt
            // limit when replacing an item's URL without changing its ID.
            if (mediaItem?.mediaId?.toLongOrNull() != retriedId) resetRecovery()
            recordTransitionStats(reason, mediaItem)
            updateState()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            updateState()
        }

        override fun onPlayerError(error: PlaybackException) {
            val failure = describe(error)
            recoveryError = null
            Log.w("AuraPlayback", "${error.errorCodeName}: ${failure.message}")
            controller?.let { recoverStream(it, error, failure, manual = false) }
            updateState()
        }

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            if (error == null) recoveryError = null
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            // Feed the live waveform behind the player + notch strip.
            audioVisualizer.attach(audioSessionId)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            updateState()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            updateState()
        }
    }

    init {
        // Deferred ~600ms: building the MediaController + PlaybackService
        // (ExoPlayer, audio focus, cache) during the first composition
        // competed with the splash's first frames. The splash covers this
        // window; play requests tapped before connecting already queue
        // via [pendingQueue], and session restore runs right after.
        scope.launch {
            delay(CONNECT_DELAY_MS)
            connect()
        }
    }

    private fun connect() {
        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture?.addListener({
            val mediaController = controllerFuture?.let {
                if (it.isDone && !it.isCancelled) it.get() else null
            }
            controller = mediaController
            mediaController?.addListener(playerListener)
            pendingQueue?.let { (songs, index) ->
                pendingQueue = null
                playQueue(songs, index)
            } ?: run {
                updateState()
                // Cold start with an empty player: bring back the last
                // session (queue + position, paused) so the song the user
                // was listening to is sitting in the mini-player on return.
                restoreLastSession()
            }
        }, MoreExecutors.directExecutor())
    }

    /**
     * Taste tracking on every track change — runs BEFORE [updateState] so
     * the previous state still describes the outgoing song.
     *
     * - **Skips**: a SEEK into a different item while the outgoing song
     *   hasn't meaningfully played (under 70% of its length and 15s+ short;
     *   under 2 minutes when the duration is unknown) counts as a skip —
     *   the DB counter for vault rows, the saved-table counter for Saved
     *   bookmarks, and artist/URL stats for everything (streams included).
     *   These are the recommendation engine's negative signal.
     * - **Plays**: URL/artist stats for the incoming item; vault play counts
     *   are recorded by [PlaybackService].
     */
    private fun recordTransitionStats(reason: Int, mediaItem: MediaItem?) {
        val prev = _playbackState.value
        val prevSong = prev.currentSong
        val incomingId = mediaItem?.mediaId?.toLongOrNull()

        if (prevSong != null && prevSong.id != incomingId &&
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        ) {
            val playedMs = prev.positionMs
            val skipped = if (prevSong.durationMs > 0) {
                val limit = (prevSong.durationMs * 0.7).toLong()
                playedMs in 0 until limit && playedMs < prevSong.durationMs - 15_000
            } else {
                playedMs in 0 until 120_000
            }
            if (skipped) {
                scope.launch(Dispatchers.IO) {
                    try {
                        if (prevSong.id >= 0) songDao.incrementSkipCount(prevSong.id)
                        else savedTrackDao.recordSkip(prevSong.sourceUrl)
                        listenStats.recordSkip(prevSong.sourceUrl, prevSong.title, prevSong.artist)
                    } catch (_: Exception) {
                    }
                }
            }
        }

        val playTransition = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        val incoming = incomingId?.let { songCache[it] }
        if (playTransition && incoming != null && incoming.id != prevSong?.id) {
            scope.launch(Dispatchers.IO) {
                try {
                    listenStats.recordPlay(incoming.sourceUrl, incoming.title, incoming.artist)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun describe(error: PlaybackException) = playbackFailure(
        error.errorCode, error.cause,
        networkGate.snapshot().reason.takeIf { (controller?.currentMediaItem?.mediaId?.toLongOrNull() ?: 0) < 0 }
    )

    private fun resetRecovery() {
        recoveryJob?.cancel()
        recoveryJob = null
        retriedId = null
        recoveryError = null
    }

    /** Only retry the failed transient item, never rebuild the user's queue. */
    private fun recoverStream(
        player: MediaController,
        error: PlaybackException,
        failure: PlaybackFailure,
        manual: Boolean
    ): Boolean {
        val mode = failure.recovery ?: return false
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return false
        val song = songCache[id] ?: return false
        if (id >= 0 || song.sourceUrl.isBlank() || !song.localFilePath.startsWith("https://")) return false
        if (recoveryJob?.isActive == true) return true
        if (!manual && (retriedId == id || !player.playWhenReady)) {
            streamResolver.invalidate(song.sourceUrl, song.localFilePath)
            return false
        }
        if (!networkGate.isAllowedNow()) return false
        retriedId = id
        recoveryError = null
        recoveryJob = scope.launch {
            try {
                val info = streamResolver.recover(
                    song.sourceUrl, song.localFilePath, song.audioFormat, mode == Recovery.OTHER_CODEC
                ) ?: return@launch
                // A skip, new play request, or notification action can win the race.
                if (player.currentMediaItem?.mediaId != id.toString() ||
                    player.playerError?.timestampMs != error.timestampMs || !networkGate.isAllowedNow()
                ) return@launch
                val index = player.currentMediaItemIndex
                val position = player.currentPosition.coerceAtLeast(0L)
                val resume = manual || player.playWhenReady
                val updated = song.copy(
                    localFilePath = info.bestAudioStreamUrl,
                    audioFormat = info.codec,
                    bitrateKbps = info.bitrateKbps
                )
                songCache[id] = updated
                cachedQueueIds = emptyList()
                player.replaceMediaItem(index, updated.toMediaItem())
                player.seekTo(index, position)
                player.prepare()
                if (resume) player.play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AuraPlayback", "Stream recovery failed: ${e.javaClass.simpleName}")
                recoveryError = playRequestError(e)
            } finally {
                if (isActive) {
                    recoveryJob = null
                    updateState()
                }
            }
        }
        return true
    }

    private fun updateState() {
        val player = controller ?: return

        val queueSize = player.mediaItemCount
        // Never drop items here: the sheet's row indices must match the
        // player 1:1, otherwise remove/play/reorder hits the wrong song.
        // Cache misses (e.g. process restart) fall back to session metadata.
        // The list itself is only rebuilt when the id sequence changes —
        // play/pause/buffering events reuse the cached list untouched.
        val ids = (0 until queueSize).map {
            player.getMediaItemAt(it).mediaId.toLongOrNull()
        }
        val queue = if (ids == cachedQueueIds && !cachedQueueHasFallback &&
            cachedQueueSongs.size == queueSize
        ) {
            cachedQueueSongs
        } else {
            var usedFallback = false
            val rebuilt = mutableListOf<SongEntity>()
            ids.forEachIndexed { index, mediaId ->
                val song = mediaId?.let { songCache[it] } ?: run {
                    usedFallback = true
                    songFromMetadata(player, index, mediaId)
                }
                if (song != null) rebuilt += song
            }
            cachedQueueIds = ids
            cachedQueueSongs = rebuilt
            cachedQueueHasFallback = usedFallback
            rebuilt
        }

        val currentIndex = player.currentMediaItemIndex
        val currentMediaId = if (currentIndex in 0 until queueSize) {
            player.getMediaItemAt(currentIndex).mediaId.toLongOrNull()
        } else null

        val currentSong = currentMediaId?.let { songCache[it] }
            // Fallback: if the cache missed (e.g. process restart cleared it while
            // the service kept playing), show the session metadata instead of
            // "No song playing" with a moving seek bar.
            ?: currentMediaId?.let { id ->
                if (currentIndex in 0 until queueSize) {
                    songFromMetadata(player, currentIndex, id)
                } else null
            }

        val repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            else -> RepeatMode.OFF
        }

        val errorMessage = player.playerError?.takeUnless { recoveryJob?.isActive == true }?.let {
            recoveryError ?: describe(it).message
        }

        _playbackState.value = PlaybackUiState(
            currentSong = currentSong,
            isPlaying = player.isPlaying,
            positionMs = player.currentPosition,
            durationMs = player.duration.coerceAtLeast(0L),
            queue = queue,
            currentIndexInQueue = currentIndex,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = repeatMode,
            errorMessage = errorMessage
        )
    }

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionUpdateJob = scope.launch {
            while (isActive) {
                // 250ms: seek bars glide instead of stepping twice a
                // second. Only the two isolated progress readers recompose.
                delay(250)
                val player = controller ?: continue
                _playbackState.value = _playbackState.value.copy(
                    positionMs = player.currentPosition,
                    durationMs = player.duration.coerceAtLeast(0L)
                )
            }
        }
    }

    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    /**
     * Best-effort SongEntity for a player item with no cache entry (e.g.
     * after a process restart while the service kept playing). Keeps the
     * queue list 1:1 with the player so row indices stay valid.
     */
    private fun songFromMetadata(player: Player, index: Int, id: Long?): SongEntity? {
        if (id == null) return null
        val meta = player.getMediaItemAt(index).mediaMetadata
        return SongEntity(
            id = id,
            title = meta?.title?.toString()?.takeIf { it.isNotBlank() }
                ?: "Unknown title",
            artist = meta?.artist?.toString(),
            sourceUrl = "",
            sourcePlatform = "youtube",
            localFilePath = "",
            thumbnailPath = meta?.artworkUri?.path,
            durationMs = if (index == player.currentMediaItemIndex) {
                player.duration.coerceAtLeast(0L)
            } else 0L,
            bitrateKbps = null,
            audioFormat = "",
            isLossless = false,
            dateAdded = 0L
        )
    }

    /**
     * No disk I/O here: [playQueue] maps the *entire* list through this on
     * the main thread, and a `File.exists()` per song (audio + artwork)
     * turned every tap on a long queue into a burst of main-thread stat
     * calls — the visible hitch before playback even started. Media3/Coil
     * surface a missing file as a normal load error instead.
     */
    private fun SongEntity.toMediaItem(): MediaItem {
        val uri = when {
            localFilePath.startsWith("http") || localFilePath.startsWith("content://") ||
                localFilePath.startsWith("file://") -> Uri.parse(localFilePath)
            else -> Uri.fromFile(java.io.File(localFilePath))
        }
        // Artwork URI powers the notification + lock-screen cover art.
        val artworkUri = thumbnailPath?.takeIf { it.isNotBlank() }?.let { path ->
            when {
                path.startsWith("http") || path.startsWith("content://") ||
                    path.startsWith("file://") -> Uri.parse(path)
                else -> Uri.fromFile(java.io.File(path))
            }
        }
        return MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setArtworkUri(artworkUri)
                    .build()
            )
            .build()
    }

    override fun playQueue(songs: List<SongEntity>, startIndex: Int) {
        if (songs.isEmpty()) return
        resetRecovery()
        val safeIndex = startIndex.coerceIn(0, songs.size - 1)
        val player = controller
        if (player == null) {
            songs.forEach { songCache[it.id] = it }
            pendingQueue = songs to startIndex
            return
        }

        // Keep the cache in sync: updateState() maps player items through it,
        // and any miss would shift the sheet's indices off the player's.
        songs.forEach { songCache[it.id] = it }
        trimSongCache()
        val mediaItems = songs.map { it.toMediaItem() }
        player.setMediaItems(mediaItems, safeIndex, 0L)
        player.prepare()
        player.playWhenReady = true
        updateState()
        // Streaming queue: warm the next watch URLs so auto-advance doesn't
        // stall on resolution. Downloaded files need no prefetch.
        prefetchUpcoming(songs, startIndex)
        // Warm the next covers at player size so a skip lands on artwork
        // that's already decoded instead of a blank gradient flash.
        songs.drop(safeIndex + 1).take(3).forEach(::preloadArtwork)
    }

    override fun playNext(song: SongEntity) {
        val player = controller ?: return
        songCache[song.id] = song
        trimSongCache()

        // Empty queue (or no current item): appending == playing next.
        if (player.mediaItemCount == 0 || player.currentMediaItemIndex < 0) {
            player.addMediaItem(song.toMediaItem())
        } else {
            val insertIndex = (player.currentMediaItemIndex + 1)
                .coerceIn(0, player.mediaItemCount)
            player.addMediaItem(insertIndex, song.toMediaItem())
        }
        preloadArtwork(song)
        updateState()
    }

    override fun addToQueueEnd(song: SongEntity) {
        val player = controller ?: return
        songCache[song.id] = song
        trimSongCache()

        player.addMediaItem(song.toMediaItem())
        preloadArtwork(song)
        updateState()
    }

    override fun playAtIndex(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        resetRecovery()
        player.seekToDefaultPosition(index)
        player.prepare()
        player.playWhenReady = true
        updateState()
    }

    override fun removeFromQueue(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        player.removeMediaItem(index)
        updateState()
    }

    override fun togglePlayPause() {
        val player = controller ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            val error = player.playerError
            if (error != null && recoverStream(player, error, describe(error), manual = true)) {
                updateState()
                return
            }
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    override fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        updateState()
    }

    override fun skipToNext() {
        val player = controller ?: return
        if (player.playerError != null && player.hasNextMediaItem()) playAtIndex(player.nextMediaItemIndex)
        else player.seekToNextMediaItem()
        updateState()
    }

    override fun skipToPrevious() {
        val player = controller ?: return
        if (player.playerError != null && player.hasPreviousMediaItem()) playAtIndex(player.previousMediaItemIndex)
        else player.seekToPreviousMediaItem()
        updateState()
    }

    override fun setShuffleEnabled(enabled: Boolean) {
        controller?.shuffleModeEnabled = enabled
        updateState()
    }

    override fun setRepeatMode(mode: RepeatMode) {
        val player = controller ?: return
        player.repeatMode = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        }
        updateState()
    }

    override fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val player = controller ?: return
        if (fromIndex !in 0 until player.mediaItemCount) return
        if (toIndex !in 0..player.mediaItemCount) return
        player.moveMediaItem(fromIndex, toIndex)
        updateState()
    }

    /**
     * Cold-start resume: rebuilds the last queue from the DB snapshot
     * (downloaded songs only — streaming URLs expire), anchored on the
     * current vault song and clamped inside its duration, paused. Only runs
     * when the player is otherwise empty.
     */
    private fun restoreLastSession() {
        scope.launch(Dispatchers.IO) {
            try {
                val saved = queueStateDao.getQueueState() ?: return@launch
                val ids = saved.songIdsJson.split(",")
                    .mapNotNull { it.trim().toLongOrNull() }
                    .filter { it > 0 }
                if (ids.isEmpty()) return@launch
                val byId = songDao.getSongsByIds(ids).associateBy { it.id }
                val ordered = ids.mapNotNull { byId[it] }
                if (ordered.isEmpty()) return@launch
                // Anchor on the remembered vault song (mixed streaming tails
                // shift raw indices); fall back to the stored index.
                val index = ordered.indexOfFirst { it.id == saved.currentSongId }
                    .takeIf { it >= 0 }
                    ?: saved.currentIndex.coerceIn(0, ordered.size - 1)
                val anchor = ordered[index]
                val duration = anchor.durationMs
                val position = when {
                    saved.currentSongId <= 0 || saved.currentSongId != anchor.id -> 0L
                    duration <= 0 -> 0L
                    saved.positionMs >= duration - 5_000 -> 0L
                    else -> saved.positionMs.coerceIn(0L, (duration - 3_000).coerceAtLeast(0L))
                }
                withContext(Dispatchers.Main) {
                    val player = controller ?: return@withContext
                    if (player.mediaItemCount != 0) return@withContext
                    ordered.forEach { songCache[it.id] = it }
                    trimSongCache()
                    player.setMediaItems(
                        ordered.map { it.toMediaItem() },
                        index,
                        position
                    )
                    player.shuffleModeEnabled = saved.shuffleEnabled
                    player.repeatMode = when (saved.repeatMode) {
                        "one" -> Player.REPEAT_MODE_ONE
                        "all" -> Player.REPEAT_MODE_ALL
                        else -> Player.REPEAT_MODE_OFF
                    }
                    player.prepare()
                    player.playWhenReady = false
                    updateState()
                }
            } catch (_: Exception) {
                // Resume is best-effort; a fresh empty player is a fine fallback.
            }
        }
    }

    /** Bounded song cache: drops oldest entries past the cap. */
    private fun trimSongCache() {
        if (songCache.size <= SONG_CACHE_MAX) return
        val iterator = songCache.entries.iterator()
        var toDrop = songCache.size - SONG_CACHE_MAX
        while (toDrop-- > 0 && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    /**
     * Decode-warm one cover at the Now Playing art size (264dp) in the
     * background. Coil keys its memory cache on (model, size), so when the
     * skip lands the player finds the bitmap ready instead of flashing the
     * placeholder gradient while a full-resolution thumbnail decodes.
     */
    private fun preloadArtwork(song: SongEntity) {
        val path = song.thumbnailPath?.takeIf { it.isNotBlank() } ?: return
        val model: Any = when {
            path.startsWith("http") || path.startsWith("content://") -> path
            else -> java.io.File(path)
        }
        // Rounded the same way AlbumArt computes its request size, so the
        // warmed bitmap lands on the exact cache key the player asks for.
        val px = (264 * context.resources.displayMetrics.density)
            .roundToInt().coerceIn(360, 1200)
        try {
            imageLoader.enqueue(
                coil.request.ImageRequest.Builder(context)
                    .data(model)
                    .size(px, px)
                    .crossfade(false)
                    .build()
            )
        } catch (_: Exception) {
            // Preload is best-effort warm-up only.
        }
    }

    /** Prefetch watch URLs for the next streaming items in a just-started queue. */
    private fun prefetchUpcoming(songs: List<SongEntity>, startIndex: Int) {
        val upcoming = songs
            .drop(startIndex + 1)
            .take(5)
            .mapNotNull { song ->
                // Transient streaming rows carry the watch URL in sourceUrl
                // and an http(s) audio URL in localFilePath. Downloaded rows
                // point at a local file and need no warm-up.
                val watch = song.sourceUrl.takeIf { it.isNotBlank() }
                val isStreaming = song.localFilePath.startsWith("http") ||
                    song.id < 0
                if (isStreaming) watch else null
            }
            .filter { !streamResolver.isCached(it) }
        if (upcoming.isNotEmpty()) streamResolver.prefetch(upcoming)
    }
}