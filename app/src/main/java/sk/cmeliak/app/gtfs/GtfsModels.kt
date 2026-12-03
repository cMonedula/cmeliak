package sk.cmeliak.app.gtfs

import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

data class Stop(
    val index: Int,
    val id: String,
    val name: String,
    val normalizedName: String,
    val lat: Double,
    val lon: Double
)

data class RouteInfo(
    val id: String,
    val agencyId: String,
    val agencyName: String,
    val shortName: String,
    val longName: String,
    val desc: String,
    val colorHex: String,
    val textColorHex: String
)

data class TripInfo(
    val index: Int,
    val id: String,
    val route: RouteInfo,
    val serviceId: String,
    val headsign: String,
    val shortName: String,
    val wheelchairAccessible: Boolean = false
)

data class StopTimeEntry(
    val stopIndex: Int,
    val arrivalSec: Int,
    val departureSec: Int,
    val stopSequence: Int
)

data class ServiceCalendar(
    val serviceId: String,
    val daysMask: Int, // bit 0 = Monday .. bit 6 = Sunday
    val startDateYmd: Int,
    val endDateYmd: Int
)

/** Elementary connection between two consecutive stops of a trip */
data class ElementaryConnection(
    val depStopIndex: Int,
    val arrStopIndex: Int,
    val depSec: Int,
    val arrSec: Int,
    val tripIndex: Int,
    val seqIndexInTrip: Int
)

data class Footpath(
    val toStopIndex: Int,
    val durationSec: Int,
    val distanceMeters: Int
)

