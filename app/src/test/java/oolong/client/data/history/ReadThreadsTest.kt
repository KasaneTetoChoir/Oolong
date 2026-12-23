package oolong.client.data.history

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import oolong.client.database.AppDatabase
import oolong.client.database.HistoryEntity
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
class ReadThreadsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val owner = MutableStateFlow("1")

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    @Test
    fun `the account's threads are marked as they are read, while wanted`() = runBlocking<Unit> {
        val settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") })
        val threads = ReadThreads(database.historyDao(), object : HistoryOwner {
            override val uid = owner
        }, settings, scope, Dispatchers.IO)
        suspend fun expect(expected: Map<Long, Int>) = withTimeout(10_000) { threads.replies.first { it == expected } }
        suspend fun read(owner: String, id: Long, replies: Int, type: Int = HistoryEntity.TYPE_THREAD) =
            database.historyDao().visit(HistoryEntity(owner = owner, type = type, data = "$id", replies = replies), timestamp = 1)

        read("1", 10, replies = 5)
        read("2", 20, replies = 7)
        read("1", 30, replies = 1, type = HistoryEntity.TYPE_FORUM)
        expect(mapOf(10L to 5))

        read("1", 11, replies = -1)
        expect(mapOf(10L to 5, 11L to -1))

        owner.value = "2"
        expect(mapOf(20L to 7))

        settings[SettingKeys.MarkReadThreads] = false
        expect(emptyMap())
        settings[SettingKeys.MarkReadThreads] = true
        expect(mapOf(20L to 7))
        settings[SettingKeys.KeepHistory] = false
        expect(emptyMap())
    }
}
