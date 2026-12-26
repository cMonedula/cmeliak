package sk.cmeliak.app.gtfs

import androidx.annotation.StringRes
import sk.cmeliak.app.R as AppR
import sk.cmeliak.app.trip.Carrier
import java.text.Normalizer
import java.time.LocalDate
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
    val textColorHex: String,
    val agencyUrl: String = ""
)

data class HistoricEventStop(
    val name: String,
    val stopId: String,
    val lat: Double,
    val lon: Double
)

enum class HistoricFareCategory(
    val id: String,
    @StringRes val defaultLabelRes: Int
) {
    ADULT("adult", AppR.string.historic_fare_cat_adult),
    CHILD("child", AppR.string.historic_fare_cat_child),
    STUDENT("student", AppR.string.historic_fare_cat_student),
    SENIOR("senior", AppR.string.historic_fare_cat_senior),
    ZTP("ztp", AppR.string.historic_fare_cat_ztp),
    REDUCED("reduced", AppR.string.historic_fare_cat_reduced),
    FAMILY("family", AppR.string.historic_fare_cat_family),
    FREE("free", AppR.string.historic_fare_cat_free),
    CUSTOM("custom", AppR.string.historic_fare_cat_custom);

    companion object {
        fun fromId(raw: String?): HistoricFareCategory {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.id == clean } ?: CUSTOM
        }
    }
}

data class HistoricFareTier(
    val category: HistoricFareCategory,
    val label: String = "",
    val price: Double? = null,
    val roundTripPrice: Double? = null
)

data class HistoricEventFare(
    val currency: String = "EUR",
    val isFree: Boolean = false,
    val standardDiscountsApply: Boolean = false,
    val note: String = "",
    val tiers: List<HistoricFareTier> = emptyList()
) {
    val hasDisplayableInfo: Boolean
        get() = isFree || tiers.isNotEmpty() || note.isNotBlank()
}

