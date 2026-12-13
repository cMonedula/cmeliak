package sk.cmeliak.app.gtfs

import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure JVM merger combining the Slovak ŽSR [GtfsGraph] with an optional Czech rail [GtfsGraph].
 * Shared stations (such as Břeclav, Brno hl.n., Pardubice hl.n., Praha hl.n., Ostrava hl.n.) are
 * unified onto the existing Slovak GTFS stop indices so CsaRouter routes seamlessly across borders.
 */
object GtfsGraphMerger {

    private const val CELL_SCALE = 20.0 // ~5.5 km latitude cells
    private const val CZ_PREFIX = "cz:"

    fun merge(sk: GtfsGraph, cz: GtfsGraph): GtfsGraph {
        val mergedStops = ArrayList<Stop>(sk.stops.size + cz.stops.size)
        mergedStops.addAll(sk.stops)
        val mergedStopIdToIndex = HashMap<String, Int>(sk.stops.size + cz.stops.size)
        for ((id, idx) in sk.stopIdToIndex) {
            mergedStopIdToIndex[id] = idx
        }

        val skByCityBase = HashMap<String, MutableList<Stop>>(sk.stops.size)
        val skGrid = HashMap<Long, MutableList<Stop>>(sk.stops.size)
        for (stop in sk.stops) {
            val base = StationNameMatcher.extractCityBase(StationNameMatcher.canonicalize(stop.name))
            if (base.isNotEmpty()) {
                skByCityBase.getOrPut(base) { ArrayList(2) }.add(stop)
            }
            if (stop.lat != 0.0 || stop.lon != 0.0) {
                skGrid.getOrPut(cellKey(stop.lat, stop.lon)) { ArrayList(4) }.add(stop)
            }
        }

        val czStopIndexMap = IntArray(cz.stops.size)
        val candidates = ArrayList<Stop>(16)
        val seenCandidateIdx = HashSet<Int>(16)

        for (czStop in cz.stops) {
            val czCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(czStop.name))
            val czBase = StationNameMatcher.extractCityBase(czCanon)
            val czIsMain = StationNameMatcher.isMainStationStop(czStop)

            candidates.clear()
            seenCandidateIdx.clear()
            if (czBase.isNotEmpty()) {
                skByCityBase[czBase]?.forEach { s ->
                    if (seenCandidateIdx.add(s.index)) candidates.add(s)
                }
            }
            if (czStop.lat != 0.0 || czStop.lon != 0.0) {
                val gx = floor(czStop.lat * CELL_SCALE).toInt()
                val gy = floor(czStop.lon * CELL_SCALE).toInt()
                for (dx in -1..1) {
                    for (dy in -1..1) {
                        skGrid[gridKey(gx + dx, gy + dy)]?.forEach { s ->
                            if (seenCandidateIdx.add(s.index)) candidates.add(s)
                        }
                    }
                }
            }

            var bestMatch: Stop? = null
            var bestDist = Int.MAX_VALUE
            for (skStop in candidates) {
                val skCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(skStop.name))
                val skBase = StationNameMatcher.extractCityBase(skCanon)
                val skIsMain = StationNameMatcher.isMainStationStop(skStop)
                val hasCoords = (czStop.lat != 0.0 || czStop.lon != 0.0) && (skStop.lat != 0.0 || skStop.lon != 0.0)
                val dist = if (hasCoords) haversineMeters(czStop.lat, czStop.lon, skStop.lat, skStop.lon) else -1

                val condA = (czCanon == skCanon || (czIsMain && skIsMain && czBase.isNotEmpty() && czBase == skBase)) &&
                    (dist < 0 || dist <= 1500)
                val condB = dist in 0..350 && czBase.isNotEmpty() && czBase == skBase

                if (condA || condB) {
                    val rankDist = if (dist >= 0) dist else 0
                    if (bestMatch == null || rankDist < bestDist) {
                        bestMatch = skStop
                        bestDist = rankDist
                    }
                }
            }

