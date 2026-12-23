package oolong.client.ui.thread

import androidx.test.core.app.ApplicationProvider
import kotlinx.collections.immutable.persistentListOf
import oolong.client.model.Agree
import oolong.client.model.Post
import oolong.client.model.PostContent
import oolong.client.model.SubPost
import oolong.client.model.TextSpan
import oolong.client.model.User
import oolong.client.testing.LegacyAppRule
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ReplyPicturesTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    private val author = User(id = 2, name = "", nameShow = "", portrait = "")

    private fun image(id: String) = PostContent.Image(
        id = id, urls = persistentListOf("https://x/$id.jpg"), originUrl = "https://x/$id.jpg",
        width = 1, height = 1, showOriginButton = false, originSize = 0,
    )

    @Test
    fun `a reply's picture opens among the others of the reply`() {
        val (first, second) = image("a") to image("b")
        val text = PostContent.Text(persistentListOf(TextSpan.Plain("图")))
        val reply = SubPost(id = 5, author = author, content = persistentListOf(text, first, second), time = 0)
        val post = Post(
            id = 9, floor = 3, title = "", time = 0, author = author, content = persistentListOf(),
            agree = Agree(0, agreed = false), subPosts = persistentListOf(reply), subPostCount = 1,
        )

        val data = replyPhotoViewData(ApplicationProvider.getApplicationContext(), post, reply, second)

        assertEquals(listOf("a", "b"), data.picItems.map { it.picId })
        assertEquals(listOf(1, 2), data.picItems.map { it.picIndex })
        assertEquals(1, data.index)
        assertEquals(setOf<Long?>(9), data.picItems.map { it.postId }.toSet())
    }
}
