package sk.cmeliak.app.trip

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.gtfs.normalizeSk
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class CommuterTrainSubscription(
    val id: String,
    val trainCode: String,
    val fromStopName: String,
    val toStopName: String,
    val daysMask: Int = CommuterTrainHelper.WEEKDAYS_MASK,
    val depTimeHint: String = "",
    val reminderLeadMinutes: Int? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("trainCode", trainCode)
        put("fromStopName", fromStopName)
        put("toStopName", toStopName)
        put("daysMask", daysMask)
        put("depTimeHint", depTimeHint)
        reminderLeadMinutes?.let { put("reminderLeadMinutes", it) }
        put("createdAtMillis", createdAtMillis)
    }

    companion object {
        fun fromJson(o: JSONObject?): CommuterTrainSubscription? {
            if (o == null) return null
            val id = o.optString("id", "").trim()
            val train = o.optString("trainCode", "").trim()
            val from = o.optString("fromStopName", "").trim()
            val to = o.optString("toStopName", "").trim()
            if (id.isBlank() || train.isBlank() || from.isBlank() || to.isBlank()) return null
            val mask = o.optInt("daysMask", CommuterTrainHelper.WEEKDAYS_MASK).let {
                if (it in 1..CommuterTrainHelper.ALL_DAYS_MASK) it else CommuterTrainHelper.WEEKDAYS_MASK
            }
            val lead = if (o.has("reminderLeadMinutes") && !o.isNull("reminderLeadMinutes")) {
                o.optInt("reminderLeadMinutes", 0).takeIf { it in 5..120 }
            } else {
                null
            }
            return CommuterTrainSubscription(
                id = id,
                trainCode = train,
                fromStopName = from,
                toStopName = to,
                daysMask = mask,
                depTimeHint = o.optString("depTimeHint", "").trim(),
                reminderLeadMinutes = lead,
                createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
            )
        }
    }
}

data class NextCommuterTrigger(
    val triggerAtMillis: Long,
    val targetDepartureMillis: Long,
    val date: LocalDate
)

data class CommuterTrainCandidate(
    val tripIndex: Int,
    val trainCode: String,
    val fromStopName: String,
    val toStopName: String,
    val depSec: Int,
    val arrSec: Int,
    val daysMask: Int,
    val stopNames: List<String> = emptyList(),
    val stopDepSecs: List<Int> = emptyList()
)

object CommuterTrainHelper {
    const val WEEKDAYS_MASK = 0b0011111
    const val WEEKENDS_MASK = 0b1100000
    const val ALL_DAYS_MASK = 0b1111111
    val DAY_LABELS = listOf("Po", "Ut", "St", "Št", "Pi", "So", "Ne")
    val REMINDER_LEAD_OPTIONS = listOf(10, 15, 20, 30, 45)
    private val DEP_TIME_REGEX = Regex("""^\s*(\d{1,2}):(\d{2})""")

    fun parseDepTimeHint(depTimeHint: String): Pair<Int, Int>? {
        val m = DEP_TIME_REGEX.find(depTimeHint) ?: return null
        val hh = m.groupValues[1].toIntOrNull() ?: return null
        val mm = m.groupValues[2].toIntOrNull() ?: return null
        if (hh !in 0..23 || mm !in 0..59) return null
        return hh to mm
    }

    fun computeNextTrigger(
        sub: CommuterTrainSubscription,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = TripAlarmLogic.BRATISLAVA_ZONE
    ): NextCommuterTrigger? {
        val lead = sub.reminderLeadMinutes?.takeIf { it in 5..120 } ?: return null
        val (hour, minute) = parseDepTimeHint(sub.depTimeHint) ?: return null
        if ((sub.daysMask and ALL_DAYS_MASK) == 0) return null
        val baseDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        for (offset in 0..7) {
            val candidateDate = baseDate.plusDays(offset.toLong())
            if (!isActiveOn(sub, candidateDate)) continue
            val targetMs = candidateDate
                .atTime(hour, minute)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()
            val triggerMs = TripAlarmLogic.computeTriggerMillis(targetMs, lead)
            if (triggerMs > nowMs) {
                return NextCommuterTrigger(
                    triggerAtMillis = triggerMs,
                    targetDepartureMillis = targetMs,
                    date = candidateDate
                )
            }
        }
        return null
    }

    fun isActiveOn(sub: CommuterTrainSubscription, date: LocalDate = LocalDate.now()): Boolean {
        val bit = 1 shl (date.dayOfWeek.value - 1)
        return (sub.daysMask and bit) != 0
    }

