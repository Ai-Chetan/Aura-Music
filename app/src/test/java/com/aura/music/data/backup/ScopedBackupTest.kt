package com.aura.music.data.backup

import com.aura.music.data.db.*
import com.aura.music.domain.repository.PlaylistExportEntry
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScopedBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val keep = TagEntity(1, "keep", "#abcdef")
    private val hidden = TagEntity(2, "hidden", "#654321")
    private val unused = TagEntity(3, "unused", null)
    private val song = SongEntity(1, "one", null, "url-one", "youtube", "private-path", null, 1250, 128, "aac", false, 0)
    private val bookmark = SavedTrackEntity(1, "shared", "bookmark", null, "thumbnail", 1000, 0)
    private val songs = listOf(SongWithTags(song, listOf(keep)), SongWithTags(song.copy(id = 2,
        sourceUrl = "shared", title = "private-song"), listOf(hidden)))
    private val saved = listOf(SavedTrackWithTags(bookmark, listOf(keep)), SavedTrackWithTags(
        bookmark.copy(id = 2, url = "private-url", title = "private-bookmark"), listOf(hidden)))
    private val playlists = listOf(PlaylistExportEntry("mixed", listOf("url-one", "shared"), listOf("shared", "private-url")),
        PlaylistExportEntry("private-list", listOf("shared"), listOf("private-url")), PlaylistExportEntry("empty", emptyList(), emptyList()))
    private fun export(exclusions: Set<String> = emptySet(), ids: Set<Long>? = null) =
        LibraryBackup.exportJson(songs, saved, listOf(keep, hidden, unused), playlists, 0, exclusions, ids)

    @Test fun fullAndV1() {
        val raw = export()
        assertFalse(raw.contains("private-path"))
        val full = LibraryBackup.parseImport(raw).getOrThrow()
        assertEquals(playlists, full.playlists)
        assertEquals(listOf("keep", "hidden", "unused"), full.tagDefinitions.map { it.name })
        assertEquals(2, full.entries.size)
        assertEquals(2, full.savedEntries.size)
        assertEquals("old", LibraryBackup.parseImport("""{"version":1,"songs":[{"sourceUrl":"old"}]}""").getOrThrow().entries.single().sourceUrl)
    }

    // Structural equality checks every field, including nested playlist and tag arrays.
    private val expectedSong = """{"title":"one","artist":null,"sourceUrl":"url-one","sourcePlatform":"youtube","durationMs":1250,"bitrateKbps":128,"audioFormat":"aac","tags":[{"name":"keep","colorHex":"#abcdef"}]}"""
    private val expectedSaved = """{"title":"bookmark","artist":null,"url":"shared","durationMs":1000,"thumbnailUrl":"thumbnail","tags":[{"name":"keep","colorHex":"#abcdef"}]}"""
    private val tag = """{"name":"keep","colorHex":"#abcdef"}"""
    private fun document(songs: String, saved: String, tags: String, playlists: String) =
        JSONObject("""{"app":"aura","version":2,"exportedAt":0,"songs":[$songs],"savedTracks":[$saved],"tags":[$tags],"playlists":[$playlists]}""")

    private fun tree(value: Any): Any = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { tree(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { tree(value.get(it)) }
        else -> value
    }

    @Test fun filterTracksAndTypedLinksIndependently() {
        val expectedList = """{"name":"mixed","songUrls":["url-one"],"savedUrls":["shared"]}"""
        assertEquals(tree(document(expectedSong, expectedSaved, tag, expectedList)), tree(JSONObject(export(setOf(" HIDDEN ")))))
    }

    @Test fun selectionAndEmptySelection() {
        assertEquals(tree(document(expectedSong, "", tag, "")), tree(JSONObject(export(ids = setOf(1)))))
        assertEquals(tree(document("", "", "", "")), tree(JSONObject(export(ids = emptySet()))))
    }

    @Test fun consecutiveSharesNeverChangeTheFirstDocument() {
        val first = ShareFiles.stage(temp.root, export(setOf("hidden")))
        val bytes = first.readBytes()
        val second = ShareFiles.stage(temp.root, export())
        assertNotEquals(first.toURI(), second.toURI())
        assertArrayEquals(bytes, first.readBytes())
        assertNotEquals(first.readText(), second.readText())
        assertTrue(first.setLastModified(1L))
        ShareFiles.stage(temp.root, "{}")
        assertFalse(first.exists())
        assertTrue(second.exists())
    }
}
