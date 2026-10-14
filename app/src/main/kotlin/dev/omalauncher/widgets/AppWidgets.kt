package dev.omalauncher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/** An Android app's widget on the home grid, drawn by [AppWidgets.host]. */
data class AppWidgetItem(
    val id: Int,
    val info: AppWidgetProviderInfo,
    override val page: Int,
    override val size: Pair<Int, Int>,
    override val minSize: Pair<Int, Int>,
) : HomeItem {
    override val key get() = "$KEY_PREFIX$id"

    companion object {
        const val KEY_PREFIX = "appwidget:"
    }
}

/**
 * The fewest cells a tile needs to be [px] long, from how long tiles of one and of two cells are
 * ([one], [two]): n cells are n * cell - gap long.
 */
internal fun cellsFor(
    px: Int,
    one: Int,
    two: Int,
): Int {
    val cell = two - one
    return ceil((px + cell - one) / cell.toFloat()).toInt().coerceAtLeast(1)
}

/**
 * Android's own widgets on home, hosted as stock launchers host them. Which widget ids are on which
 * page is saved as `{"v": 1, "data": [{"id": 12, "page": 1}, ...]}` in the "app_widgets"
 * preferences; their cells are in [WidgetLayout], like every other tile's.
 */
class AppWidgets(
    private val context: Context,
    private val layout: WidgetLayout,
) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
    val host = AppWidgetHost(context, HOST_ID)
    private val prefs = context.getSharedPreferences("app_widgets", Context.MODE_PRIVATE)

    /** Placed widgets: id to page. */
    private val placed = mutableStateListOf<Pair<Int, Int>>()

    /** Each placed widget's provider, looked up once: it's a call into the system. */
    private val infos = HashMap<Int, AppWidgetProviderInfo>()

    init {
        (Versioned.read(prefs.getString(KEY, null), VERSION) as? JSONArray)?.let { a ->
            for ((id, page) in a.mapObjects { it.getInt("id") to it.optInt("page", 1) }) {
                // A widget whose app was uninstalled is gone from Android too.
                val info = manager.getAppWidgetInfo(id) ?: continue
                infos[id] = info
                placed += id to page
            }
        }
    }

    /** The widgets the phone's apps offer, by app and then name. */
    fun providers(): List<AppWidgetProviderInfo> {
        val pm = context.packageManager
        // Each label looked up once: a comparator would ask the system again on every comparison.
        return manager.installedProviders
            .filter { it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
            .map { Triple(it, appLabel(it).lowercase(), it.loadLabel(pm).lowercase()) }
            .sortedWith(compareBy({ it.second }, { it.third }))
            .map { it.first }
    }

    /** The name of the app [info]'s widget comes from. */
    fun appLabel(info: AppWidgetProviderInfo): String {
        val pm = context.packageManager
        val pkg = info.provider.packageName
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    fun items(): List<AppWidgetItem> =
        placed.mapNotNull { (id, page) ->
            val info = infos[id] ?: return@mapNotNull null
            val size = cells(info.minWidth, info.minHeight)
            val resizable = info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE
            val min = if (resizable) cells(info.minResizeWidth.takeIf { it > 0 } ?: info.minWidth, info.minResizeHeight.takeIf { it > 0 } ?: info.minHeight) else size
            AppWidgetItem(id, info, page, size, min)
        }

    /** Cells a widget of [width] by [height] pixels needs on today's grid; see [WidgetLayout.tilePx]. */
    private fun cells(
        width: Int,
        height: Int,
    ): Pair<Int, Int> {
        val metrics = context.resources.displayMetrics
        val (w1, h1) = layout.tilePx(1 to 1, metrics)
        val (w2, h2) = layout.tilePx(2 to 2, metrics)
        return cellsFor(width, w1, w2).coerceAtMost(GRID_COLUMNS) to cellsFor(height, h1, h2)
    }

    /**
     * Starts adding [info]'s widget: a new id, bound to it if Android already lets us. Returns the id
     * and, when the user has to allow it first, the intent that asks them.
     */
    fun start(info: AppWidgetProviderInfo): Pair<Int, Intent?> {
        val id = host.allocateAppWidgetId()
        if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) return id to null
        return id to
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
    }

    /** The widget's settings, which it asks for before it's placed; null when it has none, or they can wait. */
    fun configureIntent(
        id: Int,
        info: AppWidgetProviderInfo,
    ): Intent? {
        val component = info.configure ?: return null
        if (Build.VERSION.SDK_INT >= 31 && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0) return null
        return Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).setComponent(component).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
    }

    /** Puts the bound widget [id] on [page]; the grid finds it a cell, or a page with room. */
    fun place(
        id: Int,
        page: Int,
    ) {
        val info = manager.getAppWidgetInfo(id) ?: return discard(id)
        infos[id] = info
        placed += id to page
        save()
    }

    /** Gives back an id that was never placed: the user said no, or the widget's settings were cancelled. */
    fun discard(id: Int) {
        runCatching { host.deleteAppWidgetId(id) }.onFailure { Log.w(TAG, "cannot free widget $id", it) }
    }

    fun remove(key: String) {
        val id = key.removePrefix(AppWidgetItem.KEY_PREFIX).toIntOrNull() ?: return
        placed.removeAll { it.first == id }
        infos.remove(id)
        discard(id)
        save()
    }

    fun move(
        key: String,
        page: Int,
    ) {
        val id = key.removePrefix(AppWidgetItem.KEY_PREFIX).toIntOrNull() ?: return
        val i = placed.indexOfFirst { it.first == id }
        if (i >= 0) placed[i] = id to page
        save()
    }

    /** Widgets update only while the host listens: while a home screen is showing. */
    fun listen(on: Boolean) {
        runCatching { if (on) host.startListening() else host.stopListening() }.onFailure { Log.w(TAG, "widget host", it) }
    }

    private fun save() {
        val data = JSONArray(placed.map { (id, page) -> JSONObject().put("id", id).put("page", page) })
        prefs.edit().putString(KEY, Versioned.write(VERSION, data)).apply()
    }

    private companion object {
        const val TAG = "appwidgets"
        const val KEY = "placed"
        const val VERSION = 1

        /** Our host's id with Android; ids allocated under it are ours. */
        const val HOST_ID = 1024
    }
}
