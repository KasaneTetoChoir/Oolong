package oolong.client.ui.newthread

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.drop
import oolong.client.R
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.Reveal
import oolong.client.ui.designsystem.clickMenu
import oolong.client.ui.designsystem.rememberHaptics
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.reply.ReplyEditor
import oolong.client.ui.reply.ReplyEditorState
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.LocalReduceMotion
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.PressFeedback
import kotlin.math.roundToInt

/**
 * The fields of the body's text blocks, kept across changes to the body, and which of them had
 * the cursor last, where emoticons and pictures go.
 */
@Stable
class BodyEditors {
    private val states = HashMap<Long, ReplyEditorState>()

    /** The text block that had the cursor last; null before any had it. */
    var lastFocused by mutableStateOf<Long?>(null)

    fun of(block: BodyBlock.Text): ReplyEditorState = states.getOrPut(block.id) { ReplyEditorState().apply { setText(block.text) } }

    /** The field with the cursor, or the one that had it last, or the first. */
    fun current(body: ThreadBody): ReplyEditorState? {
        val id = lastFocused?.takeIf { id -> body.blocks.any { it.id == id } } ?: body.blocks.first().id
        return (body.blocks.firstOrNull { it.id == id } as? BodyBlock.Text)?.let(::of)
    }

    /** Fields shown text the body changed under them, as when two blocks joined; and the cursor put at [cursor]. */
    fun follow(body: ThreadBody, cursor: BodyCursor?) {
        val present = body.blocks.mapTo(HashSet()) { it.id }
        states.keys.retainAll(present)
        body.blocks.forEach { block ->
            if (block is BodyBlock.Text) {
                val state = states[block.id]
                if (state != null && state.text != block.text) state.setText(block.text)
            }
        }
        if (cursor != null) {
            lastFocused = cursor.blockId
            (body.blocks.firstOrNull { it.id == cursor.blockId } as? BodyBlock.Text)?.let { of(it).focusAt(cursor.offset) }
        }
    }

    fun hideKeyboard() = states.values.forEach { it.hideKeyboard() }

    /** The window y of the line [cursor] is on, once its field is there. */
    fun lineTop(body: ThreadBody, cursor: BodyCursor): Float? =
        (body.blocks.firstOrNull { it.id == cursor.blockId } as? BodyBlock.Text)?.let { of(it).lineTop(cursor.offset) }
}

/** Where a dragged picture would go if let go now. */
sealed interface DropTarget {
    /** Into text block [blockId] at [offset], whose line starts at [lineTop] in the window. */
    data class Text(val blockId: Long, val offset: Int, val lineTop: Float) : DropTarget

    /** Back among the pictures after the text. */
    data object Grid : DropTarget
}

/** A picture being dragged: which, from where, and where the finger is, in the window. */
@Stable
class PictureDrag {
    var picture by mutableStateOf<BodyPicture?>(null)
        private set

    /** Whether it was taken from the text rather than the grid. */
    var fromText by mutableStateOf(false)
        private set

    var pointer by mutableStateOf(Offset.Zero)
    var target by mutableStateOf<DropTarget?>(null)

    /** The finger let go; the page drops the picture at [target] and then [end]s. */
    var dropRequested by mutableStateOf(false)

    /** Where the picture was when it was lifted, in the window, for the card to rise out of. */
    var source by mutableStateOf(Rect.Zero)
        private set

    val textBounds = mutableStateMapOf<Long, Rect>()
    val pictureBounds = mutableStateMapOf<Long, Rect>()
    var gridBounds by mutableStateOf<Rect?>(null)

    fun start(picture: BodyPicture, fromText: Boolean, source: Rect, at: Offset) {
        this.picture = picture
        this.fromText = fromText
        this.source = source
        pointer = at
        target = null
        dropRequested = false
    }

    fun end() {
        picture = null
        target = null
        dropRequested = false
    }

