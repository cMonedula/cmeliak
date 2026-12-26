package sk.cmeliak.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.ui.FavoriteRoutesStore
import java.time.LocalDate
import java.time.LocalTime

class CmeliakFavoriteRouteWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = goAsync()
        WidgetRefreshCoordinator.ioScope.launch {
            try {
                for (id in idsCopy) {
                    updateWidgetNow(appCtx, appWidgetManager, id)
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetConfigStore.delete(context, appWidgetIds)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (id in appWidgetIds) editor.remove("reversed_$id")
        editor.apply()
    }

    companion object {
        private const val PREFS = "cmeliak_fav_widget"
        private const val KEY_REVERSED = "reversed"
        const val ACTION_SWAP = "sk.cmeliak.app.FAV_WIDGET_SWAP"
        const val ACTION_REFRESH = "sk.cmeliak.app.FAV_WIDGET_REFRESH"

        internal suspend fun toggleReversedAndRefresh(
            context: Context,
            appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        ) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val key = "reversed_$appWidgetId"
                val rev = !prefs.getBoolean(key, prefs.getBoolean(KEY_REVERSED, false))
                prefs.edit().putBoolean(key, rev).apply()
                updateWidgetNow(appCtx, AppWidgetManager.getInstance(appCtx), appWidgetId)
            } else {
                val rev = !prefs.getBoolean(KEY_REVERSED, false)
                prefs.edit().putBoolean(KEY_REVERSED, rev).apply()
                refreshAllNow(appCtx)
            }
        }

        fun refreshAll(context: Context) {
            WidgetRefreshCoordinator.enqueueFavoriteRoutes(context)
        }

        internal suspend fun refreshAllNow(context: Context) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, CmeliakFavoriteRouteWidget::class.java))
            for (id in ids) updateWidgetNow(appCtx, mgr, id)
        }

        private fun formatDuration(minutes: Int): String {
            val safe = minutes.coerceAtLeast(1)
            return if (safe >= 60) {
                val h = safe / 60
                val m = safe % 60
                if (m == 0) "$h h" else "$h h $m min"
            } else {
                "$safe min"
            }
        }

        internal suspend fun updateWidgetNow(context: Context, mgr: AppWidgetManager, widgetId: Int) =
            withContext(Dispatchers.IO) {
            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_route)
            val config = WidgetThemeApplier.apply(
                context = context,
                views = views,
                appWidgetId = widgetId,
                rootId = android.R.id.background,
                pillIds = intArrayOf(R.id.widget_fav_swap, R.id.widget_fav_refresh),
                textPrimaryIds = intArrayOf(
                    R.id.widget_fav_title,
                    R.id.widget_fav_row1_time,
                    R.id.widget_fav_row2_time,
                    R.id.widget_fav_row3_time,
                    R.id.widget_fav_row4_time
                ),
                textSecondaryIds = intArrayOf(
                    R.id.widget_fav_row1_trains,
                    R.id.widget_fav_row2_trains,
                    R.id.widget_fav_row3_trains,
                    R.id.widget_fav_row4_trains,
                    R.id.widget_fav_row2_dur,
                    R.id.widget_fav_row3_dur,
                    R.id.widget_fav_row4_dur
                ),
                accentTextIds = intArrayOf(
                    R.id.widget_fav_swap,
                    R.id.widget_fav_refresh,
                    R.id.widget_fav_row1_dur
                ),
                dividerIds = intArrayOf(R.id.widget_route_divider)
            )
            val timeIds = intArrayOf(
                R.id.widget_fav_row1_time,
                R.id.widget_fav_row2_time,
                R.id.widget_fav_row3_time,
                R.id.widget_fav_row4_time
            )
            val trainsIds = intArrayOf(
                R.id.widget_fav_row1_trains,
                R.id.widget_fav_row2_trains,
                R.id.widget_fav_row3_trains,
                R.id.widget_fav_row4_trains
            )
            val durIds = intArrayOf(
                R.id.widget_fav_row1_dur,
                R.id.widget_fav_row2_dur,
                R.id.widget_fav_row3_dur,
                R.id.widget_fav_row4_dur
            )
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val reversed = prefs.getBoolean("reversed_$widgetId", prefs.getBoolean(KEY_REVERSED, false))
            var resolvedOrig: Stop? = null
            var resolvedDest: Stop? = null
            runCatching {
                val (graph, router) = GtfsRepository(context.applicationContext).ensureLoaded()
                val customPair = if (config.customOriginStopName.isNotBlank() && config.customDestStopName.isNotBlank()) {
                    val o = graph.findBestStop(config.customOriginStopName)
                    val d = graph.findBestStop(config.customDestStopName)
                    if (o != null && d != null && o.index != d.index) o to d else null
                } else {
                    null
                }
                val baseRoute = customPair ?: FavoriteRoutesStore(context.applicationContext).load(graph).firstOrNull()
                val orig = if (reversed) baseRoute?.second else baseRoute?.first
                val dest = if (reversed) baseRoute?.first else baseRoute?.second
                resolvedOrig = orig
                resolvedDest = dest

                if (orig != null && dest != null) {
                    views.setTextViewText(R.id.widget_fav_title, "${orig.name} → ${dest.name}")
                    val res = router.search(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = LocalDate.now(),
                        earliestDepSec = LocalTime.now().toSecondOfDay(),
                        maxResults = 4
                    )
                    for (i in 0..3) {
                        val j = res.journeys.getOrNull(i)
                        if (j != null) {
                            val trains = j.legs.filterIsInstance<JourneyLeg.TrainLeg>().joinToString(", ") { it.trainLabel }
                            views.setViewVisibility(timeIds[i], View.VISIBLE)
                            views.setViewVisibility(durIds[i], View.VISIBLE)
                            views.setTextViewText(timeIds[i], "${formatGtfsTime(j.depSec)} → ${formatGtfsTime(j.arrSec)}")
                            views.setTextViewText(trainsIds[i], trains)
                            views.setTextViewText(durIds[i], formatDuration(j.durationMinutes))
                        } else {
                            views.setViewVisibility(timeIds[i], View.GONE)
                            views.setViewVisibility(durIds[i], View.GONE)
                            views.setTextViewText(trainsIds[i], if (i == 0) context.getString(R.string.widget_route_no_more_today) else "")
                        }
                    }
                } else {
                    views.setTextViewText(R.id.widget_fav_title, context.getString(R.string.widget_route_title_default))
                    for (i in 0..3) {
                        views.setViewVisibility(timeIds[i], View.GONE)
                        views.setViewVisibility(durIds[i], View.GONE)
                        views.setTextViewText(trainsIds[i], if (i == 0) context.getString(R.string.widget_route_empty_hint) else "")
                    }
                }
            }

            val swapPending = PendingIntent.getBroadcast(
                context,
                4000 + widgetId,
                Intent(context, CmeliakWidgetActionReceiver::class.java).apply {
                    action = ACTION_SWAP
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_fav_swap, swapPending)

            val refreshPending = PendingIntent.getBroadcast(
                context,
                5000 + widgetId,
                Intent(context, CmeliakWidgetActionReceiver::class.java).apply {
                    action = ACTION_REFRESH
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_fav_refresh, refreshPending)

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                val orig = resolvedOrig
                val dest = resolvedDest
                when {
                    orig != null && dest != null -> {
                        action = AppShortcutsManager.ACTION_OPEN_FAVORITE_ROUTE
                        putExtra(AppShortcutsManager.EXTRA_ORIGIN_ID, orig.id)
                        putExtra(AppShortcutsManager.EXTRA_DEST_ID, dest.id)
                        putExtra(AppShortcutsManager.EXTRA_ORIGIN_NAME, orig.name)
                        putExtra(AppShortcutsManager.EXTRA_DEST_NAME, dest.name)
                    }
                    config.customOriginStopName.isNotBlank() && config.customDestStopName.isNotBlank() -> {
                        action = AppShortcutsManager.ACTION_OPEN_FAVORITE_ROUTE
                        val fallbackOrig = if (reversed) config.customDestStopName else config.customOriginStopName
                        val fallbackDest = if (reversed) config.customOriginStopName else config.customDestStopName
                        putExtra(AppShortcutsManager.EXTRA_ORIGIN_NAME, fallbackOrig)
                        putExtra(AppShortcutsManager.EXTRA_DEST_NAME, fallbackDest)
                    }
                    else -> {
                        action = CmeliakTicketWidget.ACTION_OPEN_SEARCH
                    }
                }
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openApp = PendingIntent.getActivity(
                context,
                6000 + widgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(android.R.id.background, openApp)

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
