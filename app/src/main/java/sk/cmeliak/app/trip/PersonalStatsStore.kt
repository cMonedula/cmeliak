package sk.cmeliak.app.trip

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

enum class PersonalStatEventKind {
    ARRIVAL_DELAY,
    ARRIVAL_ON_TIME,
    ARRIVAL_ALARM,
    DEPARTURE_REMINDER,
    MISSED_CONNECTION_ALERT
}

data class PersonalStatEvent(
    val key: String,
    val kind: PersonalStatEventKind,
    val dateYmd: Int,
    val value: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("kind", kind.name)
        put("dateYmd", dateYmd)
        put("value", value)
    }

    companion object {
        fun fromJson(obj: JSONObject?): PersonalStatEvent? {
            if (obj == null) return null
            val key = obj.optString("key").trim()
            if (key.isBlank()) return null
            val kind = runCatching { PersonalStatEventKind.valueOf(obj.optString("kind")) }.getOrNull() ?: return null
            val dateYmd = obj.optInt("dateYmd", 0)
            val value = obj.optInt("value", 0)
            if (dateYmd <= 0 || value <= 0) return null
            return PersonalStatEvent(
                key = key,
                kind = kind,
                dateYmd = dateYmd,
                value = value
            )
        }
    }
}

data class PersonalStatsSummary(
    val totalDelayMinutes: Int = 0,
    val delayedArrivalsCount: Int = 0,
    val onTimeArrivalsCount: Int = 0,
    val maxSingleDelayMinutes: Int = 0,
    val arrivalAlarmsCount: Int = 0,
    val departureRemindersCount: Int = 0,
    val missedConnectionAlertsCount: Int = 0
) {
    val totalRecordedArrivals: Int
        get() = onTimeArrivalsCount + delayedArrivalsCount

    val onTimePercent: Int?
        get() = if (totalRecordedArrivals > 0) {
            ((onTimeArrivalsCount * 100.0) / totalRecordedArrivals).roundToInt()
        } else null

    val avgDelayMinutes: Int?
        get() = if (delayedArrivalsCount > 0) {
            (totalDelayMinutes.toDouble() / delayedArrivalsCount).roundToInt()
        } else null

    val hasAnyData: Boolean
        get() = totalRecordedArrivals > 0 ||
            totalDelayMinutes > 0 ||
            arrivalAlarmsCount > 0 ||
            departureRemindersCount > 0 ||
            missedConnectionAlertsCount > 0
}

/**
 * Pure JVM-testable deduplication, serialization, and date-bounded aggregation
 * for opt-in local personal statistics.
 */
object PersonalStatsLogic {

    private const val MAX_STORED_EVENTS = 4000
    val BRATISLAVA_ZONE: ZoneId = ZoneId.of("Europe/Bratislava")

    fun toDateYmd(epochMs: Long, zone: ZoneId = BRATISLAVA_ZONE): Int {
        val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        return localDateToYmd(date)
    }

    fun localDateToYmd(date: LocalDate): Int =
        date.year * 10000 + date.monthValue * 100 + date.dayOfMonth

    fun upsertEvent(
        events: List<PersonalStatEvent>,
        incoming: PersonalStatEvent
    ): List<PersonalStatEvent> {
        if (incoming.key.isBlank() || incoming.dateYmd <= 0 || incoming.value <= 0) return events
        val existingIdx = events.indexOfFirst { it.key == incoming.key && it.kind == incoming.kind }
        val updated = if (existingIdx >= 0) {
            val prev = events[existingIdx]
            val mergedValue = if (incoming.kind == PersonalStatEventKind.ARRIVAL_DELAY) {
                maxOf(prev.value, incoming.value)
            } else {
                prev.value
            }
            if (mergedValue == prev.value && prev.dateYmd == incoming.dateYmd) {
                return events
            }
            events.toMutableList().apply {
                this[existingIdx] = prev.copy(
                    dateYmd = incoming.dateYmd,
                    value = mergedValue
                )
            }
        } else {
            events + incoming
        }
        return if (updated.size > MAX_STORED_EVENTS) {
            updated.takeLast(MAX_STORED_EVENTS)
        } else {
            updated
        }
    }

