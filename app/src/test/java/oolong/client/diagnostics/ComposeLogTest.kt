package oolong.client.diagnostics

import org.junit.Test
import kotlin.test.assertEquals

class ComposeLogTest {
    @Test
    fun `splits the log into entries by their time`() {
        val log = """
            --------- beginning of main
            12-07 15:04:05.123  1234  1234 E ComposeInternal: Error was captured in composition.
            12-07 15:04:05.123  1234  1234 E ComposeInternal: java.lang.IllegalStateException: boom
            12-07 15:04:05.123  1234  1234 E ComposeInternal: 	at a.b(SourceFile:1)
            12-07 15:04:06.500  1234  1234 E ComposeInternal: Error was captured in composition.
            12-07 15:04:06.500  1234  1234 E ComposeInternal: java.lang.Error
        """.trimIndent()
        val entries = ComposeLog.parse(log)
        assertEquals(listOf("12-07 15:04:05.123", "12-07 15:04:06.500"), entries.map { it.time })
        assertEquals(
            listOf("Error was captured in composition.", "java.lang.IllegalStateException: boom", "\tat a.b(SourceFile:1)"),
            entries[0].lines,
        )
    }

    @Test
    fun `reads nothing from a log without its tag`() {
        assertEquals(0, ComposeLog.parse("12-07 15:04:05.123  1234  1234 E Other: x\n").size)
    }
}
