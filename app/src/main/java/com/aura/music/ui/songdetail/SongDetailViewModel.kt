package com.aura.music.ui.songdetail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aura.music.data.db.PlaylistWithCount
import com.aura.music.data.db.SongEntity
import com.aura.music.data.db.TagEntity
import com.aura.music.domain.repository.PlaylistRepository
import com.aura.music.domain.repository.SongRepository
import com.aura.music.domain.repository.TagRepository
import com.aura.music.domain.repository.TagUsage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class SongDetailUiState(
    val song: SongEntity? = null,
    val songTags: List<TagEntity> = emptyList(),
    val allTags: List<TagEntity> = emptyList(),
    /** True until the song lookup settles — distinguishes "loading" from genuinely missing. */
    val isLoading: Boolean = true
) {
    val availableTags: List<TagEntity>
        get() {
            val songTagIds = songTags.map { it.id }.toSet()
            return allTags.filterNot { it.id in songTagIds }
        }
}

@HiltViewModel
class SongDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val songRepository: SongRepository,
    private val tagRepository: TagRepository,
    private val playlistRepository: PlaylistRepository,
    private val playbackController: com.aura.music.playback.PlaybackController
) : ViewModel() {

    private val songId: Long = savedStateHandle.get<Long>("songId") ?: -1L

    private val song = MutableStateFlow<SongEntity?>(null)
    private val songLoaded = MutableStateFlow(false)

    /** One-shot user-facing errors (tag ops, loads) — collected as toasts. */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val uiState: StateFlow<SongDetailUiState> = combine(
        song,
        songLoaded,
        tagRepository.observeTagsForSong(songId),
        tagRepository.observeAllTags()
    ) { songValue, loaded, songTags, allTags ->
        SongDetailUiState(
            song = songValue,
            songTags = songTags,
            allTags = allTags,
            isLoading = !loaded
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SongDetailUiState()
    )

    init {
        viewModelScope.launch {
            try {
                song.value = songRepository.getSongById(songId)
            } catch (_: Exception) {
                // uiState keeps song=null → the screen shows its not-found state.
            } finally {
                songLoaded.value = true
            }
        }
    }

    /** Plays this song as a fresh single-track queue. */
    fun playSong() {
        val current = song.value ?: return
        playbackController.playQueue(listOf(current), 0)
    }

    fun addTagById(tagId: Long) {
        viewModelScope.launch {
            try {
                tagRepository.addTagToSong(songId, tagId)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Couldn't add tag")
            }
        }
    }

    fun removeTagById(tagId: Long) {
        viewModelScope.launch {
            try {
                tagRepository.removeTagFromSong(songId, tagId)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Couldn't remove tag")
            }
        }
    }

    fun createAndAddTag(name: String) {
        viewModelScope.launch {
            val trimmed = name.trim()
            if (trimmed.isBlank()) return@launch
            try {
                val tagId = tagRepository.getOrCreateTag(trimmed)
                if (tagId > 0) {
                    tagRepository.addTagToSong(songId, tagId)
                }
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Couldn't create tag")
            }
        }
    }

    /** Per-tag usage counts for the Manage Tags dialog (loaded when it opens). */
    private val _tagUsage = MutableStateFlow<Map<Long, TagUsage>>(emptyMap())
    val tagUsage: StateFlow<Map<Long, TagUsage>> = _tagUsage.asStateFlow()

    fun loadTagUsage() {
        viewModelScope.launch {
            try {
                _tagUsage.value = tagRepository.getTagUsage()
            } catch (_: Exception) {
                // Dialog still works — rows just show without counts.
            }
        }
    }

    /** Deletes a tag everywhere — the DB cascades the assignments away. */
    fun deleteTag(tag: TagEntity) {
        viewModelScope.launch {
            try {
                tagRepository.deleteTag(tag.id)
                loadTagUsage()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Couldn't delete tag")
            }
        }
    }

    // ---- Playlists ----

    val playlists: StateFlow<List<PlaylistWithCount>> =
        playlistRepository.observePlaylists().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    /** Playlist ids that already contain this song (picker chip state). */
    private val _playlistMembership = MutableStateFlow<Set<Long>>(emptySet())
    val playlistMembership: StateFlow<Set<Long>> = _playlistMembership.asStateFlow()

    fun loadPlaylistMembership() {
        viewModelScope.launch {
            _playlistMembership.value = try {
                playlistRepository.playlistIdsForSong(songId)
            } catch (_: Exception) {
                emptySet()
            }
        }
    }

    fun togglePlaylistMembership(playlistId: Long, isMember: Boolean) {
        viewModelScope.launch {
            try {
                if (isMember) playlistRepository.removeSong(playlistId, songId)
                else playlistRepository.addSong(playlistId, songId)
                _playlistMembership.value = playlistRepository.playlistIdsForSong(songId)
            } catch (e: Exception) {
                _messages.tryEmit("Couldn't update the playlist. Try again.")
            }
        }
    }

    fun createPlaylistAndAdd(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                val playlistId = playlistRepository.getOrCreate(trimmed)
                if (playlistId > 0) {
                    playlistRepository.addSong(playlistId, songId)
                    _playlistMembership.value = playlistRepository.playlistIdsForSong(songId)
                    _messages.tryEmit("Added to \"$trimmed\"")
                }
            } catch (e: Exception) {
                _messages.tryEmit("Couldn't create that playlist. Try again.")
            }
        }
    }
}