    fun formatDaysSk(daysMask: Int): String = when (daysMask) {
        ALL_DAYS_MASK -> "Denne"
        WEEKDAYS_MASK -> "Po–Pi"
        WEEKENDS_MASK -> "So–Ne"
        else -> buildList {
            for (i in DAY_LABELS.indices) {
                if ((daysMask and (1 shl i)) != 0) add(DAY_LABELS[i])
            }
        }.joinToString(", ").ifBlank { "Po–Pi" }
    }

    fun formatDays(context: Context, daysMask: Int): String = when (daysMask) {
        ALL_DAYS_MASK -> context.getString(R.string.commuter_days_daily)
        WEEKDAYS_MASK -> context.getString(R.string.commuter_days_weekdays)
        WEEKENDS_MASK -> context.getString(R.string.commuter_days_weekends)
        else -> {
            val localized = listOf(
                context.getString(R.string.day_short_mon),
                context.getString(R.string.day_short_tue),
                context.getString(R.string.day_short_wed),
                context.getString(R.string.day_short_thu),
                context.getString(R.string.day_short_fri),
                context.getString(R.string.day_short_sat),
                context.getString(R.string.day_short_sun)
            )
            buildList {
                for (i in localized.indices) {
                    if ((daysMask and (1 shl i)) != 0) add(localized[i])
                }
            }.joinToString(", ").ifBlank { context.getString(R.string.commuter_days_weekdays) }
        }
    }

    fun matchingDisruptions(
        sub: CommuterTrainSubscription,
        disruptions: List<TrainDisruption>,
        nowMs: Long = System.currentTimeMillis()
    ): List<TrainDisruption> {
        if (disruptions.isEmpty()) return emptyList()
        val numbers = DisruptionMatcher.extractTrainNumbers(sub.trainCode)
        val codes = DisruptionMatcher.extractTrainCodes(sub.trainCode)
        val stops = listOf(sub.fromStopName, sub.toStopName)
            .map(::normalizeSk)
            .filter { it.length >= 4 }
            .toSet()
        return DisruptionMatcher.match(
            trainNumbers = numbers,
            trainLabels = codes,
            normalizedStops = stops,
            disruptions = disruptions,
            nowMs = nowMs
        ).filter { it.severity != DisruptionSeverity.RESOLVED }
    }

