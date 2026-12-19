package com.aura.music.playback

import androidx.media3.common.PlaybackException
import com.aura.music.data.network.*
import com.aura.music.data.stream.StreamResolver
import com.aura.music.data.stream.StreamUrlCache
import com.aura.music.domain.repository.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class StreamRecoveryTest {
    private val watch = "watch"
    private val old = "https://fixture.invalid/audio"
    private val info = ExtractedStreamInfo("song", null, 1, null, old, 160, "opus",
        AudioVariant("https://fixture.invalid/alternate", 128, "aac"))
    private val cache = StreamUrlCache().apply { put(watch, info) }
    private val state = MutableStateFlow(NetworkGate.evaluate(NetStatus.Wifi, true))
    private var next = info.copy(bestAudioStreamUrl = "$old?fresh=1")
    private var opens = 0
    private val repo = object : ExtractionRepository {
        override suspend fun resolveStreamInfo(url: String, purpose: ExtractionPurpose): ExtractedStreamInfo {
            opens++
            return next
        }
        override suspend fun resolvePlaylist(url: String, purpose: ExtractionPurpose): ExtractedPlaylist = error("unexpected")
        override suspend fun searchMusic(query: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
        override suspend fun getTrendingMusic(maxResults: Int): List<YouTubeTrack> = error("unexpected")
        override suspend fun getRelatedTracks(url: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
    }
    private val resolver = StreamResolver(repo, cache, NetworkGate(state))

    @Test fun signedExpiryOverridesCacheLifetime() {
        val now = System.currentTimeMillis() / 1000
        for (seconds in listOf(-1, 30, 3600)) {
            cache.put(watch, info.copy(bestAudioStreamUrl = "$old?x=y&expire=${now + seconds}"))
            assertEquals(seconds == 3600, cache.containsFresh(watch))
        }
    }

    @Test fun rejectedUrlIsReplacedWithoutEvictingNewerResolution() = runBlocking {
        assertEquals(next, resolver.recover(watch, old, "opus", false))
        resolver.invalidate(watch, old)
        assertEquals(next, resolver.resolveFresh(watch))
        assertEquals(1, opens)
    }

    @Test fun codecFailureUsesCachedAlternateAndUpdatesQuality() = runBlocking {
        val fallback = resolver.recover(watch, old, "opus", true)!!
        assertEquals(info.alternateAudio!!.url, fallback.bestAudioStreamUrl)
        assertEquals("aac", fallback.codec)
        assertEquals(128, fallback.bitrateKbps)
        assertEquals(fallback, cache.get(watch))
        assertEquals(0, opens)
    }

    @Test fun identicalRejectedStreamWithoutAlternateIsNotReplayed() = runBlocking {
        next = info.copy(alternateAudio = null)
        assertNull(resolver.recover(watch, old, "opus", false))
        assertFalse(cache.containsFresh(watch))
        assertEquals(1, opens)
    }

    @Test fun failedRefreshCanUseAnotherFormatIfProviderReturnedSameUrl() = runBlocking {
        next = info
        val replacement = resolver.recover(watch, old, "opus", false)!!
        assertEquals("aac", replacement.codec)
        assertEquals(info.alternateAudio!!.url, replacement.bestAudioStreamUrl)
        assertEquals(1, opens)
    }

    @Test fun blockedRecoveryNeverOpensNetworkOrEvictsWarmData() {
        state.value = NetworkGate.evaluate(NetStatus.Mobile, false)
        assertThrows(DynamicDataBlocked::class.java) { runBlocking { resolver.recover(watch, old, "opus", false) } }
        assertEquals(info, cache.get(watch))
        assertEquals(0, opens)
    }

    @Test fun sessionErrorClassificationDoesNotRetryRateLimitsOrExposeUrls() {
        fun failure(message: String) = playbackFailure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, IOException(message), null)
        assertEquals(Recovery.REFRESH, failure("Response code: 403").recovery)
        assertNull(failure("Response code: 429").recovery)
        assertTrue(failure("Response code: 429").message.contains("429"))
        val other = failure("https://fixture.invalid/?token=403")
        assertNull(other.recovery)
        assertFalse(other.message.contains("token"))
        assertEquals(Recovery.OTHER_CODEC, playbackFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null, null).recovery)
        assertNull(playbackFailure(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, null, null).recovery)
    }
}