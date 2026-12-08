package com.aura.music.announcements

import android.content.Context
import com.aura.music.data.network.DynamicHttp
import com.aura.music.data.network.NetworkGate
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val DAY = 86_400_000L
internal const val FEED_URL = "https://listen-aura.vercel.app/announcements.json"

internal class NoticeTransport @Inject constructor(@DynamicHttp client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun fetch(): String = request(Request.Builder().url(FEED_URL).build()) { response ->
        val source = requireNotNull(response.body).source()
        require(!source.request(64 * 1024L + 1))
        source.readUtf8()
    }

    suspend fun submit(card: Announcement, answers: Map<String, List<String>>) {
        val body = card.response(answers).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url("https://formspree.io/f/${card.formId}").header("Accept", "application/json").post(body).build()
        request(req) { Unit }
    }

    private suspend fun <T> request(req: Request, read: (Response) -> T): T = suspendCancellableCoroutine { result ->
        val call = http.newCall(req)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) throw IOException("Notice service returned ${it.code}")
                        read(it)
                    }
                    result.resume(value)
                } catch (e: Exception) { result.resumeWithException(e) }
            }
        })
    }
}

@Singleton
internal class AnnouncementStore @Inject constructor(
    @ApplicationContext context: Context, private val transport: NoticeTransport, private val gate: NetworkGate
) {
    private val prefs = context.getSharedPreferences("developer_notices", Context.MODE_PRIVATE)
    private val refreshLock = Mutex()

    /** Only cache the public feed. Response text is never written to disk by Aura. */
    suspend fun cached(): List<Announcement> = withContext(Dispatchers.IO) {
        val age = System.currentTimeMillis() - prefs.getLong("fetched", 0)
        if (age !in 0 until 7 * DAY) return@withContext emptyList()
        prefs.getString("feed", null)?.let { runCatching { AnnouncementFeed.parse(it) }.getOrNull() }.orEmpty()
    }

    suspend fun refreshIfDue() = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val now = System.currentTimeMillis()
            if (!gate.isAllowedNow() || now - prefs.getLong("attempt", 0) in 0 until DAY) return@withLock
            prefs.edit().putLong("attempt", now).apply()
            try {
                val raw = transport.fetch()
                AnnouncementFeed.parse(raw) // Reject invalid envelopes before replacing the last usable feed.
                prefs.edit().putString("feed", raw).putLong("fetched", now).apply()
            } catch (e: CancellationException) {
                prefs.edit().remove("attempt").apply()
                throw e
            } catch (_: Exception) { /* Home and the last usable feed still work offline. */ }
        }
    }

    fun hidden(): Set<String> = prefs.getString("hidden", "").orEmpty().split(',').filter(String::isNotEmpty).toSet()

    fun hide(id: String) {
        val ids = hidden().filter { it != id }.takeLast(199) + id
        prefs.edit().putString("hidden", ids.joinToString(",")).apply()
    }
}
