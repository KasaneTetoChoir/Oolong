package oolong.client.diagnostics

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.junit4.createComposeRule
import oolong.client.ui.designsystem.MyLazyColumn
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MeasureFailuresTest {
    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun clear() = MeasureFailures.clear()

    @Test
    fun `keeps what a list's measure threw and lets it go on`() {
        val boom = IllegalStateException("boom in an item")
        val thrown = runCatching {
            composeRule.setContent {
                MyLazyColumn {
                    item { Box(Modifier.layout { _, _ -> throw boom }) }
                }
            }
            composeRule.waitForIdle()
        }.exceptionOrNull()
        assertSame(boom, generateSequence(thrown) { it.cause }.firstOrNull { it === boom })
        val note = MeasureFailures.describe()!!
        val lines = note.lines()
        assertEquals("${MeasureFailures.NoteStart} 1", lines[0])
        assertTrue(lines[1].matches(Regex("""  \d+ ms before:""")), lines[1])
        assertEquals("    java.lang.IllegalStateException: boom in an item", lines[2])
        assertTrue(lines.drop(3).filter { it.isNotEmpty() }.all { it.startsWith("    ") }, note)
    }

    @Test
    fun `keeps one exception once and only the last few`() {
        val one = RuntimeException("one")
        MeasureFailures.record(one)
        MeasureFailures.record(one)
        repeat(5) { MeasureFailures.record(RuntimeException("more $it")) }
        val note = MeasureFailures.describe()!!
        assertTrue(note.startsWith("${MeasureFailures.NoteStart} 3\n"), note)
        assertTrue("more 4" in note && "more 2" in note && "RuntimeException: one" !in note, note)
    }

    @Test
    fun `says nothing when nothing was kept`() {
        assertNull(MeasureFailures.describe())
    }

    @Test
    fun `follows the failures with what Compose logged`() {
        MeasureFailures.record(RuntimeException("measured"))
        val logged = ComposeLog.Entry("12-07 15:04:05.123", listOf("Error was captured in composition.", "java.lang.Error: composed", "\tat a.b(SourceFile:1)"))
        val lines = MeasureFailures.describe(listOf(logged))!!.lines()
        assertEquals("${MeasureFailures.NoteStart} 2", lines[0])
        val at = lines.indexOf("  logged by Compose at 12-07 15:04:05.123:")
        assertTrue(at > 1, lines.joinToString("\n"))
        assertEquals(listOf("    Error was captured in composition.", "    java.lang.Error: composed", "    \tat a.b(SourceFile:1)"), lines.subList(at + 1, at + 4))
    }
}
