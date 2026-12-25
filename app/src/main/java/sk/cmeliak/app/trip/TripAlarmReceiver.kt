package sk.cmeliak.app.trip

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.SlovakDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TripAlarmKind {
    ARRIVAL_WAKEUP,
    DEPARTURE_REMINDER
}

data class ScheduledTripAlarm(
    val id: String,
    val requestCode: Int,
    val kind: TripAlarmKind,
    val triggerAtMillis: Long,
    val targetEventMillis: Long,
    val leadMinutes: Int,
    val routeTitle: String,
    val stationName: String,
    val trainCode: String,
    val title: String,
    val body: String,
    val createdAtMillis: Long,
    val commuterSubscriptionId: String? = null,
    val commuterDaysMask: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("requestCode", requestCode)
        put("kind", kind.name)
        put("triggerAtMillis", triggerAtMillis)
        put("targetEventMillis", targetEventMillis)
        put("leadMinutes", leadMinutes)
        put("routeTitle", routeTitle)
        put("stationName", stationName)
        put("trainCode", trainCode)
        put("title", title)
        put("body", body)
        put("createdAtMillis", createdAtMillis)
        commuterSubscriptionId?.let { put("commuterSubscriptionId", it) }
        if (commuterDaysMask > 0) put("commuterDaysMask", commuterDaysMask)
    }

    companion object {
        fun fromJson(obj: JSONObject): ScheduledTripAlarm? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val requestCode = obj.optInt("requestCode", -1)
            if (requestCode <= 0) return null
            val kindName = obj.optString("kind")
            val kind = runCatching { TripAlarmKind.valueOf(kindName) }.getOrNull() ?: return null
            val triggerAt = obj.optLong("triggerAtMillis", 0L)
            val targetEvent = obj.optLong("targetEventMillis", 0L)
            if (triggerAt <= 0L || targetEvent <= 0L) return null
            val leadMin = obj.optInt("leadMinutes", 15).coerceAtLeast(1)
            val commuterId = obj.optString("commuterSubscriptionId", "").trim().takeIf { it.isNotEmpty() }
            val commuterDays = obj.optInt("commuterDaysMask", 0).coerceAtLeast(0)
            return ScheduledTripAlarm(
                id = id,
                requestCode = requestCode,
                kind = kind,
                triggerAtMillis = triggerAt,
                targetEventMillis = targetEvent,
                leadMinutes = leadMin,
                routeTitle = obj.optString("routeTitle", ""),
                stationName = obj.optString("stationName", ""),
                trainCode = obj.optString("trainCode", ""),
                title = obj.optString("title", ""),
                body = obj.optString("body", ""),
                createdAtMillis = obj.optLong("createdAtMillis", 0L),
                commuterSubscriptionId = commuterId,
                commuterDaysMask = commuterDays
            )
        }
    }
}

object TripAlarmLogic {
    val BRATISLAVA_ZONE: ZoneId = ZoneId.of("Europe/Bratislava")
    val ARRIVAL_LEAD_OPTIONS: List<Int> = listOf(5, 10, 15, 20, 30)
    val DEPARTURE_LEAD_OPTIONS: List<Int> = listOf(10, 15, 20, 30, 45, 60)
    private val CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private const val MIN_REQ_CODE = 20_000
    private const val MAX_REQ_CODE_SPAN = 880_000

    fun defaultLeadMinutes(kind: TripAlarmKind): Int = when (kind) {
        TripAlarmKind.ARRIVAL_WAKEUP -> 15
        TripAlarmKind.DEPARTURE_REMINDER -> 15
    }

    fun computeTriggerMillis(targetEventMillis: Long, leadMinutes: Int): Long =
        targetEventMillis - leadMinutes.coerceAtLeast(1) * 60_000L

    fun buildAlarmId(
        kind: TripAlarmKind,
        targetEventMillis: Long,
        stationName: String,
        routeTitle: String
    ): String {
        val minuteBucket = targetEventMillis / 60_000L
        val normStation = stationName.trim().lowercase(Locale.ROOT)
        val normRoute = routeTitle.trim().lowercase(Locale.ROOT)
        return "${kind.name}:$minuteBucket:$normStation:$normRoute"
    }

    fun commuterAlarmId(subscriptionId: String): String =
        "COMMUTER:${subscriptionId.trim()}"

