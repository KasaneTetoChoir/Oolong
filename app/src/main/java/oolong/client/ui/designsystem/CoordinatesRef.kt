package oolong.client.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize

/**
 * Holds a layout node's [LayoutCoordinates] outside Compose snapshot state so callers can read
 * window geometry lazily on interaction without triggering per-scroll-frame callbacks or writes.
 */
@Stable
class CoordinatesRef {
    var coordinates: LayoutCoordinates? = null

    val attached: LayoutCoordinates?
        get() = coordinates?.takeIf { it.isAttached }

    fun boundsInWindow(): Rect? = attached?.boundsInWindow()

    fun windowRect(): Rect? = attached?.let { Rect(it.positionInWindow(), it.size.toSize()) }

    fun localToWindow(offset: Offset): Offset? = attached?.localToWindow(offset)
}

@Composable
fun rememberCoordinatesRef(): CoordinatesRef = remember { CoordinatesRef() }

fun Modifier.trackCoordinates(ref: CoordinatesRef): Modifier = onPlaced { ref.coordinates = it }
