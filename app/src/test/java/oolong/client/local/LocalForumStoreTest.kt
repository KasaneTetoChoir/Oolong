package oolong.client.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import oolong.client.model.FollowedForum
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LocalForumStoreTest {
    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        LocalGuestDatabase::class.java,
    ).allowMainThreadQueries().build()

    private val store = LocalForumStore(database.guestFollowedForumDao())

    @After
    fun tearDown() = database.close()

    @Test
    fun `follow and observeAll returns forums ordered by addedAt descending`() = runBlocking {
        store.follow(forumId = 1L, name = "旧吧", avatar = "a1", addedAt = 100L)
        store.follow(forumId = 2L, name = "新吧", avatar = "a2", addedAt = 200L)

        val forums = store.observeAll().first()

        assertEquals(
            listOf(
                FollowedForum(id = 2L, name = "新吧", avatar = "a2", level = 0, signedIn = false),
                FollowedForum(id = 1L, name = "旧吧", avatar = "a1", level = 0, signedIn = false),
            ),
            forums,
        )
    }

    @Test
    fun `follow updates existing forum and preserves avatar when new avatar is blank`() = runBlocking {
        store.follow(forumId = 1L, name = "测试", avatar = "avatar-url", addedAt = 100L)
        store.follow(forumId = 1L, name = "测试", avatar = "", addedAt = 300L)

        val stored = store.findById(1L)
        assertNotNull(stored)
        assertEquals("avatar-url", stored.avatar)
        assertEquals(300L, stored.addedAt)
    }

    @Test
    fun `findById, findByName, isFollowed and unfollow work as expected`() = runBlocking {
        store.follow(forumId = 42L, name = "贴吧", avatar = "a42", addedAt = 100L)

        assertNotNull(store.findById(42L))
        assertNotNull(store.findByName("贴吧"))
        assertTrue(store.isFollowed(forumId = 42L))
        assertTrue(store.isFollowed(forumId = 0L, forumName = "贴吧"))
        assertFalse(store.isFollowed(forumId = 99L, forumName = "其他"))

        store.unfollow(42L)

        assertNull(store.findById(42L))
        assertNull(store.findByName("贴吧"))
        assertFalse(store.isFollowed(forumId = 42L, forumName = "贴吧"))
        assertTrue(store.observeAll().first().isEmpty())
    }
}
