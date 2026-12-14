package sk.cmeliak.app.gtfs

import sk.cmeliak.app.trip.DisruptionMatcher
import java.time.LocalDate
import java.util.Locale

data class AlightingConnectionItem(
    val trainLabel: String,
    val headsign: String,
    val depTimeDisplay: String,
    val waitMinutes: Int,
    val agencyName: String,
    val isNextDay: Boolean = false
)

data class AlightingConnectionsResult(
    val stationName: String,
    val baseArrivalDisplay: String,
    val effectiveArrivalDisplay: String,
    val delayMinutes: Int,
    val connections: List<AlightingConnectionItem>
)

/**
 * Offline resolver of subsequent departures after alighting at a destination or transfer station.
 */
object AlightingConnectionsResolver {

    private val HH_MM_REGEX = Regex("""^\s*(\d{1,2}):(\d{2})""")

    fun shouldShowForItinerary(
        isArchived: Boolean,
        arrivalEpochMs: Long,
        activeDelayMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (isArchived) return false
        if (arrivalEpochMs > 0L) {
            val effectiveArrivalMs = arrivalEpochMs + activeDelayMinutes.coerceAtLeast(0) * 60_000L
            if (effectiveArrivalMs < nowMs) return false
        }
        return true
    }

    fun parseTimeToSeconds(hhmm: String): Int? {
        val m = HH_MM_REGEX.find(hhmm) ?: return null
        val hh = m.groupValues[1].toIntOrNull() ?: return null
        val mm = m.groupValues[2].toIntOrNull() ?: return null
        if (hh !in 0..35 || mm !in 0..59) return null
        return hh * 3600 + mm * 60
    }

    fun formatSecondsToClock(sec: Int): String = formatGtfsTime(sec)