    /**
     * Records an arrival outcome (0 min = on-time, > 0 min = delayed) per leg key.
     * Upgrading from 0 min to a confirmed delay replaces the on-time record cleanly.
     */
    fun recordArrivalOutcome(
        events: List<PersonalStatEvent>,
        legKey: String,
        dateYmd: Int,
        delayMinutes: Int
    ): List<PersonalStatEvent> {
        val cleanLegKey = legKey.trim()
        if (cleanLegKey.isBlank() || dateYmd <= 0) return events
        val delayKey = "delay:$cleanLegKey"
        val onTimeKey = "arrival:$cleanLegKey"
        if (delayMinutes > 0) {
            val withoutOnTime = events.filterNot {
                it.kind == PersonalStatEventKind.ARRIVAL_ON_TIME && it.key == onTimeKey
            }
            return upsertEvent(
                withoutOnTime,
                PersonalStatEvent(
                    key = delayKey,
                    kind = PersonalStatEventKind.ARRIVAL_DELAY,
                    dateYmd = dateYmd,
                    value = delayMinutes
                )
            )
        } else {
            val alreadyDelayed = events.any {
                it.kind == PersonalStatEventKind.ARRIVAL_DELAY && it.key == delayKey
            }
            if (alreadyDelayed) return events
            return upsertEvent(
                events,
                PersonalStatEvent(
                    key = onTimeKey,
                    kind = PersonalStatEventKind.ARRIVAL_ON_TIME,
                    dateYmd = dateYmd,
                    value = 1
                )
            )
        }
    }

    fun summarize(
        events: List<PersonalStatEvent>,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null
    ): PersonalStatsSummary {
        val minYmd = startDate?.let(::localDateToYmd) ?: Int.MIN_VALUE
        val maxYmd = endDate?.let(::localDateToYmd) ?: Int.MAX_VALUE
        var totalDelayMinutes = 0
        var delayedArrivalsCount = 0
        var onTimeArrivalsCount = 0
        var maxSingleDelayMinutes = 0
        var arrivalAlarmsCount = 0
        var departureRemindersCount = 0
        var missedConnectionAlertsCount = 0

        for (event in events) {
            if (event.dateYmd < minYmd || event.dateYmd > maxYmd) continue
            when (event.kind) {
                PersonalStatEventKind.ARRIVAL_DELAY -> {
                    val v = event.value.coerceAtLeast(0)
                    totalDelayMinutes += v
                    if (v > 0) {
                        delayedArrivalsCount++
                        if (v > maxSingleDelayMinutes) maxSingleDelayMinutes = v
                    }
                }
                PersonalStatEventKind.ARRIVAL_ON_TIME -> {
                    onTimeArrivalsCount += event.value.coerceAtLeast(1)
                }
                PersonalStatEventKind.ARRIVAL_ALARM -> {
                    arrivalAlarmsCount += event.value.coerceAtLeast(1)
                }
                PersonalStatEventKind.DEPARTURE_REMINDER -> {
                    departureRemindersCount += event.value.coerceAtLeast(1)
                }
                PersonalStatEventKind.MISSED_CONNECTION_ALERT -> {
                    missedConnectionAlertsCount += event.value.coerceAtLeast(1)
                }
            }
        }

        return PersonalStatsSummary(
            totalDelayMinutes = totalDelayMinutes,
            delayedArrivalsCount = delayedArrivalsCount,
            onTimeArrivalsCount = onTimeArrivalsCount,
            maxSingleDelayMinutes = maxSingleDelayMinutes,
            arrivalAlarmsCount = arrivalAlarmsCount,
            departureRemindersCount = departureRemindersCount,
            missedConnectionAlertsCount = missedConnectionAlertsCount
        )
    }

    fun serialize(events: List<PersonalStatEvent>): String {
        val arr = JSONArray()
        events.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun deserialize(raw: String?): List<PersonalStatEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    PersonalStatEvent.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Local-only SharedPreferences store for opt-in personal travel statistics.
 * Never uploaded or shared externally.
 */
object PersonalStatsStore {

    private const val PREFS_NAME = "cmeliak_personal_stats_prefs"
    private const val KEY_TRACKING_ENABLED = "tracking_enabled"
    private const val KEY_EVENTS_JSON = "events_json"

    private val lock = Any()

    fun isEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TRACKING_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TRACKING_ENABLED, enabled)
            .apply()
    }

