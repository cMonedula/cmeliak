package sk.cmeliak.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.widget.RemoteViews
import kotlinx.coroutines.runBlocking
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.ui.theme.AppUiStyle

class CmeliakTicketWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val ACTION_OPEN_NEXT_TICKET = "sk.cmeliak.app.OPEN_NEXT_TICKET"
        const val ACTION_START_NOW_BAR = "sk.cmeliak.app.WIDGET_START_NOW_BAR"

        internal fun startNowBarFromWidget(context: Context) {
            val appCtx = context.applicationContext
            val repo = TicketRepository(appCtx)
            val now = System.currentTimeMillis()
            val (tickets, activeGroup) = loadActiveSelection(repo, now)
            val targetDepMs = activeGroup?.tickets?.firstOrNull()?.departureEpochMillis
                ?: tickets.firstOrNull()?.departureEpochMillis
                ?: 0L
            val gtfsGraph = runCatching {
                runBlocking { GtfsRepository(appCtx).ensureLoadedSet().forEpochMillis(targetDepMs).graph }
            }.getOrNull()
            when {
                activeGroup != null -> ActiveTripService.startForTripGroup(appCtx, activeGroup, gtfsGraph)
                tickets.isNotEmpty() -> ActiveTripService.startForParsedTickets(appCtx, listOf(tickets.first()), gtfsGraph)
                else -> ActiveTripService.startDemoNowBar(appCtx)
            }
        }

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, CmeliakTicketWidget::class.java))
            for (id in ids) {
                updateSingleWidget(context, mgr, id)
            }
            CmeliakFavoriteRouteWidget.refreshAll(context)
            CmeliakDepartureBoardWidget.refreshAll(context)
        }

        private fun loadActiveSelection(
            repo: TicketRepository,
            now: Long
        ): Pair<List<StoredTicket>, ResolvedTripGroup?> {
            val allTickets = runBlocking { repo.listTickets() }
            val allGroups = runBlocking { repo.listTripGroups() }
            val byId = allTickets.associateBy { it.id }

            val activeGroup = allGroups.mapNotNull { g ->
                val resolved = g.ticketIds.mapNotNull { byId[it] }.sortedBy { it.departureEpochMillis }
                if (resolved.size >= 2) ResolvedTripGroup(g, resolved) else null
            }.filterNot { it.isExpired(now) }
                .minByOrNull { it.tickets.firstOrNull()?.departureEpochMillis ?: Long.MAX_VALUE }

            val activeSingles = allTickets.filterNot { it.isExpired(now) }
                .sortedBy { if (it.departureEpochMillis > 0L) it.departureEpochMillis else Long.MAX_VALUE }
            return (activeSingles.ifEmpty { allTickets }) to activeGroup
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val repo = TicketRepository(context.applicationContext)
            val now = System.currentTimeMillis()
            val (tickets, activeGroup) = loadActiveSelection(repo, now)
            val primaryTicket = activeGroup?.tickets?.firstOrNull() ?: tickets.firstOrNull()

            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_ticket)
            WidgetThemeApplier.apply(
                context = context,
                views = views,
                rootId = R.id.widget_root,
                pillIds = intArrayOf(
                    R.id.widget_countdown_pill,
                    R.id.widget_btn_nowbar,
                    R.id.widget_btn_zssk,
                    R.id.widget_btn_search
                )
            )
            if (AppUiStyle.load(context) == AppUiStyle.ONE_UI) {
                views.setInt(R.id.widget_countdown_pill, "setBackgroundResource", R.drawable.widget_countdown_pill_oneui)
                views.setTextColor(R.id.widget_countdown_pill, Color.WHITE)
            } else {
                views.setTextColor(R.id.widget_countdown_pill, context.getColor(R.color.widget_accent))
            }
            if (primaryTicket != null) {
                val depTime = SlovakDateFormat.extractTimePart(primaryTicket.validFromDisplay, fallback = "--:--")
                val datePart = SlovakDateFormat.extractDatePart(primaryTicket.validFromDisplay)
                val title = activeGroup?.combinedTitle ?: primaryTicket.title
                val trains = activeGroup?.allTrainsSummary?.ifBlank { primaryTicket.trainsSummary }
                    ?: primaryTicket.trainsSummary
                val countdown = formatCountdown(context, primaryTicket.departureEpochMillis, now, datePart)

                views.setTextViewText(R.id.widget_dep_time, depTime)
                views.setTextViewText(R.id.widget_countdown_pill, countdown)
                views.setTextViewText(R.id.widget_route_title, title)
                val meta = listOfNotNull(
                    trains.takeIf { it.isNotBlank() },
                    activeGroup?.let { context.resources.getQuantityString(R.plurals.common_ticket_count, it.tickets.size, it.tickets.size) },
                    primaryTicket.travelClass.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                views.setTextViewText(R.id.widget_route_meta, meta.ifBlank { datePart })

                // Render crisp mini Aztec bitmap from the stored BitMatrix
                val aztecBmp = renderMatrixBitmap(primaryTicket, 220)
                if (aztecBmp != null) {
                    views.setImageViewBitmap(R.id.widget_aztec_image, aztecBmp)
                }
            } else {
                views.setTextViewText(R.id.widget_dep_time, "--:--")
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.app_name))
                views.setTextViewText(R.id.widget_route_title, context.getString(R.string.widget_ticket_none_title))
                views.setTextViewText(R.id.widget_route_meta, context.getString(R.string.widget_ticket_none_subtitle))
                views.setImageViewResource(R.id.widget_aztec_image, R.drawable.ic_stat_cmeliak)
            }

            val openTicketPending = PendingIntent.getActivity(
                context,
                201,
                Intent(context, MainActivity::class.java).apply {
                    action = ACTION_OPEN_NEXT_TICKET
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_ticket_area, openTicketPending)
            views.setOnClickPendingIntent(R.id.widget_aztec_box, openTicketPending)

            val startNowBarPending = PendingIntent.getBroadcast(
                context,
                203,
                Intent(context, CmeliakWidgetActionReceiver::class.java).apply { action = ACTION_START_NOW_BAR },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_nowbar, startNowBarPending)

            ZsskLauncher.createLaunchIntent(context)?.let { zsskIntent ->
                val zsskPending = PendingIntent.getActivity(
                    context,
                    204,
                    zsskIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_btn_zssk, zsskPending)
            }

            val openSearchPending = PendingIntent.getActivity(
                context,
                202,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_search, openSearchPending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun formatCountdown(
            context: Context,
            depMs: Long,
            nowMs: Long,
            dateFallback: String
        ): String {
            if (depMs <= 0L) return dateFallback.ifBlank { context.getString(R.string.widget_countdown_ticket_fallback) }
            val diffMin = (depMs - nowMs) / 60_000L
            return when {
                diffMin < -120 -> dateFallback.ifBlank { context.getString(R.string.widget_countdown_archive_fallback) }
                diffMin <= 0 -> context.getString(R.string.widget_countdown_running)
                diffMin < 60 -> context.getString(R.string.widget_countdown_minutes, diffMin.toInt())
                diffMin < 24 * 60 -> context.getString(
                    R.string.widget_countdown_hours_minutes,
                    (diffMin / 60).toInt(),
                    (diffMin % 60).toInt()
                )
                else -> context.getString(
                    R.string.widget_countdown_days_date,
                    (diffMin / (24 * 60)).toInt(),
                    SlovakDateFormat.extractShortDayMonth(dateFallback)
                )
            }
        }

        private fun renderMatrixBitmap(ticket: StoredTicket, sizePx: Int): Bitmap? {
            if (ticket.matrixSize <= 0 || ticket.matrixBitsBase64.isBlank()) return null
            return runCatching {
                val bits = ticket.decodeMatrix()
                val n = ticket.matrixSize
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.WHITE)
                val paint = Paint().apply { color = Color.BLACK; isAntiAlias = false }
                val cell = sizePx.toFloat() / n.toFloat()
                for (y in 0 until n) {
                    val row = y * n
                    val top = y * cell
                    for (x in 0 until n) {
                        if (bits[row + x]) {
                            canvas.drawRect(x * cell, top, (x + 1) * cell + 0.5f, top + cell + 0.5f, paint)
                        }
                    }
                }
                bmp
            }.getOrNull()
        }
    }
}
