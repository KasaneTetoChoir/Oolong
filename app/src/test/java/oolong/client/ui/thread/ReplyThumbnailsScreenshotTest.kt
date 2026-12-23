package oolong.client.ui.thread

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import oolong.client.model.PostContent
import oolong.client.model.SubPost
import oolong.client.model.TextSpan
import oolong.client.model.User
import oolong.client.testing.LegacyAppRule
import oolong.client.testing.captureScreenshotPaused
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures in the replies of a floor, in both styles: one, one after a long text, and five. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+w393dp-h851dp-xxhdpi")
class ReplyThumbnailsScreenshotTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    @get:Rule
    val composeRule = createComposeRule()

    private val settings get() = Settings.of(ApplicationProvider.getApplicationContext())

    @Before
    fun colourPictures() {
        val colours = listOf(0xFF8FC1E8, 0xFFF0C9A0, 0xFF4B7BD1, 0xFFE9B7B2, 0xFF4D7C6A)
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(ApplicationProvider.getApplicationContext<android.content.Context>()).components {
                add(
                    Interceptor { chain ->
                        val index = chain.request.data.toString().substringAfter("pic").substringBefore(".").toIntOrNull()
                        val bitmap = Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(index?.let { colours[it % colours.size].toInt() } ?: Color.LTGRAY)
                        SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY_CACHE)
                    }
                )
            }.build()
        )
    }

    @After
    fun resetStyle() {
        settings[SettingKeys.SubPostStyle] = SubPostStyle.Timeline.name
    }

    private fun reply(id: Long, text: String, pictures: Int) = SubPost(
        id = id,
        author = User(id, "user$id", "用户 $id", ""),
        content = (
            listOf(PostContent.Text(persistentListOf(TextSpan.Plain(text)))) + (0 until pictures).map {
                val url = "https://x/pic${(id + it) % 5}.jpg"
                PostContent.Image("$id-$it", persistentListOf(url), url, 30, 20, showOriginButton = false, originSize = 0)
            }
            ).toImmutableList(),
        time = 1_700_000_000,
    )

    private val state = ThreadPreviewData.loaded.let { loaded ->
        val post = ThreadPreviewData.post(3).copy(
            subPosts = persistentListOf(
                reply(1, "我这边拍到的是这样\n", 1),
                reply(2, "这段回复写得很长，".repeat(9), 5),
                reply(3, "换完屏幕对比一下，左边是原来的", 3),
                reply(4, "没有图片的长回复，".repeat(9), 0),
            ),
            subPostCount = 12,
        )
        loaded.copy(posts = loaded.posts.copy(items = persistentListOf(PostItem(post))))
    }

    @Test
    fun timeline() {
        composeRule.captureScreenshotPaused { ThreadScreen(state = state, onEvent = {}) }
    }

    @Test
    fun classic() {
        settings[SettingKeys.SubPostStyle] = SubPostStyle.Classic.name
        composeRule.captureScreenshotPaused { ThreadScreen(state = state, onEvent = {}) }
    }

    @Test
    @Config(qualifiers = "+w320dp-h851dp-xxhdpi", fontScale = 1.6f)
    fun classicNarrowLargeText() {
        settings[SettingKeys.SubPostStyle] = SubPostStyle.Classic.name
        composeRule.captureScreenshotPaused { ThreadScreen(state = state, onEvent = {}) }
    }
}
