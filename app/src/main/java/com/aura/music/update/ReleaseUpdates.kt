package com.aura.music.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.aura.music.data.network.DynamicHttp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class ReleaseUpdates @Inject constructor(
    @ApplicationContext private val context: Context,
    @DynamicHttp client: OkHttpClient
) {
    private val http = client.newBuilder().followSslRedirects(false).build()
    private val directory get() = File(context.cacheDir, "app-updates")
    private val pm get() = context.packageManager

    @Suppress("DEPRECATION")
    private val signaturesFlag get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    suspend fun check(): AuraRelease? {
        val installed = withContext(Dispatchers.IO) { pm.getPackageInfo(context.packageName, 0).versionName }
        return fetch("https://api.github.com/repos/$REPOSITORY/releases/latest") { response ->
            // Bound even a chunked response before parsing JSON.
            val source = requireNotNull(response.body).source()
            require(!source.request(512L * 1024 + 1))
            newerRelease(source.readUtf8(), requireNotNull(installed))
        }
    }

    suspend fun prepare(release: AuraRelease): File = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val apk = File(directory, "${release.sha256}.apk")
        directory.listFiles()?.filter { it != apk }?.forEach { it.delete() }
        if (apk.isFile && runCatching { verify(apk, release) }.isSuccess) return@withContext apk
        apk.delete()
        // The callback owns its unique temporary file, including cancellation cleanup.
        fetch(release.url) { response ->
            val temp = File.createTempFile("incoming-", ".apk", directory)
            try {
                val source = requireNotNull(response.body).source()
                temp.outputStream().buffered().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count == -1) break
                        total += count
                        require(total <= release.bytes)
                        out.write(buffer, 0, count)
                    }
                }
                verify(temp, release)
                check(temp.renameTo(apk))
                apk
            } finally { temp.delete() }
        }
    }

    @Suppress("DEPRECATION")
    private fun signerSet(info: PackageInfo) = (if (Build.VERSION.SDK_INT >= 28)
        info.signingInfo?.apkContentsSigners else info.signatures)?.toSet().orEmpty()

    private fun verify(apk: File, release: AuraRelease) {
        require(apk.length() == release.bytes)
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        require(okio.ByteString.of(*digest.digest()).hex() == release.sha256)
        val candidate = requireNotNull(pm.getPackageArchiveInfo(apk.absolutePath, signaturesFlag))
        val installed = pm.getPackageInfo(context.packageName, signaturesFlag)
        require(candidate.packageName == installed.packageName && "v${candidate.versionName}" == release.tag)
        require(PackageInfoCompat.getLongVersionCode(candidate) > PackageInfoCompat.getLongVersionCode(installed))
        val trusted = signerSet(installed)
        require(trusted.isNotEmpty() && signerSet(candidate) == trusted)
    }

    private suspend fun <T> fetch(url: String, read: (Response) -> T): T = suspendCancellableCoroutine { result ->
        val call = http.newCall(Request.Builder().url(url).header("User-Agent", "Aura-Android-Updater").build())
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) throw IOException("Release server returned ${it.code}")
                        read(it)
                    }
                    result.resume(value)
                } catch (e: Exception) { result.resumeWithException(e) }
            }
        })
    }
}
