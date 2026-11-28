package sk.cmeliak.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.runBlocking
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.ui.FavoriteRoutesStore
import java.time.LocalDate
import java.time.LocalTime

class CmeliakDepartureBoardWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) refreshAll(context)
    }

    companion object {
        const val ACTION_REFRESH = "sk.cmeliak.app.BOARD_WIDGET_REFRESH"

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, CmeliakDepartureBoardWidget::class.java))
            for (id in ids) updateWidget(context, mgr, id)
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_board)
            WidgetThemeApplier.apply(
                context = context,
                views = views,
                rootId = R.id.widget_board_root,
                pillIds = intArrayOf(R.id.widget_board_refresh)
            )
            runCatching {
                val (graph, router) = runBlocking { GtfsRepository(context.applicationContext).ensureLoaded() }
                val favs = FavoriteRoutesStore(context.applicationContext).load(graph)
                val stop = favs.firstOrNull()?.first
                    ?: graph.stops.firstOrNull { it.name.equals("Zvolen mesto", ignoreCase = true) }
                    ?: graph.stops.firstOrNull()

                if (stop != null) {
                    views.setTextViewText(R.id.widget_board_title, "Odchody • ${stop.name}")
                    val deps = router.getStationDepartures(
                        stopIndex = stop.index,
                        date = LocalDate.now(),
                        fromSec = LocalTime.now().toSecondOfDay(),
                        limit = 4
                    )
                    val rows = deps.map { d ->
                        val train = d.combinedTrainLabel ?: d.trip.route.shortName.ifBlank { d.trip.shortName }
                        "${formatGtfsTime(d.departureSec)}  $train → ${d.headsign}"
                    }
                    views.setTextViewText(R.id.widget_board_row1, rows.getOrElse(0) { "Dnes už nejde ďalší vlak" })
                    views.setTextViewText(R.id.widget_board_row2, rows.getOrElse(1) { "" })
                    views.setTextViewText(R.id.widget_board_row3, rows.getOrElse(2) { "" })
                    views.setTextViewText(R.id.widget_board_row4, rows.getOrElse(3) { "" })
                }
            }

            val refreshPending = PendingIntent.getBroadcast(
                context,
                501,
                Intent(context, CmeliakDepartureBoardWidget::class.java).apply { action = ACTION_REFRESH },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_board_refresh, refreshPending)

            val openApp = PendingIntent.getActivity(
                context,
                502,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_board_root, openApp)

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
