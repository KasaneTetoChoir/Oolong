package oolong.client.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import coil3.compose.AsyncImage
import oolong.client.R
import oolong.client.data.emoticon.EmoticonManager
import oolong.client.data.emoticon.EmoticonUtil

@Composable
fun calcLineHeightPx(style: TextStyle): Int =
    rememberTextSize(stringResource(id = R.string.single_chinese_char), style).height

/**
 * Inline content for the emoticons [ids], [sizePx] across in the [density] of the text they
 * sit in. Each is described by its name, taken from the alternate text `#(name)`.
 */
fun getEmoticonInlineContent(
    ids: Set<String>,
    sizePx: Float,
    density: Density,
): Map<String, InlineTextContent> {
    if (ids.isEmpty()) return emptyMap()
    val size = with(density) { sizePx.toSp() }
    val sizeDp = with(density) { sizePx.toDp() }
    val placeholder = Placeholder(size, size, PlaceholderVerticalAlign.TextCenter)
    return ids.associate { id ->
        EmoticonUtil.emoticonInlineId(id) to InlineTextContent(placeholder) { alternateText ->
            val model = rememberEmoticon(id = id)
            val description = stringResource(
                id = R.string.emoticon,
                alternateText.removePrefix("#(").removeSuffix(")"),
            )
            if (model is Int) {
                Image(
                    painter = painterResource(id = model),
                    contentDescription = description,
                    modifier = Modifier.size(sizeDp),
                )
            } else {
                AsyncImage(
                    model = model,
                    contentDescription = description,
                    modifier = Modifier.size(sizeDp),
                )
            }
        }
    }
}

@Composable
fun rememberEmoticon(id: String): Any? {
    val context = LocalContext.current
    return remember(id) { EmoticonManager.getEmoticon(context, id) }
}