    fun buildTodayJourney(
        sub: CommuterTrainSubscription,
        graph: GtfsGraph,
        date: LocalDate = LocalDate.now()
    ): Journey? {
        val trip = graph.matchTicketLegToTrip(sub.trainCode, sub.fromStopName, sub.toStopName) ?: return null
        val fullStops = graph.getFullStopsForTrip(trip.index)
        if (fullStops.size < 2) return null
        val boardIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, sub.fromStopName, preferLast = false)
            .takeIf { it >= 0 } ?: 0
        val alightIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, sub.toStopName, preferLast = true)
            .takeIf { it > boardIdx } ?: fullStops.lastIndex
        val fromStop = fullStops[boardIdx].stop
        val toStop = fullStops[alightIdx].stop
        val depSec = fullStops[boardIdx].departureSec
        val arrSec = fullStops[alightIdx].arrivalSec
        val intermediate = if (alightIdx > boardIdx + 1) {
            fullStops.subList(boardIdx + 1, alightIdx)
        } else {
            emptyList()
        }
        return Journey(
            date = date,
            legs = listOf(
                JourneyLeg.TrainLeg(
                    trip = trip,
                    fromStop = fromStop,
                    toStop = toStop,
                    depSec = depSec,
                    arrSec = arrSec,
                    intermediateStops = intermediate
                )
            )
        )
    }

    fun findDirectTrainsBetween(
        graph: GtfsGraph,
        fromStopIndex: Int,
        toStopIndex: Int,
        limit: Int = 40
    ): List<CommuterTrainCandidate> {
        if (fromStopIndex == toStopIndex) return emptyList()
        if (fromStopIndex !in graph.tripsByStop.indices || toStopIndex !in graph.tripsByStop.indices) {
            return emptyList()
        }
        val byKey = LinkedHashMap<Pair<String, Int>, CommuterTrainCandidate>()
        for (tripIdx in graph.tripsByStop[fromStopIndex]) {
            val entries = graph.tripStops.getOrNull(tripIdx) ?: continue
            var boardIdx = -1
            var alightIdx = -1
            for (i in entries.indices) {
                val sIdx = entries[i].stopIndex
                if (boardIdx < 0) {
                    if (sIdx == fromStopIndex) boardIdx = i
                } else if (sIdx == toStopIndex) {
                    alightIdx = i
                    break
                }
            }
            if (boardIdx < 0 || alightIdx <= boardIdx) continue
            val trip = graph.trips[tripIdx]
            val trainCode = trip.route.shortName.trim().ifBlank { trip.shortName.trim() }
            if (trainCode.isBlank()) continue
            val depSec = entries[boardIdx].departureSec
            val arrSec = entries[alightIdx].arrivalSec
            val calDaysMask = graph.calendars[trip.serviceId]?.daysMask
                ?.takeIf { it in 1..ALL_DAYS_MASK }
                ?: WEEKDAYS_MASK
            val key = trainCode.uppercase() to (depSec / 60)
            val existing = byKey[key]
            if (existing != null) {
                byKey[key] = existing.copy(daysMask = (existing.daysMask or calDaysMask) and ALL_DAYS_MASK)
            } else {
                byKey[key] = CommuterTrainCandidate(
                    tripIndex = tripIdx,
                    trainCode = trainCode,
                    fromStopName = graph.stops[fromStopIndex].name,
                    toStopName = graph.stops[toStopIndex].name,
                    depSec = depSec,
                    arrSec = arrSec,
                    daysMask = calDaysMask
                )
            }
        }
        return byKey.values
            .sortedWith(compareBy({ it.depSec }, { it.trainCode }))
            .take(limit)
    }

    fun searchTrainsByCode(
        graph: GtfsGraph,
        query: String,
        limit: Int = 20
    ): List<CommuterTrainCandidate> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        val qLower = clean.lowercase()
        val qDigits = clean.filter { it.isDigit() }
        data class RankedCandidate(val rank: Int, val candidate: CommuterTrainCandidate)
        val byKey = LinkedHashMap<Triple<String, Int, Int>, RankedCandidate>()
        for (tripIdx in graph.trips.indices) {
            val entries = graph.tripStops.getOrNull(tripIdx) ?: continue
            if (entries.size < 2) continue
            val trip = graph.trips[tripIdx]
            val trainCode = trip.route.shortName.trim().ifBlank { trip.shortName.trim() }
            if (trainCode.isBlank()) continue
            val codeLower = trainCode.lowercase()
            val snLower = trip.shortName.trim().lowercase()
            val rank = when {
                codeLower == qLower || snLower == qLower -> 0
                codeLower.startsWith(qLower) || (qDigits.isNotEmpty() && snLower == qDigits) -> 1
                codeLower.contains(qLower) || (qDigits.length >= 2 && snLower.startsWith(qDigits)) -> 2
                else -> continue
            }
            val first = entries.first()
            val last = entries.last()
            val calDaysMask = graph.calendars[trip.serviceId]?.daysMask
                ?.takeIf { it in 1..ALL_DAYS_MASK }
                ?: WEEKDAYS_MASK
            val key = Triple(trainCode.uppercase(), first.stopIndex, first.departureSec / 60)
            val existing = byKey[key]
            if (existing != null) {
                val mergedMask = (existing.candidate.daysMask or calDaysMask) and ALL_DAYS_MASK
                val bestRank = minOf(existing.rank, rank)
                byKey[key] = existing.copy(
                    rank = bestRank,
                    candidate = existing.candidate.copy(daysMask = mergedMask)
                )
            } else {
                byKey[key] = RankedCandidate(
                    rank = rank,
                    candidate = CommuterTrainCandidate(
                        tripIndex = tripIdx,
                        trainCode = trainCode,
                        fromStopName = graph.stops[first.stopIndex].name,
                        toStopName = graph.stops[last.stopIndex].name,
                        depSec = first.departureSec,
                        arrSec = last.arrivalSec,
                        daysMask = calDaysMask,
                        stopNames = entries.map { graph.stops[it.stopIndex].name },
                        stopDepSecs = entries.map { it.departureSec }
                    )
                )
            }
        }
        return byKey.values
            .sortedWith(compareBy({ it.rank }, { it.candidate.depSec }, { it.candidate.trainCode }))
            .take(limit)
            .map { it.candidate }
    }

    fun formatCandidateDepTime(depSec: Int): String = formatGtfsTime(depSec)
}

