package com.aura.music.data.backup

import java.io.File
import java.io.IOException

/** FileProvider maps these filenames to read-only grants; never reuse a staged name. */
internal object ShareFiles {
    private const val MAX_FILES = 32
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    @Synchronized
    fun stage(cacheDir: File, json: String): File {
        val dir = File(cacheDir, "backup")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create backup cache")
        val previous = dir.listFiles { f -> f.isFile && f.name.startsWith("aura-library-") && f.extension == "json" }
            ?: throw IOException("Cannot read backup cache")
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        // Include legacy date-only files in cleanup, but never write to those names again.
        val remaining = previous.count { it.lastModified() >= cutoff || !it.delete() }
        if (remaining >= MAX_FILES) throw IOException("Share cache full. Save to a document or try again tomorrow.")
        val file = File.createTempFile("aura-library-", ".json", dir)
        try {
            file.writeText(json, Charsets.UTF_8)
            return file
        } catch (e: IOException) {
            file.delete()
            throw e
        }
    }
}
