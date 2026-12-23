package oolong.client.data.history

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import oolong.client.data.thread.toThreadSummary
import oolong.client.database.AppDatabase
import oolong.client.database.ReadThread
import oolong.client.model.Agree
import oolong.client.model.Post
import oolong.client.model.ThreadDetail
import oolong.client.model.User
import oolong.core.network.protos.ThreadInfo
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class ThreadHistoryTest {
    private val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val owner = MutableStateFlow("1")
    private val scope = CoroutineScope(Job())
    private val history = DatabaseThreadHistory(
        database.historyDao(),
        object : HistoryOwner {
            override val uid = owner
        },
        scope,
    )

    @After
    fun tearDown() {
        Incognito.set(false)
        database.close()
    }

    private suspend fun read(floor: Int, inOrder: Boolean = true, seeLz: Boolean = false, replies: Int = 0) {
        history.save(THREAD, seeLz, post(floor), inOrder, firstPost = null, replies = replies)
        scope.coroutineContext.job.children.forEach { it.join() }
    }

    @Test
    fun `a place past the first floors is remembered, and moves as reading goes on`() = runBlocking {
        read(10)
        assertNull(history.place(THREAD.id))
        read(300, seeLz = true)
        assertEquals(ReadPlace(30_000, 300, seeLz = true), history.place(THREAD.id))
        read(20)
        assertEquals(ReadPlace(2_000, 20, seeLz = false), history.place(THREAD.id))
    }

    @Test
    fun `a glance at the first floors, or in another order, leaves the place`() = runBlocking {
        read(300, seeLz = true)
        read(3)
        read(480, inOrder = false)
        assertEquals(ReadPlace(30_000, 300, seeLz = true), history.place(THREAD.id))
    }

    @Test
    fun `floors read in another order are no place to go on from`() = runBlocking {
        read(480, inOrder = false)
        assertNull(history.place(THREAD.id))
    }

    @Test
    fun `incognito and other accounts know of no place`() = runBlocking {
        read(300)
        Incognito.set(true)
        assertNull(history.place(THREAD.id))
        Incognito.set(false)
        owner.value = "2"
        assertNull(history.place(THREAD.id))
    }

    @Test
    fun `a thread read again keeps the most replies known of it`() = runBlocking {
        read(3, replies = 20)
        read(3, replies = 25)
        read(3, replies = 24)
        assertEquals(listOf(ReadThread(THREAD.id, 25)), database.historyDao().readThreads("1").first())
        assertEquals(emptyList(), database.historyDao().readThreads("2").first())
    }

    private fun post(floor: Int) = Post(
        id = floor * 100L,
        floor = floor,
        title = "",
        time = 0,
        author = User(id = 2, name = "", nameShow = "", portrait = ""),
        content = persistentListOf(),
        agree = Agree(0, agreed = false),
        subPosts = persistentListOf(),
        subPostCount = 0,
    )

    private companion object {
        val THREAD = ThreadDetail(summary = ThreadInfo(id = 9, threadId = 9, title = "标题").toThreadSummary { _, _ -> }, storeMarkPostId = null)
    }
}