data class GtfsGraph(
    val feedVersion: String,
    val feedEndDate: String,
    val stops: List<Stop>,
    val stopIdToIndex: Map<String, Int>,
    val trips: List<TripInfo>,
    val tripStops: List<List<StopTimeEntry>>,
    val calendars: Map<String, ServiceCalendar>,
    val addedDates: Map<Int, Set<String>>,   // YYYYMMDD -> serviceIds
    val removedDates: Map<Int, Set<String>>, // YYYYMMDD -> serviceIds
    val footpaths: List<List<Footpath>>,
    val loadDurationMs: Long,
    val feedStartDate: String = ""
) {
    val effectiveStartDate: LocalDate? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        parseGtfsYmdOrNull(feedStartDate) ?: run {
            val fromCal = calendars.values.asSequence()
                .map { it.startDateYmd }
                .filter { it > 0 }
                .mapNotNull(::ymdIntToLocalDateOrNull)
                .minOrNull()
            val fromAdded = addedDates.keys.asSequence()
                .mapNotNull(::ymdIntToLocalDateOrNull)
                .minOrNull()
            listOfNotNull(fromCal, fromAdded).minOrNull()
        }
    }

    val effectiveEndDate: LocalDate? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        parseGtfsYmdOrNull(feedEndDate) ?: run {
            val fromCal = calendars.values.asSequence()
                .map { it.endDateYmd }
                .filter { it in 19000101 until 99991231 }
                .mapNotNull(::ymdIntToLocalDateOrNull)
                .maxOrNull()
            val fromAdded = addedDates.keys.asSequence()
                .mapNotNull(::ymdIntToLocalDateOrNull)
                .maxOrNull()
            listOfNotNull(fromCal, fromAdded).maxOrNull()
        }
    }

    fun coversDate(date: LocalDate): Boolean {
        val start = effectiveStartDate
        val end = effectiveEndDate
        return (start == null || !date.isBefore(start)) &&
            (end == null || !date.isAfter(end))
    }

    fun isFutureOnly(today: LocalDate = LocalDate.now()): Boolean {
        val start = effectiveStartDate ?: return false
        return start.isAfter(today)
    }

    fun isExpiredBefore(today: LocalDate = LocalDate.now()): Boolean {
        val end = effectiveEndDate ?: return false
        return end.isBefore(today)
    }

    fun resolveStopIndex(stop: Stop): Int? {
        stopIdToIndex[stop.id]?.let { return it }
        return stops.firstOrNull { it.normalizedName == stop.normalizedName }?.index
    }

    fun isServiceActive(serviceId: String, date: LocalDate): Boolean {
        val ymd = date.toYmd()
        if (removedDates[ymd]?.contains(serviceId) == true) return false
        if (addedDates[ymd]?.contains(serviceId) == true) return true
        val cal = calendars[serviceId] ?: return false
        if (ymd < cal.startDateYmd || ymd > cal.endDateYmd) return false
        val dayBit = 1 shl (date.dayOfWeek.value - 1) // Monday = 1 -> bit 0
        return (cal.daysMask and dayBit) != 0
    }

    fun searchStops(query: String, limit: Int = 15): List<Stop> {
        val q = normalizeSk(query).trim()
        if (q.isEmpty()) {
            // Default popular Slovak railway hubs
            val hubs = listOf(
                "Bratislava hl.st.", "Košice", "Žilina", "Zvolen os.st.",
                "Zvolen mesto", "Banská Bystrica", "Trnava", "Poprad-Tatry",
                "Trenčín", "Nitra", "Prešov", "Kalinovo"
            )
            return hubs.mapNotNull { h -> stops.firstOrNull { it.name.equals(h, ignoreCase = true) } }
        }
        return stops.asSequence()
            .mapNotNull { stop ->
                val n = stop.normalizedName
                val rank = when {
                    n == q -> 0
                    n.startsWith(q) && (stop.name.contains("hl.st.") || stop.name.contains("os.st.") || stop.name.contains("mesto")) -> 1
                    n.startsWith(q) -> 2
                    n.contains(" $q") || n.contains("-$q") -> 3
                    n.contains(q) -> 4
                    else -> null
                }
                if (rank != null) rank to stop else null
            }
            .sortedWith(compareBy({ it.first }, { it.second.name.length }, { it.second.name }))
            .take(limit)
            .map { it.second }
            .toList()
    }

    fun findNearestStops(lat: Double, lon: Double, limit: Int = 6): List<Pair<Stop, Int>> {
        return stops
            .map { stop -> stop to haversineMeters(lat, lon, stop.lat, stop.lon) }
            .sortedBy { it.second }
            .take(limit)
    }

    /** Returns every stop along a trip from its origin terminal to its final destination. */
    fun getFullStopsForTrip(tripIndex: Int): List<IntermediateStop> {
        val entries = tripStops.getOrNull(tripIndex) ?: return emptyList()
        return entries.map { e ->
            IntermediateStop(
                stop = stops[e.stopIndex],
                arrivalSec = e.arrivalSec,
                departureSec = e.departureSec
            )
        }
    }

    /**
     * Matches a parsed ticket leg (e.g. train "R 916", from "Lučenec", to "Zvolen")
     * against the offline GTFS timetable to recover full train name, exact times, and all stops.
     */
    fun matchTicketLegToTrip(trainLabel: String, fromName: String, toName: String): TripInfo? {
        val digits = Regex("""\d+""").find(trainLabel)?.value ?: return null
        val normFrom = normalizeSk(fromName)
        val normTo = normalizeSk(toName)

        val candidates = trips.filter { t ->
            t.shortName == digits || t.route.shortName.endsWith(" $digits") || t.route.shortName == trainLabel
        }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        return candidates.firstOrNull { t ->
            val st = tripStops[t.index]
            val fromIdx = st.indexOfFirst { stops[it.stopIndex].normalizedName.startsWith(normFrom) }
            val toIdx = st.indexOfFirst { stops[it.stopIndex].normalizedName.startsWith(normTo) }
            fromIdx >= 0 && toIdx > fromIdx
        } ?: candidates.first()
    }
}

data class IntermediateStop(
    val stop: Stop,
    val arrivalSec: Int,
    val departureSec: Int
)

sealed interface JourneyLeg {
    val fromStop: Stop
    val toStop: Stop
    val depSec: Int
    val arrSec: Int

