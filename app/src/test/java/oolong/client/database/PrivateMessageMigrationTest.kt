package oolong.client.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrivateMessageMigrationTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `messages stay and are pulled from the start again`() = runBlocking {
        val file = folder.newFile("app.db").also { it.delete() }
        createDatabase(
            file,
            13,
            "INSERT INTO private_messages (owner, id, peer_id, from_me, type, text, picture_width, picture_height, time) VALUES (1, 10, 2, 0, 1, '早', 0, 0, 5)",
            "INSERT INTO private_message_cursors (owner, group_id, after) VALUES (1, 6, 10)",
        )
        val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java, file.absolutePath)
            .addMigrations(MIGRATION_13_14)
            .build()
        try {
            assertEquals(10L, db.privateMessageDao().lastId(1, 2))
            assertNull(db.privateMessageDao().cursor(1, 6))
        } finally {
            db.close()
        }
    }
}
