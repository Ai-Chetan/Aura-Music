package com.aura.music.ui.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.aura.music.data.db.SavedTrackEntity
import com.aura.music.data.db.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ContinueRailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sameIdCardsSelectTheirOwnTrackAfterReorder() {
        val vault = ContinueItem.Vault(SongEntity(1, "local", null, "url-one", "fixture", "file", null, 1, null, "aac", false, 0))
        val saved = ContinueItem.Saved(SavedTrackEntity(1, "url-two", "bookmark", null, null, 1, 0))
        val items = mutableStateOf(listOf(vault, saved))
        val taps = mutableListOf<ContinueItem>()
        compose.setContent { ContinueRail(items.value) { taps.add(it) } }
        compose.onNodeWithText("local").performClick()
        compose.runOnIdle { items.value = items.value.reversed() }
        compose.onNodeWithText("bookmark").performClick()
        compose.runOnIdle { assertEquals(listOf(vault, saved), taps) }
    }
}