    fun findStopIndex(graph: GtfsGraph, stationName: String): Int {
        val raw = stationName.trim()
        val norm = normalizeSk(raw)
        if (norm.isBlank()) return -1
        val queryCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(raw))
        graph.stops.firstOrNull { stop ->
            stop.normalizedName == norm ||
                (queryCanon.isNotEmpty() &&
                    StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(stop.name)) == queryCanon)
        }?.let { return it.index }

        val queryWantsMain = StationNameMatcher.wantsMainStation(queryCanon)
        val queryBase = StationNameMatcher.extractCityBase(queryCanon)
        if (queryBase.length >= 3 && (queryWantsMain || queryCanon == queryBase)) {
            graph.stops
                .filter { stop ->
                    val stopCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(stop.name))
                    val stopBase = StationNameMatcher.extractCityBase(stopCanon)
                    stopBase == queryBase && StationNameMatcher.isMainStationStop(stop)
                }
                .minByOrNull { it.name.length }
                ?.let { return it.index }
        }
        return -1
    }

    fun resolve(
        graph: GtfsGraph,
        stationName: String,
        tripDate: LocalDate,
        arrivalTimeDisplay: String,
        arrivingTrainCodes: Set<String> = emptySet(),
        activeDelayMinutes: Int = 0,
        minTransferMinutes: Int = 3,
        windowMinutes: Int = 180,
        limit: Int = 8
    ): AlightingConnectionsResult? {
        val baseArrSec = parseTimeToSeconds(arrivalTimeDisplay) ?: return null
        val stopIdx = findStopIndex(graph, stationName)
        if (stopIdx < 0) return null

        val clampedDelay = activeDelayMinutes.coerceAtLeast(0)
        val effectiveArrSec = baseArrSec + clampedDelay * 60
        val earliestDepSec = effectiveArrSec + minTransferMinutes.coerceAtLeast(0) * 60
        val maxDepSec = effectiveArrSec + windowMinutes.coerceAtLeast(15) * 60

        val normalizedCodes = arrivingTrainCodes
            .map { compactCode(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        val arrivingNumbers = arrivingTrainCodes
            .flatMap { DisruptionMatcher.extractTrainNumbers(it) }
            .toSet()

        val rawCandidates = ArrayList<Pair<StationDeparture, Boolean>>()
        val router = graph.sharedRouter

        if (earliestDepSec >= 86_400) {
            val nextDate = tripDate.plusDays(1)
            val fromSec = earliestDepSec - 86_400
            router.getStationDepartures(stopIdx, nextDate, fromSec, limit = 30).forEach { dep ->
                rawCandidates.add(dep.copy(departureSec = dep.departureSec + 86_400) to true)
            }
        } else {
            router.getStationDepartures(stopIdx, tripDate, earliestDepSec, limit = 30).forEach { dep ->
                rawCandidates.add(dep to (dep.departureSec >= 86_400))
            }
            if (maxDepSec >= 86_400) {
                val nextDate = tripDate.plusDays(1)
                router.getStationDepartures(stopIdx, nextDate, 0, limit = 20).forEach { dep ->
                    rawCandidates.add(dep.copy(departureSec = dep.departureSec + 86_400) to true)
                }
            }
        }

        val seenKeys = HashSet<String>()
        val items = rawCandidates
            .asSequence()
            .filter { (dep, _) -> dep.departureSec in earliestDepSec..maxDepSec }
            .filterNot { (dep, _) ->
                isSameArrivingTrain(dep, normalizedCodes, arrivingNumbers)
            }
            .sortedBy { (dep, _) -> dep.departureSec }
            .mapNotNull { (dep, isNextDay) ->
                val label = resolveTrainLabel(dep)
                val headsign = dep.headsign.ifBlank { dep.terminalStop.name }.trim()
                val dedupKey = "${compactCode(label)}|${normalizeSk(headsign)}|${dep.departureSec}"
                if (!seenKeys.add(dedupKey)) return@mapNotNull null
                AlightingConnectionItem(
                    trainLabel = label,
                    headsign = headsign,
                    depTimeDisplay = formatSecondsToClock(dep.departureSec),
                    waitMinutes = ((dep.departureSec - effectiveArrSec) / 60).coerceAtLeast(0),
                    agencyName = dep.trip.route.agencyName.trim(),
                    isNextDay = isNextDay
                )
            }
            .take(limit.coerceAtLeast(1))
            .toList()

        return AlightingConnectionsResult(
            stationName = graph.stops[stopIdx].name,
            baseArrivalDisplay = formatSecondsToClock(baseArrSec),
            effectiveArrivalDisplay = formatSecondsToClock(effectiveArrSec),
            delayMinutes = clampedDelay,
            connections = items
        )
    }

    private fun resolveTrainLabel(dep: StationDeparture): String {
        dep.combinedTrainLabel?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        val routeShort = dep.trip.route.shortName.trim()
        val tripShort = dep.trip.shortName.trim()
        val routeLong = dep.trip.route.longName.trim()
        return when {
            routeShort.isNotBlank() -> routeShort
            tripShort.isNotBlank() -> tripShort
            routeLong.isNotBlank() &&
                !(routeLong.length > 18 && (routeLong.contains(" - ") || routeLong.contains(" – "))) -> routeLong
            else -> "Vlak"
        }
    }

    private fun isSameArrivingTrain(
        dep: StationDeparture,
        normalizedCodes: Set<String>,
        arrivingNumbers: Set<String>
    ): Boolean {
        if (normalizedCodes.isEmpty() && arrivingNumbers.isEmpty()) return false
        val candidates = listOfNotNull(
            dep.combinedTrainLabel,
            dep.trip.route.shortName,
            dep.trip.shortName
        )
        if (candidates.any { compactCode(it) in normalizedCodes }) return true
        if (arrivingNumbers.isNotEmpty()) {
            val depNums = candidates.flatMap { DisruptionMatcher.extractTrainNumbers(it) }
            if (depNums.any { it in arrivingNumbers }) return true
        }
        return false
    }

    private fun compactCode(code: String): String =
        code.trim().uppercase(Locale.ROOT).replace(" ", "")
}
