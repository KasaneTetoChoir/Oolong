package oolong.client.ui.components

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.material.LocalTextStyle
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.ApproachLayoutModifierNode
import androidx.compose.ui.layout.ApproachMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import oolong.client.R
import oolong.client.data.emoticon.EmoticonUtil
import oolong.client.data.emoticon.EmoticonUtil.emoticonString
import oolong.client.ui.components.PbContentText
import oolong.client.ui.designsystem.EmBoxBottom
import oolong.client.ui.designsystem.EmBoxTop
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.util.pxToDp
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.pressScale
import java.util.regex.Pattern

/** How tall a line of text with emoticons is, as a multiple of its font size, unless set. */
private const val RichTextLineHeight = 1.45f

@Composable
fun EmoticonText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    lineSpacing: TextUnit = 0.sp,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    val emoticonString = remember(key1 = text) { text.emoticonString }

    EmoticonText(
        emoticonString,
        modifier,
        color,
        fontSize,
        fontStyle,
        fontWeight,
        fontFamily,
        letterSpacing,
        textDecoration,
        textAlign,
        lineHeight,
        lineSpacing,
        overflow,
        softWrap,
        maxLines,
        minLines,
        inlineContent = emptyMap(),
        onTextLayout = onTextLayout,
        style = style
    )
}

@Composable
fun EmoticonText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    lineSpacing: TextUnit = 0.sp,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    emoticonSize: Float = 0.9f,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current
) {
    val textColor = color.takeOrElse {
        style.color.takeOrElse {
            LocalContentColor.current.copy(alpha = LocalContentAlpha.current)
        }
    }
    val mergedStyle = style.merge(
        TextStyle(
            color = textColor,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = textAlign ?: TextAlign.Unspecified,
            lineHeight = lineHeight,
            fontFamily = fontFamily,
            textDecoration = textDecoration,
            fontStyle = fontStyle,
            letterSpacing = letterSpacing
        )
    )
    val density = LocalDensity.current
    val emoticonIds = remember(text) { EmoticonUtil.emoticonIds(text) }
    val sizePx = if (emoticonIds.isNotEmpty() || (!lineHeight.isSpecified && !mergedStyle.fontSize.isSpecified)) {
        calcLineHeightPx(mergedStyle)
    } else {
        0
    }
    // A set multiple of the font size, not the font's own height, so lines are as far apart
    // whatever font the system has. In em: back in sp it would be scaled up again where large
    // text grows less than small text
    val spacingLineHeight = remember(lineHeight, sizePx, lineSpacing, density, mergedStyle.fontSize) {
        when {
            lineHeight.isSpecified -> lineHeight
            mergedStyle.fontSize.isSpecified -> with(density) {
                (RichTextLineHeight + lineSpacing.toPx() / mergedStyle.fontSize.toPx()).em
            }
            else -> with(density) { (sizePx + lineSpacing.toPx()).toSp() }
        }
    }
    val mergedInline = if (emoticonIds.isEmpty()) {
        inlineContent
    } else {
        val emoticonInlineContent = remember(emoticonIds, sizePx, emoticonSize, density) {
            getEmoticonInlineContent(emoticonIds, sizePx * emoticonSize, density)
        }
        if (inlineContent.isEmpty()) {
            emoticonInlineContent
        } else {
            remember(emoticonInlineContent, inlineContent) { emoticonInlineContent + inlineContent }
        }
    }
    IconText(
        text,
        modifier,
        color,
        fontSize,
        fontStyle,
        fontWeight,
        fontFamily,
        letterSpacing,
        textDecoration,
        textAlign,
        spacingLineHeight,
        overflow,
        softWrap,
        maxLines,
        minLines,
        mergedInline,
        onTextLayout,
        style
    )
}

private val InlineIconIds = setOf("link_icon", "video_icon", "user_icon")

