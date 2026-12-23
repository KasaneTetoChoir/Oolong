package oolong.client.data.link

import androidx.core.net.toUri
import oolong.client.navigation.SubPostsKey
import oolong.client.navigation.ThreadKey
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class PostUrlTest {
    @Test
    fun `a floor's address opens the thread at it`() {
        assertEquals("https://tieba.baidu.com/p/1?pid=2&cid=0#2", postUrl(1, 2))
        assertEquals(ThreadKey(1, postId = 2, scrollToReply = true), postUrl(1, 2).toUri().toTiebaKey())
    }

    @Test
    fun `a reply's address opens its floor at it`() {
        assertEquals("https://tieba.baidu.com/p/1?pid=2&cid=3#3", postUrl(1, 2, 3))
        assertEquals(SubPostsKey(threadId = 1, postId = 2, subPostId = 3, loadFromSubPost = true), postUrl(1, 2, 3).toUri().toTiebaKey())
    }

    @Test
    fun `an address naming no floor opens the thread`() {
        assertEquals(ThreadKey(1), "https://tieba.baidu.com/p/1?see_lz=0".toUri().toTiebaKey())
        assertEquals(ThreadKey(1), "https://tieba.baidu.com/p/1?pid=x&cid=3".toUri().toTiebaKey())
    }
}
