package oolong.client.ui.appwidget

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import java.util.Date
import kotlin.math.roundToInt

/** [dp] in the screen's pixels, for sizing bitmaps. */
internal fun Context.px(dp: Dp): Int = (dp.value * resources.displayMetrics.density).roundToInt()

/** When something was loaded, as the system's clock shows the time. */
internal fun Context.clock(time: Long): String = DateFormat.getTimeFormat(this).format(Date(time))

/** [bitmap] at [size], or a quiet square in its place when there is none. */
@Composable
internal fun WidgetPicture(bitmap: Bitmap?, size: Dp, radius: Dp, modifier: GlanceModifier = GlanceModifier) {
    if (bitmap != null) {
        Box(modifier = modifier.size(size)) {
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = GlanceModifier.size(size),
            )
            // Dimmed at night, as pictures in the app are: a white screenshot would glare off the
            // dark surface. Only where the veil can take the picture's rounded corners
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Settings.of(LocalContext.current)[SettingKeys.ImageDarkenWhenNightMode]) {
                Box(modifier = GlanceModifier.size(size).background(WidgetColors.pictureDim).cornerRadius(radius)) {}
            }
        }
    } else {
        val rounded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) GlanceModifier.cornerRadius(radius) else GlanceModifier
        Box(modifier = modifier.size(size).background(WidgetColors.placeholder).then(rounded)) {}
    }
}

/** A small label such as 新 or 热 after a topic's name. */
@Composable
internal fun WidgetTag(text: String, color: ColorProvider, container: ColorProvider) {
    val rounded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) GlanceModifier.cornerRadius(5.dp) else GlanceModifier
    Text(
        text = text,
        style = TextStyle(color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
        maxLines = 1,
        modifier = GlanceModifier.background(container).then(rounded).padding(horizontal = 4.dp, vertical = 0.dp),
    )
}

/** A forum's avatar, with the signed-in mark at its corner when [signedIn]. */
@Composable
internal fun ForumAvatar(bitmap: Bitmap?, size: Dp, signedIn: Boolean, mark: Dp) {
    // The mark hangs off the avatar's corner, so the box is wider than the avatar by a little
    Box(contentAlignment = Alignment.BottomEnd, modifier = GlanceModifier.size(size + mark / 4)) {
        Box(contentAlignment = Alignment.TopStart, modifier = GlanceModifier.size(size + mark / 4)) {
            WidgetPicture(bitmap, size, radius = size * 0.3f)
        }
        if (signedIn) {
            Image(provider = ImageProvider(oolong.client.R.drawable.appwidget_signed), contentDescription = null, modifier = GlanceModifier.size(mark))
        }
    }
}

/** Loads a widget again, as a tap on its failed-to-load message asks. */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) {
            it.toMutablePreferences().apply { this[RefreshKey] = System.currentTimeMillis() }
        }
        val manager = GlanceAppWidgetManager(context)
        val widgets: List<GlanceAppWidget> = listOf(HotTopicsWidget(), ThreadRankingWidget(), ForumHotWidget(), ForumsWidget(), TopicsAndForumsWidget())
        widgets.firstOrNull { glanceId in manager.getGlanceIds(it.javaClass) }?.update(context, glanceId)
    }
}

internal val refreshWidget get() = actionRunCallback<RefreshWidgetAction>()

/** What a widget shows: [value] once there is one, else null while [loading] or after the load failed. */
internal data class Shown<T>(val value: T?, val loading: Boolean)

/** Set to the time by a tap asking a widget to load again; widgets load again whenever it changes. */
internal val RefreshKey = longPreferencesKey("refresh")

/**
 * What [load] gives: first what was kept from the last load, at once, then a fresh load. [initial]
 * is what was kept for the first [what], read before the widget showed.
 *
 * Asked again for the same [what], as [refresh] changes, what shows stays until the fresh load
 * replaces it: each change sends every size's layout to the launcher again, which some launchers
 * (HyperOS's) redraw visibly, so a widget mustn't pass through its kept or an empty state. Asked
 * for something else, it shows what was kept for that first, if anything was.
 *
 * Loading here rather than before the content is provided is what makes a widget that is already
 * showing load again: an update to a running widget only recomposes it.
 *
 * Every size of a widget is composed apart and asks for the same; [kind], the widget's kind, with
 * [what] and [refresh] tells them apart from other loads, so the sizes share one load.
 */
