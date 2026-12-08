package com.aura.music.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AuraReleaseTest {
    private val tag = "v1.0.10"
    private val name = "Aura.Music-$tag.apk"
    private val url = "https://github.com/$REPOSITORY/releases/download/$tag/$name"
    private fun asset() = JSONObject().put("name", name).put("browser_download_url", url)
        .put("size", 20000).put("digest", "sha256:" + "ab".repeat(32))
    private fun release(assets: JSONArray = JSONArray().put(asset())) = JSONObject()
        .put("draft", false).put("prerelease", false).put("tag_name", tag).put("assets", assets)

    @Test fun numericStableVersionsOnly() {
        assertEquals(url, newerRelease(release().toString(), "1.0.9")!!.url)
        for (installed in listOf("1.0.10", "1.0.11", "1.1", "2.0"))
            assertNull(newerRelease(release().toString(), installed))
        for (field in listOf("draft", "prerelease"))
            assertNull(newerRelease(release().put(field, true).toString(), "1.0"))
    }

    @Test fun rejectsMissingDuplicateUntrustedOrOversizedAssets() {
        val bad = listOf(JSONArray(), JSONArray().put(asset()).put(asset()),
            JSONArray().put(asset().put("browser_download_url", "https://example.com/app.apk")),
            JSONArray().put(asset().put("size", MAX_APK_BYTES + 1)),
            JSONArray().put(asset().put("digest", "invalid")))
        bad.forEach { assertThrows(Exception::class.java) { newerRelease(release(it).toString(), "1.0") } }
    }
}