@Composable
fun IconText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current
) {
    val hasInlineTag = remember(text) {
        text.hasStringAnnotations(EmoticonUtil.INLINE_CONTENT_TAG, 0, text.length)
    }
    val hasIconTag = remember(text, hasInlineTag) {
        hasInlineTag && text.getStringAnnotations(EmoticonUtil.INLINE_CONTENT_TAG, 0, text.length).any { it.item in InlineIconIds }
    }
    val resolvedInline = if (!hasIconTag) {
        if (hasInlineTag) inlineContent else emptyMap()
    } else {
        val textColor = color.takeOrElse {
            style.color.takeOrElse {
                LocalContentColor.current.copy(alpha = LocalContentAlpha.current)
            }
        }
        val mergedStyle = style.merge(
            TextStyle(
                color = textColor,
                fontSize = fontSize,
                fontWeight = fontWeight,
                textAlign = textAlign ?: TextAlign.Unspecified,
                lineHeight = lineHeight,
                fontFamily = fontFamily,
                textDecoration = textDecoration,
                fontStyle = fontStyle,
                letterSpacing = letterSpacing
            )
        )
        val sizePx = calcLineHeightPx(mergedStyle) * 9 / 10
        val (sizeSp, sizeDp) = with(LocalDensity.current) { sizePx.toSp() to sizePx.toDp() }
        val iconInlineContent =
            remember(sizeSp, sizeDp) {
                mapOf(
                    "link_icon" to InlineTextContent(
                        placeholder = Placeholder(
                            width = sizeSp,
                            height = sizeSp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                        ),
                        children = {
                            Icon(
                                Symbols.Link,
                                contentDescription = stringResource(id = R.string.link),
                                modifier = Modifier.size(sizeDp),
                                tint = ExtendedTheme.colors.accent,
                            )
                        }
                    ),
                    "video_icon" to InlineTextContent(
                        placeholder = Placeholder(
                            width = sizeSp,
                            height = sizeSp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                        ),
                        children = {
                            Icon(
                                Symbols.SlowMotionVideo,
                                contentDescription = stringResource(id = R.string.desc_video),
                                modifier = Modifier.size(sizeDp),
                                tint = ExtendedTheme.colors.accent,
                            )
                        }
                    ),
                    "user_icon" to InlineTextContent(
                        placeholder = Placeholder(
                            width = sizeSp,
                            height = sizeSp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                        ),
                        children = {
                            Icon(
                                Symbols.AccountCircle,
                                contentDescription = stringResource(id = R.string.user),
                                modifier = Modifier.size(sizeDp),
                                tint = ExtendedTheme.colors.accent,
                            )
                        }
                    ),
                )
            }
        if (inlineContent.isEmpty()) {
            iconInlineContent
        } else {
            remember(iconInlineContent, inlineContent) { iconInlineContent + inlineContent }
        }
    }
    // A small thing takes touches up to 48dp round it, which for a link in a paragraph is the lines
    // above and below: there only its own words open it
    val touch = LocalViewConfiguration.current
    CompositionLocalProvider(LocalViewConfiguration provides remember(touch) { ExactTouch(touch) }) {
        Text(
            text,
            if (resolvedInline.isEmpty()) modifier else modifier.inlineContentSafe(),
            color,
            fontSize,
            fontStyle,
            fontWeight,
            fontFamily,
            letterSpacing,
            textDecoration,
            textAlign,
            lineHeight,
            overflow,
            softWrap,
            maxLines,
            minLines,
            resolvedInline,
            onTextLayout,
            style
        )
    }
}

/**
 * A [Text] composable that supports setting its minimum width to width of the specified number of Chinese characters
 */
@Composable
fun TextWithMinWidth(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    minLength: Int = 0,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    val textMeasurer = rememberTextMeasurer()
    val singleChar = stringResource(id = R.string.single_chinese_char)
    val singleCharWidth = remember(style) {
        textMeasurer.measure(
            text = singleChar,
            style = style
        ).size.width.pxToDp().dp
    }

    Text(
        text = text,
        modifier = Modifier
            .defaultMinSize(minWidth = singleCharWidth * minLength)
            .then(modifier),
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style
    )
}

/** Sizes of short texts measured on their own, kept for the whole app: each row of a list asks for the same ones. */
private val measuredTextSizes = LruCache<MeasuredTextKey, IntSize>(64)

private data class MeasuredTextKey(
    val text: String,
    val style: TextStyle,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
)