data class HistoricCatalogEvent(
    val id: String,
    val title: String,
    val kind: String,
    val status: String,
    val carrierId: String,
    val country: String,
    val dates: List<LocalDate>,
    val routeStops: List<HistoricEventStop>,
    val roundTrip: Boolean,
    val rollingStock: String,
    val traction: String,
    val organizer: String,
    val url: String,
    val phone: String,
    val note: String,
    val timedTripsCount: Int,
    val fare: HistoricEventFare? = null
) {
    companion object {
        fun extractEventIdFromTripId(tripId: String): String? {
            val clean = tripId.trim().removePrefix("hist:")
            if (!clean.startsWith("hist_sk:")) return null
            val body = clean.removePrefix("hist_sk:")
            val sep = body.indexOf("__T")
            val id = if (sep > 0) body.substring(0, sep) else body
            return id.takeIf { it.isNotBlank() }
        }
    }
}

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
        findStopByIdFlexible(stop.id)?.let { return it.index }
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

    private val stopLookupIndex: StationNameMatcher.StopLookupIndex by lazy(LazyThreadSafetyMode.PUBLICATION) {
        StationNameMatcher.buildLookupIndex(stops)
    }

    val sharedRouter: CsaRouter by lazy(LazyThreadSafetyMode.PUBLICATION) {
        CsaRouter(this)
    }

    val tripCategories: Array<TrainCategory> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        Array(trips.size) { TrainCategory.fromTrip(trips[it]) }
    }

    /** Inverted index: stopIndex -> distinct ascending tripIndices visiting that stop. */
    val tripsByStop: Array<IntArray> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val stopCount = stops.size
        val counts = IntArray(stopCount)
        val lastSeen = IntArray(stopCount) { -1 }
        for (tripIdx in tripStops.indices) {
            val entries = tripStops[tripIdx]
            for (i in entries.indices) {
                val sIdx = entries[i].stopIndex
                if (sIdx in 0 until stopCount && lastSeen[sIdx] != tripIdx) {
                    lastSeen[sIdx] = tripIdx
                    counts[sIdx]++
                }
            }
        }
        val out = Array(stopCount) { IntArray(counts[it]) }
        val writePos = IntArray(stopCount)
        java.util.Arrays.fill(lastSeen, -1)
        for (tripIdx in tripStops.indices) {
            val entries = tripStops[tripIdx]
            for (i in entries.indices) {
                val sIdx = entries[i].stopIndex
                if (sIdx in 0 until stopCount && lastSeen[sIdx] != tripIdx) {
                    lastSeen[sIdx] = tripIdx
                    out[sIdx][writePos[sIdx]++] = tripIdx
                }
            }
        }
        out
    }

    private val tripsByNumber: Map<String, List<TripInfo>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = HashMap<String, ArrayList<TripInfo>>(trips.size)
        for (t in trips) {
            val sn = t.shortName.trim()
            if (sn.isNotEmpty()) {
                map.getOrPut(sn) { ArrayList(2) }.add(t)
            }
            val rs = t.route.shortName.trim()
            val spaceIdx = rs.lastIndexOf(' ')
            if (spaceIdx >= 0 && spaceIdx < rs.lastIndex) {
                val suffix = rs.substring(spaceIdx + 1)
                if (suffix != sn && suffix.all { it.isDigit() }) {
                    map.getOrPut(suffix) { ArrayList(2) }.add(t)
                }
            }
        }
        map
    }

    private val tripsByRouteShortLower: Map<String, List<TripInfo>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = HashMap<String, ArrayList<TripInfo>>(trips.size / 2 + 1)
        for (t in trips) {
            val key = t.route.shortName.trim().lowercase(Locale.ROOT)
            if (key.isNotEmpty()) {
                map.getOrPut(key) { ArrayList(2) }.add(t)
            }
        }
        map
    }

    fun findBestStop(query: String): Stop? = stopLookupIndex.findBestStop(query)

    /**
     * Resolves a stop ID across `SK_ONLY`, `CS_BOTH`, and `CZ_ONLY` modes where Czech stop IDs
     * may be stored with or without the `"cz:"` merger prefix.
     */
    fun findStopByIdFlexible(rawId: String): Stop? {
        val clean = rawId.trim()
        if (clean.isEmpty()) return null
        stopIdToIndex[clean]?.let { idx -> stops.getOrNull(idx)?.let { return it } }
        val bare = clean.removePrefix("hist:").removePrefix("cz:")
        val candidates = listOf(bare, "cz:$bare", "hist:$bare", "hist:cz:$bare")
        for (cand in candidates) {
            if (cand != clean) {
                stopIdToIndex[cand]?.let { idx -> stops.getOrNull(idx)?.let { return it } }
            }
        }
        return null
    }

    fun searchStops(query: String, limit: Int = 15): List<Stop> {
        val q = normalizeSk(query).trim()
        if (q.isEmpty()) {
            val skHubs = listOf(
                "Bratislava hl.st.", "Košice", "Žilina", "Zvolen osob.st.", "Zvolen os.st.",
                "Banská Bystrica", "Trnava", "Poprad-Tatry", "Trenčín", "Nitra",
                "Prešov", "Vrútky", "Nové Zámky"
            )
            val czHubs = listOf(
                "Praha hl.n.", "Brno hl.n.", "Ostrava hl.n.", "Plzeň hl.n.",
                "Olomouc hl.n.", "Pardubice hl.n.", "České Budějovice",
                "Hradec Králové hl.n.", "Liberec", "Ústí nad Labem hl.n.",
                "Břeclav", "Bohumín", "Zlín střed", "Jihlava"
            )
            fun matchHubs(names: List<String>): List<Stop> =
                names.mapNotNull { h -> stops.firstOrNull { it.name.equals(h, ignoreCase = true) } }
                    .distinctBy { it.id }
            val hasSlovakStops = stops.any { it.id.startsWith("56") }
            val primary = if (hasSlovakStops) matchHubs(skHubs) else matchHubs(czHubs)
            if (primary.isNotEmpty()) return primary
            val secondary = if (hasSlovakStops) matchHubs(czHubs) else matchHubs(skHubs)
            if (secondary.isNotEmpty()) return secondary
            return stops.asSequence().distinctBy { it.id }.take(limit).toList()
        }
        return stops.asSequence()
            .mapNotNull { stop ->
                val n = stop.normalizedName
                val rank = when {
                    n == q -> 0
                    n.startsWith(q) && (stop.name.contains("hl.st.") || stop.name.contains("hl.n.") || stop.name.contains("os.st.") || stop.name.contains("mesto")) -> 1
                    n.startsWith(q) -> 2
                    n.contains(" $q") || n.contains("-$q") -> 3
                    n.contains(q) -> 4
                    else -> null
                }
                if (rank != null) rank to stop else null
            }
            .sortedWith(compareBy({ it.first }, { it.second.name.length }, { it.second.name }))
            .map { it.second }
            .distinctBy { it.id }
            .take(limit)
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
     * When [travelDate] is provided, trips active on that date are prioritized over inactive variants.
     */
    fun matchTicketLegToTrip(
        trainLabel: String,
        fromName: String,
        toName: String,
        travelDate: LocalDate? = null
    ): TripInfo? {
        val digits = TICKET_DIGITS_REGEX.find(trainLabel)?.value ?: return null

        val byNum = tripsByNumber[digits].orEmpty()
        val byRoute = tripsByRouteShortLower[trainLabel.trim().lowercase(Locale.ROOT)].orEmpty()
        val candidates = when {
            byRoute.isEmpty() -> byNum
            byNum.isEmpty() -> byRoute
            else -> (byNum + byRoute).distinctBy { it.index }
        }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) {
            val single = candidates.first()
            if (fromName.isBlank() && toName.isBlank()) return single
            val st = tripStops[single.index]
            val fromIdx = StationNameMatcher.findStopIndexInStopTimes(st, stops, fromName, preferLast = false)
            val toIdx = StationNameMatcher.findStopIndexInStopTimes(st, stops, toName, preferLast = true)
            return if (fromIdx >= 0 || toIdx >= 0) single else null
        }

        var bestFull: TripInfo? = null
        var bestActiveHalf: TripInfo? = null
        var bestHalf: TripInfo? = null
        for (t in candidates) {
            val st = tripStops[t.index]
            val fromIdx = StationNameMatcher.findStopIndexInStopTimes(st, stops, fromName, preferLast = false)
            val toIdx = StationNameMatcher.findStopIndexInStopTimes(st, stops, toName, preferLast = true)
            val active = travelDate != null && isServiceActive(t.serviceId, travelDate)
            if (fromIdx >= 0 && toIdx > fromIdx) {
                if (active) return t
                if (bestFull == null) bestFull = t
            } else if ((fromIdx >= 0 && fromIdx < st.lastIndex) || toIdx >= 0) {
                if (active && bestActiveHalf == null) bestActiveHalf = t
                if (bestHalf == null) bestHalf = t
            }
        }
        return bestFull ?: bestActiveHalf ?: bestHalf
            ?: if (fromName.isBlank() && toName.isBlank()) candidates.first() else null
    }

    /**
     * Finds a cross-border GTFS trip departing from [stationStop] (when [isBoarding] is true)
     * or arriving at [stationStop] (when [isBoarding] is false) within [maxTimeDiffSec] of [approxTimeSec],
     * matching [carrier] / [targetCountry] when the ticket's train number is missing from GTFS.
     */
    fun findCrossBorderTripByStationAndTime(
        stationStop: Stop,
        isBoarding: Boolean,
        approxTimeSec: Int?,
        carrier: Carrier,
        targetCountry: StationNameMatcher.NeighborCountry?,
        maxTimeDiffSec: Int = 75 * 60
    ): TripInfo? {
        if (approxTimeSec == null) return null
        var bestTrip: TripInfo? = null
        var bestDiff = Int.MAX_VALUE

        for (t in trips) {
            val st = tripStops[t.index]
            if (st.size < 2) continue
            val stationIdx = st.indexOfFirst { it.stopIndex == stationStop.index }
            if (isBoarding && (stationIdx < 0 || stationIdx >= st.lastIndex)) continue
            if (!isBoarding && stationIdx <= 0) continue

            val hasSk = st.any { StationNameMatcher.isSlovakStop(stops[it.stopIndex]) }
            val hasForeign = st.any { !StationNameMatcher.isSlovakStop(stops[it.stopIndex]) }
            if (!hasSk || !hasForeign) continue

            if (targetCountry != null) {
                val relevantRange = if (isBoarding) (stationIdx + 1)..st.lastIndex else 0 until stationIdx
                val matchesCountry = relevantRange.any { idx ->
                    stops[st[idx].stopIndex].id.startsWith(targetCountry.uicPrefix)
                }
                if (!matchesCountry) continue
            }

            if (carrier == Carrier.REGIOJET) {
                val tripCarrier = Carrier.detect(t.route, t.route.shortName, t.headsign)
                if (tripCarrier != Carrier.REGIOJET) continue
            } else if (carrier == Carrier.CD) {
                val tripCarrier = Carrier.detect(t.route, t.route.shortName, t.headsign)
                if (tripCarrier != Carrier.CD && tripCarrier != Carrier.ZSSK) continue
            }

            val refSec = if (isBoarding) st[stationIdx].departureSec else st[stationIdx].arrivalSec
            val diff = abs(refSec - approxTimeSec)
            if (diff <= maxTimeDiffSec && diff < bestDiff) {
                bestDiff = diff
                bestTrip = t
            }
        }
        return bestTrip
    }

    companion object {
        private val TICKET_DIGITS_REGEX = Regex("""\d+""")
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
            get() = trip.route.shortName
                .ifBlank { trip.shortName }
                .ifBlank { trip.route.agencyName.ifBlank { "Vlak" } }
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
    val scannedConnections: Int,
    val nextLaterDate: LocalDate? = null,
    val nextLaterDepSec: Int? = null,
    val nextHistoricDate: LocalDate? = null,
    val nextHistoricDepSec: Int? = null,
    val historicNotFoundAnywhere: Boolean = false,
    val isHistoricBrowseResult: Boolean = false
) {
    val hasLaterConnectionsNextDay: Boolean
        get() = nextLaterDate != null && nextLaterDepSec != null

    val hasNearestHistoricDate: Boolean
        get() = nextHistoricDate != null
}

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

fun formatGtfsYmdSk(raw: String): String {
    return parseGtfsYmdOrNull(raw)?.format(SlovakDateFormat.DATE_FMT) ?: raw.trim()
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
