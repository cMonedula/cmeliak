package sk.cmeliak.app.trip

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketRepository

/**
 * Battery-free (0% background drain) scheduler that wakes once via AlarmManager
 * 15 minutes before the next upcoming ticket to auto-pin it to One UI 9 Now Bar.
 */
object AutoNowBarScheduler {
    private const val PREFS = "cmeliak_autonowbar_prefs"
    private const val KEY_ENABLED = "auto_pin_enabled"
    private const val REQ_CODE = 8842
    private const val LEAD_TIME_MS = 15 * 60_000L

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
        if (!enabled) cancel(context)
    }

    suspend fun rescheduleFromStoredTickets(context: Context) {
        val appCtx = context.applicationContext
        if (!isEnabled(appCtx)) {
            cancel(appCtx)
            return
        }
        val repo = TicketRepository(appCtx)
        val tickets = repo.listTickets()
        val byId = tickets.associateBy { it.id }
        val resolvedGroups = repo.listTripGroups().mapNotNull { grp ->
            val resolved = grp.ticketIds.mapNotNull { id -> byId[id] }
            if (resolved.size >= 2) ResolvedTripGroup(grp, resolved) else null
        }
        scheduleNext(appCtx, tickets, resolvedGroups)
    }

    fun scheduleNext(
        context: Context,
        tickets: List<StoredTicket>,
        tripGroups: List<ResolvedTripGroup>
    ) {
        if (!isEnabled(context)) {
            cancel(context)
            return
        }
        val now = System.currentTimeMillis()
        val groupedIds = tripGroups.flatMap { it.tickets.map { t -> t.id } }.toSet()

        // Find soonest upcoming departure whose -15m trigger is still in the future
        val candidates = buildList<Pair<Long, List<String>>> {
            tripGroups.filterNot { it.isExpired(now) }.forEach { grp ->
                val dep = grp.tickets.minOfOrNull { it.departureEpochMillis } ?: 0L
                if (dep > now) add(dep to grp.tickets.map { it.id })
            }
            tickets.filter { it.id !in groupedIds && !it.isExpired(now) }.forEach { t ->
                if (t.departureEpochMillis > now) add(t.departureEpochMillis to listOf(t.id))
            }
        }.sortedBy { it.first }

        val next = candidates.firstOrNull { (dep, _) -> dep - LEAD_TIME_MS > now }
        if (next == null) {
            cancel(context)
            return
        }

        val triggerAtMs = next.first - LEAD_TIME_MS
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = buildPendingIntent(context, next.second)
        val canExact = TripAlarmReceiver.canScheduleExactAlarms(context)
        val useAlarmClock = canExact && BatteryReliabilityHelper.isAlarmClockModeEnabled(context)

        if (useAlarmClock) {
            val showIntent = PendingIntent.getActivity(
                context,
                REQ_CODE,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val clockOk = runCatching {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMs, showIntent), pi)
                true
            }.getOrDefault(false)
            if (clockOk) return
        }
        if (canExact) {
            val exactOk = runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                true
            }.getOrDefault(false)
            if (exactOk) return
        }
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_CODE,
            Intent(context, AutoNowBarReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun buildPendingIntent(context: Context, ticketIds: List<String>): PendingIntent {
        val intent = Intent(context, AutoNowBarReceiver::class.java).apply {
            putStringArrayListExtra(ActiveTripService.EXTRA_TICKET_IDS, ArrayList(ticketIds))
        }
        return PendingIntent.getBroadcast(
            context,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class AutoNowBarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        if (!AutoNowBarScheduler.isEnabled(appCtx)) return
        val ids = intent.getStringArrayListExtra(ActiveTripService.EXTRA_TICKET_IDS).orEmpty()
        if (ids.isEmpty()) return

        val pendingResult = goAsync()
        val pm = appCtx.getSystemService(PowerManager::class.java)
        val wl = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cmeliak:AutoNowBarFire")?.apply {
                setReferenceCounted(false)
                acquire(20_000L)
            }
        }.getOrNull()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching {
                    val allTickets = TicketRepository(appCtx).listTickets()
                    val matched = ids.mapNotNull { id -> allTickets.firstOrNull { it.id == id } }
                    if (matched.isNotEmpty()) {
                        val targetDepMs = matched.minOfOrNull { it.departureEpochMillis } ?: 0L
                        val graph = runCatching {
                            GtfsRepository(appCtx).ensureLoadedSet().forEpochMillis(targetDepMs).graph
                        }.getOrNull()
                        ActiveTripService.startForParsedTickets(appCtx, matched, graph)
                    }
                }
            } finally {
                if (wl?.isHeld == true) runCatching { wl.release() }
                pendingResult.finish()
            }
        }
    }
}
