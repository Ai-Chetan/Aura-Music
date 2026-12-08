package com.aura.music.update

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aura.music.data.network.NetworkGate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

internal sealed interface UpdatePrompt {
    data class Offer(val release: AuraRelease) : UpdatePrompt
    data object Downloading : UpdatePrompt
    data class Ready(val release: AuraRelease, val file: File) : UpdatePrompt
    data class Message(val text: String) : UpdatePrompt
}

@HiltViewModel
internal class UpdateViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val updates: ReleaseUpdates,
    private val gate: NetworkGate
) : ViewModel() {
    private val prefs = context.getSharedPreferences("release_updates", Context.MODE_PRIVATE)
    private val _automatic = MutableStateFlow(prefs.getBoolean("auto", true))
    val automatic = _automatic.asStateFlow()
    val connection = gate.state
    private val _prompt = MutableStateFlow<UpdatePrompt?>(null)
    val prompt = _prompt.asStateFlow()
    private var job: Job? = null

    fun setAutomatic(value: Boolean) {
        prefs.edit().putBoolean("auto", value).apply()
        _automatic.value = value
    }

    fun check(manual: Boolean) {
        if (job?.isActive == true || _prompt.value != null) return
        if (!gate.isAllowedNow()) {
            if (manual) _prompt.value = UpdatePrompt.Message("Connect to an allowed network and try again.")
            return
        }
        val now = System.currentTimeMillis()
        val last = prefs.getLong("lastCheck", 0L)
        if (!manual && (!_automatic.value || now - last in 0 until 24 * 60 * 60 * 1000L)) return
        // Persist attempts, including failed ones: repeated launches must not hammer GitHub.
        prefs.edit().putLong("lastCheck", now).apply()
        job = viewModelScope.launch {
            try {
                val release = updates.check()
                when {
                    release == null -> if (manual) _prompt.value = UpdatePrompt.Message("You have the latest stable version.")
                    // Wi-Fi prefetch makes the automatic prompt a single Install action. On mobile,
                    // always ask before transferring an APK, even if media streaming is allowed.
                    !manual && gate.snapshot().onWifi -> download(release, wifiOnly = true)
                    else -> _prompt.value = UpdatePrompt.Offer(release)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (manual) _prompt.value = UpdatePrompt.Message("Couldn’t check GitHub for updates. Try again later.")
            }
        }
    }

    fun accept(release: AuraRelease) {
        if (job?.isActive == true) return
        job = viewModelScope.launch { download(release) }
    }

    private suspend fun download(release: AuraRelease, wifiOnly: Boolean = false) {
        _prompt.value = UpdatePrompt.Downloading
        try {
            val apk = if (!wifiOnly) updates.prepare(release) else coroutineScope {
                val transfer = async(start = CoroutineStart.LAZY) { updates.prepare(release) }
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    gate.state.first { !it.onWifi || !it.allowed }
                    transfer.cancel()
                }
                try { transfer.await() } finally { watcher.cancel() }
            }
            _prompt.value = UpdatePrompt.Ready(release, apk)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // User cancelled, rather than a Wi-Fi handoff.
            _prompt.value = UpdatePrompt.Offer(release)
        }
        catch (_: Exception) {
            _prompt.value = UpdatePrompt.Message("Couldn’t download or verify the official Aura update. Your installed app is unchanged. Retry in Settings.")
        }
    }

    fun dismiss() {
        job?.cancel()
        _prompt.value = null
    }

    fun message(text: String) { _prompt.value = UpdatePrompt.Message(text) }
}