    /**
     * Where the picture goes from [at]: into the text at the nearest offset, before or after a
     * picture placed there by which half of it the finger is on, or back to the grid.
     */
    fun targetAt(at: Offset, body: ThreadBody, editors: BodyEditors): DropTarget? {
        gridBounds?.let { grid ->
            if (at.y >= grid.top - GridReach && at.y <= grid.bottom + GridReach) return DropTarget.Grid
        }
        val blocks = body.blocks
        fun textTarget(block: BodyBlock.Text, offset: Int): DropTarget? {
            val top = editors.of(block).insertionY(offset) ?: textBounds[block.id]?.top ?: return null
            return DropTarget.Text(block.id, offset, top)
        }
        blocks.forEachIndexed { index, block ->
            when (block) {
                is BodyBlock.Text -> {
                    val bounds = textBounds[block.id] ?: return@forEachIndexed
                    if (at.y in bounds.top..bounds.bottom) {
                        val (offset, top) = editors.of(block).offsetAt(at.x, at.y) ?: (block.text.length to bounds.top)
                        return DropTarget.Text(block.id, offset, top)
                    }
                }
                is BodyBlock.Picture -> {
                    val bounds = pictureBounds[block.id] ?: return@forEachIndexed
                    if (at.y in bounds.top..bounds.bottom) {
                        // Into the end of the text above it, or the start of the text below
                        return if (at.y < bounds.center.y) {
                            (blocks[index - 1] as BodyBlock.Text).let { textTarget(it, it.text.length) }
                        } else {
                            textTarget(blocks[index + 1] as BodyBlock.Text, 0)
                        }
                    }
                }
            }
        }
        // Above the text, its start; below it and above the grid, its end
        val first = blocks.first() as BodyBlock.Text
        val last = blocks.last() as BodyBlock.Text
        val firstTop = textBounds[first.id]?.top
        return if (firstTop != null && at.y < firstTop) textTarget(first, 0) else textTarget(last, last.text.length)
    }

    private companion object {
        const val GridReach = 24f
    }
}

/**
 * The body: text blocks as fields, pictures placed among them at full width. A placed picture
 * opens its space and condenses in; tapping it offers editing, moving it to the end and removing
 * it; holding it lifts it to be dragged elsewhere in the text or back to the grid.
 */
