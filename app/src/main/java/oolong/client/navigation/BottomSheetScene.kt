package oolong.client.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.contains
import androidx.navigation3.runtime.get
import androidx.navigation3.runtime.metadata
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import oolong.client.R
import oolong.client.ui.designsystem.SheetDragHandle
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.scrim
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.Radius
import oolong.core.designsystem.theme.SmoothCornerShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shows the top entry in a modal bottom sheet over the pages below, when it asks for one. The sheet
 * leaves through [onBack] when swiped down or dismissed. One that opens halfway goes on to its full
 * height when dragged up.
 */
class BottomSheetSceneStrategy<T : Any>(private val onBack: () -> Unit) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        val entry = entries.last()
        if (BottomSheetKey !in entry.metadata) return null
        return BottomSheetScene(entry = entry, opensHalfway = entry.metadata[BottomSheetKey] == true, previousEntries = entries.dropLast(1), onBack = this@BottomSheetSceneStrategy.onBack)
    }

    companion object {
        /** Whether the sheet opens halfway. */
        object BottomSheetKey : NavMetadataKey<Boolean>

        fun bottomSheet(opensHalfway: Boolean = false): Map<String, Any> = metadata { put(BottomSheetKey, opensHalfway) }
    }
}

/** Whether [scene] is a bottom sheet, which dims the whole window, chrome and all. */
fun isBottomSheet(scene: Scene<*>): Boolean = scene is BottomSheetScene<*>

private class BottomSheetScene<T : Any>(
    private val entry: NavEntry<T>,
    private val opensHalfway: Boolean,
    override val previousEntries: List<NavEntry<T>>,
    private val onBack: () -> Unit,
) : OverlayScene<T> {
    override val key: Any = entry.contentKey
    override val entries = listOf(entry)
    override val overlaidEntries = previousEntries

    /** Completed when the entry leaves the back stack, so the sheet slides away first. */
    private val removed = CompletableDeferred<Unit>()
    private val hidden = CompletableDeferred<Unit>()

    override val content: @Composable () -> Unit = {
        val state = remember { AnchoredDraggableState(SheetValue.Hidden) }
        val density = LocalDensity.current
        val settler = remember(state, density) { SheetSettler(state, density) }
        LaunchedEffect(state) {
            snapshotFlow { state.anchors.size }.first { it > 0 }
            state.animateTo(if (state.anchors.hasPositionFor(SheetValue.Half)) SheetValue.Half else SheetValue.Expanded, Motion.settle())
            // Swiped down or the scrim tapped: leave the page as back would
            snapshotFlow { state.settledValue }.first { it == SheetValue.Hidden }
            if (!removed.isCompleted) onBack()
        }
        // NavDisplay's own handler would pop everything above the page under the sheet
        BackHandler(onBack = onBack)
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(state) {
            removed.await()
            closing = true
            if (state.anchors.size > 0) {
                // The spring creeps the last pixels for long after the sheet has gone from sight,
                // and the sheet covers the page under it, taking its touches, until it is removed
                val gone = state.anchors.positionOf(SheetValue.Hidden) - with(density) { GoneDistance.toPx() }
                launch { state.animateTo(SheetValue.Hidden, Motion.settle()) }
                snapshotFlow { state.offset }.first { it >= gone }
            }
            hidden.complete(Unit)
        }
        // The sheet stops short of the top, below the status bar, so the page under it shows above
        // its corners rather than in slivers beside them at the window's own corners
        val topGap = WindowInsets.statusBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + SheetTopGap
        val scrim = ExtendedTheme.colors.scrim
        val closeLabel = stringResource(R.string.btn_close)
        // Closing, it lets touches through to the page under it, which can be used at once
        BoxWithConstraints(modifier = Modifier.fillMaxSize().then(PassThroughElement(closing))) {
            val fullHeight = constraints.maxHeight.toFloat()
            val sheetHeight = maxHeight - topGap
            // Dims the page as far as the sheet is up; a tap on it closes the sheet
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (closing) {
                            Modifier
                        } else {
                            Modifier.pointerInput(state) {
                                detectTapGestures { if (state.targetValue != SheetValue.Hidden) onBack() }
                            }
                        },
                    )
                    .semantics {
                        contentDescription = closeLabel
                        onClick {
                            onBack()
                            true
                        }
                    },
            ) {
                val offset = state.offset
                // As dark halfway as in full
                val open = state.anchors.positionOf(if (state.anchors.hasPositionFor(SheetValue.Half)) SheetValue.Half else SheetValue.Expanded)
                if (offset.isNaN() || open.isNaN()) return@Canvas
                val shown = ((fullHeight - offset) / (fullHeight - open)).coerceIn(0f, 1f)
                drawRect(scrim, alpha = shown)
            }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = MaxSheetWidth)
                    .fillMaxWidth()
                    .heightIn(max = sheetHeight)
                    .offset { IntOffset(0, state.offset.takeUnless { it.isNaN() }?.roundToInt() ?: constraints.maxHeight) }
                    .onSizeChanged { size ->
                        state.updateAnchors(
                            DraggableAnchors {
                                SheetValue.Hidden at fullHeight
                                // Worth stopping at only with the page still showing over it
                                val half = fullHeight * HalfwayFraction
                                if (opensHalfway && size.height > half && fullHeight >= with(density) { HalfwayMinHeight.toPx() }) {
                                    SheetValue.Half at fullHeight - half
                                }
                                SheetValue.Expanded at max(0f, fullHeight - size.height)
                            },
                            // Opening, closing or open, it stays on its way there
                            newTarget = state.targetValue,
                        )
                    }
                    .nestedScroll(settler)
                    .anchoredDraggable(
                        state = state,
                        orientation = Orientation.Vertical,
                        enabled = state.settledValue != SheetValue.Hidden || state.targetValue != SheetValue.Hidden,
                        // Settling, it lets a touch go to the list inside first, as at rest
                        startDragImmediately = false,
                        flingBehavior = AnchoredDraggableDefaults.flingBehavior(
                            state,
                            positionalThreshold = { with(density) { PositionalThreshold.toPx() } },
                            animationSpec = Motion.settle(),
                        ),
                    )
                    .background(ExtendedTheme.colors.sheet, SmoothCornerShape(Radius.xl, bottom = false)),
            ) {
                // The handle says the sheet can be dragged down to close
                SheetDragHandle(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 8.dp),
                    height = 5.dp,
                    color = ExtendedTheme.colors.text.copy(alpha = 0.18f),
                )
                entry.Content()
            }
        }
    }

    override suspend fun onRemove() {
        removed.complete(Unit)
        withTimeoutOrNull(HIDE_TIMEOUT_MILLIS) { hidden.await() }
    }

    private companion object {
        const val HIDE_TIMEOUT_MILLIS = 1_000L
        val SheetTopGap = 8.dp

        /** How near the bottom a closing sheet counts as gone. */
        val GoneDistance = 2.dp
        val MaxSheetWidth = 640.dp

        const val HalfwayFraction = 0.64f

        /** A window lower than this has a sheet open in full at once. */
        val HalfwayMinHeight = 560.dp
    }
}

