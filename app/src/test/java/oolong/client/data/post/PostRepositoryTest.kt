package oolong.client.data.post

import android.content.Context
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import oolong.client.model.ForumTab
import oolong.core.network.post.ContentStatement
import oolong.core.network.post.PostRemoteDataSource
import oolong.core.network.protos.ReplyExp
import oolong.core.network.protos.addPost.AddPostRequestData
import oolong.core.network.protos.addPost.AddPostResponseData
import oolong.core.network.protos.addThread.AddThreadRequestData
import oolong.core.network.protos.addThread.AddThreadResponseData
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PostRepositoryTest {
    private val remote = mockk<PostRemoteDataSource>()
    private val sentReplies = SentReplies()
    private var own = listOf<OwnThread>()
    private val repository = PostRepository(remote, mockk(), { "昵称" }, { own }, sentReplies, mockk(), mockk<Context>(), Dispatchers.Unconfined)
    private val sent = slot<AddPostRequestData>()

    init {
        coEvery { remote.addPost(capture(sent), any()) } returns AddPostResponseData(tid = "9", pid = "100", exp = ReplyExp(inc = "2"))
    }

    @Test
    fun `replies to a thread`() = runTest {
        val reply = repository.reply(ReplyTarget(52, "测试", 9), "内容", tbs = "t")

        assertEquals(PostedReply(9, 100, "2"), reply)
        with(sent.captured) {
            assertEquals("内容", content)
            assertEquals("52", fid)
            assertEquals("测试", kw)
            assertEquals("9", tid)
            assertEquals("昵称", name_show)
            assertEquals("13", post_from)
            assertEquals("0", barrage_time)
            assertNull(quote_id)
            assertNull(reply_uid)
        }
    }

    @Test
    fun `tells the thread's pages of the reply`() = runTest {
        val heard = mutableListOf<SentReply>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { sentReplies.to(9).toList(heard) }

        repository.reply(ReplyTarget(52, "测试", 9, postId = 3), "内容", tbs = "t")

        assertEquals(listOf(SentReply(threadId = 9, inPost = 3, postId = 100)), heard)
    }

    @Test
    fun `replies inside a floor to someone`() = runTest {
        repository.reply(ReplyTarget(52, "测试", 9, postId = 50, subPostId = 60, replyUserId = 7), "内容", tbs = null)

        with(sent.captured) {
            assertEquals("50", quote_id)
            assertEquals("50", repostid)
            assertEquals("60", sub_post_id)
            assertEquals("7", reply_uid)
            assertNull(post_from)
            assertNull(barrage_time)
            assertNull(v_fid)
        }
    }

    @Test
    fun `replies to a floor`() = runTest {
        repository.reply(ReplyTarget(52, "测试", 9, postId = 50), "内容", tbs = null)

        assertEquals("0", sent.captured.post_from)
    }

    @Test
    fun `a reply sent again with a captcha carries its answer`() = runTest {
        repository.reply(ReplyTarget(52, "测试", 9), "内容", tbs = null, captcha = CaptchaAnswer("{\"pass\":true}", "md5", "6"))

        assertEquals("{\"pass\":true}", sent.captured.vcode)
        assertEquals("md5", sent.captured.vcode_md5)
        assertEquals("6", sent.captured.vcode_type)
    }

    @Test
    fun `a new thread goes with its title, forum and tab`() {
        val request = newThreadRequest(NewThread(52, "测试", " 标题 ", "正文", ForumTab.Custom(7, "攻略", 15)), "昵称", captcha = null)

        assertEquals("标题", request.title)
        assertEquals("0", request.is_ntitle)
        assertEquals("测试", request.kw)
        assertEquals("52", request.fid)
        assertEquals("7", request.tab_id)
        assertEquals("攻略", request.tab_name)
        assertEquals("1", request.is_general_tab)
        assertEquals("昵称", request.name_show)
        assertEquals("", request.vcode)
    }

    @Test
    fun `a new thread with no title says so and has no tab`() {
        val request = newThreadRequest(NewThread(52, "测试", "  ", "正文"), "昵称", captcha = null)

        assertEquals("", request.title)
        assertEquals("1", request.is_ntitle)
        assertEquals("", request.tab_id)
        assertEquals("", request.is_general_tab)
        assertEquals("0", request.is_hide)
    }

    @Test
    fun `a new thread hidden from the profile says so`() {
        val request = newThreadRequest(NewThread(52, "测试", "标题", "正文", hiddenFromProfile = true), "昵称", captcha = null)

        assertEquals("1", request.is_hide)
    }

    @Test
    fun `starts a thread and returns where it is`() = runTest {
        val thread = slot<AddThreadRequestData>()
        coEvery { remote.addThread(capture(thread), any()) } returns AddThreadResponseData(tid = "300", pid = "400")

        assertEquals(PostedThread(300, 400), repository.startThread(NewThread(52, "测试", "", "正文"), tbs = "t"))
        assertEquals("正文", thread.captured.content)
    }

    @Test
    fun `no answer to a new thread is told apart, and found among the account's threads`() = runTest {
        coEvery { remote.addThread(any(), any()) } throws IOException("reset")
        val thread = NewThread(52, "测试", "标题", "正文")

        assertFailsWith<PostResultUnknownException> { repository.startThread(thread, tbs = null) }

        own = listOf(OwnThread(301, 52, "别的", 1_700_000_100), OwnThread(300, 52, "标题", 1_700_000_050))
        assertEquals(PostedThread(300, 0), repository.findPosted(thread, since = 1_700_000_000))
        assertNull(repository.findPosted(thread.copy(forumId = 53), since = 1_700_000_000))
        // One posted long before is another thread with the same title
        assertNull(repository.findPosted(thread, since = 1_700_001_000))
    }

    @Test
    fun `a new thread's content declaration goes with it`() = runTest {
        val statement = slot<String>()
        coEvery { remote.addThread(any(), any(), capture(statement)) } returns AddThreadResponseData(tid = "300", pid = "400")

        repository.startThread(NewThread(52, "测试", "", "正文", statement = ThreadStatement.Original), tbs = null)

        assertEquals(ContentStatement.ORIGINAL, statement.captured)
    }
}