    fun allocateRequestCode(alarmId: String, existing: List<ScheduledTripAlarm>): Int {
        existing.firstOrNull { it.id == alarmId }?.let { return it.requestCode }
        val usedCodes = existing.map { it.requestCode }.toHashSet()
        var candidate = MIN_REQ_CODE + ((alarmId.hashCode() and 0x7FFF_FFFF) % MAX_REQ_CODE_SPAN)
        var attempts = 0
        while (candidate in usedCodes && attempts < 10_000) {
            candidate = MIN_REQ_CODE + ((candidate - MIN_REQ_CODE + 1) % MAX_REQ_CODE_SPAN)
            attempts++
        }
        return candidate
    }

    fun pruneExpired(alarms: List<ScheduledTripAlarm>, nowMs: Long): List<ScheduledTripAlarm> =
        alarms.filter { it.triggerAtMillis > nowMs }
            .sortedWith(compareBy<ScheduledTripAlarm> { it.triggerAtMillis }.thenBy { it.kind.ordinal })

    fun serializeList(alarms: List<ScheduledTripAlarm>): String {
        val arr = JSONArray()
        alarms.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun deserializeList(raw: String?): List<ScheduledTripAlarm> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    ScheduledTripAlarm.fromJson(obj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun formatClockTime(epochMs: Long, zone: ZoneId = BRATISLAVA_ZONE): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime().format(CLOCK_FMT)

    fun formatFullActivationDateTime(triggerAtMillis: Long, zone: ZoneId = BRATISLAVA_ZONE): String {
        val zdt = Instant.ofEpochMilli(triggerAtMillis).atZone(zone)
        return "${SlovakDateFormat.formatDate(zdt.toLocalDate())} o ${zdt.toLocalTime().format(CLOCK_FMT)}"
    }

    fun formatFullActivationDateTime(
        context: Context,
        triggerAtMillis: Long,
        zone: ZoneId = BRATISLAVA_ZONE
    ): String {
        val zdt = Instant.ofEpochMilli(triggerAtMillis).atZone(zone)
        return context.getString(
            R.string.alarm_time_full_at,
            SlovakDateFormat.formatDate(zdt.toLocalDate()),
            zdt.toLocalTime().format(CLOCK_FMT)
        )
    }

    fun formatActivationSummary(
        triggerAtMillis: Long,
        nowMs: Long,
        zone: ZoneId = BRATISLAVA_ZONE
    ): String {
        val triggerZdt = Instant.ofEpochMilli(triggerAtMillis).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val clock = triggerZdt.toLocalTime().format(CLOCK_FMT)
        return when (triggerZdt.toLocalDate()) {
            today -> "Dnes o $clock"
            today.plusDays(1) -> "Zajtra o $clock"
            else -> "${SlovakDateFormat.formatDate(triggerZdt.toLocalDate())} o $clock"
        }
    }

    fun formatActivationSummary(
        context: Context,
        triggerAtMillis: Long,
        nowMs: Long,
        zone: ZoneId = BRATISLAVA_ZONE
    ): String {
        val triggerZdt = Instant.ofEpochMilli(triggerAtMillis).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val clock = triggerZdt.toLocalTime().format(CLOCK_FMT)
        return when (triggerZdt.toLocalDate()) {
            today -> context.getString(R.string.alarm_time_today_at, clock)
            today.plusDays(1) -> context.getString(R.string.alarm_time_tomorrow_at, clock)
            else -> context.getString(
                R.string.alarm_time_full_at,
                SlovakDateFormat.formatDate(triggerZdt.toLocalDate()),
                clock
            )
        }
    }

    fun formatCountdownSk(triggerAtMillis: Long, nowMs: Long): String {
        val diffMs = (triggerAtMillis - nowMs).coerceAtLeast(0L)
        val totalMin = (diffMs / 60_000L).toInt()
        if (totalMin < 1) return "o menej ako minútu"
        val days = totalMin / (24 * 60)
        val hours = (totalMin % (24 * 60)) / 60
        val mins = totalMin % 60
        return when {
            days >= 1 -> {
                val dayWord = when {
                    days == 1 -> "deň"
                    days in 2..4 -> "dni"
                    else -> "dní"
                }
                if (hours > 0) "o $days $dayWord $hours h" else "o $days $dayWord"
            }
            hours > 0 -> if (mins > 0) "o $hours h $mins min" else "o $hours h"
            else -> "o $mins min"
        }
    }

    fun formatCountdown(context: Context, triggerAtMillis: Long, nowMs: Long): String {
        val diffMs = (triggerAtMillis - nowMs).coerceAtLeast(0L)
        val totalMin = (diffMs / 60_000L).toInt()
        if (totalMin < 1) return context.getString(R.string.alarm_countdown_under_min)
        val days = totalMin / (24 * 60)
        val hours = (totalMin % (24 * 60)) / 60
        val mins = totalMin % 60
        return when {
            days >= 1 -> {
                val daysStr = context.resources.getQuantityString(R.plurals.common_day_count, days, days)
                if (hours > 0) {
                    context.getString(R.string.alarm_countdown_days_hours, daysStr, hours)
                } else {
                    context.getString(R.string.alarm_countdown_days, daysStr)
                }
            }
            hours > 0 -> if (mins > 0) {
                context.getString(R.string.alarm_countdown_hours_min, hours, mins)
            } else {
                context.getString(R.string.alarm_countdown_hours, hours)
            }
            else -> context.getString(R.string.alarm_countdown_min, mins)
        }
    }
}

object TripAlarmStore {
    private const val PREFS_NAME = "cmeliak_trip_alarms_prefs"
    private const val KEY_ALARMS_JSON = "scheduled_alarms_json"
    private const val KEY_LEAD_ARRIVAL_MIN = "lead_arrival_min"
    private const val KEY_LEAD_DEPARTURE_MIN = "lead_departure_min"

    private val lock = Any()
    private val _activeAlarms = MutableStateFlow<List<ScheduledTripAlarm>>(emptyList())
    val activeAlarms: StateFlow<List<ScheduledTripAlarm>> = _activeAlarms.asStateFlow()

    fun loadActive(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): List<ScheduledTripAlarm> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val parsed = TripAlarmLogic.deserializeList(prefs.getString(KEY_ALARMS_JSON, null))
            val pruned = TripAlarmLogic.pruneExpired(parsed, nowMs)
            if (pruned.size != parsed.size) {
                prefs.edit().putString(KEY_ALARMS_JSON, TripAlarmLogic.serializeList(pruned)).commit()
            }
            _activeAlarms.value = pruned
            return pruned
        }
    }

