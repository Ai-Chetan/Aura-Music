package com.aura.music.data.network

import com.aura.music.data.extraction.OkHttpDownloader
import com.aura.music.data.stream.StreamResolver
import com.aura.music.data.stream.StreamUrlCache
import com.aura.music.domain.repository.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.schabi.newpipe.extractor.downloader.Request as ExtractorRequest

class DynamicPolicyTest {
    private val allowed = NetworkGate.evaluate(NetStatus.Wifi, false)
    private val blocked = NetworkGate.evaluate(NetStatus.Mobile, false)
    private val state = MutableStateFlow(allowed)
    private val gate = NetworkGate(state)
    private val info = ExtractedStreamInfo("fixture", null, 1, null, "cached-url", 128, "aac")
    private val opens = AtomicInteger()
    private val request = Request.Builder().url("https://fixture.invalid/music").build()

    // Terminal application interceptor: a real OkHttp Call, no socket, DNS or provider.
    private fun fakeTransport(client: OkHttpClient) = client.newBuilder().addInterceptor { chain ->
        opens.incrementAndGet()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(ByteArray(32_768).toResponseBody()).build()
    }.build()

    @Test fun queuedPrefetchRechecksAfterPermitAndWarmHitDoesNotOpen() = runBlocking {
        val twoEntered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val repo = object : ExtractionRepository {
            override suspend fun resolveStreamInfo(url: String, purpose: ExtractionPurpose): ExtractedStreamInfo {
                if (opens.incrementAndGet() == 2) twoEntered.complete(Unit)
                finish.await()
                return info
            }
            override suspend fun resolvePlaylist(url: String, purpose: ExtractionPurpose): ExtractedPlaylist = error("unexpected")
            override suspend fun searchMusic(query: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
            override suspend fun getTrendingMusic(maxResults: Int): List<YouTubeTrack> = error("unexpected")
            override suspend fun getRelatedTracks(url: String, maxResults: Int): List<YouTubeTrack> = error("unexpected")
        }
        val cache = StreamUrlCache().apply { put("warm", info) }
        val resolver = StreamResolver(repo, cache, gate)
        val job = resolver.prefetch(listOf("one", "two", "three"))!!
        try {
            withTimeout(5_000) { twoEntered.await() }
            state.value = blocked
            finish.complete(Unit)
            withTimeout(5_000) { job.join() }
            assertEquals(info, resolver.resolveFresh("warm"))
            assertThrows(DynamicDataBlocked::class.java) { runBlocking { resolver.resolveFresh("cold") } }
            assertEquals(2, opens.get())
        } finally { finish.complete(Unit); job.cancel() }
    }

    @Test fun blockAtOpenAndCancelActiveBodyOnPolicyChange() {
        val client = fakeTransport(OkHttpClient().withDynamicPolicy(gate))
        val call = client.newCall(request)
        call.execute().use { response ->
            val source = response.body!!.source()
            source.readByte()
            state.value = blocked
            assertTrue(call.isCanceled())
            assertThrows(IOException::class.java) { source.readByteArray() }
        }
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertEquals(1, opens.get())
        state.value = allowed
        client.newCall(request).execute().close()
        assertEquals(2, opens.get())
    }

    @Test fun explicitWorkerExtractionSurvivesBlockWithoutExemptingNextRequest() {
        state.value = blocked
        val base = OkHttpClient()
        val downloader = OkHttpDownloader(fakeTransport(base.withDynamicPolicy(gate)), fakeTransport(base), gate)
        val input = ExtractorRequest("GET", request.url.toString(), emptyMap(), null, null, false)
        assertThrows(DynamicDataBlocked::class.java) { downloader.extract { error("must not enter extractor") } }
        downloader.extract(ExtractionPurpose.USER_DOWNLOAD) { downloader.execute(input) }
        assertThrows(IOException::class.java) { downloader.execute(input) }
        assertEquals(1, opens.get())
    }

    @Test fun extractorUsesDesktopDefaultAndExactlyOneRequestedAgent() {
        val agents = mutableListOf<List<String>>()
        val client = fakeTransport(OkHttpClient.Builder().addInterceptor { chain ->
            agents += chain.request().headers("User-Agent")
            chain.proceed(chain.request())
        }.build())
        val downloader = OkHttpDownloader(client, client, gate)
        fun execute(headers: Map<String, List<String>>) {
            downloader.execute(ExtractorRequest("GET", request.url.toString(), headers, null, null, false))
        }
        execute(emptyMap())
        execute(mapOf("user-agent" to listOf("first", "extractor")))
        assertFalse(agents.first().single().contains("Mobile"))
        assertEquals(listOf("extractor"), agents.last())
    }

    @Test fun optOutIsCellularOnly() {
        assertFalse(blocked.allowed)
        assertTrue(allowed.allowed)
        assertTrue(NetworkGate.evaluate(NetStatus.Other, false).allowed)
        assertTrue(NetworkGate.evaluate(NetStatus.Mobile, true).allowed)
        assertFalse(NetworkGate.evaluate(NetStatus.Offline, true).allowed)
    }
}