/** The size [text] takes alone in [style], measured once for all who ask. */
@Composable
fun rememberTextSize(text: String, style: TextStyle): IntSize {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    return remember(text, style, density, layoutDirection, fontFamilyResolver) {
        val key = MeasuredTextKey(text, style, density.density, density.fontScale, layoutDirection)
        measuredTextSizes.get(key) ?: TextMeasurer(fontFamilyResolver, density, layoutDirection, cacheSize = 0)
            .measure(text, style)
            .size
            .also { measuredTextSizes.put(key, it) }
    }
}

/**
 * A label in a capsule, set in a line of text: a level, 楼主 or a moderator's title after a name.
 *
 * Fonts differ in how much room they leave above and below their characters, so neither the
 * capsule nor the label inside it is centred by the font's line. The capsule covers the square a
 * Chinese character of the line takes, and the label is centred by the strokes it draws: figures
 * are shorter than Chinese characters and would sit low by their line. Every capsule is then as
 * tall as the line's characters and level with them, whatever the font.
 *
 * [text] sets the width, as wide as it would be in [textStyle] with [padding] beside it; the
 * label shown is the placeholder's alternate text when there is one. The label is [padding]'s
 * height smaller than the line. With [onClick] the capsule can be tapped.
 */
@Composable
fun buildChipInlineContent(
    text: String,
    padding: PaddingValues = PaddingValues(vertical = 2.dp, horizontal = 4.dp),
    textStyle: TextStyle = LocalTextStyle.current,
    chipTextStyle: TextStyle = LocalTextStyle.current,
    backgroundColor: Color = ExtendedTheme.colors.chip,
    color: Color = ExtendedTheme.colors.onChip,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
): InlineTextContent {
    val currentOnClick by rememberUpdatedState(onClick)
    val clickable = onClick != null
    val textSize = rememberTextSize(text, textStyle)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    return remember(text, textSize, padding, textStyle, chipTextStyle, backgroundColor, color, density, layoutDirection, clickable, onClickLabel) {
        // All in the density the text is measured and drawn in, whose text scale is the app's own
        val (lineSize, labelSize, widthSp) = with(density) {
            val labelPx = textStyle.fontSize.toPx() -
                padding.calculateTopPadding().toPx() -
                padding.calculateBottomPadding().toPx()
            val widthPx = textSize.width +
                padding.calculateStartPadding(layoutDirection).toPx() +
                padding.calculateEndPadding(layoutDirection).toPx()
            Triple(textStyle.fontSize, labelPx.toSp(), widthPx.toSp())
        }
        val labelStyle = chipTextStyle.copy(fontSize = labelSize, lineHeight = TextUnit.Unspecified, color = color)
        InlineTextContent(
            // Standing on the baseline as tall as the middle of a character's square is high, so
            // its middle is the square's; the capsule, a whole square tall, reaches past it
            placeholder = Placeholder(
                width = widthSp,
                height = lineSize * (EmBoxTop - EmBoxBottom),
                placeholderVerticalAlign = PlaceholderVerticalAlign.AboveBaseline,
            ),
            children = { alternate ->
                val label = alternate.takeIf { it.isNotBlank() && it != "\uFFFD" } ?: text
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val interaction = remember { MutableInteractionSource() }
                    if (clickable) {
                        // Small to look at, so it takes touches from around it too
                        Box(
                            modifier = Modifier
                                .requiredSize(width = with(density) { widthSp.toDp() } + ChipTouchBeside * 2, height = ChipTouchHeight)
                                .clickable(interaction, indication = null, onClickLabel = onClickLabel, role = Role.Button) { currentOnClick?.invoke() }
                                .semantics { contentDescription = label },
                        )
                    }
                    ChipLabel(
                        label = label,
                        style = labelStyle,
                        backgroundColor = backgroundColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .requiredHeight(with(density) { lineSize.toDp() })
                            .then(if (clickable) Modifier.pressScale(interaction) else Modifier),
                    )
                }
            }
        )
    }
}

private val ChipTouchHeight = 36.dp
private val ChipTouchBeside = 6.dp