            if (bestMatch != null) {
                czStopIndexMap[czStop.index] = bestMatch.index
            } else {
                val newIdx = mergedStops.size
                val prefixedId = "$CZ_PREFIX${czStop.id}"
                mergedStops.add(czStop.copy(index = newIdx, id = prefixedId))
                mergedStopIdToIndex[prefixedId] = newIdx
                czStopIndexMap[czStop.index] = newIdx
            }
        }

        val mergedTrips = ArrayList<TripInfo>(sk.trips.size + cz.trips.size)
        val mergedTripStops = ArrayList<List<StopTimeEntry>>(sk.tripStops.size + cz.tripStops.size)

        mergedTrips.addAll(sk.trips)
        mergedTripStops.addAll(sk.tripStops)

        for (czTrip in cz.trips) {
            val newIdx = mergedTrips.size
            mergedTrips.add(
                czTrip.copy(
                    index = newIdx,
                    id = "$CZ_PREFIX${czTrip.id}",
                    serviceId = "$CZ_PREFIX${czTrip.serviceId}",
                    route = czTrip.route.copy(
                        id = "$CZ_PREFIX${czTrip.route.id}",
                        agencyId = "$CZ_PREFIX${czTrip.route.agencyId}"
                    )
                )
            )
            val remappedEntries = cz.tripStops[czTrip.index].map { e ->
                e.copy(stopIndex = czStopIndexMap[e.stopIndex])
            }
            mergedTripStops.add(remappedEntries)
        }

        val mergedCalendars = HashMap<String, ServiceCalendar>(sk.calendars.size + cz.calendars.size)
        mergedCalendars.putAll(sk.calendars)
        for ((sid, cal) in cz.calendars) {
            val prefixed = "$CZ_PREFIX$sid"
            mergedCalendars[prefixed] = cal.copy(serviceId = prefixed)
        }

        val mergedAddedDates = HashMap<Int, MutableSet<String>>(sk.addedDates.size + cz.addedDates.size)
        for ((ymd, set) in sk.addedDates) {
            mergedAddedDates[ymd] = HashSet(set)
        }
        for ((ymd, set) in cz.addedDates) {
            val dest = mergedAddedDates.getOrPut(ymd) { HashSet() }
            for (sid in set) dest.add("$CZ_PREFIX$sid")
        }

        val mergedRemovedDates = HashMap<Int, MutableSet<String>>(sk.removedDates.size + cz.removedDates.size)
        for ((ymd, set) in sk.removedDates) {
            mergedRemovedDates[ymd] = HashSet(set)
        }
        for ((ymd, set) in cz.removedDates) {
            val dest = mergedRemovedDates.getOrPut(ymd) { HashSet() }
            for (sid in set) dest.add("$CZ_PREFIX$sid")
        }

        val footpathSets = Array<MutableList<Footpath>>(mergedStops.size) { ArrayList() }
        val seenTargets = Array<HashSet<Int>>(mergedStops.size) { HashSet() }
        for (i in sk.footpaths.indices) {
            for (fp in sk.footpaths[i]) {
                if (fp.toStopIndex != i && seenTargets[i].add(fp.toStopIndex)) {
                    footpathSets[i].add(fp)
                }
            }
        }
        for (i in cz.footpaths.indices) {
            val u = czStopIndexMap[i]
            for (fp in cz.footpaths[i]) {
                val v = czStopIndexMap[fp.toStopIndex]
                if (u != v && seenTargets[u].add(v)) {
                    footpathSets[u].add(fp.copy(toStopIndex = v))
                }
            }
        }

        // Link newly added CZ stops within 1400m to nearby SK stops.
        for (czNewIdx in sk.stops.size until mergedStops.size) {
            val a = mergedStops[czNewIdx]
            if (a.lat == 0.0 && a.lon == 0.0) continue
            val gx = floor(a.lat * CELL_SCALE).toInt()
            val gy = floor(a.lon * CELL_SCALE).toInt()
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val nearbySk = skGrid[gridKey(gx + dx, gy + dy)] ?: continue
                    for (b in nearbySk) {
                        if (abs(a.lat - b.lat) > 0.016 || abs(a.lon - b.lon) > 0.025) continue
                        val dist = haversineMeters(a.lat, a.lon, b.lat, b.lon)
                        if (dist in 1..1400) {
                            val walkSec = maxOf(180, (dist / 1.15).toInt() + 90)
                            if (seenTargets[czNewIdx].add(b.index)) {
                                footpathSets[czNewIdx].add(Footpath(b.index, walkSec, dist))
                            }
                            if (seenTargets[b.index].add(czNewIdx)) {
                                footpathSets[b.index].add(Footpath(czNewIdx, walkSec, dist))
                            }
                        }
                    }
                }
            }
        }

        val skStart = parseGtfsYmdOrNull(sk.feedStartDate)
        val czStart = parseGtfsYmdOrNull(cz.feedStartDate)
        val mergedStartStr = when {
            skStart != null && czStart != null -> if (skStart <= czStart) sk.feedStartDate else cz.feedStartDate
            skStart != null -> sk.feedStartDate
            else -> cz.feedStartDate.ifBlank { sk.feedStartDate }
        }
        val skEnd = parseGtfsYmdOrNull(sk.feedEndDate)
        val czEnd = parseGtfsYmdOrNull(cz.feedEndDate)
        val mergedEndStr = when {
            skEnd != null && czEnd != null -> if (skEnd >= czEnd) sk.feedEndDate else cz.feedEndDate
            czEnd != null -> cz.feedEndDate
            else -> sk.feedEndDate
        }

        return GtfsGraph(
            feedVersion = "${sk.feedVersion}+$CZ_PREFIX${cz.feedVersion}",
            feedEndDate = mergedEndStr,
            stops = mergedStops,
            stopIdToIndex = mergedStopIdToIndex,
            trips = mergedTrips,
            tripStops = mergedTripStops,
            calendars = mergedCalendars,
            addedDates = mergedAddedDates,
            removedDates = mergedRemovedDates,
            footpaths = footpathSets.map { it },
            loadDurationMs = sk.loadDurationMs + cz.loadDurationMs,
            feedStartDate = mergedStartStr
        )
    }

    private fun cellKey(lat: Double, lon: Double): Long =
        gridKey(floor(lat * CELL_SCALE).toInt(), floor(lon * CELL_SCALE).toInt())

    private fun gridKey(gx: Int, gy: Int): Long =
        (gx.toLong() shl 32) or (gy.toLong() and 0xFFFF_FFFFL)
}
