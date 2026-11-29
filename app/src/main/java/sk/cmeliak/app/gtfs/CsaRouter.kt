package sk.cmeliak.app.gtfs

import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * High-speed Connection Scan Algorithm (CSA) router for Slovak GTFS railway data.
 * Finds earliest-arrival journeys across the day (direct + transfers + short station walks)
 * in ~1-3 milliseconds on mobile hardware.
 */
class CsaRouter(private val graph: GtfsGraph) {

    private val dayConnectionsCache = ConcurrentHashMap<LocalDate, List<ElementaryConnection>>()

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
        viaStopIndex: Int? = null
    ): SearchResult {
        if (originStopIndex == destStopIndex) {
            return SearchResult(emptyList(), 0.0, 0)
        }
        val effectiveVia = viaStopIndex?.takeIf { it != originStopIndex && it != destStopIndex }
        if (effectiveVia != null) {
            return searchVia(
                originStopIndex = originStopIndex,
                viaStopIndex = effectiveVia,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults,
                minTransferSec = minTransferSec,
                directOnly = directOnly,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly
            )
        }
        val t0 = System.nanoTime()
        if (directOnly) {
            val direct = findDirectJourneys(originStopIndex, destStopIndex, date, earliestDepSec, maxResults)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            return SearchResult(direct, elapsedMs, graph.trips.size)
        }

        val connections = getConnectionsForDate(date)
        val rawJourneys = ArrayList<Journey>(maxResults)

        var currentMinDep = earliestDepSec
        var attempts = 0
        while (rawJourneys.size < maxResults && attempts < 24 && currentMinDep < 86400 + 4 * 3600) {
            attempts++
            val journey = runSingleCsa(
                connections = connections,
                origin = originStopIndex,
                dest = destStopIndex,
                date = date,
                minDepSec = currentMinDep,
                minTransferSec = minTransferSec,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly
            ) ?: break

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
        exactStopsOnly: Boolean
    ): SearchResult {
        val t0 = System.nanoTime()
        if (directOnly) {
            val directVia = findDirectJourneysVia(
                originStopIndex = originStopIndex,
                viaStopIndex = viaStopIndex,
                destStopIndex = destStopIndex,
                date = date,
                earliestDepSec = earliestDepSec,
                maxResults = maxResults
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
            viaStopIndex = null
        ).journeys

        val stitched = ArrayList<Journey>(maxResults)
        for (first in firstHalves) {
            // 1) Check if the last train leg of `first` continues directly through `via` to `dest` (no transfer!)
            val lastLeg = first.legs.lastOrNull()
            if (lastLeg is JourneyLeg.TrainLeg) {
                val continued = tryExtendLegToDestination(lastLeg, destStopIndex)
                if (continued != null) {
                    val combinedLegs = first.legs.dropLast(1) + continued
                    stitched.add(Journey(date = date, legs = combinedLegs))
                    continue
                }
            }

            // 2) Otherwise find the earliest continuation from `via` -> `dest` after arrival + minTransferSec
            val second = runSingleCsa(
                connections = connections,
                origin = viaStopIndex,
                dest = destStopIndex,
                date = date,
                minDepSec = first.arrSec + minTransferSec,
                minTransferSec = minTransferSec,
                maxWalkMeters = maxWalkMeters,
                exactStopsOnly = exactStopsOnly
            ) ?: continue

            val combinedLegs = first.legs + second.legs
            if (combinedLegs.count { it is JourneyLeg.TrainLeg } <= 5) {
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

    private fun findDirectJourneysVia(
        originStopIndex: Int,
        viaStopIndex: Int,
        destStopIndex: Int,
        date: LocalDate,
        earliestDepSec: Int,
        maxResults: Int
    ): List<Journey> {
        val found = ArrayList<Journey>()
        for (trip in graph.trips) {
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
        viaStopIndex: Int? = null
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
            directOnly = directOnly,
            maxWalkMeters = maxWalkMeters,
            exactStopsOnly = exactStopsOnly,
            viaStopIndex = viaStopIndex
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

    /** Offline station departure board with Fatran / through-train continuation resolution (e.g. R 933 / Os 7311 -> Zvolen). */
    fun getStationDepartures(
        stopIndex: Int,
        date: LocalDate,
        fromSec: Int,
        limit: Int = 20
    ): List<StationDeparture> {
        val activeTrips = graph.trips.filter { graph.isServiceActive(it.serviceId, date) }
        val out = ArrayList<StationDeparture>()

        for (trip in activeTrips) {
            val stops = graph.tripStops[trip.index]
            if (stops.size < 2) continue
            for (i in 0 until stops.size - 1) {
                val st = stops[i]
                if (st.stopIndex == stopIndex && st.departureSec >= fromSec) {
                    val lastEntry = stops.last()
                    val term = graph.stops[lastEntry.stopIndex]
                    var effectiveHeadsign = trip.headsign.ifBlank { term.name }
                    var effectiveTerminal = term
                    var combinedLabel: String? = null
                    var contNote: String? = null

                    // Detect ZSSK paired category-change trains in Banská Bystrica (e.g. Fatran R 933 -> Os 73xx Zvolen, or Os -> R 934 Žilina)
                    if (term.normalizedName == "banska bystrica") {
                        val isFatranR = trip.route.longName.contains("FATRAN", ignoreCase = true) ||
                            trip.route.shortName.startsWith("R 9")
                        val isOs = trip.route.shortName.startsWith("Os", ignoreCase = true)

                        if (isFatranR || isOs) {
                            val cont = activeTrips.firstOrNull { cand ->
                                if (cand.index == trip.index) return@firstOrNull false
                                val cStops = graph.tripStops[cand.index]
                                if (cStops.size < 2 || cStops.first().stopIndex != lastEntry.stopIndex) return@firstOrNull false
                                val wait = cStops.first().departureSec - lastEntry.arrivalSec
                                if (wait !in 60..720) return@firstOrNull false
                                val candEnd = graph.stops[cStops.last().stopIndex].normalizedName
                                if (isFatranR) {
                                    cand.route.shortName.startsWith("Os", ignoreCase = true) && candEnd.startsWith("zvolen")
                                } else {
                                    (cand.route.longName.contains("FATRAN", ignoreCase = true) || cand.route.shortName.startsWith("R 9")) &&
                                        candEnd.startsWith("zilina")
                                }
                            }
                            if (cont != null) {
                                val cStops = graph.tripStops[cont.index]
                                val cTerm = graph.stops[cStops.last().stopIndex]
                                val baseCode = trip.route.shortName.ifBlank { trip.shortName }
                                val contNum = cont.shortName.ifBlank { cont.route.shortName.substringAfter(' ') }
                                effectiveTerminal = cTerm
                                effectiveHeadsign = cTerm.name
                                combinedLabel = "$baseCode/$contNum"
                                contNote = "pokračuje z BB ako ${cont.route.shortName.ifBlank { cont.shortName }}"
                            }
                        }
                    }

                    out.add(
                        StationDeparture(
                            trip = trip,
                            departureSec = st.departureSec,
                            headsign = effectiveHeadsign,
                            originStop = graph.stops[stopIndex],
                            terminalStop = effectiveTerminal,
                            combinedTrainLabel = combinedLabel,
                            continuationNote = contNote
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
        maxResults: Int
    ): List<Journey> {
        val found = ArrayList<Journey>()
        for (trip in graph.trips) {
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
        return dayConnectionsCache.getOrPut(date) {
            buildConnectionsForDate(date)
        }
    }

    private fun buildConnectionsForDate(date: LocalDate): List<ElementaryConnection> {
        val list = ArrayList<ElementaryConnection>(26000)
        val yesterday = date.minusDays(1)

        for (trip in graph.trips) {
            val stops = graph.tripStops[trip.index]
            if (stops.size < 2) continue

            // Yesterday's overnight trips extending past 24:00:00 into today
            if (graph.isServiceActive(trip.serviceId, yesterday)) {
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
            if (graph.isServiceActive(trip.serviceId, date)) {
                for (i in 0 until stops.size - 1) {
                    val a = stops[i]
                    val b = stops[i + 1]
                    list.add(ElementaryConnection(a.stopIndex, b.stopIndex, a.departureSec, b.arrivalSec, trip.index, i))
                }
            }
        }

        list.sortWith(compareBy({ it.depSec }, { it.arrSec }))
        return list
    }

    private fun runSingleCsa(
        connections: List<ElementaryConnection>,
        origin: Int,
        dest: Int,
        date: LocalDate,
        minDepSec: Int,
        minTransferSec: Int,
        maxWalkMeters: Int,
        exactStopsOnly: Boolean
    ): Journey? {
        val inf = Int.MAX_VALUE / 4
        val stopCount = graph.stops.size
        val tripCount = graph.trips.size

        // Earliest known arrival time at each stop
        val bestArr = IntArray(stopCount) { inf }
        // How we arrived at stop s: either via connection index >= 0, or via footpath from stop (-2 - fromStop)
        val enterConn = IntArray(stopCount) { -1 }
        val walkFromStop = IntArray(stopCount) { -1 }

        // For each trip: index of the connection where we boarded this trip (-1 = not boarded)
        val tripBoardConn = IntArray(tripCount) { -1 }

        bestArr[origin] = minDepSec
        // Initial footpaths from origin only when NOT restricted to exactStopsOnly and within maxWalkMeters
        if (!exactStopsOnly && maxWalkMeters > 0) {
            for (fp in graph.footpaths[origin]) {
                if (fp.distanceMeters > maxWalkMeters) continue
                val walkArr = minDepSec + fp.durationSec
                if (walkArr < bestArr[fp.toStopIndex]) {
                    bestArr[fp.toStopIndex] = walkArr
                    walkFromStop[fp.toStopIndex] = origin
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

        for (cIdx in low until connections.size) {
            val c = connections[cIdx]
            // Prune once departures exceed best known destination arrival
            if (c.depSec >= bestArr[dest]) break

            val alreadyOnTrip = tripBoardConn[c.tripIndex] != -1
            val requiredReadyTime = if (c.depStopIndex == origin && enterConn[origin] == -1 && walkFromStop[origin] == -1) {
                bestArr[origin] // No transfer penalty at initial departure stop
            } else {
                bestArr[c.depStopIndex] + minTransferSec
            }

            val canBoard = !alreadyOnTrip && c.depSec >= requiredReadyTime
            if (alreadyOnTrip || canBoard) {
                if (!alreadyOnTrip) {
                    tripBoardConn[c.tripIndex] = cIdx
                }
                if (c.arrSec < bestArr[c.arrStopIndex]) {
                    bestArr[c.arrStopIndex] = c.arrSec
                    enterConn[c.arrStopIndex] = cIdx
                    walkFromStop[c.arrStopIndex] = -1

                    // Relax footpaths out of arrStopIndex (respecting maxWalkMeters and exactStopsOnly at dest)
                    if (maxWalkMeters > 0) {
                        for (fp in graph.footpaths[c.arrStopIndex]) {
                            if (fp.distanceMeters > maxWalkMeters) continue
                            if (exactStopsOnly && fp.toStopIndex == dest) continue
                            val walkArr = c.arrSec + fp.durationSec
                            if (walkArr < bestArr[fp.toStopIndex]) {
                                bestArr[fp.toStopIndex] = walkArr
                                enterConn[fp.toStopIndex] = -1
                                walkFromStop[fp.toStopIndex] = c.arrStopIndex
                            }
                        }
                    }
                }
            }
        }

        if (bestArr[dest] >= inf) return null

        // Reconstruct legs backwards from dest -> origin
        val legsReversed = ArrayList<JourneyLeg>(4)
        var currStop = dest
        var guard = 0
        while (currStop != origin && guard++ < 16) {
            val wFrom = walkFromStop[currStop]
            if (wFrom != -1) {
                val fp = graph.footpaths[wFrom].firstOrNull { it.toStopIndex == currStop }
                val dur = fp?.durationSec ?: 300
                val dist = fp?.distanceMeters ?: 300
                val arr = bestArr[currStop]
                legsReversed.add(
                    JourneyLeg.WalkLeg(
                        fromStop = graph.stops[wFrom],
                        toStop = graph.stops[currStop],
                        depSec = arr - dur,
                        arrSec = arr,
                        distanceMeters = dist
                    )
                )
                currStop = wFrom
                continue
            }

            val alightConnIdx = enterConn[currStop]
            if (alightConnIdx == -1) return null
            val alightConn = connections[alightConnIdx]
            val boardConnIdx = tripBoardConn[alightConn.tripIndex]
            if (boardConnIdx == -1) return null
            val boardConn = connections[boardConnIdx]

            val trip = graph.trips[alightConn.tripIndex]
            val allStopsOfTrip = graph.tripStops[trip.index]
            val dayShift = boardConn.depSec - allStopsOfTrip[boardConn.seqIndexInTrip].departureSec

            val intermediates = ArrayList<IntermediateStop>()
            val fromSeq = boardConn.seqIndexInTrip + 1
            val toSeq = alightConn.seqIndexInTrip
            for (s in fromSeq..toSeq) {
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
            currStop = boardConn.depStopIndex
        }

        if (currStop != origin || legsReversed.isEmpty()) return null
        legsReversed.reverse()

        // Cap excessive transfers (> 3 train legs) to keep practical journeys
        if (legsReversed.count { it is JourneyLeg.TrainLeg } > 4) return null

        return Journey(date = date, legs = legsReversed)
    }
}
