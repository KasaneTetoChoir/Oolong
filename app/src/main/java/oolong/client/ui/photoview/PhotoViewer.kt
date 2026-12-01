package oolong.client.ui.photoview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.memory.MemoryCache
import oolong.client.R
import oolong.client.media.ImageUtil
import oolong.client.model.PhotoViewData
import oolong.client.navigation.Navigator
import oolong.client.navigation.ThreadKey
import oolong.client.ui.designsystem.ContextMenuHost
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.videoview.LocalVideoViewer
import oolong.client.ui.videoview.VideoViewerOverlay
import oolong.client.ui.videoview.rememberVideoViewer
import oolong.client.util.TiebaUtil

/** Pictures opened out of a thumbnail: where it sat, and what it already showed. */
@Immutable
internal data class PhotoOpening(
    val data: PhotoViewData,
    /** The thumbnail's bounds in the window, or null to open in place. */
    val from: Rect?,
    /** The picture the thumbnail showed, to show until the original arrives. */
    val thumbnail: MemoryCache.Key?,
    /** Height over width of the picture, or 0 when not known. */
    val aspect: Float,
    val id: Long,
    /** Where the pictures' floors are told and gone to ([LocalPhotoFloors]); null where they aren't. */
    val floors: PhotoFloors?,
)

/** Tells the floor a picture's post is on and goes to it: in the thread under the viewer, or by opening the thread. */
@Stable
interface PhotoFloors {
    /** The floor of post [postId], or null when not known, as while the thread hasn't loaded it. */
    fun floorOf(postId: Long): Int?

    /** Goes to post [postId] of thread [threadId]. */
    fun show(threadId: Long, postId: Long)

    /** Whether going to a floor opens another page, which the viewer then closes over at once. */
    val opensPage: Boolean get() = false
}

/** Outside a thread, where floors aren't known: going to one opens the thread at it. */
@Stable
class ThreadOpeningFloors(private val navigator: Navigator) : PhotoFloors {
    override fun floorOf(postId: Long): Int? = null

    override fun show(threadId: Long, postId: Long) = navigator.navigate(ThreadKey(threadId = threadId, postId = postId))

    override val opensPage: Boolean get() = true
}

/** Where pictures opened here have their floors told and gone to; null where they have none. */
val LocalPhotoFloors = staticCompositionLocalOf<PhotoFloors?> { null }

/** Where a thumbnail is in the window, and whether enough of it shows to close back into. */
@Immutable
internal data class PhotoThumbnail(val bounds: Rect, val visible: Boolean)

/**
 * The picture viewer over the whole window. Pages open it from their thumbnails, which tell it
 * where they are so it can grow out of them and shrink back into them.
 */
@Stable
class PhotoViewer internal constructor() {
    internal var opening by mutableStateOf<PhotoOpening?>(null)
        private set

    /** The thumbnails on screen, by picture id. */
    internal val thumbnails = mutableStateMapOf<String, PhotoThumbnail>()

    private var opened = 0L

    /**
     * Shows [data], growing out of [from] when given.
     *
     * @param thumbnail what the thumbnail showed, kept on screen until the original arrives
     * @param aspect the picture's height over its width, or 0 when not known
     * @param floors where the pictures' floors are told and gone to ([LocalPhotoFloors])
     */
    fun open(
        data: PhotoViewData,
        from: Rect? = null,
        thumbnail: MemoryCache.Key? = null,
        aspect: Float = 0f,
        floors: PhotoFloors? = null,
    ) {
        opening = PhotoOpening(data, from, thumbnail, aspect, ++opened, floors)
    }

    /** Notes where picture [picId]'s thumbnail is; [bounds] null when it leaves the screen. */
    fun place(picId: String, bounds: Rect?, visible: Boolean = true) {
        if (bounds == null) thumbnails.remove(picId) else thumbnails[picId] = PhotoThumbnail(bounds, visible)
    }

    internal fun closed() {
        opening = null
    }
}

/** The window's picture viewer; null where there is none, as in previews and tests. */
val LocalPhotoViewer = staticCompositionLocalOf<PhotoViewer?> { null }

/** Draws [content] with the picture and video viewers and context menus over it, ready for pictures and videos to open. */
@Composable
fun PhotoViewerHost(content: @Composable () -> Unit) {
    val viewer = remember { PhotoViewer() }
    val videoViewer = rememberVideoViewer(LocalContext.current)
    var origin by remember { mutableStateOf(Offset.Zero) }
    CompositionLocalProvider(LocalPhotoViewer provides viewer, LocalVideoViewer provides videoViewer) {
        Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
            ContextMenuHost {
                content()
                // Under the menus, for the speed menu to open over the video and the more menu over the picture
                videoViewer.opening?.let { opening ->
                    key(opening.id) {
                        VideoViewerOverlay(viewer = videoViewer, opening = opening, origin = origin)
                    }
                }
                viewer.opening?.let { opening ->
                    key(opening.id) {
                        PhotoViewerOverlay(viewer = viewer, opening = opening, origin = origin)
                    }
                }
            }
        }
    }
}

/** What a long press on the picture at [url], its original, offers: saving, sharing or copying its link. */
@Composable
fun photoMenuItems(url: String): List<ContextMenuItem> {
    val context = LocalContext.current
    val download = stringResource(id = R.string.desc_download_pic)
    val shareLabel = stringResource(id = R.string.title_share_pic)
    val copyLink = stringResource(id = R.string.title_copy_link)
    return remember(url, download, shareLabel, copyLink) {
        listOf(
            ContextMenuItem(Symbols.Download, download) { ImageUtil.download(context, url) },
            ContextMenuItem(Symbols.Share, shareLabel) { share(context, url) },
            ContextMenuItem(Symbols.Link, copyLink) { TiebaUtil.copyText(context, url) },
        )
    }
}
