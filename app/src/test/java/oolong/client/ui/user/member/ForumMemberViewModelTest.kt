package oolong.client.ui.user.member

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import oolong.client.arch.LoadStatus
import oolong.client.arch.Page
import oolong.client.data.thread.toUserPost
import oolong.client.data.user.UserPostsPage
import oolong.client.data.user.UserRepository
import oolong.client.model.ForumMember
import oolong.client.navigation.ForumMemberSheetKey
import oolong.client.testing.MainDispatcherRule
import oolong.client.testing.queryClient
import oolong.core.network.protos.PostInfoList
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ForumMemberViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = mockk<UserRepository>()
    private val member = ForumMember(level = 13, levelName = "头衔", score = 11025, levelUpScore = 18000, followedDays = 904, signedDays = 0, threadCount = 1)

    private fun TestScope.createViewModel() =
        ForumMemberViewModel(ForumMemberSheetKey(uid = 7, name = "n", portrait = "p", level = 12, forumId = 52, forumName = "吧名"), repository, queryClient())

    private fun page(vararg ids: Long, hidden: Boolean = false) =
        UserPostsPage(Page(ids.map { PostInfoList(thread_id = it, post_id = it * 10, is_thread = 1).toUserPost { _, _ -> } }), hidden)

    @Test
    fun `loads how the user stands and their threads in the forum`() = runTest {
        coEvery { repository.forumMember("p", 52) } returns member
        coEvery { repository.posts(7, true, 1, 52) } returns page(1, 2)

        val viewModel = createViewModel()
        assertEquals(12, viewModel.state.value.level)
        runCurrent()

        val state = viewModel.state.value
        assertEquals(member, state.member)
        assertEquals(listOf(1L, 2L), state.threads.items.map { it.id })
    }

    @Test
    fun `tells hidden threads from none`() = runTest {
        coEvery { repository.forumMember(any(), any()) } returns member
        coEvery { repository.posts(any(), any(), any(), any()) } returns page(hidden = true)

        val viewModel = createViewModel()
        runCurrent()

        assertTrue(viewModel.state.value.threadsHidden)
    }

    @Test
    fun `a retry loads again what failed`() = runTest {
        coEvery { repository.forumMember(any(), any()) } throws IOException("network") andThen member
        coEvery { repository.posts(any(), any(), any(), any()) } throws IOException("network") andThen page(1)

        val viewModel = createViewModel()
        runCurrent()
        assertIs<LoadStatus.Error>(viewModel.state.value.load)

        viewModel.retry()
        runCurrent()

        assertEquals(member, viewModel.state.value.member)
        assertEquals(1, viewModel.state.value.threads.items.size)
        coVerify(exactly = 2) { repository.forumMember("p", 52) }
    }
}
