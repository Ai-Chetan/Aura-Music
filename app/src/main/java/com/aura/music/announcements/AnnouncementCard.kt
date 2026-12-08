package com.aura.music.announcements

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import android.widget.Toast
import com.aura.music.ui.components.GlassCard
import com.aura.music.ui.theme.AuraSpacing

@Composable
internal fun AnnouncementCard(
    card: Announcement,
    reply: NoticeReply,
    onDismiss: () -> Unit,
    onEdit: (String, List<String>) -> Unit,
    onSubmit: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = AuraSpacing.Md, vertical = AuraSpacing.Xs)) {
        Column(Modifier.fillMaxWidth().padding(AuraSpacing.Md), verticalArrangement = Arrangement.spacedBy(AuraSpacing.Xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("From the developer", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = onDismiss, enabled = !reply.sending) { Text("Dismiss") }
            }
            Text(card.title, style = MaterialTheme.typography.titleMedium)
            if (card.body.isNotEmpty()) Text(card.body, style = MaterialTheme.typography.bodyMedium)
            card.link?.let { link ->
                TextButton(onClick = {
                    try { uriHandler.openUri(link.url.toString()) }
                    catch (_: Exception) { Toast.makeText(context, "Couldn’t open link", Toast.LENGTH_SHORT).show() }
                }) { Text("${link.label} ↗ (${link.url.host})") }
            }
            card.fields.forEach { field ->
                val selected = reply.answers[field.id].orEmpty()
                NoticeInput(field, selected, !reply.sending) { onEdit(field.id, it) }
            }
            if (card.fields.isNotEmpty()) {
                Text("Send these answers to the developer via Formspree. Please leave out private information.",
                    style = MaterialTheme.typography.bodySmall)
                reply.status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onSubmit, enabled = !reply.sending) {
                    Text(if (reply.sending) "Sending…" else "Send response")
                }
            }
        }
    }
}

@Composable
private fun NoticeInput(field: NoticeField, selected: List<String>, enabled: Boolean, change: (List<String>) -> Unit) {
    val label = field.label + if (field.required) " *" else " (optional)"
    if (field.kind == FieldKind.TEXT) {
        OutlinedTextField(value = selected.firstOrNull().orEmpty(), onValueChange = { change(listOf(it.take(MAX_TEXT))) },
            label = { Text(label) }, modifier = Modifier.fillMaxWidth(), maxLines = 5, enabled = enabled)
        return
    }
    Text(label, style = MaterialTheme.typography.bodyMedium)
    val multiple = field.kind == FieldKind.MULTIPLE
    field.options.forEach { option ->
        val checked = option in selected
        val action = if (multiple) Modifier.toggleable(checked, enabled, Role.Checkbox) {
            change(if (it) selected + option else selected - option)
        } else Modifier.selectable(checked, enabled, Role.RadioButton) { change(listOf(option)) }
        Row(Modifier.fillMaxWidth().then(action).padding(vertical = AuraSpacing.Sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AuraSpacing.Sm)) {
            if (multiple) Checkbox(checked, onCheckedChange = null, enabled = enabled)
            else RadioButton(checked, onClick = null, enabled = enabled)
            Text(option)
        }
    }
}