    data class TrainLeg(
        val trip: TripInfo,
        override val fromStop: Stop,
        override val toStop: Stop,
        override val depSec: Int,
        override val arrSec: Int,
        val intermediateStops: List<IntermediateStop>
    ) : JourneyLeg {
        val trainLabel: String
            get() = trip.route.shortName.ifBlank { trip.shortName }
    }

    data class WalkLeg(
        override val fromStop: Stop,
        override val toStop: Stop,
        override val depSec: Int,
        override val arrSec: Int,
        val distanceMeters: Int
    ) : JourneyLeg
}

data class Journey(
    val date: LocalDate,
    val legs: List<JourneyLeg>
) {
    val depSec: Int get() = legs.first().depSec
    val arrSec: Int get() = legs.last().arrSec
    val durationMinutes: Int get() = ((arrSec - depSec) / 60).coerceAtLeast(1)
    val transfersCount: Int get() = (legs.count { it is JourneyLeg.TrainLeg } - 1).coerceAtLeast(0)
    val origin: Stop get() = legs.first().fromStop
    val destination: Stop get() = legs.last().toStop
    val isWheelchairAccessible: Boolean
        get() {
            val trainLegs = legs.filterIsInstance<JourneyLeg.TrainLeg>()
            return trainLegs.isNotEmpty() && trainLegs.all { it.trip.wheelchairAccessible }
        }
}

data class StationDeparture(
    val trip: TripInfo,
    val departureSec: Int,
    val headsign: String,
    val originStop: Stop,
    val terminalStop: Stop,
    /** If this train continues under another category/number (e.g. R 933 -> Os 7311 in Banská Bystrica) */
    val combinedTrainLabel: String? = null,
    val continuationNote: String? = null
)

data class SearchResult(
    val journeys: List<Journey>,
    val searchTimeMs: Double,
    val scannedConnections: Int
)

fun normalizeSk(text: String): String {
    val nfd = Normalizer.normalize(text, Normalizer.Form.NFD)
    return buildString(nfd.length) {
        for (ch in nfd) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                append(ch.lowercaseChar())
            }
        }
    }
}

fun LocalDate.toYmd(): Int = year * 10000 + monthValue * 100 + dayOfMonth

fun parseGtfsYmdOrNull(raw: String): LocalDate? {
    val clean = raw.trim()
    if (clean.length != 8 || !clean.all { it.isDigit() }) return null
    val y = clean.substring(0, 4).toIntOrNull() ?: return null
    val m = clean.substring(4, 6).toIntOrNull() ?: return null
    val d = clean.substring(6, 8).toIntOrNull() ?: return null
    return runCatching { LocalDate.of(y, m, d) }.getOrNull()
}

private fun ymdIntToLocalDateOrNull(ymd: Int): LocalDate? {
    if (ymd < 19000101 || ymd > 29991231) return null
    return runCatching { LocalDate.of(ymd / 10000, (ymd / 100) % 100, ymd % 100) }.getOrNull()
}

private val SK_FEED_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

fun formatGtfsYmdSk(raw: String): String {
    return parseGtfsYmdOrNull(raw)?.format(SK_FEED_DATE_FMT) ?: raw.trim()
}

fun formatGtfsTime(seconds: Int): String {
    val normalized = ((seconds % 86400) + 86400) % 86400
    val hh = normalized / 3600
    val mm = (normalized % 3600) / 60
    return String.format(Locale.US, "%02d:%02d", hh, mm)
}

fun parseGtfsTimeToSec(raw: String): Int {
    val t = raw.trim()
    if (t.length < 5) return 0
    val p1 = t.indexOf(':')
    val p2 = t.indexOf(':', p1 + 1)
    val hh = t.substring(0, p1).toIntOrNull() ?: 0
    val mm = if (p2 > p1) t.substring(p1 + 1, p2).toIntOrNull() ?: 0 else t.substring(p1 + 1).toIntOrNull() ?: 0
    val ss = if (p2 > 0 && p2 + 1 < t.length) t.substring(p2 + 1).toIntOrNull() ?: 0 else 0
    return hh * 3600 + mm * 60 + ss
}

fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
    val r = 6371000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))
    return (r * c).roundToInt()
}