private enum class SheetValue { Hidden, Half, Expanded }

/** How far down a let-go sheet must have been dragged to close, and how fast a flick closes it. */
private val PositionalThreshold = 56.dp
private val VelocityThreshold = 125.dp

/**
 * Hands a list's scrolling inside the sheet on to the sheet: up, a sheet dragged down part way goes
 * back up before the list scrolls; down, what the list can't scroll drags the sheet. A fling
 * settles the sheet only when it is between its places: settling one at rest runs an animation
 * all the same, and while it runs the sheet would take the next touch from the list.
 */
private class SheetSettler(
    private val state: AnchoredDraggableState<SheetValue>,
    private val density: Density,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0 && source == NestedScrollSource.UserInput) Offset(0f, state.dispatchRawDelta(available.y)) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput) Offset(0f, state.dispatchRawDelta(available.y)) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (available.y < 0 && !atRest()) {
            settle(available.y)
            return available
        }
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (atRest()) return Velocity.Zero
        settle(available.y)
        return available
    }

    private fun atRest(): Boolean {
        val offset = state.offset
        return offset.isNaN() || state.anchors.closestAnchor(offset)?.let { abs(state.anchors.positionOf(it) - offset) < 0.5f } == true
    }

    private suspend fun settle(velocity: Float) {
        val offset = state.offset
        // The places next to where it was let go, and how far it was dragged from where it last rested
        val higher = state.anchors.closestAnchor(offset, searchUpwards = false) ?: SheetValue.Expanded
        val lower = state.anchors.closestAnchor(offset, searchUpwards = true) ?: SheetValue.Hidden
        val dragged = offset - state.anchors.positionOf(state.settledValue)
        val target = with(density) {
            when {
                velocity > VelocityThreshold.toPx() -> lower
                velocity < -VelocityThreshold.toPx() -> higher
                dragged > PositionalThreshold.toPx() -> lower
                dragged < 0 && dragged > -PositionalThreshold.toPx() -> lower
                else -> higher
            }
        }
        state.animateTo(target, Motion.settle())
    }
}

/** Lets the pages beside the sheet take touches too while [enabled]. */
private data class PassThroughElement(val enabled: Boolean) : ModifierNodeElement<PassThroughNode>() {
    override fun create() = PassThroughNode(enabled)

    override fun update(node: PassThroughNode) {
        node.enabled = enabled
    }
}

private class PassThroughNode(var enabled: Boolean) :
    Modifier.Node(),
    PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit

    override fun onCancelPointerInput() = Unit

    override fun sharePointerInputWithSiblings(): Boolean = enabled
}
