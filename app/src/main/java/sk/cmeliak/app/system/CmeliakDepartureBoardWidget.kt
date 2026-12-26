package sk.cmeliak.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.ui.FavoriteRoutesStore
import sk.cmeliak.app.ui.theme.AppUiStyle
import java.time.LocalDate
import java.time.LocalTime

class CmeliakDepartureBoardWidget : AppWidgetProvider() {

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
    }

    companion object {
        const val ACTION_REFRESH = "sk.cmeliak.app.BOARD_WIDGET_REFRESH"
        const val ACTION_OPEN_DEPARTURE_STATION = "sk.cmeliak.app.BOARD_WIDGET_OPEN_STATION"
        const val EXTRA_STATION_ID = "extra_station_id"
        const val EXTRA_STATION_NAME = "extra_station_name"

        fun refreshAll(context: Context) {
            WidgetRefreshCoordinator.enqueueDepartureBoards(context)
        }

        internal suspend fun refreshAllNow(context: Context) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, CmeliakDepartureBoardWidget::class.java))
            for (id in ids) updateWidgetNow(appCtx, mgr, id)
        }

        internal suspend fun updateWidgetNow(context: Context, mgr: AppWidgetManager, widgetId: Int) =
            withContext(Dispatchers.IO) {
            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_board)
            val style = AppUiStyle.load(context)
            val config = WidgetThemeApplier.apply(
                context = context,
                views = views,
                appWidgetId = widgetId,
                rootId = android.R.id.background,
                pillIds = intArrayOf(R.id.widget_board_refresh),
                textPrimaryIds = intArrayOf(
                    R.id.widget_board_title,
                    R.id.widget_board_row1_route
                ),
                textSecondaryIds = intArrayOf(
                    R.id.widget_board_updated,
                    R.id.widget_board_row2_route,
                    R.id.widget_board_row3_route,
                    R.id.widget_board_row4_route,
                    R.id.widget_board_row5_route,
                    R.id.widget_board_row2_time,
                    R.id.widget_board_row3_time,
                    R.id.widget_board_row4_time,
                    R.id.widget_board_row5_time
                ),
                accentTextIds = if (style == AppUiStyle.ONE_UI) {
                    intArrayOf(R.id.widget_board_row1_time)
                } else {
                    intArrayOf(R.id.widget_board_row1_time, R.id.widget_board_refresh)
                },
                dividerIds = intArrayOf(R.id.widget_board_divider)
            )
            if (style == AppUiStyle.ONE_UI) {
                views.setInt(R.id.widget_board_refresh, "setBackgroundResource", R.drawable.widget_accent_circle_oneui)
                views.setTextColor(R.id.widget_board_refresh, Color.WHITE)
            } else {
                views.setTextColor(R.id.widget_board_refresh, context.getColor(R.color.widget_accent))
            }
            val nowSec = LocalTime.now().toSecondOfDay()
            views.setTextViewText(R.id.widget_board_updated, formatGtfsTime(nowSec))

            var resolvedStop: Stop? = null
            runCatching {
                val (graph, router) = GtfsRepository(context.applicationContext).ensureLoaded()
                val customStop = config.customStationName.takeIf { it.isNotBlank() }?.let { graph.findBestStop(it) }
                val favs = FavoriteRoutesStore(context.applicationContext).load(graph)
                val stop = customStop
                    ?: favs.firstOrNull()?.first
                    ?: graph.stops.firstOrNull { it.name.equals("Bratislava hl.st.", ignoreCase = true) }
                    ?: graph.stops.firstOrNull()
                resolvedStop = stop

                if (stop != null) {
                    views.setTextViewText(R.id.widget_board_title, context.getString(R.string.widget_board_title_station, stop.name))
                    val deps = router.getStationDepartures(
                        stopIndex = stop.index,
                        date = LocalDate.now(),
                        fromSec = nowSec,
                        limit = 5
                    )
                    val routeIds = intArrayOf(
                        R.id.widget_board_row1_route,
                        R.id.widget_board_row2_route,
                        R.id.widget_board_row3_route,
                        R.id.widget_board_row4_route,
                        R.id.widget_board_row5_route
                    )
                    val timeIds = intArrayOf(
                        R.id.widget_board_row1_time,
                        R.id.widget_board_row2_time,
                        R.id.widget_board_row3_time,
                        R.id.widget_board_row4_time,
                        R.id.widget_board_row5_time
                    )
                    for (i in 0..4) {
                        val dep = deps.getOrNull(i)
                        if (dep != null) {
                            val train = dep.combinedTrainLabel ?: dep.trip.route.shortName.ifBlank { dep.trip.shortName }
                            views.setTextViewText(routeIds[i], "$train → ${dep.headsign}")
                            views.setTextViewText(timeIds[i], formatGtfsTime(dep.departureSec))
                        } else {
                            views.setTextViewText(routeIds[i], if (i == 0) context.getString(R.string.widget_board_no_more_today) else "")
                            views.setTextViewText(timeIds[i], "")
                        }
                    }
                }
            }

            val refreshPending = PendingIntent.getBroadcast(
                context,
                8000 + widgetId,
                Intent(context, CmeliakWidgetActionReceiver::class.java).apply { action = ACTION_REFRESH },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_board_refresh, refreshPending)

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                val stop = resolvedStop
                when {
                    stop != null -> {
                        action = ACTION_OPEN_DEPARTURE_STATION
                        putExtra(EXTRA_STATION_ID, stop.id)
                        putExtra(EXTRA_STATION_NAME, stop.name)
                    }
                    config.customStationName.isNotBlank() -> {
                        action = ACTION_OPEN_DEPARTURE_STATION
                        putExtra(EXTRA_STATION_NAME, config.customStationName)
                    }
                    else -> {
                        action = CmeliakTicketWidget.ACTION_OPEN_SEARCH
                    }
                }
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openApp = PendingIntent.getActivity(
                context,
                7000 + widgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(android.R.id.background, openApp)

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
