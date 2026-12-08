package com.aura.music.data.network

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.aura.music.data.db.AppDatabase
import com.aura.music.data.download.SongFileDownloader
import com.aura.music.di.PlaybackCacheModule
import com.aura.music.domain.repository.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@androidx.annotation.OptIn(UnstableApi::class)
class OfflineDownloadPlaybackTest {
    // A real half-second PCM WAV; Media3 sniffs the bytes regardless of the fixture filename.
    private fun silence(): ByteArray {
        val size = 8000
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(size); put(ByteArray(size))
        }.array()
    }

    @Test fun explicitTransferPersistsPlayableAudioAndLocalQueueSurvivesPolicyFlip() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val blocked = NetworkGate.evaluate(NetStatus.Mobile, false)
        val states = MutableStateFlow(blocked)
        val gate = NetworkGate(states)
        val opens = AtomicInteger()
        val audio = silence()
        val explicit = OkHttpClient.Builder().addInterceptor { chain ->
            opens.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(audio.toResponseBody()).build()
        }.build()
        val extractor = object : ExtractionRepository {
            override suspend fun resolveStreamInfo(url: String, purpose: ExtractionPurpose): ExtractedStreamInfo {
                assertEquals(ExtractionPurpose.USER_DOWNLOAD, purpose)
                assertFalse(gate.isAllowedNow())
                return ExtractedStreamInfo("synthetic audio", null, 500, null, "https://fixture.invalid/audio", 128, "pcm")
            }
            override suspend fun resolvePlaylist(url: String, purpose: ExtractionPurpose): ExtractedPlaylist = error("unexpected")
            override suspend fun searchMusic(query: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
            override suspend fun getTrendingMusic(maxResults: Int): List<YouTubeTrack> = error("unexpected")
            override suspend fun getRelatedTracks(url: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
        }
        val library = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val file = try {
            val dao = library.songDao()
            runBlocking {
                val id = SongFileDownloader(extractor, dao, explicit, context).downloadSingle("fixture", { false })
                File(requireNotNull(dao.getSongById(id)).localFilePath)
            }
        } finally {
            library.close()
        }
        val database = StandaloneDatabaseProvider(context)
        val directory = File(context.cacheDir, file.name + "-playback-test")
        val cache = SimpleCache(directory, NoOpCacheEvictor(), database)
        var player: ExoPlayer? = null
        try {
            assertArrayEquals(audio, file.readBytes())
            states.value = NetworkGate.evaluate(NetStatus.Wifi, false)
            val dynamic = OkHttpClient().withDynamicPolicy(gate).newBuilder().addInterceptor { error("unexpected HTTP") }.build()
            val factory = PlaybackCacheModule.provideCacheDataSourceFactory(cache, dynamic, context)
            val finished = CountDownLatch(1)
            val transitions = mutableListOf<String>()
            var failure: PlaybackException? = null
            instrumentation.runOnMainSync {
                val exo = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(factory)).build()
                player = exo
                exo.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) states.value = blocked }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        mediaItem?.let { transitions.add(it.mediaId) }
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) finished.countDown()
                    }
                    override fun onPlayerError(error: PlaybackException) { failure = error; finished.countDown() }
                })
                exo.setMediaItems(listOf("first", "second").map { MediaItem.Builder().setMediaId(it).setUri(Uri.fromFile(file)).build() })
                exo.prepare()
                exo.play()
            }
            assertTrue("local queue did not finish", finished.await(20, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("local playback failed", it) }
            assertEquals(listOf("first", "second"), transitions)
            assertEquals(blocked, states.value)
            assertEquals(1, opens.get())
        } finally {
            instrumentation.runOnMainSync { player?.release() }
            cache.release()
            SimpleCache.delete(directory, database)
            database.close()
            file.delete()
        }
    }
}
