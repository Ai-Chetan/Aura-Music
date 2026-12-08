package com.aura.music.announcements

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant

class AnnouncementTest {
    private val note = """{"id":"hello","title":"Hello","expiresAt":"2027-01-10T00:00:00Z"}"""
    private val form = """{"id":"choices","title":"Your ideas","formId":"abcdefgh","fields":[
        {"id":"vote","type":"yesNo","label":"Interested?"},
        {"id":"first","type":"single","label":"Pick one","options":["A","B"],"required":false},
        {"id":"many","type":"multiple","label":"Pick any","options":["One","Two"]},
        {"id":"comment","type":"text","label":"Why?","required":false}]}"""
    private fun feed(vararg cards: String) = """{"version":1,"notices":[${cards.joinToString(",")}]}"""

    @Test fun handlesEmptyFeedExpiryAndIndependentInvalidCards() {
        assertTrue(AnnouncementFeed.parse(feed()).isEmpty())
        val list = AnnouncementFeed.parse(feed(note, form.replace("yesNo", "future"), form, note))
        assertEquals(listOf("hello", "choices"), list.map { it.id })
        val end = Instant.parse("2027-01-10T00:00:00Z").toEpochMilli()
        assertTrue(list.first().active(end - 1))
        assertFalse(list.first().active(end))
        assertTrue(AnnouncementFeed.parse(feed(form.replace("abcdefgh", "https://example.org"))).isEmpty())
    }

    @Test fun validatesDraftWithoutSilentlyDiscardingRequiredAnswers() {
        val card = AnnouncementFeed.parse(feed(form)).single()
        val valid = mapOf("vote" to listOf("Yes"), "many" to listOf("One", "Two"))
        assertEquals(2, card.response(valid).getJSONArray("answer_many").length())
        for (bad in listOf(valid - "vote", valid + ("vote" to listOf("Yes", "No")),
            valid + ("many" to listOf("Missing")), valid + ("comment" to listOf("a".repeat(1001))))) {
            assertThrows(IllegalArgumentException::class.java) { card.response(bad) }
        }
    }

    @Test fun fetchDoesNotSubmitAndPostContainsOnlyExplicitAnswers() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        var status = 200
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = Buffer().also { req.body?.writeTo(it) }.readUtf8()
            requests += req.url.toString() to body
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(feed(form).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val transport = NoticeTransport(http)
        val card = AnnouncementFeed.parse(transport.fetch()).single()
        assertEquals(listOf(FEED_URL to ""), requests)
        val answers = mapOf("vote" to listOf("No"), "many" to listOf("One"), "comment" to listOf("  Like it! "), "extra" to listOf("unused"))
        transport.submit(card, answers)
        assertEquals("https://formspree.io/f/abcdefgh", requests.last().first)
        val payload = JSONObject(requests.last().second)
        assertEquals(setOf("notice", "answer_vote", "answer_many", "answer_comment"), payload.keys().asSequence().toSet())
        assertEquals("Like it!", payload.getString("answer_comment"))
        status = 429
        assertThrows(IOException::class.java) { runBlocking { transport.submit(card, answers) } }
        Unit
    }
}
