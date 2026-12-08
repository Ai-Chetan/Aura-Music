package com.aura.music.announcements

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal data class Announcement(
    val id: String,
    val title: String,
    val body: String,
    val startsAt: Long?,
    val expiresAt: Long?,
    val link: NoticeLink?,
    val formId: String?,
    val fields: List<NoticeField>
) {
    fun active(now: Long) = (startsAt == null || now >= startsAt) && (expiresAt == null || now < expiresAt)

    /** Use only the published field IDs; never attach device information or library data. */
    fun response(answers: Map<String, List<String>>): JSONObject {
        require(formId != null && fields.isNotEmpty())
        val payload = JSONObject().put("notice", id)
        var answered = false
        for (field in fields) {
            val values = answers[field.id].orEmpty().map(String::trim).filter(String::isNotEmpty)
            require(!field.required || values.isNotEmpty())
            if (values.isEmpty()) continue
            require(values.distinct().size == values.size)
            require(field.kind == FieldKind.MULTIPLE || values.size == 1)
            if (field.kind == FieldKind.TEXT) require(values.single().length <= MAX_TEXT)
            else require(values.all { it in field.options })
            payload.put("answer_${field.id}", if (field.kind == FieldKind.MULTIPLE) JSONArray(values) else values.single())
            answered = true
        }
        require(answered)
        return payload
    }
}

internal const val MAX_TEXT = 1000
internal data class NoticeLink(val label: String, val url: HttpUrl)
internal enum class FieldKind { TEXT, SINGLE, MULTIPLE }
internal data class NoticeField(val id: String, val label: String, val required: Boolean, val kind: FieldKind, val options: List<String>)

internal object AnnouncementFeed {
    private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")
    private fun JSONObject.text(key: String, limit: Int): String = (get(key) as String).trim().also {
        require(it.isNotEmpty() && it.length <= limit)
    }
    private fun JSONObject.id() = text("id", 64).also { require(idPattern.matches(it)) }
    private fun JSONObject.time(key: String) = if (has(key)) Instant.parse(text(key, 40)).toEpochMilli() else null

    fun parse(raw: String): List<Announcement> {
        val root = JSONObject(raw)
        require(root.getInt("version") == 1)
        val cards = root.getJSONArray("notices")
        require(cards.length() <= 20)
        // A typo or a future field type in one card must not suppress unrelated cards.
        return (0 until cards.length()).mapNotNull { index ->
            runCatching { parseCard(cards.getJSONObject(index)) }.getOrNull()
        }.distinctBy { it.id }
    }

    private fun parseCard(obj: JSONObject): Announcement {
        val start = obj.time("startsAt")
        val end = obj.time("expiresAt")
        require(start == null || end == null || start < end)
        val link = if (obj.has("link")) obj.getJSONObject("link").let {
            val url = it.text("url", 2048).toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
            NoticeLink(it.text("label", 80), url)
        } else null
        val array = if (obj.has("fields")) obj.getJSONArray("fields") else JSONArray()
        require(array.length() <= 8)
        val fields = (0 until array.length()).map { parseField(array.getJSONObject(it)) }
        require(fields.distinctBy { it.id }.size == fields.size)
        val form = if (fields.isEmpty()) null else obj.text("formId", 32).also {
            require(it.matches(Regex("[A-Za-z0-9]{4,32}")))
        }
        return Announcement(obj.id(), obj.text("title", 120), if (obj.has("body")) obj.text("body", 2000) else "",
            start, end, link, form, fields)
    }

    private fun parseField(field: JSONObject): NoticeField {
        val type = field.text("type", 20)
        val kind = when (type) {
            "text" -> FieldKind.TEXT
            "yesNo", "single" -> FieldKind.SINGLE
            "multiple" -> FieldKind.MULTIPLE
            else -> error("Unsupported field type")
        }
        val options = when (type) {
            "text" -> emptyList()
            "yesNo" -> listOf("Yes", "No")
            else -> field.getJSONArray("options").let { array ->
                require(array.length() in 2..12)
                (0 until array.length()).map { (array.get(it) as String).trim() }.also { labels ->
                    require(labels.distinct().size == labels.size && labels.all { it.length in 1..100 })
                }
            }
        }
        return NoticeField(field.id(), field.text("label", 160), if (field.has("required")) field.get("required") as Boolean else true, kind, options)
    }
}