@Composable
fun BodyBlocks(
    body: ThreadBody,
    editors: BodyEditors,
    drag: PictureDrag,
    enabled: Boolean,
    hint: String,
    onText: (blockId: Long, text: String) -> Unit,
    onFocus: (blockId: Long) -> Unit,
    onBackspaceAtStart: (blockId: Long) -> Unit,
    onPictureMenu: (BodyPicture) -> List<ContextMenuItem>,
    onSelect: (Long?) -> Unit,
    onPlaced: (pictureId: Long, bounds: Rect) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        body.blocks.forEachIndexed { index, block ->
            key(block.id) {
                when (block) {
                    is BodyBlock.Text -> {
                        val state = editors.of(block)
                        val currentOnText by rememberUpdatedState(onText)
                        LaunchedEffect(state) {
                            snapshotFlow { state.text }.drop(1).collect { currentOnText(block.id, it) }
                        }
                        val hasPictureBefore = index > 0
                        state.onBackspaceAtStart = if (hasPictureBefore) ({ onBackspaceAtStart(block.id) }) else null
                        ReplyEditor(
                            state = state,
                            // Only the first block says what goes there; the rest are the text after a picture
                            hint = if (index == 0) hint else "",
                            enabled = enabled,
                            onFocus = {
                                editors.lastFocused = block.id
                                onFocus(block.id)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = if (index == 0 && body.blocks.size == 1) 96.dp else 24.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .onGloballyPositioned { drag.textBounds[block.id] = it.boundsInWindow() },
                        )
                    }

                    is BodyBlock.Picture -> PlacedPicture(
                        block = block,
                        selected = body.selected == block.picture.id,
                        dragged = drag.picture?.id == block.picture.id,
                        enabled = enabled,
                        drag = drag,
                        menu = { onPictureMenu(block.picture) },
                        onSelect = onSelect,
                        onPlaced = { bounds ->
                            drag.pictureBounds[block.id] = bounds
                            onPlaced(block.picture.id, bounds)
                        },
                        borderColor = colors.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlacedPicture(
    block: BodyBlock.Picture,
    selected: Boolean,
    dragged: Boolean,
    enabled: Boolean,
    drag: PictureDrag,
    menu: () -> List<ContextMenuItem>,
    onSelect: (Long?) -> Unit,
    onPlaced: (Rect) -> Unit,
    borderColor: androidx.compose.ui.graphics.Color,
) {
    // Shown a frame after it comes, so its space opens and it condenses in rather than appearing
    var shown by remember { mutableStateOf<BodyBlock.Picture?>(null) }
    LaunchedEffect(Unit) { shown = block }
    Reveal(value = shown?.let { block }) { placed ->
        var bounds by remember { mutableStateOf(Rect.Zero) }
        val lifted by animateFloatAsState(if (dragged) 0.35f else 1f, label = "placedPictureLifted")
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .onGloballyPositioned {
                    bounds = it.boundsInWindow()
                    onPlaced(bounds)
                }
                .graphicsLayer { alpha = lifted }
                .clip(Corners.md)
                .then(if (selected) Modifier.border(2.dp, borderColor, Corners.md) else Modifier)
                .pictureDrag(enabled, drag, placed.picture, fromText = true, bounds = { bounds })
                .clickMenu(
                    items = {
                        onSelect(placed.picture.id)
                        menu()
                    },
                    enabled = enabled,
                    indication = PressFeedback.overlay(Corners.md),
                ),
        ) {
            AsyncImage(
                model = placed.picture.uri,
                contentDescription = stringResource(R.string.desc_image),
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MaxPlacedHeight)
                    .background(ExtendedTheme.colors.chip),
            )
        }
    }
}

/** How tall a placed picture shows while writing; taller ones show their top. */
private val MaxPlacedHeight = 520.dp

/** Holding lifts [picture] to be dragged; the drag ends where the finger lets go, through [PictureDrag]. */
@Composable
fun Modifier.pictureDrag(enabled: Boolean, drag: PictureDrag, picture: BodyPicture, fromText: Boolean, bounds: () -> Rect): Modifier {
    if (!enabled) return this
    val haptics = rememberHaptics()
    val latestBounds by rememberUpdatedState(bounds)
    return pointerInput(picture.id, fromText) {
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                val box = latestBounds()
                haptics.threshold(over = true)
                drag.start(picture, fromText, box, box.topLeft + at)
            },
            onDrag = { change, amount ->
                change.consume()
                drag.pointer += amount
            },
            onDragEnd = { drag.dropRequested = true },
            onDragCancel = { drag.end() },
        )
    }
}

/**
 * The lifted picture, a small card under the finger, and where it would land: a bar at the line
 * it would split, or the grid lit. Drawn over the page; [origin] is the page's place in the window.
 */
@Composable
fun DragLayer(drag: PictureDrag, origin: Offset) {
    val picture = drag.picture ?: return
    val colors = ExtendedTheme.colors
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val cardWidth = with(density) { CardWidth.toPx() }
    val cardHeight = with(density) { CardHeight.toPx() }
    // The card rises out of where the picture was and shrinks to its size under the finger
    val rise = remember(picture.id) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(picture.id) { rise.animateTo(1f, Motion.snap()) }
    val target = drag.target
    if (target is DropTarget.Text) {
        val barY = remember { Animatable(target.lineTop) }
        LaunchedEffect(target.lineTop) {
            if (reduceMotion) barY.snapTo(target.lineTop) else barY.animateTo(target.lineTop, Motion.snap())
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(0, (barY.value - origin.y - 2.dp.toPx()).roundToInt()) }
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .height(3.dp)
                .background(colors.accent, RoundedCornerShape(2.dp)),
        )
    }
    val source = drag.source
    val p = rise.value
    val left = lerpF(source.left, drag.pointer.x - cardWidth / 2, p)
    val top = lerpF(source.top, drag.pointer.y - cardHeight * 0.8f, p)
    val width = lerpF(source.width, cardWidth, p)
    val height = lerpF(source.height, cardHeight, p)
    AsyncImage(
        model = picture.uri,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .offset { IntOffset((left - origin.x).roundToInt(), (top - origin.y).roundToInt()) }
            .size(with(density) { width.toDp() }, with(density) { height.toDp() })
            .graphicsLayer { rotationZ = -3f * p }
            .shadow(12.dp * p, Corners.md)
            .clip(Corners.md),
    )
}

private val CardWidth = 120.dp
private val CardHeight = 90.dp

private fun lerpF(start: Float, stop: Float, fraction: Float) = start + (stop - start) * fraction
