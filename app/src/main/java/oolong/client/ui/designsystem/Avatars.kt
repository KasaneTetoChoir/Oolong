package oolong.client.ui.designsystem

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import oolong.client.R
import oolong.client.data.history.Incognito
import oolong.client.media.ImageUtil
import oolong.client.media.avatarName
import oolong.client.media.pictureName
import oolong.client.ui.components.ShownPictures
import oolong.client.ui.components.rememberImagePlaceholder
import oolong.client.ui.designsystem.placeholder.PlaceholderHighlight
import oolong.client.ui.designsystem.placeholder.fade
import oolong.client.ui.designsystem.placeholder.placeholder
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.SmoothCornerShape

object Sizes {
    val Tiny = 24.dp
    val Small = 36.dp
    val Medium = 48.dp
    val Large = 56.dp
}

@Composable
fun AvatarIcon(
    icon: ImageVector,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    color: Color = LocalContentColor.current.copy(alpha = LocalContentAlpha.current),
    backgroundColor: Color = Color.Transparent,
    shape: Shape = CircleShape,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = color,
        modifier = modifier
            .size(size)
            .background(color = backgroundColor, shape = shape)
            .padding((size - iconSize) / 2),
    )
}

@Composable
fun AvatarIcon(
    @DrawableRes
    resId: Int,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    color: Color = LocalContentColor.current.copy(alpha = LocalContentAlpha.current),
    backgroundColor: Color = Color.Transparent,
    shape: Shape = CircleShape,
) {
    Icon(
        imageVector = ImageVector.vectorResource(id = resId),
        contentDescription = contentDescription,
        tint = color,
        modifier = modifier
            .size(size)
            .background(color = backgroundColor, shape = shape)
            .padding((size - iconSize) / 2),
    )
}

@Composable
fun AvatarPlaceholder(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Avatar(
        data = ImageUtil.getPlaceHolder(LocalContext.current, 0),
        size = size,
        contentDescription = null,
        modifier = modifier.placeholder(
            visible = true,
            highlight = PlaceholderHighlight.fade(),
            shape = CircleShape
        )
    )
}

@Composable
fun Avatar(
    data: String?,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
) {
    Avatar(
        data = data,
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        shape = shape,
    )
}

/**
 * An avatar from [data]. With [decodedAt] it is decoded at that size whatever size it shows at,
 * so it can be the copy a list already has at hand rather than a new one, shown at once.
 */
@Composable
fun Avatar(
    data: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    decodedAt: Dp? = null,
) {
    val placeholder = rememberImagePlaceholder()
    val placeholderColor = (placeholder as ColorPainter).color
    val context = LocalContext.current
    val density = LocalDensity.current
    val name = remember(data) { data?.let { avatarName(it) ?: pictureName(it) } }
    // A smooth shape takes the picture as a paint, as ContentImage does; a circle stays a clip
    val shaped = shape is SmoothCornerShape
    val model = remember(data, decodedAt, density, placeholderColor, shaped) {
        ImageRequest.Builder(context)
            .data(data)
            // The same avatar, a user's or a forum's, drawn before at another size or address, shows until
            // this one is in
            .placeholderMemoryCacheKey(name?.let { ShownPictures[it] })
            .placeholder(ColorDrawable(placeholderColor.toArgb()).asImage())
            .apply {
                // Shaped avatars paint directly via PictureBrush, so skip Coil's redundant crossfade tick
                if (shaped) crossfade(false)
                if (decodedAt != null) {
                    val px = with(density) { decodedAt.roundToPx() }
                    size(px, px)
                }
            }
            .build()
    }
    val shownState = if (shaped) {
        remember(data) {
            mutableStateOf(
                name?.let { ShownPictures[it] }?.let { (SingletonImageLoader.get(context).memoryCache?.get(it)?.image as? BitmapImage)?.bitmap }
            )
        }
    } else null
    val animatedState = if (shaped) remember(data) { mutableStateOf(false) } else null
    AsyncImage(
        model = model,
        error = placeholder,
        onSuccess = { state ->
            name?.let { ShownPictures[it] = state.result.memoryCacheKey }
            if (shownState != null && animatedState != null) {
                val image = state.result.image
                shownState.value = (image as? BitmapImage)?.bitmap
                animatedState.value = image !is BitmapImage
            }
        },
        onError = if (shownState != null) {
            { shownState.value = null }
        } else {
            null
        },
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = if (shownState != null && animatedState != null) {
            modifier.shapedPicture(shape, ContentScale.Crop, null) { ShapedPicture(shownState.value, animatedState.value, placeholderColor) }
        } else {
            modifier.clip(shape)
        },
    )
}

@Composable
fun Avatar(
    data: Int,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val placeholder = rememberImagePlaceholder()
    AsyncImage(
        model = data,
        placeholder = placeholder,
        error = placeholder,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape),
    )
}

@Composable
fun Avatar(
    data: Drawable,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = rememberDrawablePainter(drawable = data),
        contentDescription = contentDescription,
        modifier = modifier
            .size(size)
            .clip(CircleShape),
    )
}

/**
 * The viewer's own avatar from [data], or, while browsing incognito, a mask in its place, so it
 * shows wherever the viewer's face would that nothing is being kept.
 */
@Composable
fun OwnAvatar(
    data: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val incognito by Incognito.on.collectAsState()
    // Another account, or the mask going on or off, fades over in place
    Crossfade(targetState = (if (incognito) null else data) to incognito, modifier = modifier, animationSpec = Motion.settle(), label = "ownAvatar") { (shown, masked) ->
        if (masked) {
            val colors = ExtendedTheme.colors
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(colors.text),
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(id = R.drawable.ic_me_incognito_on),
                    contentDescription = contentDescription,
                    tint = colors.background,
                    modifier = Modifier.fillMaxSize(0.72f),
                )
            }
        } else {
            Avatar(data = shown, contentDescription = contentDescription, modifier = Modifier.fillMaxSize())
        }
    }
}
