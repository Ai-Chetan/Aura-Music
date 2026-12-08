package com.aura.music.data.db

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.aura.music.di.DatabaseModule
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VaultMigrationTest {
    @Test fun openingV1VaultKeepsOldestFileAndUnionOfTags() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${UUID.randomUUID()}.db"
        val first = File.createTempFile("first", ".aac", context.cacheDir)
        val second = File.createTempFile("second", ".aac", context.cacheDir)
        try {
            first.writeText("first recording")
            second.writeText("second recording")
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
                // Schema of the v1 entities at c24a166, before sourceUrl was unique.
                db.execSQL("""CREATE TABLE songs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    title TEXT NOT NULL, artist TEXT, sourceUrl TEXT NOT NULL, sourcePlatform TEXT NOT NULL,
                    localFilePath TEXT NOT NULL, thumbnailPath TEXT, durationMs INTEGER NOT NULL,
                    bitrateKbps INTEGER, audioFormat TEXT NOT NULL, isLossless INTEGER NOT NULL,
                    dateAdded INTEGER NOT NULL, playCount INTEGER NOT NULL, lastPlayedAt INTEGER)""")
                db.execSQL("CREATE TABLE tags (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, colorHex TEXT)")
                db.execSQL("CREATE UNIQUE INDEX index_tags_name ON tags(name)")
                db.execSQL("""CREATE TABLE song_tag_cross_ref (songId INTEGER NOT NULL, tagId INTEGER NOT NULL,
                    PRIMARY KEY(songId, tagId), FOREIGN KEY(songId) REFERENCES songs(id) ON DELETE CASCADE,
                    FOREIGN KEY(tagId) REFERENCES tags(id) ON DELETE CASCADE)""")
                for (key in listOf("songId", "tagId")) db.execSQL("CREATE INDEX index_song_tag_cross_ref_$key ON song_tag_cross_ref($key)")
                db.execSQL("""CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL, isSmart INTEGER NOT NULL, smartTagQuery TEXT)""")
                db.execSQL("""CREATE TABLE playlist_song_cross_ref (playlistId INTEGER NOT NULL,
                    songId INTEGER NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(playlistId, songId),
                    FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE,
                    FOREIGN KEY(songId) REFERENCES songs(id) ON DELETE CASCADE)""")
                for (key in listOf("playlistId", "songId")) db.execSQL("CREATE INDEX index_playlist_song_cross_ref_$key ON playlist_song_cross_ref($key)")
                db.execSQL("""CREATE TABLE queue_state (id INTEGER PRIMARY KEY NOT NULL, songIdsJson TEXT NOT NULL,
                    currentIndex INTEGER NOT NULL, positionMs INTEGER NOT NULL, shuffleEnabled INTEGER NOT NULL, repeatMode TEXT NOT NULL)""")
                for ((id, file) in listOf(11 to first, 22 to second)) {
                    db.execSQL("INSERT INTO songs VALUES (?, ?, NULL, 'same-url', 'fixture', ?, NULL, 1, NULL, 'aac', 0, 0, 0, NULL)",
                        arrayOf(id, "track-$id", file.path))
                }
                db.execSQL("INSERT INTO tags VALUES (1, 'first', NULL), (2, 'second', NULL), (3, 'shared', NULL)")
                db.execSQL("INSERT INTO song_tag_cross_ref VALUES (11,1), (22,2), (11,3), (22,3)")
                db.version = 1
            }
            val vault = DatabaseModule.openDatabase(context, name)
            try {
                val row = runBlocking { vault.songDao().getAllSongsWithTags().first().single() }
                assertEquals(11L, row.song.id)
                assertEquals("track-11", row.song.title)
                assertEquals(first.path, row.song.localFilePath)
                assertEquals("first recording", File(row.song.localFilePath).readText())
                assertEquals("second recording", second.readText())
                assertEquals(listOf("first", "second", "shared"), row.tags.map { it.name }.sorted())
                val db = vault.openHelper.readableDatabase
                assertEquals(9, db.version)
                db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
            } finally {
                vault.close()
            }
        } finally {
            context.deleteDatabase(name)
            first.delete()
            second.delete()
        }
    }
}
