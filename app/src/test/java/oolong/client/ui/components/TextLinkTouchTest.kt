package oolong.client.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import oolong.client.testing.LegacyAppRule
import oolong.client.testing.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+w393dp-h851dp-xxhdpi")
class TextLinkTouchTest {
    @get:Rule
    val legacyApp = LegacyAppRule()

    @get:Rule
    val composeRule = createComposeRule()

    /** Tapping a character opens the link it is in, and only that one: the words around are the text's own. */
    @Test
    fun `only a link's own words open it`() {
        val before = "这是链接前面的一段普通文字，它自己就占了不止一行的"
        val link = "这是一个很长的会换到下一行去的链接名"
        val after = "后面还有一段普通文字，也不止一行，点它不该打开链接"
        var opened = 0
        var tapped = 0
        lateinit var layout: TextLayoutResult
        val links = TextLinkActions(openUrl = { opened++ }, openUser = {}, openTopic = {})
        composeRule.setContent {
            ScreenshotFrame {
                Box(Modifier.width(240.dp).clickable { tapped++ }) {
                    PbContentText(
                        text = buildAnnotatedString {
                            append(before)
                            withLink(links.url("https://example.com")) { append(link) }
                            append(after)
                        },
                        fontSize = 15.sp,
                        onTextLayout = { layout = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val inLink = before.length until before.length + link.length
        val wrong = (0 until (before + link + after).length).filter { index ->
            val box = layout.getBoundingBox(index)
            opened = 0
            tapped = 0
            composeRule.onRoot().performTouchInput {
                down(Offset(box.center.x, box.center.y))
                up()
                advanceEventTime(1_000)
            }
            composeRule.waitForIdle()
            (opened == 1) != (index in inLink) || (tapped == 1) == (index in inLink)
        }
        assertEquals(emptyList(), wrong.map { "$it ${(before + link + after)[it]} line ${layout.getLineForOffset(it)}" }, "link at $inLink")
    }
}
