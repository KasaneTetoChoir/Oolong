package oolong.client.ui.photoview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import coil3.memory.MemoryCache
import com.github.panpf.zoomimage.CoilZoomAsyncImage
import com.github.panpf.zoomimage.rememberCoilZoomState
import com.github.panpf.zoomimage.zoom.GestureType
import oolong.client.ui.designsystem.ContextMenuPreview

/**
 * A look at a picture held up by a long press, over its menu: whole where it fits, and a tall one
 * as wide as the preview, from its top. The finger still down reads a tall one by sliding up, all
 * of it within the finger's reach however tall it is; let go, it stays there and is dragged as
 * anything that scrolls.
 */
@Stable
class PhotoPeek internal constructor(
    private val pressedAt: Offset,
    density: Density,
) {
    private val slop = with(density) { Slop.toPx() }
    private val reach = (pressedAt.y - with(density) { TopMargin.toPx() })
        .coerceIn(with(density) { LeastReach.toPx() }, with(density) { MostReach.toPx() })

    /** Whether the picture is taller than the preview, so there is more of it to slide to. */
    var isTall by mutableStateOf(false)
        internal set

    /** How far down the picture the finger holding it up has slid, 0 to 1; negative once let go. */
    internal var slid by mutableFloatStateOf(0f)
        private set

    /** The finger holding the picture up is at [position] in the window. */
    fun fingerAt(position: Offset) {
        slid = ((pressedAt.y - slop - position.y) / reach).coerceIn(0f, 1f)
    }

    fun fingerLifted() {
        slid = -1f
    }

    private companion object {
        val Slop = 12.dp

        /** How far up the finger slides from the top of a picture to its end. */
        val MostReach = 280.dp
        val LeastReach = 96.dp

        /** Kept clear of the top of the window, where a finger hardly goes. */
        val TopMargin = 64.dp
    }
}

/**
 * The preview [peek] shows of the picture at [url], out of its thumbnail at [from] in the window,
 * which showed [thumbnail]. Tapped, [onOpen] is told where the preview is in the window and how
 * much of the picture is above what it shows, for the viewer to carry on from there.
 */
internal fun photoPreview(
    peek: PhotoPeek,
    url: String,
    from: Rect,
    aspect: Float,
    thumbnail: MemoryCache.Key?,
    onOpen: (from: Rect, share: Float) -> Unit,
) = ContextMenuPreview(from = from, onClick = {}, aspect = aspect) {
    PhotoPeekContent(peek, url, thumbnail, onOpen)
}

@Composable
private fun PhotoPeekContent(peek: PhotoPeek, url: String, thumbnail: MemoryCache.Key?, onOpen: (Rect, Float) -> Unit) {
    val context = LocalContext.current
    val zoomState = rememberCoilZoomState()
    val zoomable = zoomState.zoomable
    LaunchedEffect(zoomable) {
        zoomable.setReadMode(ReadWhateverTall)
        zoomable.setKeepTransformWhenSameAspectRatioContentSizeChanged(true)
        // A preview is looked over, not zoomed: that is for the viewer
        zoomable.setDisabledGestureTypes(
            GestureType.TWO_FINGER_SCALE or GestureType.ONE_FINGER_SCALE or GestureType.DOUBLE_TAP_SCALE or
                GestureType.MOUSE_WHEEL_SCALE or GestureType.KEYBOARD_SCALE,
        )
    }
    LaunchedEffect(zoomable, peek) {
        snapshotFlow { zoomable.overflow > 1f }.collect { peek.isTall = it }
    }
    LaunchedEffect(zoomable, peek) {
        // With the picture's height too: the finger may have slid before the picture was in
        snapshotFlow { peek.slid to zoomable.contentDisplayRectF.height }.collect { (slid, height) ->
            if (slid >= 0f && height > 0f) zoomable.readFrom(slid * zoomable.overflow / height)
        }
    }
    val place = remember { arrayOf(Rect.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onGloballyPositioned { place[0] = Rect(it.positionInWindow(), it.size.toSize()) }
            .drawWithContent {
                drawContent()
                // How far down a tall picture this is
                val overflow = zoomable.overflow
                val height = zoomable.contentDisplayRectF.height
                if (overflow <= 1f || height <= 0f) return@drawWithContent
                val margin = BarMargin.toPx()
                val track = size.height - 2 * margin
                val thumb = (track * size.height / height).coerceAtLeast(BarLeast.toPx())
                val at = (-zoomable.contentDisplayRectF.top / overflow).coerceIn(0f, 1f)
                val bar = Size(BarWidth.toPx(), thumb)
                val topLeft = Offset(size.width - BarInset.toPx() - bar.width, margin + (track - thumb) * at)
                val corner = CornerRadius(bar.width / 2)
                // Seen on white pictures as on dark ones
                drawRoundRect(Color.Black.copy(alpha = 0.25f), topLeft - Offset(1f, 1f), Size(bar.width + 2f, bar.height + 2f), corner)
                drawRoundRect(Color.White.copy(alpha = 0.85f), topLeft, bar, corner)
            },
    ) {
        CoilZoomAsyncImage(
            model = remember(url) { request(context, url, thumbnail) },
            contentDescription = null,
            zoomState = zoomState,
            onTap = { onOpen(place[0], zoomable.readShare) },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private val BarMargin = 14.dp
private val BarInset = 5.dp
private val BarWidth = 3.dp
private val BarLeast = 24.dp
