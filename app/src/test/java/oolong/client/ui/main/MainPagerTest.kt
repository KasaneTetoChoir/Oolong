package oolong.client.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import oolong.client.testing.LegacyAppRule
import oolong.client.testing.ScreenshotFrame
import oolong.client.ui.designsystem.LazyLoadHorizontalPager
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The main tabs, the middle one with tabs of its own, as the feeds have. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+w393dp-h851dp-xxhdpi")
class MainPagerTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var tabs: PagerState
    private lateinit var feeds: PagerState

    private fun show(feed: Int) {
        composeRule.setContent {
            ScreenshotFrame {
                tabs = rememberPagerState(initialPage = 1) { 3 }
                feeds = rememberPagerState(initialPage = feed) { 3 }
                LazyLoadHorizontalPager(tabs, Modifier.fillMaxSize(), pageNestedScrollConnection = rememberTabsConnection(tabs)) { page ->
                    if (page == 1) LazyLoadHorizontalPager(feeds, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) } else Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** Drags across [share] of the width, over [millis], and lets go; then where both pagers rest. */
    private fun swipe(share: Float, millis: Long = 100): Pair<Int, Int> {
        composeRule.onRoot().performTouchInput {
            val from = Offset(if (share > 0) width * 0.2f else width * 0.8f, centerY)
            down(from)
            for (step in 1..10) moveTo(from + Offset(width * share * step / 10, 0f), delayMillis = millis / 10)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(0f, tabs.currentPageOffsetFraction)
        assertEquals(0f, feeds.currentPageOffsetFraction)
        return tabs.currentPage to feeds.currentPage
    }

    @Test
    fun `a short quick swipe past the first feed opens the tab before`() {
        show(feed = 0)
        assertEquals(0 to 0, swipe(0.25f))
    }

    @Test
    fun `a short quick swipe past the last feed opens the tab after`() {
        show(feed = 2)
        assertEquals(2 to 2, swipe(-0.25f))
    }

    @Test
    fun `a short slow swipe past the last feed goes back`() {
        show(feed = 2)
        assertEquals(1 to 2, swipe(-0.25f, millis = 1_500))
    }

    @Test
    fun `a swipe between feeds stays in their tab`() {
        show(feed = 1)
        assertEquals(1 to 0, swipe(0.25f))
    }
}
