package oolong.client.ui.thread

import oolong.client.data.thread.ThreadSort
import oolong.client.navigation.ThreadKey
import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadNavigationTest {
    @Test
    fun `a thread opens in the order picked for threads`() {
        assertEquals(ThreadSort.NewestFirst, ThreadKey(1).query(ThreadSort.NewestFirst).sort)
        assertEquals(ThreadSort.OldestFirst, ThreadKey(1).query().sort)
    }

    @Test
    fun `a thread opened in an order of its own keeps it`() {
        assertEquals(ThreadSort.OldestFirst, ThreadKey(1, sortType = 0).query(ThreadSort.NewestFirst).sort)
        assertEquals(ThreadSort.NewestFirst, ThreadKey(1, sortType = 1).query().sort)
    }

    @Test
    fun `a thread opened at a floor goes from the oldest`() {
        assertEquals(ThreadSort.OldestFirst, ThreadKey(1, postId = 5).query(ThreadSort.NewestFirst).sort)
    }

    @Test
    fun `a saved copy opens oldest first when the server's pick is the order picked`() {
        assertEquals(ThreadSort.OldestFirst, ThreadKey(1, offline = true).query(ThreadSort.Hottest).sort)
        assertEquals(ThreadSort.Hottest, ThreadKey(1).query(ThreadSort.Hottest).sort)
    }
}
