package com.aura.music.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DynamicHttp

class DynamicDataBlocked : IOException("Dynamic data is disabled for this connection")

/** Used only for remote cache misses. The unqualified client belongs to explicit downloads. */
internal fun OkHttpClient.withDynamicPolicy(gate: NetworkGate): OkHttpClient = newBuilder()
    .addInterceptor { chain ->
        gate.requireDynamicData()
        // Register before proceed, and keep watching after headers (until body close/EOF).
        // cancel() also interrupts a blocked socket read that cannot observe a polling check.
        val call = chain.call()
        val watcher = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            gate.state.first { !it.allowed }
            call.cancel()
        }
        try {
            gate.requireDynamicData()
            val response = chain.proceed(chain.request())
            val body = response.body
            if (body == null) {
                watcher.cancel()
                response
            } else {
                val guarded = object : ForwardingSource(body.source()) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        gate.requireDynamicData()
                        return super.read(sink, byteCount).also { if (it == -1L) watcher.cancel() }
                    }
                    override fun close() {
                        try { super.close() } finally { watcher.cancel() }
                    }
                }.buffer()
                response.newBuilder().body(object : ResponseBody() {
                    override fun contentType(): MediaType? = body.contentType()
                    override fun contentLength() = body.contentLength()
                    override fun source(): BufferedSource = guarded
                }).build()
            }
        } catch (e: Throwable) {
            watcher.cancel()
            throw e
        }
    }
    .addNetworkInterceptor { chain ->
        // Recheck each exchange, including redirects and retries within a single call.
        gate.requireDynamicData()
        chain.proceed(chain.request())
    }
    .build()
