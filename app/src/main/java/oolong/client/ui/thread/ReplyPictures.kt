package oolong.client.ui.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import oolong.client.R
import oolong.client.media.ImageUtil
import oolong.client.model.PhotoViewData
import oolong.client.model.PostContent
import oolong.client.ui.components.ContentImage
import oolong.client.ui.components.NetworkImage
import oolong.client.ui.components.rememberTextSize
import oolong.client.ui.components.shouldLoadImage
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.TextStyles

/** How many of a reply's pictures show in a floor; the rest are counted. */
private const val ShownPictures = 3
private val ThumbnailSize = 72.dp
private val ThumbnailGap = 6.dp

/** A picture in a line of text, growing with it, and the space between two. */
private val InlinePictureSize = 20.sp
private val InlinePictureGap = 3.sp
private const val InlinePicturesId = "reply_pictures"

/** How much more is cut from a reply that still doesn't fit its lines. */
private const val CutStep = 4

/** The first of a reply's pictures as small squares in a row, the last saying how many more there are. */
@Composable
internal fun ReplyThumbnails(
    images: List<PostContent.Image>,
    photoViewData: (PostContent.Image) -> PhotoViewData?,
    modifier: Modifier = Modifier,
) {
    val shown = images.take(ShownPictures)
    val more = images.size - shown.size
    Row(horizontalArrangement = Arrangement.spacedBy(ThumbnailGap), modifier = modifier) {
        shown.forEachIndexed { index, image ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f, fill = false).widthIn(max = ThumbnailSize).aspectRatio(1f),
            ) {
                NetworkImage(
                    imageUri = rememberPictureUrl(image),
                    contentDescription = stringResource(id = R.string.desc_photo),
                    modifier = Modifier.fillMaxSize(),
                    photoViewData = remember(image, images) { photoViewData(image) },
                    contentScale = ContentScale.Crop,
                    shape = Corners.sm,
                )
                if (more > 0 && index == shown.lastIndex) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f), Corners.sm),
                    ) {
                        Text(text = "+$more", style = TextStyles.label, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberPictureUrl(image: PostContent.Image): String {
    val context = LocalContext.current
    return remember(image) { ImageUtil.getUrl(context, true, image.originUrl, *image.urls.toTypedArray()) }
}

/** All of a reply's pictures as one link in its text: the first of them, tiny, and how many there are. */
internal class PicturesLink(val text: AnnotatedString, val inline: Map<String, InlineTextContent>, val label: String, val count: Int)

/** [images] as one link that calls [onOpen], or null when there are none. */
@Composable
internal fun rememberPicturesLink(images: List<PostContent.Image>, onOpen: () -> Unit): PicturesLink? {
    if (images.isEmpty()) return null
    val accent = ExtendedTheme.colors.accent
    val label = if (images.size == 1) {
        stringResource(id = R.string.desc_photo)
    } else {
        pluralStringResource(id = R.plurals.reply_pictures, count = images.size, images.size)
    }
    val density = LocalDensity.current
    return remember(images, label, accent, density) {
        val shown = images.take(ShownPictures)
        val text = buildAnnotatedString {
            val style = TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.None))
            withLink(LinkAnnotation.Clickable(InlinePicturesId, style) { onOpen() }) {
                appendInlineContent(InlinePicturesId)
                append("\u00A0" + label.replace(' ', '\u00A0'))
            }
        }
        val placeholder = Placeholder(
            width = with(density) { inlineWidth(shown.size).toSp() },
            height = InlinePictureSize,
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
        )
        PicturesLink(text, mapOf(InlinePicturesId to InlineTextContent(placeholder) { InlinePictures(shown) }), label, shown.size)
    }
}

/** Each length scaled before adding up: large text grows a long one less than the short ones in it. */
private fun Density.inlineWidth(count: Int): Dp = InlinePictureSize.toDp() * count + InlinePictureGap.toDp() * (count - 1)

@Composable
private fun InlinePictures(images: List<PostContent.Image>) {
    val context = LocalContext.current
    val (size, gap) = with(LocalDensity.current) { InlinePictureSize.toDp() to InlinePictureGap.toDp() }
    val load = remember { shouldLoadImage(context, skipNetworkCheck = false) }
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        images.forEach { image ->
            ContentImage(
                imageUri = rememberPictureUrl(image),
                // The link says what they are
                contentDescription = null,
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop,
                load = load,
                shape = Corners.xs,
            )
        }
    }
}

/** A reply's words, cut so that what follows them still shows in the lines there are. */
internal class CutText(val shown: AnnotatedString, val onTextLayout: (TextLayoutResult) -> Unit)

/**
 * [body] cut with an ellipsis where it would push the [link] to the reply's pictures and the
 * [time] after it past the last of [maxLines] lines. Whole when there is no link: then the
 * paragraph is simply cut at its end.
 */
@Composable
internal fun rememberCutBefore(body: AnnotatedString, link: PicturesLink?, time: String, maxLines: Int): CutText {
    if (link == null) return remember(body) { CutText(body) {} }
    var cut by remember(body, link, time) { mutableStateOf<Int?>(null) }
    val style = TextStyles.replyDense
    val labelWidth = rememberTextSize(link.label, style).width
    val timeWidth = rememberTextSize(time, TextStyles.footnote).width
    // The pictures, the words of the link and the time, with the ellipsis and the spaces between
    val tail = with(LocalDensity.current) { inlineWidth(link.count).toPx() + style.fontSize.toPx() * 2.5f } + labelWidth + timeWidth
    val shown = remember(body, cut) { cut?.let { body.cutAt(it) } ?: body }
    return CutText(shown) { layout ->
        if (layout.hasVisualOverflow) {
            val before = cut
            val next = if (before == null) {
                val width = layout.size.width.toFloat()
                // A tail wider than a line takes the end of the line above too
                val lines = (tail / width).toInt()
                val line = (minOf(maxLines, layout.lineCount) - 1 - lines).coerceAtLeast(0)
                val y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2
                layout.getOffsetForPosition(Offset((width - tail % width).coerceAtLeast(0f), y)).coerceAtMost(body.length)
            } else {
                (before - CutStep).coerceAtLeast(0)
            }
            if (next != before) cut = next
        }
    }
}

/** The start of this up to [end], less the space before it and never half a character, and an ellipsis. */
internal fun AnnotatedString.cutAt(end: Int): AnnotatedString {
    var at = end.coerceIn(0, length)
    if (at in 1 until length && this[at - 1].isHighSurrogate()) at--
    while (at > 0 && this[at - 1].isWhitespace()) at--
    return buildAnnotatedString {
        append(this@cutAt.subSequence(0, at))
        append("…")
    }
}
