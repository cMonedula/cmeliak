package sk.cmeliak.app.gtfs

import java.time.LocalDate

/**
 * High-speed Connection Scan Algorithm (CSA) router for Slovak GTFS railway data.
 * Finds earliest-arrival journeys across the day (direct + transfers + short station walks)
 * in ~1-3 milliseconds on mobile hardware.
 */
class CsaRouter(private val graph: GtfsGraph) {

    private val dayCacheLock = Any()
    private val dayConnectionsCache = object : LinkedHashMap<LocalDate, List<ElementaryConnection>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, List<ElementaryConnection>>?): Boolean {
            return size > MAX_CACHED_DATES
        }
    }

    private val historicTripFlags: BooleanArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        BooleanArray(graph.trips.size) { i -> SearchFilterOptions.isHistoricTrip(graph.trips[i]) }
    }

    private val historicTripIndices: IntArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val out = ArrayList<Int>()
        val flags = historicTripFlags
        for (i in flags.indices) {
            if (flags[i]) out.add(i)
        }
        out.toIntArray()
    }

    companion object {
        private const val MAX_CACHED_DATES = 3
    }

    fun search(
        originStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        earliestDepSec: Int,
        maxResults: Int = 10,
        minTransferSec: Int = 180,
        directOnly: Boolean = false,
        maxWalkMeters: Int = 600,
        exactStopsOnly: Boolean = false,
        viaStopIndex: Int? = null,
        maxTransfers: Int = 4,
        maxTransferSec: Int = 180 * 60,
        wheelchairOnly: Boolean = false,
        allowedCategories: Set<TrainCategory> = TrainCategory.entries.toSet(),
        historicFilterMode: HistoricFilterMode = HistoricFilterMode.INCLUDE,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): SearchResult {
        if (originStopIndex == destStopIndex) {
            return SearchResult(emptyList(), 0.0, 0)
        }
        val effMaxTransfers = if (directOnly) 0 else maxTransfers.coerceIn(0, 4)
        val effDirectOnly = directOnly || effMaxTransfers == 0
        val effMinTransferSec = minTransferSec.coerceAtLeast(0)
        val effMaxTransferSec = maxTransferSec.coerceAtLeast(effMinTransferSec)

        val effectiveVia = viaStopIndex?.takeIf { it != originStopIndex && it != destStopIndex }
        if (effectiveVia != null) {
            return searchVia(
                originStopIndex = originStopIndex,
                viaStopIndex = effectiveVia,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults,
                minTransferSec = effMinTransferSec,
                directOnly = effDirectOnly,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly,
                maxTransfers = effMaxTransfers,
                maxTransferSec = effMaxTransferSec,
                wheelchairOnly = wheelchairOnly,
                allowedCategories = allowedCategories,
                historicFilterMode = historicFilterMode,
                historicScope = historicScope
            )
        }
        val t0 = System.nanoTime()
        if (effDirectOnly) {
            val direct = findDirectJourneys(
                originStopIndex = originStopIndex,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults,
                wheelchairOnly = wheelchairOnly,
                allowedCategories = allowedCategories,
                historicFilterMode = historicFilterMode,
                historicScope = historicScope
            )
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            return SearchResult(direct, elapsedMs, graph.trips.size)
        }

        val connections = getConnectionsForDate(date)
        val rawJourneys = ArrayList<Journey>(maxResults)
        val inf = Int.MAX_VALUE / 4
        val workspace = CsaWorkspace(
            maxTrainLegs = (effMaxTransfers + 1).coerceIn(1, 5),
            stopCount = graph.stops.size,
            tripCount = graph.trips.size,
            inf = inf
        )
        val allowedTripMask = buildAllowedTripMask(wheelchairOnly, allowedCategories, historicFilterMode, historicScope)

        var currentMinDep = earliestDepSec
        var attempts = 0
        while (rawJourneys.size < maxResults && attempts < 24 && currentMinDep < 86400 + 4 * 3600) {
            if (attempts > 0) {
                workspace.reset(inf)
            }
            attempts++
            val journey = runSingleCsa(
                connections = connections,
                origin = originStopIndex,
                dest = destStopIndex,
                date = date,
                minDepSec = currentMinDep,
                minTransferSec = effMinTransferSec,
                maxTransferSec = effMaxTransferSec,
                maxTransfers = effMaxTransfers,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly,
                allowedTripMask = allowedTripMask,
                workspace = workspace
            )
            if (journey == null) {
                val walkStopSet = if (!exactStopsOnly && maxWalkMeters > 0) {
                    graph.footpaths[originStopIndex]
                        .filter { it.distanceMeters <= maxWalkMeters }
                        .map { it.toStopIndex }
                        .toHashSet()
                } else emptySet()
                val nextOriginConn = connections.firstOrNull { conn ->
                    (conn.depStopIndex == originStopIndex || conn.depStopIndex in walkStopSet) &&
                        conn.depSec > currentMinDep &&
                        (allowedTripMask == null || allowedTripMask[conn.tripIndex])
                } ?: break
                currentMinDep = nextOriginConn.depSec
                continue
            }

            rawJourneys.add(journey)
            currentMinDep = journey.depSec + 60
        }

        val filtered = filterDominated(rawJourneys)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return SearchResult(
            journeys = filtered,
            searchTimeMs = elapsedMs,
            scannedConnections = connections.size
        )
    }

    /** Finds journeys forced through an intermediate VIA station (either direct through-train or stitched legs). */
    private fun searchVia(
        originStopIndex: Int,
        viaStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        earliestDepSec: Int,
        maxResults: Int,
        minTransferSec: Int,
        directOnly: Boolean,
        maxWalkMeters: Int,
        exactStopsOnly: Boolean,
        maxTransfers: Int,
        maxTransferSec: Int,
        wheelchairOnly: Boolean,
        allowedCategories: Set<TrainCategory>,
        historicFilterMode: HistoricFilterMode,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): SearchResult {
        val t0 = System.nanoTime()
        if (directOnly) {
            val directVia = findDirectJourneysVia(
                originStopIndex = originStopIndex,
                viaStopIndex = viaStopIndex,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults,
                wheelchairOnly = wheelchairOnly,
                allowedCategories = allowedCategories,
                historicFilterMode = historicFilterMode,
                historicScope = historicScope
            )
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            return SearchResult(directVia, elapsedMs, graph.trips.size)
        }

        val connections = getConnectionsForDate(date)
        val firstHalves = search(
            originStopIndex = originStopIndex,
            destStopIndex = viaStopIndex,
            date = date,
            earliestDepSec = earliestDepSec,
            maxResults = (maxResults + 4).coerceAtMost(14),
            minTransferSec = minTransferSec,
            directOnly = false,
            maxWalkMeters = maxWalkMeters,
            exactStopsOnly = exactStopsOnly,
            viaStopIndex = null,
            maxTransfers = maxTransfers,
            maxTransferSec = maxTransferSec,
            wheelchairOnly = wheelchairOnly,
            allowedCategories = allowedCategories,
            historicFilterMode = historicFilterMode,
            historicScope = historicScope
        ).journeys

        val inf = Int.MAX_VALUE / 4
        val viaWorkspace = CsaWorkspace(
            maxTrainLegs = (maxTransfers + 1).coerceIn(1, 5),
            stopCount = graph.stops.size,
            tripCount = graph.trips.size,
            inf = inf
        )
        val allowedTripMask = buildAllowedTripMask(wheelchairOnly, allowedCategories, historicFilterMode, historicScope)
        var viaAttempts = 0

        val stitched = ArrayList<Journey>(maxResults)
        for (first in firstHalves) {
            // 1) Check if the last train leg of `first` continues directly through `via` to `dest` (no transfer!)
            val lastLeg = first.legs.lastOrNull()
            if (lastLeg is JourneyLeg.TrainLeg) {
                val continued = tryExtendLegToDestination(lastLeg, destStopIndex)
                if (continued != null) {
                    val combinedLegs = first.legs.dropLast(1) + continued
                    if (combinedLegs.count { it is JourneyLeg.TrainLeg } <= maxTransfers + 1) {
                        stitched.add(Journey(date = date, legs = combinedLegs))
                        continue
                    }
                }
            }

            val firstTrainCount = first.legs.count { it is JourneyLeg.TrainLeg }
            val remainingMaxTransfers = (maxTransfers - firstTrainCount).coerceAtLeast(0)
            if (firstTrainCount > maxTransfers) continue

            if (viaAttempts > 0) {
                viaWorkspace.reset(inf)
            }
            viaAttempts++

            // 2) Otherwise find the earliest continuation from `via` -> `dest` within transfer window
            val second = runSingleCsa(
                connections = connections,
                origin = viaStopIndex,
                dest = destStopIndex,
                date = date,
                minDepSec = first.arrSec + minTransferSec,
                minTransferSec = minTransferSec,
                maxTransferSec = maxTransferSec,
                maxTransfers = remainingMaxTransfers,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly,
                allowedTripMask = allowedTripMask,
                workspace = viaWorkspace
            ) ?: continue

            val layoverSec = second.depSec - first.arrSec
            if (layoverSec !in minTransferSec..maxTransferSec) continue

            val combinedLegs = first.legs + second.legs
            if (combinedLegs.count { it is JourneyLeg.TrainLeg } <= maxTransfers + 1) {
                stitched.add(Journey(date = date, legs = combinedLegs))
            }
        }

        val dedup = stitched
            .sortedWith(compareBy({ it.depSec }, { it.arrSec }))
            .distinctBy { j -> "${j.depSec}_${j.arrSec}_${j.legs.size}" }
        val filtered = filterDominated(dedup).take(maxResults)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return SearchResult(
            journeys = filtered,
            searchTimeMs = elapsedMs,
            scannedConnections = connections.size
        )
    }

    private fun tryExtendLegToDestination(leg: JourneyLeg.TrainLeg, destStopIndex: Int): JourneyLeg.TrainLeg? {
        val stops = graph.tripStops.getOrNull(leg.trip.index) ?: return null
        val boardIdx = stops.indexOfFirst { it.stopIndex == leg.fromStop.index }
        if (boardIdx < 0) return null
        val viaIdx = stops.indexOfFirst { it.stopIndex == leg.toStop.index }
        if (viaIdx <= boardIdx) return null
        val destIdx = ((viaIdx + 1) until stops.size).firstOrNull { stops[it].stopIndex == destStopIndex } ?: return null
        val dayShift = leg.depSec - stops[boardIdx].departureSec
        val fullIntermediates = ((boardIdx + 1)..destIdx).map { s ->
            val st = stops[s]
            IntermediateStop(
                stop = graph.stops[st.stopIndex],
                arrivalSec = st.arrivalSec + dayShift,
                departureSec = st.departureSec + dayShift
            )
        }
        return leg.copy(
            toStop = graph.stops[destStopIndex],
            arrSec = stops[destIdx].arrivalSec + dayShift,
            intermediateStops = fullIntermediates
        )
    }

    private fun buildAllowedTripMask(
        wheelchairOnly: Boolean,
        allowedCategories: Set<TrainCategory>,
        historicFilterMode: HistoricFilterMode,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): BooleanArray? {
        if (!wheelchairOnly &&
            allowedCategories.size == TrainCategory.entries.size &&
            historicFilterMode == HistoricFilterMode.INCLUDE
        ) return null
        val categories = graph.tripCategories
        val histFlags = historicTripFlags
        return BooleanArray(graph.trips.size) { i ->
            val trip = graph.trips[i]
            val histOk = when (historicFilterMode) {
                HistoricFilterMode.INCLUDE -> true
                HistoricFilterMode.ONLY -> histFlags[i] && SearchFilterOptions.matchesHistoricScope(trip, historicScope)
                HistoricFilterMode.EXCLUDE -> !histFlags[i]
            }
            histOk && (!wheelchairOnly || trip.wheelchairAccessible) && (categories[i] in allowedCategories)
        }
    }

    private fun isTripAllowed(
        trip: TripInfo,
        wheelchairOnly: Boolean,
        allowedCategories: Set<TrainCategory>,
        historicFilterMode: HistoricFilterMode,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): Boolean {
        if (wheelchairOnly && !trip.wheelchairAccessible) return false
        if (graph.tripCategories[trip.index] !in allowedCategories) return false
        val hist = historicTripFlags[trip.index]
        return when (historicFilterMode) {
            HistoricFilterMode.INCLUDE -> true
            HistoricFilterMode.ONLY -> hist && SearchFilterOptions.matchesHistoricScope(trip, historicScope)
            HistoricFilterMode.EXCLUDE -> !hist
        }
    }

    /**
     * Lists historic train journeys for [date] when 0 or 1 station filters are provided,
     * or delegates to [search] with [HistoricFilterMode.ONLY] when both stations are set.
     */
    fun browseHistoricJourneys(
        date: LocalDate,
        earliestDepSec: Int = 0,
        originStopIndex: Int? = null,
        destStopIndex: Int? = null,
        wheelchairOnly: Boolean = false,
        allowedCategories: Set<TrainCategory> = TrainCategory.entries.toSet(),
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH,
        maxResults: Int = 40
    ): SearchResult {
        if (originStopIndex != null && destStopIndex != null) {
            return search(
                originStopIndex = originStopIndex,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults,
                wheelchairOnly = wheelchairOnly,
                allowedCategories = allowedCategories,
                historicFilterMode = HistoricFilterMode.ONLY,
                historicScope = historicScope
            ).copy(isHistoricBrowseResult = true)
        }
        val t0 = System.nanoTime()
        val found = ArrayList<Journey>()
        val activeServiceCache = HashMap<String, Boolean>(64)
        for (tripIdx in historicTripIndices) {
            val trip = graph.trips[tripIdx]
            if (!isTripAllowed(trip, wheelchairOnly, allowedCategories, HistoricFilterMode.ONLY, historicScope)) continue
            val isActive = activeServiceCache.getOrPut(trip.serviceId) {
                graph.isServiceActive(trip.serviceId, date)
            }
            if (!isActive) continue
            val stops = graph.tripStops[tripIdx]
            if (stops.size < 2) continue

            val boardIdx: Int
            val alightIdx: Int
            when {
                originStopIndex != null -> {
                    val idx = stops.indexOfFirst { it.stopIndex == originStopIndex && it.departureSec >= earliestDepSec }
                    if (idx < 0 || idx >= stops.lastIndex) continue
                    boardIdx = idx
                    alightIdx = stops.lastIndex
                }
                destStopIndex != null -> {
                    val idx = stops.indexOfLast { it.stopIndex == destStopIndex }
                    if (idx <= 0 || stops.first().departureSec < earliestDepSec) continue
                    boardIdx = 0
                    alightIdx = idx
                }
                else -> {
                    if (stops.first().departureSec < earliestDepSec) continue
                    boardIdx = 0
                    alightIdx = stops.lastIndex
                }
            }

            val intermediates = ((boardIdx + 1)..alightIdx).map { s ->
                val st = stops[s]
                IntermediateStop(graph.stops[st.stopIndex], st.arrivalSec, st.departureSec)
            }
            val leg = JourneyLeg.TrainLeg(
                trip = trip,
                fromStop = graph.stops[stops[boardIdx].stopIndex],
                toStop = graph.stops[stops[alightIdx].stopIndex],
                depSec = stops[boardIdx].departureSec,
                arrSec = stops[alightIdx].arrivalSec,
                intermediateStops = intermediates
            )
            found.add(Journey(date = date, legs = listOf(leg)))
        }
        found.sortWith(compareBy({ it.depSec }, { it.arrSec }))
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return SearchResult(
            journeys = found.take(maxResults),
            searchTimeMs = elapsedMs,
            scannedConnections = historicTripIndices.size,
            isHistoricBrowseResult = true
        )
    }

    /**
     * Scans forward across the timetable (up to [maxScanDays]) to locate the nearest date/time
     * with a historic journey matching the supplied station and filter constraints.
     * Returns `null` if no matching historic train exists anywhere in this graph.
     */
    fun findNearestHistoricDate(
        startDate: LocalDate,
        startDepSec: Int,
        originStopIndex: Int? = null,
        destStopIndex: Int? = null,
        viaStopIndex: Int? = null,
        filters: SearchFilterOptions = SearchFilterOptions(),
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH,
        maxScanDays: Int = 400,
        shouldCancel: () -> Boolean = { false }
    ): Pair<LocalDate, Int>? {
        if (historicTripIndices.isEmpty()) return null
        val endLimit = graph.effectiveEndDate
        for (offset in 0..maxScanDays) {
            if (shouldCancel()) return null
            val d = startDate.plusDays(offset.toLong())
            if (endLimit != null && d.isAfter(endLimit)) break
            val minDep = if (offset == 0) startDepSec else 0

            val anyActiveHistoric = historicTripIndices.any { idx ->
                val trip = graph.trips[idx]
                isTripAllowed(trip, filters.wheelchairOnly, filters.allowedCategories, HistoricFilterMode.ONLY, historicScope) &&
                    graph.isServiceActive(trip.serviceId, d)
            }
            if (!anyActiveHistoric) continue

            val first = if (originStopIndex != null && destStopIndex != null) {
                search(
                    originStopIndex = originStopIndex,
                    destStopIndex = destStopIndex,
                    date = d,
                    earliestDepSec = minDep,
                    maxResults = 1,
                    minTransferSec = filters.effectiveMinTransferSec,
                    directOnly = filters.effectiveDirectOnly,
                    maxWalkMeters = filters.effectiveMaxWalkMeters,
                    exactStopsOnly = filters.exactStopsOnly,
                    viaStopIndex = viaStopIndex,
                    maxTransfers = filters.effectiveMaxTransfers,
                    maxTransferSec = filters.effectiveMaxTransferSec,
                    wheelchairOnly = filters.wheelchairOnly,
                    allowedCategories = filters.allowedCategories,
                    historicFilterMode = HistoricFilterMode.ONLY,
                    historicScope = historicScope
                ).journeys.firstOrNull()
            } else {
                browseHistoricJourneys(
                    date = d,
                    earliestDepSec = minDep,
                    originStopIndex = originStopIndex,
                    destStopIndex = destStopIndex,
                    wheelchairOnly = filters.wheelchairOnly,
                    allowedCategories = filters.allowedCategories,
                    historicScope = historicScope,
                    maxResults = 1
                ).journeys.firstOrNull()
            }
            if (first != null) {
                return first.date to first.depSec
            }
        }
        return null
    }

    private fun findDirectJourneysVia(
        originStopIndex: Int,
        viaStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        earliestDepSec: Int,
        maxResults: Int,
        wheelchairOnly: Boolean,
        allowedCategories: Set<TrainCategory>,
        historicFilterMode: HistoricFilterMode,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): List<Journey> {
        val found = ArrayList<Journey>()
        for (trip in graph.trips) {
            if (!isTripAllowed(trip, wheelchairOnly, allowedCategories, historicFilterMode, historicScope)) continue
            if (!graph.isServiceActive(trip.serviceId, date)) continue
            val stops = graph.tripStops[trip.index]
            var boardIdx = -1
            var viaIdx = -1
            var alightIdx = -1
            for (i in stops.indices) {
                if (boardIdx < 0 && stops[i].stopIndex == originStopIndex && stops[i].departureSec >= earliestDepSec) {
                    boardIdx = i
                } else if (boardIdx >= 0 && viaIdx < 0 && stops[i].stopIndex == viaStopIndex) {
                    viaIdx = i
                } else if (viaIdx >= 0 && stops[i].stopIndex == destStopIndex) {
                    alightIdx = i
                    break
                }
            }
            if (boardIdx >= 0 && viaIdx > boardIdx && alightIdx > viaIdx) {
                val intermediates = ((boardIdx + 1)..alightIdx).map { s ->
                    val st = stops[s]
                    IntermediateStop(graph.stops[st.stopIndex], st.arrivalSec, st.departureSec)
                }
                val leg = JourneyLeg.TrainLeg(
                    trip = trip,
                    fromStop = graph.stops[originStopIndex],
                    toStop = graph.stops[destStopIndex],
                    depSec = stops[boardIdx].departureSec,
                    arrSec = stops[alightIdx].arrivalSec,
                    intermediateStops = intermediates
                )
                found.add(Journey(date = date, legs = listOf(leg)))
            }
        }
        found.sortBy { it.depSec }
        return found.take(maxResults)
    }

    /** Finds journeys arriving at or before latestArrSec (sorted closest to deadline first). */
    fun searchByArrival(
        originStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        latestArrSec: Int,
        maxResults: Int = 8,
        directOnly: Boolean = false,
        maxWalkMeters: Int = 600,
        exactStopsOnly: Boolean = false,
        viaStopIndex: Int? = null,
        minTransferSec: Int = 180,
        maxTransfers: Int = 4,
        maxTransferSec: Int = 180 * 60,
        wheelchairOnly: Boolean = false,
        allowedCategories: Set<TrainCategory> = TrainCategory.entries.toSet(),
        historicFilterMode: HistoricFilterMode = HistoricFilterMode.INCLUDE,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): SearchResult {
        if (originStopIndex == destStopIndex) return SearchResult(emptyList(), 0.0, 0)
        val t0 = System.nanoTime()
        val windowStart = (latestArrSec - 8 * 3600).coerceAtLeast(0)
        val allCandidates = search(
            originStopIndex = originStopIndex,
            destStopIndex = destStopIndex,
            date = date,
            earliestDepSec = windowStart,
            maxResults = 24,
            minTransferSec = minTransferSec,
            directOnly = directOnly,
            maxWalkMeters = maxWalkMeters,
            exactStopsOnly = exactStopsOnly,
            viaStopIndex = viaStopIndex,
            maxTransfers = maxTransfers,
            maxTransferSec = maxTransferSec,
            wheelchairOnly = wheelchairOnly,
            allowedCategories = allowedCategories,
            historicFilterMode = historicFilterMode,
            historicScope = historicScope
        )
        val beforeDeadline = allCandidates.journeys
            .filter { it.arrSec <= latestArrSec }
            .sortedByDescending { it.arrSec }
            .take(maxResults)
            .reversed()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return SearchResult(
            journeys = beforeDeadline,
            searchTimeMs = elapsedMs,
            scannedConnections = allCandidates.scannedConnections
        )
    }

    /** Offline station departure board backed by the inverted stop-to-trips index. */
    fun getStationDepartures(
        stopIndex: Int,
        date: LocalDate,
        fromSec: Int,
        limit: Int = 20
    ): List<StationDeparture> {
        val candidateTripIndices = graph.tripsByStop.getOrNull(stopIndex) ?: return emptyList()
        if (candidateTripIndices.isEmpty()) return emptyList()
        val activeServiceCache = HashMap<String, Boolean>(64)
        fun isTripActive(trip: TripInfo): Boolean =
            activeServiceCache.getOrPut(trip.serviceId) { graph.isServiceActive(trip.serviceId, date) }

        val out = ArrayList<StationDeparture>()

        for (tripIdx in candidateTripIndices) {
            val trip = graph.trips[tripIdx]
            if (!isTripActive(trip)) continue
            val stops = graph.tripStops[tripIdx]
            if (stops.size < 2) continue
            for (i in 0 until stops.size - 1) {
                val st = stops[i]
                if (st.stopIndex == stopIndex && st.departureSec >= fromSec) {
                    val term = graph.stops[stops.last().stopIndex]
                    out.add(
                        StationDeparture(
                            trip = trip,
                            departureSec = st.departureSec,
                            headsign = trip.headsign.ifBlank { term.name },
                            originStop = graph.stops[stopIndex],
                            terminalStop = term
                        )
                    )
                    break
                }
            }
        }
        out.sortBy { it.departureSec }
        return out.take(limit)
    }

    private fun findDirectJourneys(
        originStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        earliestDepSec: Int,
        maxResults: Int,
        wheelchairOnly: Boolean,
        allowedCategories: Set<TrainCategory>,
        historicFilterMode: HistoricFilterMode,
        historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
    ): List<Journey> {
        val found = ArrayList<Journey>()
        for (trip in graph.trips) {
            if (!isTripAllowed(trip, wheelchairOnly, allowedCategories, historicFilterMode, historicScope)) continue
            if (!graph.isServiceActive(trip.serviceId, date)) continue
            val stops = graph.tripStops[trip.index]
            var boardIdx = -1
            var alightIdx = -1
            for (i in stops.indices) {
                if (stops[i].stopIndex == originStopIndex && stops[i].departureSec >= earliestDepSec) {
                    boardIdx = i
                } else if (boardIdx >= 0 && stops[i].stopIndex == destStopIndex) {
                    alightIdx = i
                    break
                }
            }
            if (boardIdx >= 0 && alightIdx > boardIdx) {
                val intermediates = ((boardIdx + 1)..alightIdx).map { s ->
                    val st = stops[s]
                    IntermediateStop(graph.stops[st.stopIndex], st.arrivalSec, st.departureSec)
                }
                val leg = JourneyLeg.TrainLeg(
                    trip = trip,
                    fromStop = graph.stops[originStopIndex],
                    toStop = graph.stops[destStopIndex],
                    depSec = stops[boardIdx].departureSec,
                    arrSec = stops[alightIdx].arrivalSec,
                    intermediateStops = intermediates
                )
                found.add(Journey(date = date, legs = listOf(leg)))
            }
        }
        found.sortBy { it.depSec }
        return found.take(maxResults)
    }

    private fun filterDominated(rawJourneys: List<Journey>): List<Journey> {
        val filtered = ArrayList<Journey>(rawJourneys.size)
        for (i in rawJourneys.indices) {
            val cand = rawJourneys[i]
            val dominated = (i + 1 until rawJourneys.size).any { j ->
                val later = rawJourneys[j]
                later.depSec >= cand.depSec && later.arrSec <= cand.arrSec &&
                    (later.depSec > cand.depSec || later.arrSec < cand.arrSec || later.transfersCount < cand.transfersCount)
            }
            if (!dominated) filtered.add(cand)
        }
        return filtered
    }

    private fun getConnectionsForDate(date: LocalDate): List<ElementaryConnection> {
        synchronized(dayCacheLock) {
            dayConnectionsCache[date]?.let { return it }
        }
        val built = buildConnectionsForDate(date)
        synchronized(dayCacheLock) {
            dayConnectionsCache[date]?.let { return it }
            dayConnectionsCache[date] = built
            return built
        }
    }

    private fun buildConnectionsForDate(date: LocalDate): List<ElementaryConnection> {
        val list = ArrayList<ElementaryConnection>((graph.trips.size * 8).coerceAtLeast(16_384))
        val yesterday = date.minusDays(1)
        val activeTodayCache = HashMap<String, Boolean>(graph.calendars.size + 64)
        val activeYesterdayCache = HashMap<String, Boolean>(graph.calendars.size + 64)

        for (trip in graph.trips) {
            val stops = graph.tripStops[trip.index]
            if (stops.size < 2) continue

            // Yesterday's overnight trips extending past 24:00:00 into today
            val activeYest = activeYesterdayCache.getOrPut(trip.serviceId) {
                graph.isServiceActive(trip.serviceId, yesterday)
            }
            if (activeYest) {
                for (i in 0 until stops.size - 1) {
                    val a = stops[i]
                    val b = stops[i + 1]
                    if (b.arrivalSec >= 86400 && a.departureSec >= 86400 - 3600) {
                        val dep = a.departureSec - 86400
                        val arr = b.arrivalSec - 86400
                        if (arr >= 0 && dep >= -3600) {
                            list.add(ElementaryConnection(a.stopIndex, b.stopIndex, dep, arr, trip.index, i))
                        }
                    }
                }
            }

            // Today's active trips
            val activeToday = activeTodayCache.getOrPut(trip.serviceId) {
                graph.isServiceActive(trip.serviceId, date)
            }
            if (activeToday) {
                for (i in 0 until stops.size - 1) {
                    val a = stops[i]
                    val b = stops[i + 1]
                    list.add(ElementaryConnection(a.stopIndex, b.stopIndex, a.departureSec, b.arrivalSec, trip.index, i))
                }
            }
        }

        list.sortWith(
            Comparator { a, b ->
                val d = a.depSec.compareTo(b.depSec)
                if (d != 0) d else a.arrSec.compareTo(b.arrSec)
            }
        )
        return list
    }

    private class CsaWorkspace(
        maxTrainLegs: Int,
        stopCount: Int,
        tripCount: Int,
        inf: Int
    ) {
        val arrAfterLeg = Array(maxTrainLegs) { IntArray(stopCount) { inf } }
        val enterConn = Array(maxTrainLegs) { IntArray(stopCount) { -1 } }
        val walkReady = Array(maxTrainLegs) { IntArray(stopCount) { inf } }
        val walkOriginArr = Array(maxTrainLegs) { IntArray(stopCount) { inf } }
        val walkFromStop = Array(maxTrainLegs) { IntArray(stopCount) { -1 } }
        val tripBoardConn = Array(maxTrainLegs) { IntArray(tripCount) { -1 } }
        val tripBoardViaWalk = Array(maxTrainLegs) { BooleanArray(tripCount) }
        val initWalkArr = IntArray(stopCount) { inf }

        fun reset(inf: Int) {
            for (r in arrAfterLeg.indices) {
                java.util.Arrays.fill(arrAfterLeg[r], inf)
                java.util.Arrays.fill(enterConn[r], -1)
                java.util.Arrays.fill(walkReady[r], inf)
                java.util.Arrays.fill(walkOriginArr[r], inf)
                java.util.Arrays.fill(walkFromStop[r], -1)
                java.util.Arrays.fill(tripBoardConn[r], -1)
                java.util.Arrays.fill(tripBoardViaWalk[r], false)
            }
            java.util.Arrays.fill(initWalkArr, inf)
        }
    }

    private fun runSingleCsa(
        connections: List<ElementaryConnection>,
        origin: Int,
        dest: Int,
        date: LocalDate,
        minDepSec: Int,
        minTransferSec: Int,
        maxTransferSec: Int,
        maxTransfers: Int,
        maxWalkMeters: Int,
        exactStopsOnly: Boolean,
        allowedTripMask: BooleanArray?,
        workspace: CsaWorkspace
    ): Journey? {
        val inf = Int.MAX_VALUE / 4
        val maxTrainLegs = (maxTransfers + 1).coerceIn(1, 5)

        val arrAfterLeg = workspace.arrAfterLeg
        val enterConn = workspace.enterConn

        val walkReady = workspace.walkReady
        val walkOriginArr = workspace.walkOriginArr
        val walkFromStop = workspace.walkFromStop

        val tripBoardConn = workspace.tripBoardConn
        val tripBoardViaWalk = workspace.tripBoardViaWalk

        val initWalkArr = workspace.initWalkArr
        if (!exactStopsOnly && maxWalkMeters > 0) {
            for (fp in graph.footpaths[origin]) {
                if (fp.distanceMeters > maxWalkMeters) continue
                val walkArr = minDepSec + fp.durationSec
                if (walkArr < initWalkArr[fp.toStopIndex]) {
                    initWalkArr[fp.toStopIndex] = walkArr
                }
            }
        }

        // Binary search first connection with depSec >= minDepSec
        var low = 0
        var high = connections.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (connections[mid].depSec < minDepSec) low = mid + 1 else high = mid
        }

        var bestOverallDestArr = inf

        for (cIdx in low until connections.size) {
            val c = connections[cIdx]
            if (c.depSec >= bestOverallDestArr) break
            if (allowedTripMask != null && !allowedTripMask[c.tripIndex]) continue

            for (r in 0 until maxTrainLegs) {
                val alreadyOnTrip = tripBoardConn[r][c.tripIndex] != -1
                var canBoard = false
                var boardedViaWalk = false

                if (!alreadyOnTrip) {
                    if (r == 0) {
                        if (c.depStopIndex == origin && c.depSec >= minDepSec) {
                            canBoard = true
                            boardedViaWalk = false
                        } else if (initWalkArr[c.depStopIndex] < inf &&
                            c.depSec >= initWalkArr[c.depStopIndex] + minTransferSec
                        ) {
                            canBoard = true
                            boardedViaWalk = true
                        }
                    } else {
                        val prevArr = arrAfterLeg[r - 1][c.depStopIndex]
                        val prevWalk = walkReady[r - 1][c.depStopIndex]
                        val prevWalkOrig = walkOriginArr[r - 1][c.depStopIndex]
                        val directOk = prevArr < inf &&
                            c.depSec >= prevArr + minTransferSec &&
                            c.depSec <= prevArr + maxTransferSec
                        val walkOk = prevWalk < inf &&
                            c.depSec >= prevWalk + minTransferSec &&
                            c.depSec <= prevWalkOrig + maxTransferSec
                        if (directOk) {
                            canBoard = true
                            boardedViaWalk = false
                        } else if (walkOk) {
                            canBoard = true
                            boardedViaWalk = true
                        }
                    }
                }

                if (alreadyOnTrip || canBoard) {
                    if (!alreadyOnTrip) {
                        tripBoardConn[r][c.tripIndex] = cIdx
                        tripBoardViaWalk[r][c.tripIndex] = boardedViaWalk
                    }
                    if (c.arrSec < arrAfterLeg[r][c.arrStopIndex]) {
                        arrAfterLeg[r][c.arrStopIndex] = c.arrSec
                        enterConn[r][c.arrStopIndex] = cIdx
                        if (c.arrStopIndex == dest && c.arrSec < bestOverallDestArr) {
                            bestOverallDestArr = c.arrSec
                        }

                        if (maxWalkMeters > 0) {
                            for (fp in graph.footpaths[c.arrStopIndex]) {
                                if (fp.distanceMeters > maxWalkMeters) continue
                                if (exactStopsOnly && fp.toStopIndex == dest) continue
                                val wArr = c.arrSec + fp.durationSec
                                if (wArr < walkReady[r][fp.toStopIndex]) {
                                    walkReady[r][fp.toStopIndex] = wArr
                                    walkOriginArr[r][fp.toStopIndex] = c.arrSec
                                    walkFromStop[r][fp.toStopIndex] = c.arrStopIndex
                                    if (fp.toStopIndex == dest && wArr < bestOverallDestArr) {
                                        bestOverallDestArr = wArr
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pick best round at dest (earliest arrival, tie-broken on fewer transfers)
        var bestRound = -1
        var bestDestTime = inf
        var bestEndViaWalk = false
        for (r in 0 until maxTrainLegs) {
            val trainT = arrAfterLeg[r][dest]
            val walkT = if (!exactStopsOnly && maxWalkMeters > 0) walkReady[r][dest] else inf
            val roundBest = minOf(trainT, walkT)
            if (roundBest < bestDestTime) {
                bestDestTime = roundBest
                bestRound = r
                bestEndViaWalk = walkT < trainT
            }
        }
        if (bestRound < 0 || bestDestTime >= inf) return null

        val legsReversed = ArrayList<JourneyLeg>(bestRound + 2)
        var currStop = dest
        var currRound = bestRound

        if (bestEndViaWalk) {
            val wFrom = walkFromStop[currRound][currStop]
            if (wFrom == -1) return null
            val fp = graph.footpaths[wFrom].firstOrNull { it.toStopIndex == currStop }
            val dur = fp?.durationSec ?: 300
            val dist = fp?.distanceMeters ?: 300
            val wArr = walkReady[currRound][currStop]
            legsReversed.add(
                JourneyLeg.WalkLeg(
                    fromStop = graph.stops[wFrom],
                    toStop = graph.stops[currStop],
                    depSec = wArr - dur,
                    arrSec = wArr,
                    distanceMeters = dist
                )
            )
            currStop = wFrom
        }

        while (currRound >= 0) {
            val alightConnIdx = enterConn[currRound][currStop]
            if (alightConnIdx == -1) return null
            val alightConn = connections[alightConnIdx]
            val boardConnIdx = tripBoardConn[currRound][alightConn.tripIndex]
            if (boardConnIdx == -1) return null
            val boardConn = connections[boardConnIdx]

            val trip = graph.trips[alightConn.tripIndex]
            val allStopsOfTrip = graph.tripStops[trip.index]
            val dayShift = boardConn.depSec - allStopsOfTrip[boardConn.seqIndexInTrip].departureSec

            val intermediates = ArrayList<IntermediateStop>()
            val alightStopSeq = (alightConn.seqIndexInTrip + 1).coerceAtMost(allStopsOfTrip.lastIndex)
            for (s in (boardConn.seqIndexInTrip + 1)..alightStopSeq) {
                val st = allStopsOfTrip[s]
                intermediates.add(
                    IntermediateStop(
                        stop = graph.stops[st.stopIndex],
                        arrivalSec = st.arrivalSec + dayShift,
                        departureSec = st.departureSec + dayShift
                    )
                )
            }

            legsReversed.add(
                JourneyLeg.TrainLeg(
                    trip = trip,
                    fromStop = graph.stops[boardConn.depStopIndex],
                    toStop = graph.stops[alightConn.arrStopIndex],
                    depSec = boardConn.depSec,
                    arrSec = alightConn.arrSec,
                    intermediateStops = intermediates
                )
            )

            val prevStop = boardConn.depStopIndex
            val boardedViaWalk = tripBoardViaWalk[currRound][alightConn.tripIndex]
            if (currRound == 0) {
                if (boardedViaWalk) {
                    val fp = graph.footpaths[origin].firstOrNull { it.toStopIndex == prevStop }
                    val dur = fp?.durationSec ?: 300
                    val dist = fp?.distanceMeters ?: 300
                    val wArr = initWalkArr[prevStop]
                    legsReversed.add(
                        JourneyLeg.WalkLeg(
                            fromStop = graph.stops[origin],
                            toStop = graph.stops[prevStop],
                            depSec = wArr - dur,
                            arrSec = wArr,
                            distanceMeters = dist
                        )
                    )
                } else if (prevStop != origin) {
                    return null
                }
                currStop = origin
                break
            } else {
                currRound--
                if (boardedViaWalk) {
                    val wFrom = walkFromStop[currRound][prevStop]
                    if (wFrom == -1) return null
                    val fp = graph.footpaths[wFrom].firstOrNull { it.toStopIndex == prevStop }
                    val dur = fp?.durationSec ?: 300
                    val dist = fp?.distanceMeters ?: 300
                    val wArr = walkReady[currRound][prevStop]
                    legsReversed.add(
                        JourneyLeg.WalkLeg(
                            fromStop = graph.stops[wFrom],
                            toStop = graph.stops[prevStop],
                            depSec = wArr - dur,
                            arrSec = wArr,
                            distanceMeters = dist
                        )
                    )
                    currStop = wFrom
                } else {
                    currStop = prevStop
                }
            }
        }

        if (currStop != origin || legsReversed.isEmpty()) return null
        legsReversed.reverse()
        return Journey(date = date, legs = legsReversed)
    }
}
