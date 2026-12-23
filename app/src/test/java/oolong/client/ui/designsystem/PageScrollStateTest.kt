package oolong.client.ui.designsystem

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two pages of a pager, 100 wide, the first scrolled far under the bar and the second at its top. */
class PageScrollStateTest {
    private val state = PageScrollState()
    private val scrolled = PageScrollState.Source({ 500 }, null, null)
    private val atTop = PageScrollState.Source({ 0 }, null, null)

    private fun edgeAt(swiped: Float): Float? {
        scrolled.start = -swiped
        atTop.start = 100f - swiped
        return state.edge(reveal = 20f)
    }

    @Test
    fun `the edge doesn't change when the page beside loads part way through a swipe`() {
        state.add(scrolled)
        val before = edgeAt(swiped = 60f)
        state.add(atTop)
        assertEquals(before, edgeAt(swiped = 60f))
        assertEquals(1f, before)
    }

    @Test
    fun `the edge eases off as the page under the bar leaves`() {
        state.add(scrolled)
        state.add(atTop)
        val leaving = listOf(70f, 80f, 90f, 100f).map { edgeAt(it)!! }
        assertEquals(1f, leaving.first(), 0.001f)
        assertEquals(0f, leaving.last(), 0.001f)
        assertTrue(leaving.zipWithNext().all { (a, b) -> a > b })
    }
}
