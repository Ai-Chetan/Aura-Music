package com.aura.music.announcements

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AnnouncementCardTest {
    @get:Rule val compose = createComposeRule()

    @Test fun draftOnlySendsOnSubmit() {
        val card = AnnouncementFeed.parse("""{"version":1,"notices":[{"id":"poll","title":"Test poll","formId":"abcdefgh",
            "fields":[{"type":"yesNo","id":"vote","label":"Interested?"},{"type":"text","id":"idea","label":"Idea"}]}]}""").single()
        val draft = mutableStateOf(NoticeReply())
        val submissions = mutableListOf<Map<String, List<String>>>()
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AnnouncementCard(card, draft.value, onDismiss = {}, onEdit = { field, values ->
                    draft.value = NoticeReply(draft.value.answers + (field to values))
                }, onSubmit = { submissions.add(draft.value.answers) })
            }
        }
        compose.onNodeWithText("Yes").performScrollTo().performClick()
        compose.onNodeWithText("Idea *").performScrollTo().performTextInput("Folders")
        compose.runOnIdle { assertEquals(0, submissions.size) }
        compose.onNodeWithText("Send response").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(mapOf("vote" to listOf("Yes"), "idea" to listOf("Folders"))), submissions) }
    }
}
