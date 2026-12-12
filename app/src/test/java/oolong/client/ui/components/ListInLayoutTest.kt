package oolong.client.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ListInLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun followsTheListInAndOutOfTheLayout() {
        val inLayout = ListInLayout()
        var shown by mutableStateOf(true)
        compose.setContent {
            if (shown) LazyColumn(Modifier.listInLayout(inLayout)) { item { Box(Modifier.height(10.dp)) } }
        }
        compose.waitForIdle()
        assertTrue(inLayout.value)
        shown = false
        compose.waitForIdle()
        assertFalse(inLayout.value)
    }

    @Test
    fun keepsTheTopThroughARefreshOnlyOnceTheListIsBack() {
        val inLayout = ListInLayout()
        val state = LazyListState(firstVisibleItemIndex = 0)
        var refreshing by mutableStateOf(false)
        var shown by mutableStateOf(true)
        var list by mutableStateOf((10 until 100).toList())
        compose.setContent {
            KeepTopThroughRefresh(state, refreshing, inLayout)
            if (shown) {
                LazyColumn(Modifier.height(100.dp).listInLayout(inLayout), state = state) {
                    items(list, key = { it }) { Box(Modifier.height(20.dp)) }
                }
            }
        }
        compose.waitForIdle()
        // A refresh begun at the top, then the page set aside
        refreshing = true
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        // New items arrive in front while the list is out of the layout
        list = (0 until 100).toList()
        refreshing = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex)
    }
}
