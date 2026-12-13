package sk.cmeliak.app.trip

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.normalizeSk
import java.io.File
import java.time.LocalDate
import java.util.UUID

data class CommuterTrainSubscription(
    val id: String,
    val trainCode: String,
    val fromStopName: String,
    val toStopName: String,
    val daysMask: Int = CommuterTrainHelper.WEEKDAYS_MASK,
    val depTimeHint: String = "",
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("trainCode", trainCode)
        put("fromStopName", fromStopName)
        put("toStopName", toStopName)
        put("daysMask", daysMask)
        put("depTimeHint", depTimeHint)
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
            return CommuterTrainSubscription(
                id = id,
                trainCode = train,
                fromStopName = from,
                toStopName = to,
                daysMask = mask,
                depTimeHint = o.optString("depTimeHint", "").trim(),
                createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
            )
        }
    }
}

object CommuterTrainHelper {
    const val WEEKDAYS_MASK = 0b0011111
    const val WEEKENDS_MASK = 0b1100000
    const val ALL_DAYS_MASK = 0b1111111
    private val DAY_LABELS = listOf("Po", "Ut", "St", "Št", "Pi", "So", "Ne")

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
        val normFrom = normalizeSk(sub.fromStopName)
        val normTo = normalizeSk(sub.toStopName)
        val boardIdx = fullStops.indexOfFirst { it.stop.normalizedName.startsWith(normFrom) }
            .takeIf { it >= 0 } ?: 0
        val alightIdx = fullStops.indexOfLast { it.stop.normalizedName.startsWith(normTo) }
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
        depTimeHint: String = ""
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
        val item = CommuterTrainSubscription(
            id = if (existingIdx >= 0) current[existingIdx].id else UUID.randomUUID().toString(),
            trainCode = cleanTrain,
            fromStopName = cleanFrom,
            toStopName = cleanTo,
            daysMask = daysMask.coerceIn(1, CommuterTrainHelper.ALL_DAYS_MASK),
            depTimeHint = depTimeHint.trim().take(10),
            createdAtMillis = System.currentTimeMillis()
        )
        if (existingIdx >= 0) current.removeAt(existingIdx)
        current.add(0, item)
        writeLocked(current)
        current
    }

    fun remove(id: String): List<CommuterTrainSubscription> = synchronized(ioLock) {
        val updated = readLocked().filterNot { it.id == id }
        writeLocked(updated)
        updated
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
