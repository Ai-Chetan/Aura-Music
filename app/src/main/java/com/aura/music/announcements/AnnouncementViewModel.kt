package com.aura.music.announcements

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aura.music.data.network.NetworkGate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class NoticeReply(
    val answers: Map<String, List<String>> = emptyMap(),
    val sending: Boolean = false,
    val status: String? = null
)

@HiltViewModel
internal class AnnouncementViewModel @Inject constructor(
    private val store: AnnouncementStore,
    private val transport: NoticeTransport,
    private val gate: NetworkGate
) : ViewModel() {
    private val visible = MutableStateFlow<List<Announcement>>(emptyList())
    val cards = visible.asStateFlow()
    private val drafts = MutableStateFlow<Map<String, NoticeReply>>(emptyMap())
    val replies = drafts.asStateFlow()
    private var feed: List<Announcement> = emptyList()
    private var visibilityTimer: Job? = null

    /** Called while Home is visible; cached notices render before any network wait. */
    suspend fun load(allowed: Boolean) {
        show(store.cached())
        if (allowed) {
            store.refreshIfDue()
            show(store.cached())
        }
    }

    private fun show(items: List<Announcement>) {
        if (feed != items) {
            drafts.value = drafts.value.filterKeys { id -> feed.find { it.id == id } == items.find { it.id == id } }
            feed = items
        }
        render()
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val hidden = store.hidden()
        visible.value = feed.filter { it.id !in hidden && it.active(now) }
        visibilityTimer?.cancel()
        val next = feed.flatMap { listOfNotNull(it.startsAt, it.expiresAt) }.filter { it > now }.minOrNull()
        if (next != null) visibilityTimer = viewModelScope.launch { delay(next - now); render() }
    }

    fun dismiss(id: String) {
        store.hide(id)
        drafts.value -= id
        render()
    }

    fun edit(id: String, field: String, values: List<String>) {
        val draft = drafts.value[id] ?: NoticeReply()
        if (!draft.sending) drafts.value += id to draft.copy(answers = draft.answers + (field to values), status = null)
    }

    fun submit(card: Announcement) {
        val draft = drafts.value[card.id] ?: NoticeReply()
        if (draft.sending || card !in visible.value || !card.active(System.currentTimeMillis())) return
        val problem = when {
            !gate.isAllowedNow() -> "Connect to an allowed network to send your response."
            runCatching { card.response(draft.answers) }.isFailure -> "Complete the required fields and give at least one answer."
            else -> null
        }
        if (problem != null) {
            drafts.value += card.id to draft.copy(status = problem)
            return
        }
        drafts.value += card.id to draft.copy(sending = true, status = null)
        viewModelScope.launch {
            try {
                transport.submit(card, draft.answers)
                // Persist completion only after the receiver has accepted the POST.
                dismiss(card.id)
                _sent.value = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (card in visible.value) drafts.value += card.id to draft.copy(status = "Delivery wasn’t confirmed. You can try again.")
            }
        }
    }

    private val _sent = MutableStateFlow(false)
    val sent = _sent.asStateFlow()
    fun acknowledgeSent() { _sent.value = false }
}
