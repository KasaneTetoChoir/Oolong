package oolong.client.diagnostics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StuckLayoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `names the nodes it is asked about by their policy and modifiers`() {
        composeRule.setContent { Box(Modifier.padding(4.dp)) { Box(Modifier.size(8.dp)) } }
        var text: String? = null
        composeRule.runOnUiThread { text = StuckLayout.describe(IllegalStateException("layout state is not idle before measure starts")) { true } }
        val described = text!!
        assertTrue(described.startsWith("Layout nodes not idle: "), described)
        assertTrue("Layout class: androidx.compose.foundation.layout.PaddingElement" in described, described)
        assertTrue("Layout class: androidx.compose.foundation.layout.SizeElement" in described, described)
        assertTrue(" policy\n" in described, described)
    }

    @Test
    fun `finds nothing stuck in a settled layout, and leaves other errors alone`() {
        composeRule.setContent { Box(Modifier.size(8.dp)) }
        var settled: String? = null
        var other: String? = "unset"
        composeRule.runOnUiThread {
            settled = StuckLayout.describe(IllegalStateException("layout state is not idle before measure starts"))
            other = StuckLayout.describe(IllegalStateException("something else"))
        }
        assertEquals("Layout nodes not idle: 0\n", settled)
        assertNull(other)
    }
}
