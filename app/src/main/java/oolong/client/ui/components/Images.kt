package oolong.client.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.launch
import oolong.client.R
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import oolong.client.media.ImageUtil
import oolong.client.media.image.loadBitmap
import oolong.client.media.pictureName
import oolong.client.media.startPictureDrag
import oolong.client.model.PhotoViewData
import oolong.client.ui.designsystem.LocalContextMenus
import oolong.client.ui.designsystem.ShapedPicture
import oolong.client.ui.designsystem.onSecondaryClick
import oolong.client.ui.designsystem.rememberCoordinatesRef
import oolong.client.ui.designsystem.shapedPicture
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.trackCoordinates
import oolong.client.ui.photoview.LocalPhotoFloors
import oolong.client.ui.photoview.LocalPhotoViewer
import oolong.client.ui.photoview.PhotoPeek
import oolong.client.ui.photoview.PhotoThumbnail
import oolong.client.ui.photoview.photoMenuItems
import oolong.client.ui.photoview.photoPreview
import oolong.client.util.NetworkUtil
import oolong.core.designsystem.theme.Motion
import kotlin.math.abs

/** How much black lies over pictures in night mode, when the user asks for it. */
private const val NightDim = 0.3f

private val DarkenFilter = ColorFilter.tint(Color.Black.copy(alpha = NightDim), BlendMode.SrcAtop)

/** The night dim pictures in pages carry now: 0 by day or when the user turned it off. */
@Composable
fun nightImageDim(): Float {
    val context = LocalContext.current
    return if (ExtendedTheme.colors.isNightMode && Settings.of(context)[SettingKeys.ImageDarkenWhenNightMode]) NightDim else 0f
}

/** A picture darkened by [dim] of black, or null when there is nothing to darken. */
fun dimFilter(dim: Float): ColorFilter? =
    if (dim <= 0f) null else ColorFilter.tint(Color.Black.copy(alpha = dim.coerceAtMost(1f)), BlendMode.SrcAtop)

/** What images show while they load, or when they cannot: a flat block of the placeholder colour. */
@Composable
fun rememberImagePlaceholder(): Painter {
    val color = colorResource(
        id = if (ExtendedTheme.colors.isNightMode) R.color.color_place_holder_night else R.color.color_place_holder
    )
    return remember(color) { ColorPainter(color) }
}

/**
 * Where the last picture drawn under each name sits in the memory cache. Lists, a thread's first
 * look and the thread itself ask for different sizes of the same picture, so the one already shown
 * stands in while the next loads, rather than the placeholder.
 */
internal object ShownPictures {
    private val keys = LruCache<String, MemoryCache.Key>(256)

    operator fun get(name: String): MemoryCache.Key? = keys.get(name)

    operator fun set(name: String, key: MemoryCache.Key?) {
        if (key != null) keys.put(name, key)
    }
}

fun shouldLoadImage(context: Context, skipNetworkCheck: Boolean): Boolean {
    val imageLoadSettings =
        Settings.of(context)[SettingKeys.ImageLoadType].toIntOrNull() ?: ImageUtil.SETTINGS_SMART_ORIGIN
    return skipNetworkCheck ||
        imageLoadSettings == ImageUtil.SETTINGS_SMART_ORIGIN ||
        imageLoadSettings == ImageUtil.SETTINGS_ALL_ORIGIN ||
        (imageLoadSettings == ImageUtil.SETTINGS_SMART_LOAD && NetworkUtil.isWifiConnected(
            context
        ))
}

/**
 * A picture in a post or a list, as every one is drawn: the placeholder colour while it loads or
 * when it can't, darkened in night mode when the user asks for it, and, while [load] is false
 * (the data-saving setting holding it back), only what is cached already.
 */
