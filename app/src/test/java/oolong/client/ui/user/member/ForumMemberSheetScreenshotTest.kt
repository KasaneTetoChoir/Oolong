package oolong.client.ui.user.member

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.collections.immutable.persistentListOf
import oolong.client.arch.LoadStatus
import oolong.client.arch.PagerState
import oolong.client.data.settings.Appearance
import oolong.client.data.settings.ThemeSettings
import oolong.client.model.Agree
import oolong.client.model.ForumMember
import oolong.client.model.ForumSummary
import oolong.client.model.ThreadSummary
import oolong.client.model.User
import oolong.client.testing.LegacyAppRule
import oolong.client.testing.captureScreenshot
import oolong.client.testing.captureScreenshotPaused
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.ThemeUtil
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+w393dp-h600dp-xxhdpi")
class ForumMemberSheetScreenshotTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetTheme() {
        ThemeUtil.updateSettings { ThemeSettings() }
    }

    private fun thread(id: Long, title: String, abstract: String, replies: Int, likes: Long) = ThreadSummary(
        id = id,
        forum = ForumSummary(id = 52, name = "测试", avatar = ""),
        title = title,
        author = User(id = 7, name = "n", nameShow = "", portrait = ""),
        createTime = 1_700_000_000,
        abstract = abstract,
        firstPostId = id * 10,
        replyCount = replies,
        agree = Agree(likes, agreed = false),
    )

    private val member = ForumMember(level = 13, levelName = "本吧头衔", score = 11025, levelUpScore = 18000, followedDays = 904, signedDays = 3, threadCount = 39)

    private val loading = ForumMemberState(name = "用户昵称", portrait = "", forumName = "测试", level = 13)

    private val loaded = loading.copy(
        member = member,
        load = LoadStatus.Idle,
        threads = PagerState(
            items = persistentListOf(thread(1, "帖子标题", "帖子的摘要", 86, 214), thread(2, "", "没有标题的帖子", 0, 0)),
            loaded = true,
        ),
    )

    @Composable
    private fun Sheet(state: ForumMemberState) {
        Box(modifier = Modifier.fillMaxSize().background(ExtendedTheme.colors.sheet)) {
            ForumMemberContent(state, onClose = {}, onOpenUser = {}, onOpenThread = {}, onLoadMore = {}, onRetry = {})
        }
    }

    @Test
    fun loaded() = captureScreenshot { Sheet(loaded) }

    @Test
    fun loadedDark() {
        ThemeUtil.updateSettings { ThemeSettings(appearance = Appearance.Dark, darkTheme = ThemeUtil.THEME_AMOLED_DARK) }
        captureScreenshot { Sheet(loaded) }
    }

    @Test
    fun loading() = composeRule.captureScreenshotPaused { Sheet(loading) }

    @Test
    fun hiddenAndNotFollowing() = captureScreenshot {
        Sheet(loaded.copy(member = member.copy(level = 5, followedDays = null, signedDays = 0), threads = PagerState(loaded = true), threadsHidden = true))
    }
}
