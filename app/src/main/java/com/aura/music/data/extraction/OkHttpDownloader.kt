package com.aura.music.data.extraction

import com.aura.music.data.network.NetworkGate
import com.aura.music.domain.repository.ExtractionPurpose
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

class OkHttpDownloader(
    private val dynamic: OkHttpClient,
    private val explicit: OkHttpClient,
    private val gate: NetworkGate
) : Downloader() {
    // NewPipe has one process-wide Downloader. Scope the exception to this synchronous
    // extraction only; concurrent jobs/unknown NewPipe threads always default to dynamic.
    private val purpose = ThreadLocal<ExtractionPurpose>()

    fun <T> extract(forPurpose: ExtractionPurpose = ExtractionPurpose.DYNAMIC, block: () -> T): T {
        if (forPurpose == ExtractionPurpose.DYNAMIC) gate.requireDynamicData()
        val previous = purpose.get()
        purpose.set(forPurpose)
        return try { block() } finally {
            if (previous == null) purpose.remove() else purpose.set(previous)
        }
    }

    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)

        // GET/HEAD must not carry a body — passing an empty body breaks
        // NewPipe's player-response requests on some YouTube endpoints.
        if (dataToSend != null) {
            requestBuilder.method(httpMethod, dataToSend.toRequestBody())
        } else {
            when (httpMethod) {
                "GET" -> requestBuilder.get()
                "HEAD" -> requestBuilder.head()
                else -> requestBuilder.method(httpMethod, null)
            }
        }

        headers.forEach { (headerName, headerValues) ->
            headerValues.forEach { headerValue ->
                if (headerName.equals("User-Agent", ignoreCase = true)) {
                    if (headerValue.isNotBlank()) requestBuilder.header(headerName, headerValue)
                } else {
                    requestBuilder.addHeader(headerName, headerValue)
                }
            }
        }

        val response = try {
            val client = if (purpose.get() == ExtractionPurpose.USER_DOWNLOAD) explicit else dynamic
            client.newCall(requestBuilder.build()).execute()
        } catch (e: IOException) {
            throw IOException("Failed to execute request: ${e.message}", e)
        }

        response.use {
            val responseCode = it.code
            val responseBody = it.body?.string() ?: ""
            val responseMessage = it.message
            val responseHeaders = mutableMapOf<String, List<String>>()

            it.headers.forEach { (name, value) ->
                val existing = responseHeaders.getOrPut(name) { emptyList() }
                responseHeaders[name] = existing + value
            }

            if (responseCode == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }

            return Response(
                responseCode,
                responseMessage,
                responseHeaders,
                responseBody,
                url
            )
        }
    }

    companion object {
        // NewPipe parses desktop HTML. A mobile fallback redirects /results to
        // m.youtube.com, which doesn't have the expected ytInitialData layout.
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