@Composable
fun ContentImage(
    imageUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    load: Boolean = true,
    shape: Shape? = null,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val darken = nightImageDim() > 0f
    val placeholder = rememberImagePlaceholder()
    val placeholderColor = (placeholder as ColorPainter).color
    val name = remember(imageUri) { pictureName(imageUri) }
    // In a shape: the still picture drawn, the stand-in from the memory cache until it is in
    val shownState = if (shape != null) {
        remember(imageUri) {
            mutableStateOf(
                name?.let { ShownPictures[it] }?.let { (SingletonImageLoader.get(context).memoryCache?.get(it)?.image as? BitmapImage)?.bitmap }
            )
        }
    } else null
    val animatedState = if (shape != null) remember(imageUri) { mutableStateOf(false) } else null
    // A picture fetched rather than already in memory fades in, as Coil's own crossfade does
    val appear = if (shape != null) remember(imageUri) { Animatable(1f) } else null
    val appearScope = if (shape != null) rememberCoroutineScope() else null
    val request = remember(imageUri, load, placeholderColor, shape != null) {
        ImageRequest.Builder(context)
            .data(imageUri)
            // Another size of the same picture, drawn before, shows until this one is in
            .placeholderMemoryCacheKey(name?.let { ShownPictures[it] })
            .placeholder(ColorDrawable(placeholderColor.toArgb()).asImage())
            // Shaped images fade in via appear Animatable, so skip Coil's redundant crossfade tick
            .apply {
                if (shape != null) crossfade(false)
                if (!load) networkCachePolicy(CachePolicy.DISABLED)
            }
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        error = placeholder,
        onSuccess = { state ->
            name?.let { ShownPictures[it] = state.result.memoryCacheKey }
            if (shownState != null && animatedState != null && appear != null && appearScope != null) {
                val image = state.result.image
                if (shownState.value == null && state.result.dataSource != DataSource.MEMORY_CACHE) {
                    appearScope.launch {
                        appear.snapTo(0f)
                        appear.animateTo(1f, Motion.fadeIn())
                    }
                }
                shownState.value = (image as? BitmapImage)?.bitmap
                animatedState.value = image !is BitmapImage
            }
            onSuccess?.invoke(state)
        },
        onError = if (shownState != null || onError != null) {
            {
                shownState?.value = null
                onError?.invoke()
            }
        } else {
            null
        },
        colorFilter = if (darken) DarkenFilter else null,
        contentScale = contentScale,
        modifier = if (shape == null || shownState == null || animatedState == null || appear == null) {
            modifier
        } else {
            modifier.shapedPicture(shape, contentScale, if (darken) DarkenFilter else null, appear = { appear.value }) {
                ShapedPicture(shownState.value, animatedState.value, placeholderColor)
            }
        },
    )
}

