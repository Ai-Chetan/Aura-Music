package com.aura.music.data.network

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.platform.app.InstrumentationRegistry
import com.aura.music.di.PlaybackCacheModule
import com.aura.music.playback.Recovery
import com.aura.music.playback.playbackFailure
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackPolicyTest {
    @Test fun rejectedStreamIsRecognizedAfterSessionSerialization() {
        val request = DataSpec(Uri.parse("https://fixture.invalid/audio?private=hidden"))
        for (status in listOf(403, 429)) {
            val cause = HttpDataSource.InvalidResponseCodeException(
                status, null, null, emptyMap(), request, byteArrayOf()
            )
            val source = ExoPlaybackException.createForSource(cause, cause.reason)
            val received = PlaybackException.fromBundle(source.toBundle())
            val failure = playbackFailure(received.errorCode, received.cause, null)
            assertEquals(if (status == 403) Recovery.REFRESH else null, failure.recovery)
            assertTrue(failure.message.contains(status.toString()))
            assertFalse(failure.message.contains("hidden"))
        }
    }

    @Test fun cachedAudioAndLocalQueueEntriesRemainReadableWhenMissesAreBlocked() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val states = MutableStateFlow(NetworkGate.evaluate(NetStatus.Mobile, true))
        val bytes = ByteArray(4096) { it.toByte() }
        val opens = AtomicInteger()
        val client = OkHttpClient().withDynamicPolicy(NetworkGate(states)).newBuilder().addInterceptor { chain ->
            opens.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(bytes.toResponseBody()).build()
        }.build()
        val file = File.createTempFile("policy-local", ".aac", context.cacheDir)
        val db = StandaloneDatabaseProvider(context)
        val directory = File(context.cacheDir, file.name + "-cache")
        val cache = SimpleCache(directory, NoOpCacheEvictor(), db)
        try {
            val factory = PlaybackCacheModule.provideCacheDataSourceFactory(cache, client, context)
            fun read(uri: Uri) = DataSourceInputStream(factory.createDataSource(), DataSpec(uri)).use { it.readBytes() }
            val warm = Uri.parse("https://fixture.invalid/warm")
            assertArrayEquals(bytes, read(warm))
            states.value = NetworkGate.evaluate(NetStatus.Mobile, false)
            assertArrayEquals(bytes, read(warm))
            file.writeBytes(bytes)
            assertArrayEquals(bytes, read(Uri.fromFile(file)))
            try {
                read(Uri.parse("https://fixture.invalid/cold"))
                fail("cache miss must not open HTTP")
            } catch (_: IOException) { }
            assertEquals(1, opens.get())
        } finally {
            cache.release()
            SimpleCache.delete(directory, db)
            db.close()
            file.delete()
        }
    }
}
