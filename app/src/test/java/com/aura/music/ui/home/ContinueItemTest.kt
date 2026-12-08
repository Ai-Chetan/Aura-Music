package com.aura.music.ui.home

import com.aura.music.data.db.SavedTrackEntity
import com.aura.music.data.db.SongEntity
import org.junit.Assert.*
import org.junit.Test

class ContinueItemTest {
    @Test fun independentRowIdsStayDistinctAcrossReorder() {
        val vault = ContinueItem.Vault(SongEntity(1, "local", null, "url-one", "fixture", "file", null, 1, null, "aac", false, 0))
        val saved = ContinueItem.Saved(SavedTrackEntity(1, "url-two", "bookmark", null, null, 1, 0))
        val items = listOf(vault, saved)
        val keyed = items.associateBy { it.cardKey }
        assertEquals(2, keyed.size)
        assertEquals(keyed, items.reversed().associateBy { it.cardKey })
        assertSame(vault, keyed[vault.cardKey])
        assertSame(saved, keyed[saved.cardKey])
    }
}
