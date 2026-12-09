package com.aura.music.domain.repository

import com.aura.music.data.db.SavedTrackWithTags
import com.aura.music.data.db.SongWithTags

/** Library ordering. RECENT (newest first) is the default. */
enum class LibrarySortMode(val label: String) {
    RECENT("Recently added"),
    OLDEST("Oldest first"),
    TITLE_ASC("Title A–Z"),
    TITLE_DESC("Title Z–A"),
    ARTIST_ASC("Artist A–Z"),
    DURATION_LONG("Longest first"),
    DURATION_SHORT("Shortest first")
}

/** Quick type segment over the merged library list. */
enum class LibrarySegment(val label: String) {
    ALL("All"),
    OFFLINE("Offline"),
    SAVED("Saved")
}

/**
 * Merges downloads and saved bookmarks into one deduped list keyed by
 * canonical URL: a track that exists in both keeps the download as its
 * playback side and the bookmark as its streaming twin, with the union of
 * both sides' tags.
 */
fun mergeUnifiedTracks(
    songs: List<SongWithTags>,
    saved: List<SavedTrackWithTags>
): List<UnifiedTrack> {
    val byUrl = LinkedHashMap<String, UnifiedTrack>()
    songs.forEach { item ->
        val song = UnifiedTrack.fromSong(item)
        byUrl[song.url] = song
    }
    saved.forEach { item ->
        val bookmark = UnifiedTrack.fromSaved(item)
        val existing = byUrl[bookmark.url]
        byUrl[bookmark.url] = if (existing == null) {
            bookmark
        } else {
            // Download wins playback; tags union so nothing is hidden.
            existing.copy(
                saved = bookmark.saved,
                tags = (existing.tags + bookmark.tags).distinctBy { it.id }
            )
        }
    }
    return byUrl.values.toList()
}

/**
 * Single filter implementation for the unified list and playlists.
 * Excluded tags always win (hidden + never queued); includes are ALL/ANY
 * per [matchAll]; the segment narrows by track kind.
 */
fun matchesLibraryFilters(
    track: UnifiedTrack,
    query: String,
    selected: Set<String>,
    excluded: Set<String>,
    matchAll: Boolean,
    segment: LibrarySegment = LibrarySegment.ALL
): Boolean = matchesLibraryFiltersNormalized(
    track, query.trim(), selected, excluded, matchAll, segment
)

private fun matchesLibraryFiltersNormalized(
    track: UnifiedTrack,
    normalizedQuery: String,
    selected: Set<String>,
    excluded: Set<String>,
    matchAll: Boolean,
    segment: LibrarySegment
): Boolean {
    if (segment == LibrarySegment.OFFLINE && !track.isOffline) return false
    if (segment == LibrarySegment.SAVED && track.saved == null) return false

    if (excluded.isNotEmpty() && track.tags.any { it.name in excluded }) return false
    val matchesTags = when {
        selected.isEmpty() -> true
        matchAll -> {
            val tagNames = track.tags.mapTo(HashSet(track.tags.size)) { it.name }
            tagNames.containsAll(selected)
        }
        else -> track.tags.any { it.name in selected }
    }
    val matchesQuery = normalizedQuery.isEmpty() ||
        track.title.contains(normalizedQuery, ignoreCase = true) ||
        (track.artist?.contains(normalizedQuery, ignoreCase = true) == true)
    return matchesTags && matchesQuery
}

/** Shared ordering vocabulary over unified tracks. */
fun sortUnifiedTracks(
    tracks: List<UnifiedTrack>,
    sort: LibrarySortMode
): List<UnifiedTrack> = when (sort) {
    LibrarySortMode.RECENT -> tracks.sortedByDescending { it.dateAdded }
    LibrarySortMode.OLDEST -> tracks.sortedBy { it.dateAdded }
    LibrarySortMode.TITLE_ASC -> tracks.sortedBy { it.title.lowercase() }
    LibrarySortMode.TITLE_DESC -> tracks.sortedByDescending { it.title.lowercase() }
    LibrarySortMode.ARTIST_ASC -> tracks.sortedBy { (it.artist ?: "").lowercase() }
    LibrarySortMode.DURATION_LONG -> tracks.sortedByDescending { it.durationMs }
    LibrarySortMode.DURATION_SHORT -> tracks.sortedBy { it.durationMs }
}

/**
 * Display-relevant equality for merged library lists. Play/skip counters
 * and `lastPlayedAt` change on *every* track transition (the service
 * increments them in the DB), which re-emits both full tables — without
 * this guard each play/skip re-merged, re-filtered, re-sorted and
 * recomposed every visible row even though nothing on screen changed.
 * Rows render url/title/artist/duration/thumb/tags/status, so those are
 * the fields compared here; taste stats ride their own flows.
 */
fun List<UnifiedTrack>.displayEquivalentTo(other: List<UnifiedTrack>): Boolean {
    if (size != other.size) return false
    for (i in indices) {
        val a = this[i]
        val b = other[i]
        if (a.url != b.url || a.title != b.title || a.artist != b.artist ||
            a.durationMs != b.durationMs || a.thumbnail != b.thumbnail ||
            a.song?.id != b.song?.id || a.saved?.id != b.saved?.id ||
            a.tags != b.tags
        ) return false
    }
    return true
}

fun filterUnifiedTracks(
    tracks: List<UnifiedTrack>,
    query: String,
    selected: Set<String>,
    excluded: Set<String>,
    matchAll: Boolean,
    segment: LibrarySegment,
    sort: LibrarySortMode
): List<UnifiedTrack> {
    // Normalized once for the whole pass — this runs on every keystroke
    // over the full library, so per-track trim/allocations added up.
    val normalizedQuery = query.trim()
    return sortUnifiedTracks(
        tracks.filter {
            matchesLibraryFiltersNormalized(
                it, normalizedQuery, selected, excluded, matchAll, segment
            )
        },
        sort
    )
}