    fun upsert(
        context: Context,
        alarm: ScheduledTripAlarm,
        nowMs: Long = System.currentTimeMillis()
    ): List<ScheduledTripAlarm> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = TripAlarmLogic.deserializeList(prefs.getString(KEY_ALARMS_JSON, null))
            val merged = TripAlarmLogic.pruneExpired(
                current.filterNot { it.id == alarm.id } + alarm,
                nowMs
            )
            prefs.edit().putString(KEY_ALARMS_JSON, TripAlarmLogic.serializeList(merged)).commit()
            _activeAlarms.value = merged
            return merged
        }
    }

    fun removeById(
        context: Context,
        alarmId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ScheduledTripAlarm? {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = TripAlarmLogic.deserializeList(prefs.getString(KEY_ALARMS_JSON, null))
            val removed = current.firstOrNull { it.id == alarmId }
            val next = TripAlarmLogic.pruneExpired(current.filterNot { it.id == alarmId }, nowMs)
            prefs.edit().putString(KEY_ALARMS_JSON, TripAlarmLogic.serializeList(next)).commit()
            _activeAlarms.value = next
            return removed
        }
    }

    fun removeByRequestCode(
        context: Context,
        requestCode: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = TripAlarmLogic.deserializeList(prefs.getString(KEY_ALARMS_JSON, null))
            val next = TripAlarmLogic.pruneExpired(current.filterNot { it.requestCode == requestCode }, nowMs)
            prefs.edit().putString(KEY_ALARMS_JSON, TripAlarmLogic.serializeList(next)).commit()
            _activeAlarms.value = next
        }
    }

    fun clearAll(context: Context): List<ScheduledTripAlarm> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = TripAlarmLogic.deserializeList(prefs.getString(KEY_ALARMS_JSON, null))
            prefs.edit().remove(KEY_ALARMS_JSON).commit()
            _activeAlarms.value = emptyList()
            return current
        }
    }

    fun getPreferredLeadMinutes(context: Context, kind: TripAlarmKind): Int {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = if (kind == TripAlarmKind.ARRIVAL_WAKEUP) KEY_LEAD_ARRIVAL_MIN else KEY_LEAD_DEPARTURE_MIN
        val defaultMin = TripAlarmLogic.defaultLeadMinutes(kind)
        return prefs.getInt(key, defaultMin).coerceIn(5, 120)
    }

    fun setPreferredLeadMinutes(context: Context, kind: TripAlarmKind, minutes: Int) {
        val appCtx = context.applicationContext
        val key = if (kind == TripAlarmKind.ARRIVAL_WAKEUP) KEY_LEAD_ARRIVAL_MIN else KEY_LEAD_DEPARTURE_MIN
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(key, minutes.coerceIn(5, 120))
            .apply()
    }
}

