package oolong.client.ui.forum

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import oolong.client.data.settings.Appearance
import oolong.client.data.settings.ThemeSettings
import oolong.client.model.ForumTab
import oolong.client.testing.LegacyAppRule
import oolong.client.testing.ScreenshotFrame
import oolong.client.testing.captureScreenshot
import oolong.client.testing.captureScreenshotPaused
import oolong.client.ui.components.LocalReadThreads
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.ThemeUtil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+w393dp-h851dp-xxhdpi")
class ForumScreenScreenshotTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loaded() {
        captureScreenshot { ForumScreen(state = ForumPreviewData.loaded, onEvent = {}) }
    }

    /** A thread read before, one read before with replies since, and a pinned one. */
    @Test
    fun readBefore() {
        val items = ForumPreviewData.loaded.list(ForumTab.Latest).items
        val (pinned, listed) = items.partition { it.pinned }
        val read = mutableStateOf(
            (pinned.take(1) + listed.take(1)).associate { it.thread.id to it.thread.replyCount } +
                (listed[1].thread.id to listed[1].thread.replyCount - 2),
        )
        captureScreenshot {
            CompositionLocalProvider(LocalReadThreads provides read) { ForumScreen(state = ForumPreviewData.loaded, onEvent = {}) }
        }
    }

    @Test
    fun goodClasses() {
        captureScreenshot { ForumScreen(state = ForumPreviewData.goodClasses, onEvent = {}) }
    }

    @Test
    fun notFollowed() {
        captureScreenshot { ForumScreen(state = ForumPreviewData.notFollowed, onEvent = {}) }
    }

    /** The forum's picture, light at its top, which the bar's buttons have to stay clear of. */
    @Test
    fun picture() = capturePicture()

    @Test
    fun pictureDark() {
        ThemeUtil.updateSettings { ThemeSettings(appearance = Appearance.Dark) }
        try {
            capturePicture()
        } finally {
            ThemeUtil.updateSettings { ThemeSettings() }
        }
    }

    private fun capturePicture() {
        val context = RuntimeEnvironment.getApplication()
        val head = Bitmap.createBitmap(300, 150, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 300f, 0f, Color.WHITE, Color.rgb(20, 120, 130), Shader.TileMode.CLAMP) })
        }
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(context)
                .components { add(Interceptor { chain -> SuccessResult(head.asImage(), chain.request, DataSource.MEMORY_CACHE) }) }
                .build()
        )
        composeRule.setContent {
            ScreenshotFrame {
                // As the app's own surface has it
                CompositionLocalProvider(LocalContentColor provides ExtendedTheme.colors.text) {
                    ForumScreen(state = ForumPreviewData.picture, onEvent = {})
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /** Held part way up: the avatar and name on their way into the bar, the rest sliding under it. */
    @Test
    fun collapsing() {
        composeRule.setContent { ScreenshotFrame { ForumScreen(state = ForumPreviewData.long, onEvent = {}) } }
        composeRule.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, -viewConfiguration.touchSlop - 1f))
            moveBy(Offset(0f, -40.dp.toPx()))
        }
        composeRule.onRoot().captureRoboImage()
    }

    /** Collapsed: the avatar and name are the bar's title. */
    @Test
    fun collapsed() {
        composeRule.setContent { ScreenshotFrame { ForumScreen(state = ForumPreviewData.long, onEvent = {}) } }
        composeRule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top + 1f, durationMillis = 1_000) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun loading() {
        composeRule.captureScreenshotPaused { ForumScreen(state = ForumPreviewData.loading, onEvent = {}) }
    }

    @Test
    fun error() {
        captureScreenshot { ForumScreen(state = ForumPreviewData.error, onEvent = {}) }
    }
}
