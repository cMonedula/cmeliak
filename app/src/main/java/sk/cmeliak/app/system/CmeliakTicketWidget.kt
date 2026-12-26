package sk.cmeliak.app.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.ui.theme.AppUiStyle

class CmeliakTicketWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = goAsync()
        WidgetRefreshCoordinator.ioScope.launch {
            try {
                for (appWidgetId in idsCopy) {
                    updateSingleWidgetNow(appCtx, appWidgetManager, appWidgetId)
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
        const val ACTION_OPEN_NEXT_TICKET = "sk.cmeliak.app.OPEN_NEXT_TICKET"
        const val ACTION_OPEN_SEARCH = "sk.cmeliak.app.WIDGET_OPEN_SEARCH"
        const val ACTION_START_NOW_BAR = "sk.cmeliak.app.WIDGET_START_NOW_BAR"

        internal suspend fun startNowBarFromWidget(context: Context) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val repo = TicketRepository(appCtx)
            val now = System.currentTimeMillis()
            val (tickets, activeGroup) = loadActiveSelection(repo, now)
            val targetDepMs = activeGroup?.tickets?.firstOrNull()?.departureEpochMillis
                ?: tickets.firstOrNull()?.departureEpochMillis
                ?: 0L
            val gtfsGraph = runCatching {
                GtfsRepository(appCtx).ensureLoadedSet().forEpochMillis(targetDepMs).graph
            }.getOrNull()
            when {
                activeGroup != null -> ActiveTripService.startForTripGroup(appCtx, activeGroup, gtfsGraph)
                tickets.isNotEmpty() -> ActiveTripService.startForParsedTickets(appCtx, listOf(tickets.first()), gtfsGraph)
                else -> ActiveTripService.startDemoNowBar(appCtx)
            }
        }

        fun refreshAll(context: Context) {
            WidgetRefreshCoordinator.enqueueAll(context)
        }

        internal suspend fun refreshAllNow(context: Context) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, CmeliakTicketWidget::class.java))
            for (id in ids) {
                updateSingleWidgetNow(appCtx, mgr, id)
            }
            CmeliakFavoriteRouteWidget.refreshAllNow(appCtx)
            CmeliakDepartureBoardWidget.refreshAllNow(appCtx)
        }

        private suspend fun loadActiveSelection(
            repo: TicketRepository,
            now: Long
        ): Pair<List<StoredTicket>, ResolvedTripGroup?> {
            val allTickets = repo.listTickets()
            val allGroups = repo.listTripGroups()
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

        internal suspend fun updateSingleWidgetNow(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) = withContext(Dispatchers.IO) {
            val repo = TicketRepository(context.applicationContext)
            val now = System.currentTimeMillis()
            val (tickets, activeGroup) = loadActiveSelection(repo, now)
            val primaryTicket = activeGroup?.tickets?.firstOrNull() ?: tickets.firstOrNull()

            val views = RemoteViews(context.packageName, R.layout.widget_cmeliak_ticket)
            val style = AppUiStyle.load(context)
            val widgetConfig = WidgetConfigStore.load(context, appWidgetId)
            WidgetThemeApplier.apply(
                context = context,
                views = views,
                appWidgetId = appWidgetId,
                rootId = android.R.id.background,
                pillIds = intArrayOf(
                    R.id.widget_countdown_pill,
                    R.id.widget_btn_code,
                    R.id.widget_btn_code_large,
                    R.id.widget_btn_nowbar,
                    R.id.widget_btn_zssk,
                    R.id.widget_btn_search
                ),
                textPrimaryIds = intArrayOf(
                    R.id.widget_dep_time,
                    R.id.widget_route_title
                ),
                textSecondaryIds = intArrayOf(
                    R.id.widget_arr_time,
                    R.id.widget_ticket_extra
                ),
                accentTextIds = intArrayOf(
                    R.id.widget_btn_nowbar_label,
                    R.id.widget_btn_zssk_label,
                    R.id.widget_btn_search_label
                ),
                accentMutedTextIds = intArrayOf(
                    R.id.widget_route_meta
                ),
                iconTintIds = intArrayOf(
                    R.id.widget_btn_code_icon,
                    R.id.widget_btn_code_large_icon,
                    R.id.widget_btn_nowbar_icon,
                    R.id.widget_btn_zssk_icon,
                    R.id.widget_btn_search_icon
                )
            )
            if (style == AppUiStyle.ONE_UI) {
                views.setInt(R.id.widget_countdown_pill, "setBackgroundResource", R.drawable.widget_countdown_pill_oneui)
                views.setTextColor(R.id.widget_countdown_pill, Color.WHITE)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (widgetConfig.opacityPercent <= 25 || widgetConfig.backgroundTheme != WidgetBackgroundTheme.SYSTEM)
            ) {
                val resolvedColors = WidgetAppearanceResolver.resolveColors(widgetConfig, uiStyle = style)
                views.setColorInt(
                    R.id.widget_countdown_pill,
                    "setTextColor",
                    resolvedColors.lightAccent,
                    resolvedColors.darkAccent
                )
            } else {
                views.setTextColor(R.id.widget_countdown_pill, context.getColor(R.color.widget_accent))
            }

            if (primaryTicket != null) {
                val depTime = SlovakDateFormat.extractTimePart(primaryTicket.validFromDisplay, fallback = "--:--")
                val datePart = SlovakDateFormat.extractDatePart(primaryTicket.validFromDisplay)
                val title = activeGroup?.combinedTitle(context) ?: primaryTicket.title
                val trains = activeGroup?.allTrainsSummary?.ifBlank { primaryTicket.trainsSummary }
                    ?: primaryTicket.trainsSummary
                val countdown = formatCountdown(context, primaryTicket.departureEpochMillis, now, datePart)

                views.setTextViewText(R.id.widget_dep_time, depTime)
                val lastTicket = activeGroup?.tickets?.lastOrNull() ?: primaryTicket
                val frozenArr = lastTicket.frozenRoute?.legs?.lastOrNull()?.arrTime?.trim().orEmpty()
                val arrTime = frozenArr.ifBlank {
                    val durMs = lastTicket.arrivalEpochMillis - primaryTicket.departureEpochMillis
                    val arrDatePart = SlovakDateFormat.extractDatePart(lastTicket.validToDisplay)
                    val arrCandidate = SlovakDateFormat.extractTimePart(lastTicket.validToDisplay)
                    if (primaryTicket.departureEpochMillis > 0L && durMs in 60_000L..(10 * 3600_000L) && arrDatePart == datePart && arrCandidate.isNotBlank()) {
                        arrCandidate
                    } else {
                        ""
                    }
                }
                if (arrTime.isNotBlank()) {
                    views.setTextViewText(R.id.widget_arr_time, "→ $arrTime")
                    views.setViewVisibility(R.id.widget_arr_time, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_arr_time, View.GONE)
                }

                views.setTextViewText(R.id.widget_countdown_pill, countdown)
                views.setTextViewText(R.id.widget_route_title, title)
                val meta = listOfNotNull(
                    trains.takeIf { it.isNotBlank() },
                    activeGroup?.let { context.resources.getQuantityString(R.plurals.common_ticket_count, it.tickets.size, it.tickets.size) },
                    primaryTicket.travelClass.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                views.setTextViewText(R.id.widget_route_meta, meta.ifBlank { datePart })

                val carrierLabel = Carrier.fromId(primaryTicket.carrierId).shortLabel
                val shortDate = SlovakDateFormat.extractShortDayMonth(datePart)
                val showDateInExtra = datePart.isNotBlank() && (shortDate.isBlank() || !countdown.contains(shortDate))
                val extra = listOfNotNull(
                    primaryTicket.seatNote.takeIf { it.isNotBlank() },
                    carrierLabel.takeIf { it.isNotBlank() && (primaryTicket.carrierId != "zssk" || activeGroup == null) },
                    datePart.takeIf { showDateInExtra }
                ).joinToString(" • ")
                if (extra.isNotBlank()) {
                    views.setTextViewText(R.id.widget_ticket_extra, extra)
                    views.setViewVisibility(R.id.widget_ticket_extra, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_ticket_extra, View.GONE)
                }

                val showBarcode = primaryTicket.hasBarcode
                views.setViewVisibility(
                    R.id.widget_btn_code,
                    if (showBarcode && !widgetConfig.largeCodeButton) View.VISIBLE else View.GONE
                )
                views.setViewVisibility(
                    R.id.widget_btn_code_large,
                    if (showBarcode && widgetConfig.largeCodeButton) View.VISIBLE else View.GONE
                )
            } else {
                views.setTextViewText(R.id.widget_dep_time, "--:--")
                views.setViewVisibility(R.id.widget_arr_time, View.GONE)
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.app_name))
                views.setTextViewText(R.id.widget_route_title, context.getString(R.string.widget_ticket_none_title))
                views.setTextViewText(R.id.widget_route_meta, context.getString(R.string.widget_ticket_none_subtitle))
                views.setViewVisibility(R.id.widget_ticket_extra, View.GONE)
                views.setViewVisibility(R.id.widget_btn_code, View.GONE)
                views.setViewVisibility(R.id.widget_btn_code_large, View.GONE)
            }

            views.setViewVisibility(
                R.id.widget_btn_zssk,
                if (widgetConfig.hideCarrierButton) View.GONE else View.VISIBLE
            )
            val labelVis = if (widgetConfig.iconOnlyBottomButtons) View.GONE else View.VISIBLE
            views.setViewVisibility(R.id.widget_btn_nowbar_label, labelVis)
            views.setViewVisibility(R.id.widget_btn_zssk_label, labelVis)
            views.setViewVisibility(R.id.widget_btn_search_label, labelVis)

            val openTicketPending = PendingIntent.getActivity(
                context,
                201,
                Intent(context, MainActivity::class.java).apply {
                    action = ACTION_OPEN_NEXT_TICKET
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(android.R.id.background, openTicketPending)
            views.setOnClickPendingIntent(R.id.widget_ticket_area, openTicketPending)
            views.setOnClickPendingIntent(R.id.widget_btn_code, openTicketPending)
            views.setOnClickPendingIntent(R.id.widget_btn_code_large, openTicketPending)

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
                    action = ACTION_OPEN_SEARCH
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
    }
}
