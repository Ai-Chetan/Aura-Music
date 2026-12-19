package com.aura.music.data.stream

import com.aura.music.data.network.NetworkGate
import com.aura.music.domain.repository.ExtractedStreamInfo
import com.aura.music.domain.repository.ExtractionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolve-once, play-instantly helper for streaming (non-downloaded) tracks.
 *
 * - [resolveFresh] returns a cached [ExtractedStreamInfo] when hot, else
 *   resolves via NewPipe and caches it.
 * - [prefetch] warms the cache for a list of watch URLs in the background
 *   with its own small concurrency cap so prefetching never stampedes the
 *   [com.aura.music.data.extraction.YtGate] (which caps at 3).
 *
 * Call [prefetch] when a streaming list appears on screen (Discover, Saved
 * tab, search results); call [resolveFresh] at tap time. On good internet
 * the tap then skips resolution entirely and ExoPlayer starts buffering
 * the audio URL immediately, while its disk cache streams the rest.
 *
 * In-flight dedup: a tap that lands while a background prefetch of the same
 * URL is still running *joins that job* instead of queueing a second
 * extraction behind the gate — the wait is the remaining prefetch time,
 * not a fresh 1–3s resolution stacked on top of it.
 */
@Singleton
class StreamResolver @Inject constructor(
    private val extractionRepository: ExtractionRepository,
    private val cache: StreamUrlCache,
    private val gate: NetworkGate
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchPermits = Semaphore(PREFETCH_CONCURRENCY)

    /** Resolutions currently running, by watch URL. */
    private val inFlight = ConcurrentHashMap<String, Deferred<ExtractedStreamInfo>>()

    suspend fun resolveFresh(url: String): ExtractedStreamInfo {
        cache.get(url)?.let { return it }
        inFlight[url]?.let { return it.await() }

        // Single-flight: first caller starts the job, everyone else joins.
        val created = scope.async(start = CoroutineStart.LAZY) {
            cache.get(url)?.let { return@async it }
            gate.requireDynamicData()
            val info = extractionRepository.resolveStreamInfo(url)
            cache.put(url, info)
            info
        }
        val existing = inFlight.putIfAbsent(url, created)
        if (existing != null) {
            created.cancel()
            return existing.await()
        }
        // A cancelled waiter doesn't own the shared extraction.
        created.invokeOnCompletion { inFlight.remove(url, created) }
        created.start()
        return created.await()
    }

    fun isCached(url: String): Boolean = cache.containsFresh(url)

    fun invalidate(url: String, failedAudioUrl: String) = cache.invalidate(url, failedAudioUrl)

    /** Prefer a newly issued URL for HTTP failures and another codec for format failures. */
    suspend fun recover(url: String, failedAudioUrl: String, failedCodec: String, changeCodec: Boolean): ExtractedStreamInfo? {
        gate.requireDynamicData()
        if (!changeCodec) invalidate(url, failedAudioUrl)
        val info = resolveFresh(url)
        gate.requireDynamicData()
        if (info.bestAudioStreamUrl != failedAudioUrl && (!changeCodec || info.codec != failedCodec)) return info
        val alternate = info.alternateAudio?.takeIf {
            it.url != failedAudioUrl && (!changeCodec || it.codec != failedCodec)
        }
        if (alternate == null) {
            invalidate(url, info.bestAudioStreamUrl)
            return null
        }
        val replacement = info.copy(
            bestAudioStreamUrl = alternate.url,
            codec = alternate.codec,
            bitrateKbps = alternate.bitrateKbps,
            alternateAudio = null
        )
        cache.put(url, replacement)
        return replacement
    }

    /** Fire-and-forget warm-up; skipped silently when the gate is closed. */
    fun prefetch(urls: List<String>): Job? {
        // Never spend data the user didn't approve: prefetch is invisible,
        // so it only runs when dynamic content is already allowed.
        if (!gate.isAllowedNow()) return null
        val fresh = urls.filter {
            it.isNotBlank() && !cache.containsFresh(it) && !inFlight.containsKey(it)
        }
            .distinct().take(MAX_PREFETCH)
        if (fresh.isEmpty()) return null
        return scope.launch {
            fresh.map { url ->
                async {
                    prefetchPermits.acquire()
                    try {
                        resolveFresh(url) // recheck the cache and gate after waiting for a permit
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Prefetch is best-effort only.
                    } finally {
                        prefetchPermits.release()
                    }
                }
            }.awaitAll()
        }
    }

    companion object {
        const val MAX_PREFETCH = 8
        const val PREFETCH_CONCURRENCY = 2
    }
}