/**
 * Reliable persistent departure reminder and arrival wake-up alarm.
 */
class TripAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        val pm = appCtx.getSystemService(PowerManager::class.java)
        val wl = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cmeliak:TripAlarmFire")?.apply {
                setReferenceCounted(false)
                acquire(10_000L)
            }
        }.getOrNull()
        try {
            val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
            val kind = runCatching {
                intent.getStringExtra(EXTRA_KIND)?.let { TripAlarmKind.valueOf(it) }
            }.getOrNull()
            val title = intent.getStringExtra(EXTRA_TITLE) ?: appCtx.getString(R.string.alarm_default_title)
            val body = intent.getStringExtra(EXTRA_BODY) ?: appCtx.getString(R.string.alarm_default_body)
            val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 8801)

            if (kind != null) {
                PersonalStatsStore.recordTripAlarmFired(
                    context = appCtx,
                    alarmKey = "alarm:${alarmId ?: notifId}",
                    kind = kind,
                    firedAtEpochMs = System.currentTimeMillis()
                )
            }

            val removed = if (!alarmId.isNullOrBlank()) {
                TripAlarmStore.removeById(appCtx, alarmId)
            } else {
                TripAlarmStore.removeByRequestCode(appCtx, notifId)
                null
            }
            val commuterSubId = intent.getStringExtra(EXTRA_COMMUTER_SUB_ID)?.takeIf { it.isNotBlank() }
                ?: removed?.commuterSubscriptionId
            if (commuterSubId != null) {
                runCatching {
                    syncCommuterAlarms(appCtx, nowMs = System.currentTimeMillis() + 1_500L)
                }
            }

            val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                appCtx.getString(R.string.alarm_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = appCtx.getString(R.string.alarm_channel_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 500)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)

            val openApp = PendingIntent.getActivity(
                appCtx,
                notifId,
                Intent(appCtx, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cmeliak)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVibrate(longArrayOf(0, 400, 200, 400, 200, 500))
                .setAutoCancel(true)
                .setContentIntent(openApp)
                .build()

            nm.notify(notifId, notification)
        } finally {
            if (wl?.isHeld == true) {
                runCatching { wl.release() }
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "cmeliak_trip_alarms"
        private const val EXTRA_TITLE = "alarm_title"
        private const val EXTRA_BODY = "alarm_body"
        private const val EXTRA_NOTIF_ID = "alarm_notif_id"
        private const val EXTRA_ALARM_ID = "alarm_id"
        private const val EXTRA_KIND = "alarm_kind"
        private const val EXTRA_COMMUTER_SUB_ID = "alarm_commuter_sub_id"

        fun canScheduleExactAlarms(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        }

        fun schedulePersistentAlarm(
            context: Context,
            kind: TripAlarmKind,
            targetEventMillis: Long,
            leadMinutes: Int,
            routeTitle: String,
            stationName: String,
            trainCode: String,
            isTransfer: Boolean = false,
            nowMs: Long = System.currentTimeMillis()
        ): ScheduledTripAlarm? {
            val appCtx = context.applicationContext
            val clampedLead = leadMinutes.coerceAtLeast(1)
            val triggerAtMillis = TripAlarmLogic.computeTriggerMillis(targetEventMillis, clampedLead)
            if (triggerAtMillis <= nowMs) return null

            val cleanRoute = routeTitle.trim().ifBlank { stationName.trim() }
            val cleanStation = stationName.trim().ifBlank { cleanRoute }
            val cleanTrain = trainCode.trim()
            val targetTime = TripAlarmLogic.formatClockTime(targetEventMillis)
            val trainPhrase = if (cleanTrain.isNotBlank()) cleanTrain else appCtx.getString(R.string.alarm_train_fallback)

            val title = when {
                kind == TripAlarmKind.ARRIVAL_WAKEUP && isTransfer ->
                    appCtx.getString(R.string.alarm_title_transfer_alight, cleanStation)
                kind == TripAlarmKind.ARRIVAL_WAKEUP ->
                    appCtx.getString(R.string.alarm_title_alight, cleanStation)
                isTransfer ->
                    appCtx.getString(R.string.alarm_title_transfer_dep, clampedLead, cleanStation)
                else ->
                    appCtx.getString(R.string.alarm_title_dep, clampedLead, cleanStation)
            }
            val body = when {
                kind == TripAlarmKind.ARRIVAL_WAKEUP && isTransfer ->
                    appCtx.getString(R.string.alarm_body_transfer_alight, trainPhrase, cleanStation, targetTime, clampedLead, cleanRoute)
                kind == TripAlarmKind.ARRIVAL_WAKEUP ->
                    appCtx.getString(R.string.alarm_body_alight, trainPhrase, cleanStation, targetTime, clampedLead, cleanRoute)
                isTransfer ->
                    appCtx.getString(R.string.alarm_body_transfer_dep, trainPhrase, cleanStation, targetTime, cleanRoute)
                else ->
                    appCtx.getString(R.string.alarm_body_dep, trainPhrase, cleanStation, targetTime, cleanRoute)
            }

            val existing = TripAlarmStore.loadActive(appCtx, nowMs)
            val alarmId = TripAlarmLogic.buildAlarmId(kind, targetEventMillis, cleanStation, cleanRoute)
            val requestCode = TripAlarmLogic.allocateRequestCode(alarmId, existing)

            val alarm = ScheduledTripAlarm(
                id = alarmId,
                requestCode = requestCode,
                kind = kind,
                triggerAtMillis = triggerAtMillis,
                targetEventMillis = targetEventMillis,
                leadMinutes = clampedLead,
                routeTitle = cleanRoute,
                stationName = cleanStation,
                trainCode = cleanTrain,
                title = title,
                body = body,
                createdAtMillis = nowMs
            )

            TripAlarmStore.upsert(appCtx, alarm, nowMs)
            armSystemAlarm(appCtx, alarm)
            return alarm
        }

        fun armSystemAlarm(context: Context, alarm: ScheduledTripAlarm): Boolean {
            val appCtx = context.applicationContext
            if (alarm.triggerAtMillis <= System.currentTimeMillis()) return false
            val am = appCtx.getSystemService(AlarmManager::class.java) ?: return false
            val pi = buildBroadcastPendingIntent(appCtx, alarm)
            val strategy = BatteryReliabilityHelper.chooseAlarmStrategy(
                kind = alarm.kind,
                canScheduleExact = canScheduleExactAlarms(appCtx),
                alarmClockModeEnabled = BatteryReliabilityHelper.isAlarmClockModeEnabled(appCtx)
            )
            return scheduleWithStrategy(appCtx, am, alarm, strategy, pi)
        }

        fun cancelAlarm(context: Context, alarmId: String): Boolean {
            val appCtx = context.applicationContext
            val removed = TripAlarmStore.removeById(appCtx, alarmId) ?: return false
            cancelPendingIntent(appCtx, removed.requestCode)
            return true
        }

        fun cancelAllAlarms(context: Context) {
            val appCtx = context.applicationContext
            val removed = TripAlarmStore.clearAll(appCtx)
            removed.forEach { cancelPendingIntent(appCtx, it.requestCode) }
        }

        fun rescheduleAllPendingAlarms(context: Context) {
            val appCtx = context.applicationContext
            val active = TripAlarmStore.loadActive(appCtx)
            active.forEach { armSystemAlarm(appCtx, it) }
            syncCommuterAlarms(appCtx)
        }

        fun syncCommuterAlarms(
            context: Context,
            nowMs: Long = System.currentTimeMillis()
        ) {
            val appCtx = context.applicationContext
            val subs = CommuterTrainStore(appCtx).loadAll()
            val active = TripAlarmStore.loadActive(appCtx, nowMs)
            val desiredById = LinkedHashMap<String, ScheduledTripAlarm>()

            subs.forEach { sub ->
                val lead = sub.reminderLeadMinutes?.takeIf { it in 5..120 } ?: return@forEach
                val next = CommuterTrainHelper.computeNextTrigger(sub, nowMs) ?: return@forEach
                val alarmId = TripAlarmLogic.commuterAlarmId(sub.id)
                val existingPool = active + desiredById.values
                val reqCode = TripAlarmLogic.allocateRequestCode(alarmId, existingPool)
                val targetTime = TripAlarmLogic.formatClockTime(next.targetDepartureMillis)
                val daysLabel = CommuterTrainHelper.formatDays(appCtx, sub.daysMask)
                val routeTitle = "${sub.fromStopName} → ${sub.toStopName}"
                val title = appCtx.getString(R.string.alarm_title_commuter, lead, sub.trainCode)
                val body = appCtx.getString(R.string.alarm_body_commuter, sub.trainCode, routeTitle, sub.fromStopName, targetTime, daysLabel)
                desiredById[alarmId] = ScheduledTripAlarm(
                    id = alarmId,
                    requestCode = reqCode,
                    kind = TripAlarmKind.DEPARTURE_REMINDER,
                    triggerAtMillis = next.triggerAtMillis,
                    targetEventMillis = next.targetDepartureMillis,
                    leadMinutes = lead,
                    routeTitle = routeTitle,
                    stationName = sub.fromStopName,
                    trainCode = sub.trainCode,
                    title = title,
                    body = body,
                    createdAtMillis = nowMs,
                    commuterSubscriptionId = sub.id,
                    commuterDaysMask = sub.daysMask
                )
            }

            active.filter { it.commuterSubscriptionId != null }.forEach { existing ->
                val desired = desiredById[existing.id]
                if (desired == null ||
                    desired.triggerAtMillis != existing.triggerAtMillis ||
                    desired.commuterDaysMask != existing.commuterDaysMask ||
                    desired.leadMinutes != existing.leadMinutes
                ) {
                    TripAlarmStore.removeById(appCtx, existing.id, nowMs)
                    cancelPendingIntent(appCtx, existing.requestCode)
                }
            }

            desiredById.values.forEach { desired ->
                val unchanged = active.any {
                    it.id == desired.id &&
                        it.triggerAtMillis == desired.triggerAtMillis &&
                        it.commuterDaysMask == desired.commuterDaysMask &&
                        it.leadMinutes == desired.leadMinutes
                }
                if (!unchanged) {
                    TripAlarmStore.upsert(appCtx, desired, nowMs)
                }
                armSystemAlarm(appCtx, desired)
            }
        }

        private fun buildBroadcastPendingIntent(
            context: Context,
            alarm: ScheduledTripAlarm
        ): PendingIntent {
            val intent = Intent(context, TripAlarmReceiver::class.java).apply {
                putExtra(EXTRA_ALARM_ID, alarm.id)
                putExtra(EXTRA_KIND, alarm.kind.name)
                putExtra(EXTRA_TITLE, alarm.title)
                putExtra(EXTRA_BODY, alarm.body)
                putExtra(EXTRA_NOTIF_ID, alarm.requestCode)
                alarm.commuterSubscriptionId?.let { putExtra(EXTRA_COMMUTER_SUB_ID, it) }
            }
            return PendingIntent.getBroadcast(
                context,
                alarm.requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun cancelPendingIntent(context: Context, requestCode: Int) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, TripAlarmReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }

        private fun scheduleWithStrategy(
            context: Context,
            am: AlarmManager,
            alarm: ScheduledTripAlarm,
            strategy: AlarmSchedulingStrategy,
            pi: PendingIntent
        ): Boolean {
            if (strategy == AlarmSchedulingStrategy.ALARM_CLOCK) {
                val showIntent = PendingIntent.getActivity(
                    context,
                    alarm.requestCode,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val clockOk = runCatching {
                    am.setAlarmClock(
                        AlarmManager.AlarmClockInfo(alarm.triggerAtMillis, showIntent),
                        pi
                    )
                    true
                }.getOrDefault(false)
                if (clockOk) return true
            }
            if (strategy != AlarmSchedulingStrategy.INEXACT_IDLE && canScheduleExactAlarms(context)) {
                val exactOk = runCatching {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMillis, pi)
                    true
                }.getOrDefault(false)
                if (exactOk) return true
            }
            return runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMillis, pi)
                true
            }.getOrDefault(false)
        }
    }
}

class TripAlarmBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ALLOWED_ACTIONS) return
        val appCtx = context.applicationContext
        val pm = appCtx.getSystemService(PowerManager::class.java)
        val wl = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cmeliak:AlarmBootRestore")?.apply {
                setReferenceCounted(false)
                acquire(15_000L)
            }
        }.getOrNull()

        runCatching {
            TripAlarmReceiver.rescheduleAllPendingAlarms(appCtx)
        }

        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching {
                ActiveTripService.restoreIfPersisted(appCtx, fromBackgroundBroadcast = true)
            }
        }

        if (AutoNowBarScheduler.isEnabled(appCtx)) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    runCatching { AutoNowBarScheduler.rescheduleFromStoredTickets(appCtx) }
                } finally {
                    if (wl?.isHeld == true) runCatching { wl.release() }
                    pendingResult.finish()
                }
            }
        } else {
            if (wl?.isHeld == true) runCatching { wl.release() }
        }
    }

    companion object {
        private val ALLOWED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