@Composable
internal fun <T : Any> rememberShown(kind: Any, initial: T?, vararg what: Any?, refresh: Any?, load: suspend (fresh: Boolean) -> T?): Shown<T> {
    val shownFor = remember { arrayOfNulls<Any?>(1) }
    val shown by produceState(Shown(initial, loading = true), *what, refresh) {
        val same = shownFor[0]?.let { (it as Array<*>).contentEquals(what) } ?: true
        if (!same) load(false)?.let { value = Shown(it, loading = true) }
        shownFor[0] = arrayOf(*what)
        val fresh = SharedLoads.load(listOf(kind, refresh, *what)) { load(true) }
        // A failed load keeps what shows, if anything does
        if (fresh != null || value.value == null) value = Shown(fresh, loading = false)
    }
    return shown
}

/**
 * Loads that the sizes of a widget, composed one beside another, share: one asked for while the
 * same is on its way, or just came, takes its result instead of loading again.
 */
private object SharedLoads {
    /** How long a load's result stands for the sizes composed after it. */
    private const val KEEP_MILLIS = 10_000L

    private class Entry {
        val result = CompletableDeferred<Any?>()

        /** When the load ended, 0 while it runs. */
        var doneAt = 0L
    }

    private val entries = HashMap<List<Any?>, Entry>()

    @OptIn(DelicateCoroutinesApi::class)
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> load(key: List<Any?>, load: suspend () -> T): T {
        var started = false
        val entry = synchronized(entries) {
            val now = SystemClock.elapsedRealtime()
            entries.values.removeAll { it.doneAt != 0L && now - it.doneAt > KEEP_MILLIS }
            entries.getOrPut(key) {
                started = true
                Entry()
            }
        }
        // Not tied to the size that asked first, which may leave before the rest
        if (started) {
            GlobalScope.launch(Dispatchers.IO) {
                val result = runCatching { load() }
                synchronized(entries) { entry.doneAt = SystemClock.elapsedRealtime() }
                result.fold({ entry.result.complete(it) }, { entry.result.completeExceptionally(it) })
            }
        }
        return entry.result.await() as T
    }
}

/**
 * How [room] splits into rows of about [ideal] height, never less than [least]: how many, at most
 * [most], and how tall each, sharing all the room between them so none is left at the bottom.
 * With fewer items than would fill it, rows grow to at most half again their ideal height.
 */
internal fun fitRows(room: Dp, ideal: Dp, least: Dp, most: Int): Pair<Int, Dp> {
    if (room <= 0.dp || most <= 0) return 0 to ideal
    // A column of a widget holds ten children at most; the rows go in one of their own
    var rows = (room / ideal).roundToInt().coerceIn(1, minOf(most, MaxColumnChildren))
    while (rows > 1 && room / rows < least) rows--
    return rows to minOf(room / rows, ideal * 1.5f)
}

/** How many children a widget's column or row may hold; any past these are dropped. */
private const val MaxColumnChildren = 10

/**
 * The sizes each widget is laid out for. The system shows the largest that fits the widget's
 * real size, so a widget never depends on the size its launcher reports, which some launchers
 * (HyperOS's among them) get wrong until the widget is resized. Most lists only change with
 * height, so their sizes are all narrow and step through heights; the system takes sixteen at
 * most.
 */
internal object WidgetSizes {
    private fun of(width: Int, vararg heights: Int) = heights.map { DpSize(width.dp, it.dp) }

    private fun responsive(sizes: List<DpSize>): SizeMode.Responsive {
        check(sizes.size <= 16) { "a widget takes sixteen sizes at most" }
        return SizeMode.Responsive(sizes.toSet())
    }

    /** One column of rows, whatever the width. */
    val List = responsive(of(100, 100, 124, 148, 172, 196, 220, 250, 280, 310, 340, 380, 430, 490))

    /** The hot topics: one cover when narrow; a list, led by a large first topic once tall. */
    val Topics = responsive(of(100, 100) + of(200, 100, 124, 148, 172, 196, 220, 250, 300, 340, 380, 430, 490))

    /** A forum's threads: two lines each when narrow, one with its picture when wide. */
    val Forum = responsive(of(100, 100, 160, 220, 290, 360) + of(200, 100, 130, 160, 190, 220, 250, 290, 340, 400, 470))

    /** The hot topics over a row of forums, at least three cells tall. */
    val Mix = responsive(of(100, 200, 230, 260, 290, 320, 350, 390, 430, 480, 540))

    /** A grid of forums: where another column or row fits. */
    val Grid = responsive(listOf(100, 228, 304, 380).flatMap { of(it, 100, 140, 216, 296) })
}
