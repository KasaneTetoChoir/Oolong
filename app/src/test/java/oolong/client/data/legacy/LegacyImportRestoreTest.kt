package oolong.client.data.legacy

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LegacyImportRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dataDir get() = File(context.applicationInfo.dataDir)

    private fun file(path: String) = File(dataDir, path)

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    @Before
    fun setUp() {
        // What Oolong held before the import
        write(file("databases/app.db"), "own database")
        write(file("shared_prefs/settings.xml"), "own settings")
        // The import, staged
        val staging = File(context.filesDir, "legacy-import")
        write(File(staging, "databases/tblite.db"), "old database")
        write(File(staging, "shared_prefs/accountData.xml"), "old account")
        write(File(staging, "files/background_1.jpg"), "old wallpaper")
        write(File(staging, ".ready"), "1")
        LegacyImport.applyStaged(context)
    }

    @Test
    fun `the import is applied over what was there`() {
        assertFalse(file("databases/app.db").exists())
        assertEquals("old database", file("databases/tblite.db").readText())
        assertEquals("old account", file("shared_prefs/accountData.xml").readText())
        assertTrue(File(context.filesDir, "background_1.jpg").exists())
    }

    @Test
    fun `two crashes soon after starting put back what was there before`() {
        LegacyImport.crashed(context)
        LegacyImport.crashed(context)
        LegacyImport.applyStaged(context)

        assertEquals("own database", file("databases/app.db").readText())
        assertFalse(file("databases/tblite.db").exists())
        assertEquals("own settings", file("shared_prefs/settings.xml").readText())
        assertFalse(file("shared_prefs/accountData.xml").exists())
        assertFalse(File(context.filesDir, "background_1.jpg").exists())
        assertTrue(LegacyImport.consumeRestored(context))
        assertFalse(LegacyImport.consumeRestored(context))
        assertFalse(LegacyImport.consumeImported(context))
    }

    @Test
    fun `one crash leaves the import in place`() {
        LegacyImport.crashed(context)
        LegacyImport.applyStaged(context)

        assertEquals("old database", file("databases/tblite.db").readText())
        assertFalse(LegacyImport.consumeRestored(context))
    }
}
