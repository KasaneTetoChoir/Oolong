package oolong.client.ui.photoview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.panpf.zoomimage.compose.zoom.ZoomableState
import com.github.panpf.zoomimage.util.IntSizeCompat
import com.github.panpf.zoomimage.zoom.ReadMode

/**
 * Which pictures are read down, filling the width from the top, rather than shown whole: tall
 * ones that shown whole would be too narrow to read, less than [NarrowShare] as wide as the
 * window, or as a phone where the window is wider. A single screenshot shows whole, a few of
 * them joined are read down. Wide pictures always show whole, however wide: a strip filling the
 * height would show only its start, and they are mostly seen at a glance.
 */
internal class TallPictures(density: Density) : ReadMode.Decider {
    private val phoneWidth = with(density) { PhoneWidth.toPx() }

    val readMode = ReadMode(sizeType = ReadMode.SIZE_TYPE_VERTICAL, decider = this)

    /** Whether a picture of height over width [aspect] is read down in [container]. */
    fun readsDown(container: Size, aspect: Float): Boolean {
        if (aspect < LeastAspect || container.width <= 0f || container.height <= 0f) return false
        return container.height / aspect < minOf(container.width, phoneWidth) * NarrowShare
    }

    override fun should(contentSize: IntSizeCompat, containerSize: IntSizeCompat): Boolean =
        contentSize.width > 0 && readsDown(
            Size(containerSize.width.toFloat(), containerSize.height.toFloat()),
            contentSize.height.toFloat() / contentSize.width,
        )

    private companion object {
        /** Taller than any one photo or screenshot, for windows that are themselves low. */
        const val LeastAspect = 2.5f
        const val NarrowShare = 2f / 3
        val PhoneWidth = 400.dp
    }
}

/** Reads a picture down whenever it is taller than where it shows, however little. */
internal val ReadWhateverTall = ReadMode(
    sizeType = ReadMode.SIZE_TYPE_VERTICAL,
    decider = object : ReadMode.Decider {
        override fun should(contentSize: IntSizeCompat, containerSize: IntSizeCompat): Boolean =
            contentSize.width > 0 && containerSize.width > 0 &&
                contentSize.height.toFloat() / contentSize.width > containerSize.height.toFloat() / containerSize.width * 1.02f
    },
)

/** How far the picture reaches past the height it shows in, to be read down. */
internal val ZoomableState.overflow: Float
    get() = (contentDisplayRectF.height - containerSize.height).coerceAtLeast(0f)

/** The share of the picture above what shows, 0 at its top. */
internal val ZoomableState.readShare: Float
    get() = contentDisplayRectF.let { if (it.height > 0f) (-it.top / it.height).coerceAtLeast(0f) else 0f }

/** Moves the picture so that [share] of it is above what shows, as far as it goes. */
internal suspend fun ZoomableState.readFrom(share: Float) {
    val rect = contentDisplayRectF
    val top = -(share * rect.height).coerceIn(0f, overflow)
    if (top != rect.top) offsetBy(Offset(0f, top - rect.top), animated = false)
}

/**
 * How a picture of height over width [aspect] cropped into [rect] is aligned, from -1 to 1, to show
 * from [share] of the way down it.
 */
internal fun cropBias(rect: Rect, aspect: Float, share: Float): Float {
    val height = rect.width * aspect
    val hidden = height - rect.height
    if (hidden <= 0.5f) return 0f
    return (2 * share * height / hidden - 1f).coerceIn(-1f, 1f)
}