class CommuterTrainStore(private val appContext: Context) {
    private val file: File
        get() = File(appContext.filesDir, "commuter_trains.json")

    fun loadAll(): List<CommuterTrainSubscription> = synchronized(ioLock) {
        readLocked().sortedByDescending { it.createdAtMillis }
    }

    fun addOrUpdate(
        trainCode: String,
        fromStopName: String,
        toStopName: String,
        daysMask: Int = CommuterTrainHelper.WEEKDAYS_MASK,
        depTimeHint: String = "",
        reminderLeadMinutes: Int? = null,
        overrideSchedule: Boolean = false
    ): List<CommuterTrainSubscription> = synchronized(ioLock) {
        val cleanTrain = trainCode.trim().take(24)
        val cleanFrom = fromStopName.trim().take(60)
        val cleanTo = toStopName.trim().take(60)
        if (cleanTrain.isBlank() || cleanFrom.isBlank() || cleanTo.isBlank()) return@synchronized readLocked()

        val current = readLocked().toMutableList()
        val existingIdx = current.indexOfFirst {
            it.trainCode.equals(cleanTrain, ignoreCase = true) &&
                normalizeSk(it.fromStopName) == normalizeSk(cleanFrom) &&
                normalizeSk(it.toStopName) == normalizeSk(cleanTo)
        }
        val existing = if (existingIdx >= 0) current[existingIdx] else null
        val useIncomingSchedule = existing == null || overrideSchedule
        val item = CommuterTrainSubscription(
            id = existing?.id ?: UUID.randomUUID().toString(),
            trainCode = cleanTrain,
            fromStopName = cleanFrom,
            toStopName = cleanTo,
            daysMask = if (useIncomingSchedule) {
                daysMask.coerceIn(1, CommuterTrainHelper.ALL_DAYS_MASK)
            } else {
                existing.daysMask
            },
            depTimeHint = depTimeHint.trim().take(10).ifBlank { existing?.depTimeHint.orEmpty() },
            reminderLeadMinutes = if (useIncomingSchedule) {
                reminderLeadMinutes?.coerceIn(5, 120)
            } else {
                existing.reminderLeadMinutes
            },
            createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis()
        )
        if (existingIdx >= 0) current.removeAt(existingIdx)
        current.add(0, item)
        writeLocked(current)
        current.sortedByDescending { it.createdAtMillis }
    }

    fun updateSchedule(
        id: String,
        daysMask: Int,
        reminderLeadMinutes: Int?
    ): List<CommuterTrainSubscription> = synchronized(ioLock) {
        val clampedMask = daysMask.coerceIn(1, CommuterTrainHelper.ALL_DAYS_MASK)
        val clampedLead = reminderLeadMinutes?.coerceIn(5, 120)
        val updated = readLocked().map { sub ->
            if (sub.id == id) {
                sub.copy(daysMask = clampedMask, reminderLeadMinutes = clampedLead)
            } else {
                sub
            }
        }
        writeLocked(updated)
        updated.sortedByDescending { it.createdAtMillis }
    }

    fun remove(id: String): List<CommuterTrainSubscription> = synchronized(ioLock) {
        val updated = readLocked().filterNot { it.id == id }
        writeLocked(updated)
        updated.sortedByDescending { it.createdAtMillis }
    }

    fun exportRawJsonArray(): JSONArray = synchronized(ioLock) {
        val arr = JSONArray()
        readLocked().forEach { arr.put(it.toJson()) }
        arr
    }

    fun importFromBackupArray(arr: JSONArray?): Int = synchronized(ioLock) {
        if (arr == null || arr.length() == 0) return@synchronized 0
        val current = readLocked().toMutableList()
        val keys = current.map {
            Triple(it.trainCode.uppercase(), normalizeSk(it.fromStopName), normalizeSk(it.toStopName))
        }.toHashSet()
        var added = 0
        for (i in 0 until arr.length()) {
            val sub = CommuterTrainSubscription.fromJson(arr.optJSONObject(i)) ?: continue
            val key = Triple(sub.trainCode.uppercase(), normalizeSk(sub.fromStopName), normalizeSk(sub.toStopName))
            if (keys.add(key)) {
                current.add(sub)
                added++
            }
        }
        if (added > 0) writeLocked(current)
        added
    }

    private fun readLocked(): List<CommuterTrainSubscription> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    CommuterTrainSubscription.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(items: List<CommuterTrainSubscription>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        file.writeText(arr.toString())
    }

    companion object {
        private val ioLock = Any()
    }
}
