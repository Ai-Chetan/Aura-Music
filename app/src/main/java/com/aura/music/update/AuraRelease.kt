package com.aura.music.update

import org.json.JSONObject

internal const val REPOSITORY = "Ai-Chetan/Aura-Music"
internal const val MAX_APK_BYTES = 128L * 1024 * 1024

internal data class AuraRelease(val tag: String, val bytes: Long, val sha256: String) {
    val url get() = "https://github.com/$REPOSITORY/releases/download/$tag/Aura.Music-$tag.apk"
}

private val versionFormat = Regex("[0-9]{1,9}\\.[0-9]{1,9}(?:\\.[0-9]{1,9})?")
private fun version(value: String): List<Int> {
    require(versionFormat.matches(value)) { "Unsupported release version" }
    return (value.split('.').map(String::toInt) + 0).take(3)
}

/** Only the stable, official APK asset is eligible. Never follow a URL supplied by metadata. */
internal fun newerRelease(json: String, installedVersion: String): AuraRelease? {
    val release = JSONObject(json)
    if (release.getBoolean("draft") || release.getBoolean("prerelease")) return null
    val tag = release.getString("tag_name")
    require(tag.startsWith('v'))
    val remote = version(tag.drop(1))
    val installed = version(installedVersion.substringBefore('-'))
    val firstDifference = remote.indices.firstOrNull { remote[it] != installed[it] } ?: return null
    if (remote[firstDifference] < installed[firstDifference]) return null
    val assets = release.getJSONArray("assets")
    val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
        .single { it.getString("name") == "Aura.Music-$tag.apk" }
    val digest = asset.getString("digest")
    require(Regex("sha256:[0-9a-f]{64}").matches(digest))
    val result = AuraRelease(tag, asset.getLong("size"), digest.substringAfter(':'))
    require(result.bytes in 1..MAX_APK_BYTES && asset.getString("browser_download_url") == result.url)
    return result
}
