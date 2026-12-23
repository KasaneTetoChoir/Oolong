package oolong.client.ui.newthread

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import oolong.client.data.draft.DraftRepository
import oolong.client.data.post.NewThread
import oolong.client.data.post.PostRepository
import oolong.client.data.post.PostResultUnknownException
import oolong.client.data.post.PostedThread
import oolong.client.data.post.ThreadStatement
import oolong.client.testing.MainDispatcherRule
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

class NewThreadViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = mockk<PostRepository>()
    private val drafts = mockk<DraftRepository>(relaxed = true)
    private val thread = NewThread(52, "测试", "标题", "正文")

    @Test
    fun `a thread that got no answer but went through is opened, not sent again`() = runTest {
        coEvery { repository.startThread(thread, null, null) } throws PostResultUnknownException(IOException())
        coEvery { repository.findPosted(thread, any()) } returns PostedThread(300, 0)
        val viewModel = NewThreadViewModel(repository, drafts).apply { setText(0, "正文") }

        viewModel.send(thread.copy(content = ""), tbs = null)
        runCurrent()

        assertEquals(PostedThread(300, 0), viewModel.posted.first())
        coVerify(exactly = 1) { repository.startThread(any(), any(), any()) }
        assertEquals(null, viewModel.state.value.error)
    }

    @Test
    fun `a thread that got no answer and is not found may be sent again`() = runTest {
        coEvery { repository.startThread(thread, null, null) } throws PostResultUnknownException(IOException())
        coEvery { repository.findPosted(thread, any()) } returns null
        val viewModel = NewThreadViewModel(repository, drafts).apply { setText(0, "正文") }

        viewModel.send(thread.copy(content = ""), tbs = null)
        runCurrent()

        assertEquals(NewThreadError.Unknown, viewModel.state.value.error)
        assertEquals(false, viewModel.state.value.busy)
        coVerify(exactly = 1) { repository.startThread(any(), any(), any()) }
    }

    @Test
    fun `pictures go up at their original size when that is chosen`() = runTest {
        coEvery { repository.uploadPictures(any(), any(), any()) } returns listOf("#(pic,1,2,3)")
        coEvery { repository.startThread(any(), null, null) } returns PostedThread(301, 0)
        val viewModel = NewThreadViewModel(repository, drafts)
        viewModel.addImages(listOf("content://picture"))
        viewModel.setOriginalImages(true)

        viewModel.send(thread, tbs = null)
        runCurrent()

        coVerify(exactly = 1) { repository.uploadPictures("测试", listOf("content://picture"), original = true) }
    }

    @Test
    fun `placed pictures go where they stand and the rest after the text`() = runTest {
        coEvery { repository.uploadPictures(any(), any(), any()) } returns listOf("#(pic,2,1,1)", "#(pic,1,1,1)")
        val sent = slot<NewThread>()
        coEvery { repository.startThread(capture(sent), null, null) } returns PostedThread(302, 0)
        val viewModel = NewThreadViewModel(repository, drafts)
        viewModel.setText(0, "上下")
        viewModel.addImages(listOf("content://a", "content://b"))
        viewModel.placeImage(pictureId = 2, blockId = 0, offset = 1)

        viewModel.send(thread.copy(content = ""), tbs = null)
        runCurrent()

        coVerify(exactly = 1) { repository.uploadPictures("测试", listOf("content://b", "content://a"), original = false) }
        assertEquals("上\n#(pic,2,1,1)\n下\n#(pic,1,1,1)", sent.captured.content)
    }

    @Test
    fun `the chosen content declaration goes with the thread`() = runTest {
        val sent = slot<NewThread>()
        coEvery { repository.startThread(capture(sent), null, null) } returns PostedThread(303, 0)
        val viewModel = NewThreadViewModel(repository, drafts).apply { setText(0, "正文") }

        viewModel.send(thread.copy(content = "", statement = ThreadStatement.AiGenerated), tbs = null)
        runCurrent()

        assertEquals(ThreadStatement.AiGenerated, sent.captured.statement)
    }

    @Test
    fun `a thread that went through takes its draft with it`() = runTest {
        coEvery { repository.startThread(thread, null, null) } returns PostedThread(300, 0)
        val viewModel = NewThreadViewModel(repository, drafts).apply { setText(0, "正文") }
        viewModel.draftKey("42/thread/草稿")

        viewModel.send(thread.copy(content = ""), tbs = null)
        runCurrent()

        assertEquals(PostedThread(300, 0), viewModel.posted.first())
        verify(exactly = 1) { drafts.deleteLater("42/thread/草稿") }
    }
}
