package oolong.client.ui.main

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity

/**
 * Connects the main tabs' pager to the pagers inside a tab, as the feeds' is. A drag past their
 * last page moves the main tabs, and let go, its speed goes to the main tabs too: the inner pager,
 * at rest on its last page, would use it up, and a short quick swipe would fall back.
 */
@Composable
internal fun rememberTabsConnection(state: PagerState): NestedScrollConnection {
    val default = PagerDefaults.pageNestedScrollConnection(state, Orientation.Horizontal)
    val fling = PagerDefaults.flingBehavior(state)
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    return remember(state, default, fling, forward) {
        object : NestedScrollConnection by default {
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (state.currentPageOffsetFraction == 0f) return default.onPreFling(available)
                state.scroll { with(fling) { performFling(available.x * forward) } }
                return Velocity(available.x, 0f)
            }
        }
    }
}