    fun loadEvents(context: Context): List<PersonalStatEvent> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_EVENTS_JSON, null)
            return PersonalStatsLogic.deserialize(raw)
        }
    }

    fun summarize(
        context: Context,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null
    ): PersonalStatsSummary {
        return PersonalStatsLogic.summarize(loadEvents(context), startDate, endDate)
    }

    fun clearEvents(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_EVENTS_JSON)
                .apply()
        }
    }

    fun recordArrivalDelay(
        context: Context,
        eventKey: String,
        arrivalEpochMs: Long,
        delayMinutes: Int
    ): Boolean {
        if (!isEnabled(context) || eventKey.isBlank() || delayMinutes <= 0 || arrivalEpochMs <= 0L) {
            return false
        }
        val event = PersonalStatEvent(
            key = eventKey,
            kind = PersonalStatEventKind.ARRIVAL_DELAY,
            dateYmd = PersonalStatsLogic.toDateYmd(arrivalEpochMs),
            value = delayMinutes
        )
        return upsertLocked(context, event)
    }

    fun recordArrivalOutcome(
        context: Context,
        legKey: String,
        arrivalEpochMs: Long,
        delayMinutes: Int
    ): Boolean {
        if (!isEnabled(context) || legKey.isBlank() || arrivalEpochMs <= 0L) {
            return false
        }
        val appCtx = context.applicationContext
        val dateYmd = PersonalStatsLogic.toDateYmd(arrivalEpochMs)
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = PersonalStatsLogic.deserialize(prefs.getString(KEY_EVENTS_JSON, null))
            val next = PersonalStatsLogic.recordArrivalOutcome(current, legKey, dateYmd, delayMinutes.coerceAtLeast(0))
            if (next === current) return false
            prefs.edit().putString(KEY_EVENTS_JSON, PersonalStatsLogic.serialize(next)).apply()
            return true
        }
    }

    fun recordMissedConnectionAlert(
        context: Context,
        alertKey: String,
        detectedAtEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isEnabled(context) || alertKey.isBlank() || detectedAtEpochMs <= 0L) {
            return false
        }
        val event = PersonalStatEvent(
            key = alertKey,
            kind = PersonalStatEventKind.MISSED_CONNECTION_ALERT,
            dateYmd = PersonalStatsLogic.toDateYmd(detectedAtEpochMs),
            value = 1
        )
        return upsertLocked(context, event)
    }

    fun recordTripAlarmFired(
        context: Context,
        alarmKey: String,
        kind: TripAlarmKind,
        firedAtEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isEnabled(context) || alarmKey.isBlank() || firedAtEpochMs <= 0L) {
            return false
        }
        val statKind = when (kind) {
            TripAlarmKind.ARRIVAL_WAKEUP -> PersonalStatEventKind.ARRIVAL_ALARM
            TripAlarmKind.DEPARTURE_REMINDER -> PersonalStatEventKind.DEPARTURE_REMINDER
        }
        val event = PersonalStatEvent(
            key = alarmKey,
            kind = statKind,
            dateYmd = PersonalStatsLogic.toDateYmd(firedAtEpochMs),
            value = 1
        )
        return upsertLocked(context, event)
    }

    fun exportRawEventsJsonArray(context: Context): JSONArray {
        val arr = JSONArray()
        loadEvents(context).forEach { arr.put(it.toJson()) }
        return arr
    }

    fun importRawEventsMerge(context: Context, incomingArr: JSONArray?): Int {
        if (incomingArr == null || incomingArr.length() == 0) return 0
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var current = PersonalStatsLogic.deserialize(prefs.getString(KEY_EVENTS_JSON, null))
            val initialSize = current.size
            for (i in 0 until incomingArr.length()) {
                val parsed = PersonalStatEvent.fromJson(incomingArr.optJSONObject(i)) ?: continue
                current = PersonalStatsLogic.upsertEvent(current, parsed)
            }
            prefs.edit().putString(KEY_EVENTS_JSON, PersonalStatsLogic.serialize(current)).apply()
            return (current.size - initialSize).coerceAtLeast(0)
        }
    }

    private fun upsertLocked(context: Context, incoming: PersonalStatEvent): Boolean {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = PersonalStatsLogic.deserialize(prefs.getString(KEY_EVENTS_JSON, null))
            val next = PersonalStatsLogic.upsertEvent(current, incoming)
            if (next === current) return false
            prefs.edit().putString(KEY_EVENTS_JSON, PersonalStatsLogic.serialize(next)).apply()
            return true
        }
    }
}
