package oolong.client.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import oolong.client.model.ForumSummary
import oolong.client.model.ThreadDetail
import oolong.client.model.ThreadSummary
import oolong.client.model.User
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class LocalThreadStoreTest {
    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        LocalGuestDatabase::class.java,
    ).allowMainThreadQueries().build()

    private val store = LocalThreadStore(database.guestStoredThreadDao())

    @After
    fun tearDown() = database.close()

    private fun threadDetail(id: Long, title: String) = ThreadDetail(
        summary = ThreadSummary(
            id = id,
            title = title,
            author = User(id = 7L, name = "author", nameShow = "作者昵称", portrait = "p7"),
            forum = ForumSummary(id = 1L, name = "吧名", avatar = "a"),
            createTime = 0L,
            abstract = "",
            firstPostId = 1L,
        ),
        storeMarkPostId = null,
    )

    @Test
    fun `save and update bookmark floor and markPostId`() = runBlocking {
        val detail = threadDetail(100L, "测试帖")
        store.save(threadId = 100L, thread = detail, markPostId = 1001L, markFloor = 1, savedAt = 10L)
        assertEquals(1001L, store.markPostId(100L))

        // Update bookmark without re-passing ThreadDetail preserves title & author
        store.save(threadId = 100L, thread = null, markPostId = 1025L, markFloor = 25, savedAt = 20L)
        assertEquals(1025L, store.markPostId(100L))

        val page = store.page(page = 0)
        val item = page.items.single()
        assertEquals(100L, item.threadId)
        assertEquals("测试帖", item.title)
        assertEquals(User(id = 7L, name = "author", nameShow = "作者昵称", portrait = "p7"), item.author)
        assertEquals(1025L, item.markPostId)
        assertEquals(0L, item.maxPostId)
        assertEquals(0, item.latestFloor)
        assertEquals(0, item.newPostCount)
        assertFalse(item.hasUpdate)
    }

    @Test
    fun `page paginates in descending savedAt order and remove deletes entry`() = runBlocking {
        store.save(1L, threadDetail(1L, "帖1"), markPostId = 11L, markFloor = 1, savedAt = 100L)
        store.save(2L, threadDetail(2L, "帖2"), markPostId = 22L, markFloor = 2, savedAt = 200L)
        store.save(3L, threadDetail(3L, "帖3"), markPostId = 33L, markFloor = 3, savedAt = 300L)

        val firstPage = store.page(page = 0, pageSize = 2)
        assertEquals(listOf(3L, 2L), firstPage.items.map { it.threadId })
        assertEquals(1, firstPage.next)

        val secondPage = store.page(page = 1, pageSize = 2)
        assertEquals(listOf(1L), secondPage.items.map { it.threadId })
        assertNull(secondPage.next)

        store.remove(2L)
        assertNull(store.markPostId(2L))
        val afterRemove = store.page(page = 0, pageSize = 10)
        assertEquals(listOf(3L, 1L), afterRemove.items.map { it.threadId })
    }
}
