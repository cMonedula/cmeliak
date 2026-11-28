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
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.ui.FavoriteRoutesStore
import java.time.LocalDate
import java.time.LocalTime

class CmeliakFavoriteRouteWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_SWAP -> {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val rev = !prefs.getBoolean(KEY_REVERSED, false)
                prefs.edit().putBoolean(KEY_REVERSED, rev).apply()
                refreshAll(context)
            }
            ACTION_REFRESH -> refreshAll(context)
        }
    }

    companion object {
        private const val PREFS = "cmeliak_fav_widget"
        private const val KEY_REVERSED = "reversed"
        const val ACTION_SWAP = "sk.cmeliak.app.FAV_WIDGET_SWAP"
        const val ACTION_REFRESH = "sk.cmeliak.app.FAV_WIDGET_REFRESH"

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, CmeliakFavoriteRouteWidget::class.java))
            for (id in ids) updateWidget(context, mgr, id)
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_route)
            WidgetThemeApplier.apply(
                context = context,
                views = views,
                rootId = R.id.widget_route_root,
                pillIds = intArrayOf(R.id.widget_fav_swap, R.id.widget_fav_refresh)
            )
            runCatching {
                val (graph, router) = runBlocking { GtfsRepository(context.applicationContext).ensureLoaded() }
                val favs = FavoriteRoutesStore(context.applicationContext).load(graph)
                val firstFav = favs.firstOrNull()
                val reversed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_REVERSED, false)
                val orig = if (reversed) firstFav?.second else firstFav?.first
                val dest = if (reversed) firstFav?.first else firstFav?.second

                if (orig != null && dest != null) {
                    views.setTextViewText(R.id.widget_fav_title, "${orig.name} → ${dest.name}")
                    val res = router.search(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = LocalDate.now(),
                        earliestDepSec = LocalTime.now().toSecondOfDay(),
                        maxResults = 3
                    )
                    val rows = res.journeys.map { j ->
                        val trains = j.legs.filterIsInstance<JourneyLeg.TrainLeg>().joinToString(", ") { it.trainLabel }
                        "${formatGtfsTime(j.depSec)} → ${formatGtfsTime(j.arrSec)}  •  $trains"
                    }
                    views.setTextViewText(R.id.widget_fav_row1, rows.getOrElse(0) { "Dnes už nejde ďalší spoj" })
                    views.setTextViewText(R.id.widget_fav_row2, rows.getOrElse(1) { "" })
                    views.setTextViewText(R.id.widget_fav_row3, rows.getOrElse(2) { "" })
                } else {
                    views.setTextViewText(R.id.widget_fav_title, "Obľúbená trasa")
                    views.setTextViewText(R.id.widget_fav_row1, "Ulož si obľúbenú trasu v appke Čmeliak")
                    views.setTextViewText(R.id.widget_fav_row2, "")
                    views.setTextViewText(R.id.widget_fav_row3, "")
                }
            }

            val swapPending = PendingIntent.getBroadcast(
                context,
                401,
                Intent(context, CmeliakFavoriteRouteWidget::class.java).apply { action = ACTION_SWAP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_fav_swap, swapPending)

            val refreshPending = PendingIntent.getBroadcast(
                context,
                402,
                Intent(context, CmeliakFavoriteRouteWidget::class.java).apply { action = ACTION_REFRESH },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_fav_refresh, refreshPending)

            val openApp = PendingIntent.getActivity(
                context,
                403,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_route_root, openApp)

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