@Composable
fun NetworkImage(
    imageUri: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    photoViewData: PhotoViewData? = null,
    contentScale: ContentScale = ContentScale.Fit,
    skipNetworkCheck: Boolean = false,
    shape: Shape? = null,
) {
    val context = LocalContext.current

    var shouldLoad by remember { mutableStateOf(shouldLoadImage(context, skipNetworkCheck)) }
    val enableClick = remember(photoViewData, shouldLoad) { photoViewData != null || !shouldLoad }

    val coords = rememberCoordinatesRef()
    val layoutHolder = remember {
        object {
            var aspectRatio: Float = 0f
            var memoryCacheKey: MemoryCache.Key? = null
            var menuOpen: Boolean = false
            var pressedAt: Offset = Offset.Zero
            var dragShadow: Bitmap? = null
            var peek: PhotoPeek? = null
        }
    }

    // The viewer opens out of this picture and closes back into it
    val viewer = LocalPhotoViewer.current
    val picId = photoViewData?.picItems?.getOrNull(photoViewData.index)?.picId
    if (viewer != null && picId != null) {
        DisposableEffect(viewer, picId) {
            viewer.place(picId) {
                val rect = coords.windowRect() ?: return@place null
                val shown = coords.boundsInWindow() ?: return@place null
                PhotoThumbnail(
                    bounds = rect,
                    visible = shown.height >= rect.height / 2f && shown.width >= rect.width / 2f,
                )
            }
            onDispose { viewer.place(picId, null) }
        }
    }
    val haptic = LocalHapticFeedback.current
    val menus = LocalContextMenus.current
    val originUrl = photoViewData?.picItems?.getOrNull(photoViewData.index)?.originUrl
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val floors = LocalPhotoFloors.current
    // Loads the picture if it waits for a tap, then opens it in the viewer
    val open = {
        if (!shouldLoad) {
            shouldLoad = true
        } else if (photoViewData != null) {
            viewer?.open(
                data = photoViewData,
                from = coords.windowRect(),
                thumbnail = layoutHolder.memoryCacheKey,
                aspect = layoutHolder.aspectRatio,
                floors = floors,
            )
        }
    }
    val moreLabel = stringResource(R.string.btn_more)
    val density = LocalDensity.current
    // The picture's menu for a press [at] in the window, under a look at the picture where the
    // thumbnail is only part of it
    val showMenu: (Offset) -> Unit = { at ->
        val from = coords.windowRect()
        val aspect = layoutHolder.aspectRatio
        val peek = if (viewer != null && contentScale == ContentScale.Crop && from != null && aspect > 0f) PhotoPeek(at, density) else null
        layoutHolder.peek = peek
        if (menus != null && originUrl != null) {
            menus.show(
                items = photoMenuItems(context, originUrl),
                anchor = Rect(at, Size.Zero),
                preview = if (peek == null || from == null || viewer == null || photoViewData == null) null else {
                    photoPreview(peek, originUrl, from, aspect, layoutHolder.memoryCacheKey) { place, share ->
                        viewer.open(photoViewData, from = place, thumbnail = layoutHolder.memoryCacheKey, aspect = aspect, floors = floors, share = share)
                        menus.handOver { viewer.awaitSettled() }
                    }
                },
            )
        }
    }

    Box(
        modifier = Modifier
            .pointerInput(enableClick, photoViewData, viewer, originUrl) {
                if (enableClick) {
                    detectTapGestures(
                        onLongPress = if (menus != null && originUrl != null) {
                            { offset ->
                                if (shouldLoad) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val anchorAt = coords.localToWindow(offset) ?: offset
                                    layoutHolder.menuOpen = true
                                    layoutHolder.pressedAt = anchorAt
                                    // What a drag would carry under the finger, from the cache only: a
                                    // long press that never drags costs no traffic
                                    layoutHolder.dragShadow = null
                                    scope.launch {
                                        val loaded = context.loadBitmap(imageUri) {
                                            size(DragShadowPixels)
                                            networkCachePolicy(CachePolicy.DISABLED)
                                        }
                                        if (layoutHolder.menuOpen) layoutHolder.dragShadow = loaded
                                    }
                                    showMenu(anchorAt)
                                }
                            }
                        } else {
                            null
                        },
                        onTap = { open() },
                    )
                }
            }
            // A right click opens the menu where it lands; with no finger held, nothing drags out
            .onSecondaryClick(enabled = enableClick && menus != null && originUrl != null && shouldLoad) { at ->
                if (menus != null && originUrl != null) {
                    showMenu(coords.localToWindow(at) ?: at)
                    layoutHolder.peek?.fingerLifted()
                }
            }
            // The taps above, for screen readers too; the menu opens at the picture's middle
            .semantics {
                if (enableClick) {
                    onClick {
                        open()
                        true
                    }
                    if (menus != null && originUrl != null && shouldLoad) {
                        onLongClick(label = moreLabel) {
                            val center = coords.windowRect()?.center ?: Offset.Zero
                            showMenu(center)
                            layoutHolder.peek?.fingerLifted()
                            true
                        }
                    }
                }
            }
            .pointerInput(menus, originUrl, imageUri) {
                if (menus == null) return@pointerInput
                val dragDistance = DragOutDistance.toPx()
                val menuMargin = DragOutMenuMargin.toPx()
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            if (layoutHolder.menuOpen) menus.liftFinger(coords.localToWindow(change.position) ?: change.position)
                            layoutHolder.menuOpen = false
                            layoutHolder.dragShadow = null
                            layoutHolder.peek?.fingerLifted()
                            layoutHolder.peek = null
                            break
                        }
                        if (!layoutHolder.menuOpen) continue
                        val position = coords.localToWindow(change.position) ?: continue
                        val moved = position - layoutHolder.pressedAt
                        // Up and down, the finger reads a tall picture held up
                        val peek = layoutHolder.peek
                        peek?.fingerAt(position)
                        val reading = peek?.isTall == true && abs(moved.y) >= abs(moved.x)
                        // Away from the press and not toward the menu, the finger lifts the picture
                        // itself: the menu goes and the picture drags out, for an app beside this one
                        val towardMenu = menus.bounds?.let {
                            it.inflate(menuMargin).contains(position) ||
                                it.distanceTo(layoutHolder.pressedAt) - it.distanceTo(position) > moved.getDistance() / 2
                        } == true
                        if (originUrl != null && !reading && !towardMenu && moved.getDistance() > dragDistance) {
                            val shadow = layoutHolder.dragShadow
                            layoutHolder.menuOpen = false
                            layoutHolder.dragShadow = null
                            layoutHolder.peek = null
                            menus.dismiss()
                            view.startPictureDrag(original = originUrl, shownUrl = imageUri, shown = shadow)
                            break
                        }
                        menus.moveFinger(position)
                    }
                }
            }
            .then(modifier)
    ) {
        ContentImage(
            imageUri = imageUri,
            load = shouldLoad,
            shape = shape,
            onSuccess = {
                layoutHolder.aspectRatio = it.result.image.height.toFloat() / it.result.image.width
                layoutHolder.memoryCacheKey = it.result.memoryCacheKey
            },
            modifier = Modifier
                .fillMaxSize()
                .trackCoordinates(coords),
            contentDescription = contentDescription,
            contentScale = contentScale,
        )
    }
}

@Composable
fun NetworkImage(
    imageUriProvider: () -> String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    photoViewDataProvider: (() -> PhotoViewData)? = null,
    contentScale: ContentScale = ContentScale.Fit,
    skipNetworkCheck: Boolean = false,
    shape: Shape? = null,
) {
    val imageUri by rememberUpdatedState(newValue = imageUriProvider())
    val photoViewData by rememberUpdatedState(newValue = photoViewDataProvider?.invoke())

    NetworkImage(
        imageUri = imageUri,
        contentDescription = contentDescription,
        modifier = modifier,
        photoViewData = photoViewData,
        contentScale = contentScale,
        skipNetworkCheck = skipNetworkCheck,
        shape = shape,
    )
}

private fun Rect.distanceTo(point: Offset): Float =
    Offset(point.x - point.x.coerceIn(left, right), point.y - point.y.coerceIn(top, bottom)).getDistance()

/** How far from a long press the finger moves, not toward the menu, before the picture drags out. */
private val DragOutDistance = 32.dp

/** The size the picture under a dragging finger is decoded at. */
private const val DragShadowPixels = 480

/** How near the menu the finger counts as heading into it rather than dragging. */
private val DragOutMenuMargin = 16.dp
