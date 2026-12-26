package sk.cmeliak.app.gtfs

import kotlin.math.abs
import kotlin.math.floor
import sk.cmeliak.app.trip.Carrier

/**
 * Pure JVM merger combining the Slovak ŽSR [GtfsGraph] with optional Czech rail and Historic rail
 * [GtfsGraph] layers. Shared stations are unified onto existing stop indices so CsaRouter routes
 * seamlessly across borders and historic transfers.
 */
object GtfsGraphMerger {

    private const val CELL_SCALE = 20.0 // ~5.5 km latitude cells
    private const val CZ_PREFIX = "cz:"
    private const val HIST_PREFIX = "hist:"

    fun merge(sk: GtfsGraph, cz: GtfsGraph): GtfsGraph = mergeWithPrefix(sk, cz, CZ_PREFIX)

    fun mergeHistoric(base: GtfsGraph, hist: GtfsGraph): GtfsGraph =
        mergeWithPrefix(base, hist, HIST_PREFIX)

    private fun mergeWithPrefix(sk: GtfsGraph, cz: GtfsGraph, prefix: String): GtfsGraph {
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
            // 0. Exact UIC / stop_id match first (handles SK/CZ/historic stops sharing bare UIC IDs)
            val exactIdx = sk.stopIdToIndex[czStop.id]
                ?: sk.stopIdToIndex["$CZ_PREFIX${czStop.id}"]
            if (exactIdx != null) {
                czStopIndexMap[czStop.index] = exactIdx
                continue
            }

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
                val prefixedId = "$prefix${czStop.id}"
                mergedStops.add(czStop.copy(index = newIdx, id = prefixedId))
                mergedStopIdToIndex[prefixedId] = newIdx
                czStopIndexMap[czStop.index] = newIdx
            }
        }

        val mergedTrips = ArrayList<TripInfo>(sk.trips.size + cz.trips.size)
        val mergedTripStops = ArrayList<List<StopTimeEntry>>(sk.tripStops.size + cz.tripStops.size)

        mergedTrips.addAll(sk.trips)
        mergedTripStops.addAll(sk.tripStops)

        fun applyPrefix(id: String): String = if (id.startsWith(prefix)) id else "$prefix$id"

        for (czTrip in cz.trips) {
            val newIdx = mergedTrips.size
            mergedTrips.add(
                czTrip.copy(
                    index = newIdx,
                    id = applyPrefix(czTrip.id),
                    serviceId = applyPrefix(czTrip.serviceId),
                    route = czTrip.route.copy(
                        id = applyPrefix(czTrip.route.id),
                        agencyId = applyPrefix(czTrip.route.agencyId)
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
            val prefixed = applyPrefix(sid)
            mergedCalendars[prefixed] = cal.copy(serviceId = prefixed)
        }

        val mergedAddedDates = HashMap<Int, MutableSet<String>>(sk.addedDates.size + cz.addedDates.size)
        for ((ymd, set) in sk.addedDates) {
            mergedAddedDates[ymd] = HashSet(set)
        }
        for ((ymd, set) in cz.addedDates) {
            val dest = mergedAddedDates.getOrPut(ymd) { HashSet() }
            for (sid in set) dest.add(applyPrefix(sid))
        }

        val mergedRemovedDates = HashMap<Int, MutableSet<String>>(sk.removedDates.size + cz.removedDates.size)
        for ((ymd, set) in sk.removedDates) {
            mergedRemovedDates[ymd] = HashSet(set)
        }
        for ((ymd, set) in cz.removedDates) {
            val dest = mergedRemovedDates.getOrPut(ymd) { HashSet() }
            for (sid in set) dest.add(applyPrefix(sid))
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
            feedVersion = "${sk.feedVersion}+$prefix${cz.feedVersion}",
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

    /**
     * Normalizes a standalone Czech GTFS graph so trip/service/route/agency IDs carry the `"cz:"`
     * prefix while stop IDs stay bare UIC codes (`54...`). This guarantees any unknown or unlisted
     * Czech operator resolves to [sk.cmeliak.app.trip.Carrier.CD] via `aid.startsWith("cz:")`
     * instead of falling back to [sk.cmeliak.app.trip.Carrier.ZSSK].
     */
    fun normalizeStandaloneCzech(cz: GtfsGraph): GtfsGraph =
        normalizeWithPrefix(cz, CZ_PREFIX)

    fun normalizeStandaloneHistoric(hist: GtfsGraph): GtfsGraph =
        normalizeWithPrefix(hist, HIST_PREFIX)

    /**
     * Filters a historic [GtfsGraph] strictly by carrier country (`hist_sk:` / Slovak historic
     * carriers vs `hist_cz:` / Czech historic carriers), trimming unreferenced stops cleanly.
     */
    fun filterHistoricByScope(hist: GtfsGraph, scope: HistoricCarrierScope): GtfsGraph {
        if (scope == HistoricCarrierScope.BOTH) return hist

        fun matchesScope(trip: TripInfo): Boolean {
            val aid = trip.route.agencyId
            val isSk = when {
                aid.contains("hist_sk:") -> true
                aid.contains("hist_cz:") -> false
                else -> Carrier.detect(trip.route, trip.shortName, trip.headsign).isSlovakHistoric
            }
            return if (scope == HistoricCarrierScope.SK_ONLY) isSk else !isSk
        }

        val keptOldTripIndices = ArrayList<Int>()
        for (trip in hist.trips) {
            if (matchesScope(trip)) keptOldTripIndices.add(trip.index)
        }
        if (keptOldTripIndices.isEmpty()) {
            return GtfsGraph(
                feedVersion = hist.feedVersion,
                feedEndDate = hist.feedEndDate,
                stops = emptyList(),
                stopIdToIndex = emptyMap(),
                trips = emptyList(),
                tripStops = emptyList(),
                calendars = hist.calendars,
                addedDates = hist.addedDates,
                removedDates = hist.removedDates,
                footpaths = emptyList(),
                loadDurationMs = hist.loadDurationMs,
                feedStartDate = hist.feedStartDate
            )
        }

        val oldToNewStop = IntArray(hist.stops.size) { -1 }
        val newStops = ArrayList<Stop>()
        val newStopIdToIndex = HashMap<String, Int>()
        val newTrips = ArrayList<TripInfo>(keptOldTripIndices.size)
        val newTripStops = ArrayList<List<StopTimeEntry>>(keptOldTripIndices.size)

        for (oldTripIdx in keptOldTripIndices) {
            val oldTrip = hist.trips[oldTripIdx]
            val entries = hist.tripStops[oldTripIdx]
            val remappedEntries = ArrayList<StopTimeEntry>(entries.size)
            for (st in entries) {
                var newStopIdx = oldToNewStop[st.stopIndex]
                if (newStopIdx < 0) {
                    val oldStop = hist.stops[st.stopIndex]
                    newStopIdx = newStops.size
                    oldToNewStop[st.stopIndex] = newStopIdx
                    newStops.add(oldStop.copy(index = newStopIdx))
                    newStopIdToIndex[oldStop.id] = newStopIdx
                }
                remappedEntries.add(st.copy(stopIndex = newStopIdx))
            }
            val newTripIdx = newTrips.size
            newTrips.add(oldTrip.copy(index = newTripIdx))
            newTripStops.add(remappedEntries)
        }

        val newFootpaths = Array<MutableList<Footpath>>(newStops.size) { ArrayList() }
        for (oldIdx in oldToNewStop.indices) {
            val u = oldToNewStop[oldIdx]
            if (u < 0) continue
            val fps = hist.footpaths.getOrNull(oldIdx) ?: continue
            for (fp in fps) {
                val v = oldToNewStop.getOrElse(fp.toStopIndex) { -1 }
                if (v >= 0 && v != u) {
                    newFootpaths[u].add(fp.copy(toStopIndex = v))
                }
            }
        }

        return GtfsGraph(
            feedVersion = hist.feedVersion,
            feedEndDate = hist.feedEndDate,
            stops = newStops,
            stopIdToIndex = newStopIdToIndex,
            trips = newTrips,
            tripStops = newTripStops,
            calendars = hist.calendars,
            addedDates = hist.addedDates,
            removedDates = hist.removedDates,
            footpaths = newFootpaths.map { it },
            loadDurationMs = hist.loadDurationMs,
            feedStartDate = hist.feedStartDate
        )
    }

    private fun normalizeWithPrefix(cz: GtfsGraph, targetPrefix: String): GtfsGraph {
        fun prefix(id: String): String = if (id.startsWith(targetPrefix)) id else "$targetPrefix$id"

        val normalizedTrips = cz.trips.map { t ->
            t.copy(
                id = prefix(t.id),
                serviceId = prefix(t.serviceId),
                route = t.route.copy(
                    id = prefix(t.route.id),
                    agencyId = prefix(t.route.agencyId)
                )
            )
        }
        val normalizedCalendars = HashMap<String, ServiceCalendar>(cz.calendars.size)
        for ((sid, cal) in cz.calendars) {
            val pSid = prefix(sid)
            normalizedCalendars[pSid] = cal.copy(serviceId = pSid)
        }
        val normalizedAdded = HashMap<Int, Set<String>>(cz.addedDates.size)
        for ((ymd, set) in cz.addedDates) {
            normalizedAdded[ymd] = set.mapTo(HashSet(set.size)) { prefix(it) }
        }
        val normalizedRemoved = HashMap<Int, Set<String>>(cz.removedDates.size)
        for ((ymd, set) in cz.removedDates) {
            normalizedRemoved[ymd] = set.mapTo(HashSet(set.size)) { prefix(it) }
        }
        return GtfsGraph(
            feedVersion = cz.feedVersion,
            feedEndDate = cz.feedEndDate,
            stops = cz.stops,
            stopIdToIndex = cz.stopIdToIndex,
            trips = normalizedTrips,
            tripStops = cz.tripStops,
            calendars = normalizedCalendars,
            addedDates = normalizedAdded,
            removedDates = normalizedRemoved,
            footpaths = cz.footpaths,
            loadDurationMs = cz.loadDurationMs,
            feedStartDate = cz.feedStartDate
        )
    }

    private fun cellKey(lat: Double, lon: Double): Long =
        gridKey(floor(lat * CELL_SCALE).toInt(), floor(lon * CELL_SCALE).toInt())

    private fun gridKey(gx: Int, gy: Int): Long =
        (gx.toLong() shl 32) or (gy.toLong() and 0xFFFF_FFFFL)
}
