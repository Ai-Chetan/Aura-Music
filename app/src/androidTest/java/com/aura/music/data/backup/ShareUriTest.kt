package com.aura.music.data.backup

import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ShareUriTest {
    @Test fun twoProviderUrisKeepTheirOriginalBytes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun stage(text: String) = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider",
            ShareFiles.stage(context.cacheDir, text))
        val first = stage("{\"fixture\":1}")
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        // Use the installed test package's UID as a separate recipient for Android's grant checks.
        val recipient = instrumentation.context.packageName
        val uid = context.packageManager.getApplicationInfo(recipient, 0).uid
        assertNotEquals(android.os.Process.myUid(), uid)
        context.grantUriPermission(recipient, first, read)
        try {
            val second = stage("{\"fixture\":2}")
            assertNotEquals(first, second)
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkUriPermission(first, -1, uid, read))
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkUriPermission(second, -1, uid, read))
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkUriPermission(first, -1, uid, Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            assertEquals("{\"fixture\":1}", context.contentResolver.openInputStream(first)!!.bufferedReader().use { it.readText() })
        } finally {
            context.revokeUriPermission(first, read)
        }
    }
}
