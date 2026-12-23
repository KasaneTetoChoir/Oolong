package oolong.client.ui.videoview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import oolong.client.R
import oolong.client.ui.components.ContentImage
import oolong.client.ui.components.shouldLoadImage
import oolong.client.ui.designsystem.rememberCoordinatesRef
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.designsystem.trackCoordinates
import oolong.core.designsystem.theme.Corners
import kotlin.math.roundToInt

/**
 * A video in a list or a post: its cover with a play button, how long it runs and how much of it
 * was watched. Pressing it starts loading the video; tapping opens it in the viewer, out of the
 * cover. Wide videos fill the width; tall ones take part of it, cropped to 3:4 at most, as single
 * pictures do.
 */
@Composable
fun VideoCover(
    video: ViewerVideo,
    modifier: Modifier = Modifier,
    shape: Shape = Corners.sm,
) {
    val viewer = LocalVideoViewer.current
    val context = LocalContext.current
    val current by rememberUpdatedState(video)
    val coords = rememberCoordinatesRef()
    val description = stringResource(id = R.string.desc_video)
    DisposableEffect(viewer, video.key) {
        viewer?.place(video.key) {
            val rect = coords.windowRect() ?: return@place null
            val shown = coords.boundsInWindow() ?: return@place null
            VideoThumbnail(rect, visible = shown.height > rect.height * 0.3f)
        }
        onDispose { viewer?.place(video.key, null) }
    }
    val ratio = video.aspect.takeIf { it > 0f }?.let { 1f / it } ?: (16f / 9)
    Box(
        modifier = modifier
            .layout { measurable, constraints ->
                val maxW = constraints.maxWidth.toFloat()
                val wide = ratio >= 1f
                val width = if (wide) maxW else maxW * TallWidthFraction
                val height = if (wide) width / ratio else minOf(width / ratio, width * 4f / 3f)
                val w = width.roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
                val h = height.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.placeRelative(0, 0) }
            }
            .trackCoordinates(coords)
            .pointerInput(viewer) {
                if (viewer == null) return@pointerInput
                detectTapGestures(
                    onPress = {
                        // A fling that starts on the cover turns into a scroll before this; only
                        // a finger that stays loads ahead. A quick tap loads as it opens
                        val ended = withTimeoutOrNull(PreloadDelay) { tryAwaitRelease() }
                        if (ended == null) {
                            viewer.preload(current)
                            if (!tryAwaitRelease()) viewer.cancelPreload(current)
                        }
                    },
                    onTap = { viewer.open(current, coords.windowRect()) },
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick {
                    viewer?.open(current, coords.windowRect())
                    true
                }
            },
    ) {
        // Held back like any picture when the data-saving setting says so; a tap still plays
        ContentImage(
            imageUri = video.cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            load = remember { shouldLoadImage(context, skipNetworkCheck = false) },
            modifier = Modifier.fillMaxSize(),
            shape = shape,
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.35f))
                .border(0.5.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Symbols.PlayArrowFill,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
        if (video.duration > 0) {
            Text(
                text = formatDuration(video.duration * 1000L),
                color = Color.White,
                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
        val watched = viewer?.watched?.get(video.key)
        if (watched != null) {
            val fraction = watched.coerceIn(0f, 1f)
            // Along the bottom edge, clipped to the cover's outline without a full-cover offscreen layer
            Box(
                Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        val clip = when (outline) {
                            is Outline.Generic -> outline.path
                            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                            is Outline.Rectangle -> null
                        }
                        val barHeight = 3.dp.toPx()
                        onDrawBehind {
                            val drawBars = {
                                val top = size.height - barHeight
                                drawRect(Color.White.copy(alpha = 0.3f), topLeft = Offset(0f, top), size = Size(size.width, barHeight))
                                if (fraction > 0f) {
                                    drawRect(Color.White, topLeft = Offset(0f, top), size = Size(size.width * fraction, barHeight))
                                }
                            }
                            if (clip != null) {
                                clipPath(clip) { drawBars() }
                            } else {
                                clipRect { drawBars() }
                            }
                        }
                    },
            )
        }
    }
}

private const val TallWidthFraction = 0.6f

/** How long a finger stays on a cover before the video starts loading. */
private const val PreloadDelay = 100L

/** `m:ss`, or `h:mm:ss` from an hour. */
internal fun formatDuration(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
