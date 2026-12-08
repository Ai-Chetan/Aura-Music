package com.aura.music.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun UpdateUi(model: UpdateViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val auto by model.automatic.collectAsStateWithLifecycle()
    LaunchedEffect(lifecycle, auto) {
        if (auto) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.connection.map { it.allowed }.distinctUntilChanged().collect { if (it) model.check(manual = false) }
        }
    }
    val prompt by model.prompt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun install(ready: UpdatePrompt.Ready) {
        try {
            check(ready.file.isFile)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", ready.file)
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
            model.dismiss()
        } catch (_: Exception) { model.message("Couldn’t open the Android installer. Retry in Settings → Check for updates.") }
    }
    val allowInstalls = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val ready = model.prompt.value as? UpdatePrompt.Ready
        if (ready != null && context.packageManager.canRequestPackageInstalls()) install(ready)
    }
    val current = prompt ?: return
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text("Aura updates") },
        text = { Text(when (current) {
            is UpdatePrompt.Offer -> "Aura ${current.release.tag} is available (${(current.release.bytes + 1048575) / 1048576} MiB). Download the update?"
            UpdatePrompt.Downloading -> "Downloading and verifying your update…"
            is UpdatePrompt.Ready -> "Aura ${current.release.tag} is ready. Android may ask you to allow updates from Aura. Your library stays on this device."
            is UpdatePrompt.Message -> current.text
        }) },
        confirmButton = {
            when (current) {
                is UpdatePrompt.Offer -> TextButton(onClick = { model.accept(current.release) }) { Text("Download") }
                is UpdatePrompt.Ready -> TextButton(onClick = {
                    if (context.packageManager.canRequestPackageInstalls()) install(current)
                    else try {
                        allowInstalls.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    } catch (_: Exception) { model.message("Android blocked installation. Check your device’s app installation settings.") }
                }) { Text("Install update") }
                is UpdatePrompt.Message -> TextButton(onClick = model::dismiss) { Text("OK") }
                UpdatePrompt.Downloading -> TextButton(onClick = model::dismiss) { Text("Cancel") }
            }
        },
        dismissButton = {
            if (current is UpdatePrompt.Offer || current is UpdatePrompt.Ready)
                TextButton(onClick = model::dismiss) { Text("Later") }
        }
    )
}
