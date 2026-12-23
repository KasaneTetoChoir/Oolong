package oolong.client.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DraftMigrationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var database: AppDatabase? = null

    @After
    fun tearDown() {
        database?.close()
    }

    @Test
    fun `old drafts are dropped and the new table takes drafts`() = runBlocking {
        val file = folder.newFile("app.db").also { it.delete() }
        createDatabase(file, 11, "INSERT INTO drafts (hash, content) VALUES ('abc', '旧草稿')")
        val db = Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
            .addMigrations(MIGRATION_11_12, MIGRATION_13_14)
            .build()
            .also { database = it }

        assertEquals(0, db.draftDao().count("42").first())
        db.draftDao().upsert(
            DraftEntity(
                key = "42/reply/1/0/0", owner = "42", kind = DraftKinds.ReplyToThread, forumId = 1, forumName = "吧",
                threadId = 1, postId = 0, subPostId = 0, threadTitle = "标题", floor = 0, replyTo = "", content = "{}", updatedAt = 1,
            )
        )
        assertEquals(1, db.draftDao().count("42").first())
    }
}
