package oolong.client.ui.appwidget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.state.PreferencesGlanceStateDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Loads the widgets about the user's own forums again when what they show changed in the app:
 * a forum followed, unfollowed or signed in to, or another account logged in. Otherwise they
 * would wait for the system's next update, up to half an hour, to catch up.
 */
internal object WidgetUpdates {
    /** Signing in to every forum changes them one after another; one load after the last will do. */
    private const val SETTLE_MILLIS = 2_000L

    private val receiverClasses = listOf(
        HotTopicsWidgetReceiver::class.java,
        ThreadRankingWidgetReceiver::class.java,
        ForumHotWidgetReceiver::class.java,
        ForumsWidgetReceiver::class.java,
        TopicsAndForumsWidgetReceiver::class.java,
    )

    private fun hasAnyPlacedWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return receiverClasses.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    @OptIn(FlowPreview::class)
    fun follow(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        // Run off the main thread so startup never waits on widget IPCs or Hilt/Room initialization
        scope.launch(Dispatchers.IO) {
            if (hasAnyPlacedWidgets(app)) {
                // Whatever the launcher shows of them, after an update or a restart, is drawn again
                drawAll(app)
            }
            val entryPoint = app.widgetEntryPoint
            merge(
                entryPoint.followedForums().changes,
                entryPoint.home().account.drop(1).map { },
            ).debounce(SETTLE_MILLIS).collect {
                if (hasAnyPlacedWidgets(app)) {
                    refreshAll(app, ForumsWidget())
                    refreshAll(app, ForumHotWidget())
                    refreshAll(app, TopicsAndForumsWidget())
                }
            }
        }
    }

    /** Draws every placed widget of every kind again, from what each kept and then freshly. */
    suspend fun drawAll(context: Context) {
        listOf(HotTopicsWidget(), ThreadRankingWidget(), ForumHotWidget(), ForumsWidget(), TopicsAndForumsWidget()).forEach {
            runCatching { it.updateAll(context) }
        }
    }

    /** Has every placed [widget] of its kind load afresh, whether it is showing now or not. */
    suspend fun refreshAll(context: Context, widget: GlanceAppWidget) {
        val manager = GlanceAppWidgetManager(context)
        manager.getGlanceIds(widget.javaClass).forEach { id ->
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) {
                it.toMutablePreferences().apply { this[RefreshKey] = System.currentTimeMillis() }
            }
            widget.update(context, id)
        }
    }
}
