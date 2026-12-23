package oolong.client.ui.designsystem

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalShouldLoad = compositionLocalOf { true }

@Composable
fun LazyLoad(
    loaded: Boolean,
    onLoad: () -> Unit,
) {
    val shouldLoad = LocalShouldLoad.current
    val curOnLoad by rememberUpdatedState(newValue = onLoad)
    LaunchedEffect(loaded, shouldLoad) {
        if (!loaded && shouldLoad) {
            curOnLoad()
        }
    }
}

@Composable
fun LazyLoad(
    key: Any,
    loaded: Boolean,
    onLoad: () -> Unit,
) {
    val shouldLoad = LocalShouldLoad.current
    val curOnLoad by rememberUpdatedState(newValue = onLoad)
    LaunchedEffect(key, loaded, shouldLoad) {
        if (!loaded && shouldLoad) {
            curOnLoad()
        }
    }
}

@Composable
fun ProvideShouldLoad(
    shouldLoad: Boolean,
    content: @Composable () -> Unit,
) {
    val currentShouldLoad = LocalShouldLoad.current

    val localShouldLoad = remember(currentShouldLoad, shouldLoad) {
        currentShouldLoad && shouldLoad
    }

    CompositionLocalProvider(
        LocalShouldLoad provides localShouldLoad
    ) {
        content()
    }
}

/**
 * A horizontal pager whose pages load only while in view, and keep what they remember while out
 * of it: their scroll stays where it was when the page they are on is left for another and come
 * back to. The pager's own keeping holds on to it only until the page is saved, as on opening a
 * page over it, which drops all but the pages in view.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LazyLoadHorizontalPager(
    state: PagerState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pageSize: PageSize = PageSize.Fill,
    beyondViewportPageCount: Int = PagerDefaults.BeyondViewportPageCount,
    pageSpacing: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    flingBehavior: TargetedFlingBehavior = PagerDefaults.flingBehavior(state = state),
    userScrollEnabled: Boolean = true,
    reverseLayout: Boolean = false,
    key: ((index: Int) -> Any)? = null,
    pageNestedScrollConnection: NestedScrollConnection = PagerDefaults.pageNestedScrollConnection(
        state,
        Orientation.Horizontal
    ),
    pageContent: @Composable PagerScope.(page: Int) -> Unit,
) {
    val pages = rememberSaveableStateHolder()
    HorizontalPager(
        state = state,
        modifier = modifier,
        contentPadding = contentPadding,
        pageSize = pageSize,
        beyondViewportPageCount = beyondViewportPageCount,
        pageSpacing = pageSpacing,
        verticalAlignment = verticalAlignment,
        flingBehavior = flingBehavior,
        userScrollEnabled = userScrollEnabled,
        reverseLayout = reverseLayout,
        key = key,
        pageNestedScrollConnection = pageNestedScrollConnection
    ) {
        ProvideShouldLoad(
            shouldLoad = it == state.currentPage
        ) {
            Box(modifier = Modifier.pagerPageFocus(showing = it == state.currentPage), propagateMinConstraints = true) {
                pages.SaveableStateProvider(key?.invoke(it) ?: it) { pageContent(it) }
            }
        }
    }
}