/** [label] on [backgroundColor] in a capsule, centred by the strokes it draws. */
@Composable
private fun ChipLabel(label: String, style: TextStyle, backgroundColor: Color, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    // How far above the baseline the middle of the label's strokes is
    val inkMiddle = remember(label, style, resolver, density) {
        val typeface = resolver.resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal).value as? Typeface
        val paint = Paint().apply {
            this.typeface = typeface
            textSize = with(density) { style.fontSize.toPx() }
        }
        val bounds = Rect()
        paint.getTextBounds(label, 0, label.length, bounds)
        -(bounds.top + bounds.bottom) / 2f
    }
    Spacer(
        modifier = modifier
            .background(backgroundColor, Corners.full)
            .drawWithCache {
                val layout = measurer.measure(label, style, maxLines = 1, softWrap = false)
                val top = size.height / 2 + inkMiddle - layout.firstBaseline
                val left = (size.width - layout.size.width) / 2
                onDrawBehind { drawText(layout, topLeft = Offset(left, top)) }
            },
    )
}

@Composable
fun HighlightText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    lineSpacing: TextUnit = 0.sp,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    emoticonSize: Float = 0.9f,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
    highlightKeywords: List<String> = emptyList(),
    highlightColor: Color = ExtendedTheme.colors.emphasis,
    highlightStyle: TextStyle = style,
) {
    HighlightText(
        text = remember(text) { text.emoticonString },
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        lineSpacing = lineSpacing,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        emoticonSize = emoticonSize,
        onTextLayout = onTextLayout,
        style = style,
        highlightKeywords = highlightKeywords,
        highlightColor = highlightColor,
        highlightStyle = highlightStyle,
    )
}

@Composable
fun HighlightText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    lineSpacing: TextUnit = 0.sp,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    emoticonSize: Float = 0.9f,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
    highlightKeywords: List<String> = emptyList(),
    highlightColor: Color = ExtendedTheme.colors.emphasis,
    highlightStyle: TextStyle = style,
) {
    val mergedHighlightStyle = remember(highlightStyle, highlightColor) {
        highlightStyle.copy(color = highlightColor)
    }
    val highlightText = remember(text, highlightKeywords) {
        if (highlightKeywords.isEmpty()) {
            text
        } else {
            buildAnnotatedString {
                append(text)
                highlightKeywords.forEach { keyword ->
                    // A keyword is text to find, not a pattern: "c++" would not even compile as one
                    if (keyword.isEmpty()) return@forEach
                    val regexPattern = Pattern.compile(keyword, Pattern.LITERAL or Pattern.CASE_INSENSITIVE)
                    val matcher = regexPattern.matcher(text.text)
                    while (matcher.find()) {
                        val start = matcher.start()
                        val end = matcher.end()
                        addStyle(
                            mergedHighlightStyle.toSpanStyle(),
                            start,
                            end
                        )
                    }
                }
            }
        }
    }
    PbContentText(
        text = highlightText,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        lineSpacing = lineSpacing,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        emoticonSize = emoticonSize,
        inlineContent = inlineContent,
        onTextLayout = onTextLayout,
        style = style,
    )
}

/**
 * Lays a text with inline content out alike in the lookahead and the approach pass, as the
 * lookahead found it, for a text whose pieces of inline content are measured in only one pass
 * crashes in the other.
 *
 * A text measures the inline content its layout keeps and leaves out what an ellipsis cuts. Where
 * the two passes give it different widths, as a page resized under a shared transition does when
 * the screen turns, a piece kept in the approach but cut in the lookahead is placed there unmeasured.
 */
fun Modifier.inlineContentSafe(): Modifier = this then LookaheadConstraintsElement

private data object LookaheadConstraintsElement : ModifierNodeElement<LookaheadConstraintsNode>() {
    override fun create() = LookaheadConstraintsNode()
    override fun update(node: LookaheadConstraintsNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "inlineContentSafe"
    }
}

private class LookaheadConstraintsNode : Modifier.Node(), ApproachLayoutModifierNode {
    private var lookahead: Constraints? = null

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        lookahead = constraints
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    override fun isMeasurementApproachInProgress(lookaheadSize: IntSize): Boolean = false

    override fun ApproachMeasureScope.approachMeasure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(lookahead ?: constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/** [base], with nothing taking touches beyond its own bounds. */
private class ExactTouch(base: ViewConfiguration) : ViewConfiguration by base {
    override val minimumTouchTargetSize: DpSize get() = DpSize.Zero
}
