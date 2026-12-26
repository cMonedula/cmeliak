package sk.cmeliak.app.tickets

import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.gtfs.haversineMeters
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.gtfs.parseGtfsTimeToSec
import sk.cmeliak.app.trip.Carrier
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Parses barcode-free historic / special train records from UTF-8 JSON templates
 * (`format = "cmeliak-historic-train"`, `schemaVersion = 1`).
 */
object HistoricTrainJsonParser {
    const val FORMAT_ID = "cmeliak-historic-train"
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val CUSTOM_FEED_VERSION = "custom-historic-json"

    private val BRATISLAVA_ZONE = ZoneId.of("Europe/Bratislava")
    private val ISO_DATE_REGEX = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")
    private val SK_DATE_REGEX = Regex("""^(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{4})$""")
    private val HHMM_REGEX = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")
    private val KM_INFO_REGEX = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val SUBTITLE_KM_REGEX = Regex("""^\d+\s*km\b""", RegexOption.IGNORE_CASE)
    private val TRAILING_QUALIFIER_REGEX = Regex("""\s+(?:depo|vyhrevna|nakl\.?st\.?|zast\.?|predm\.?)$""")
    private const val CORRIDOR_MAX_DISTANCE_M = 120_000.0
    private const val FALLBACK_MAX_DISTANCE_M = 25_000.0

    internal fun hasMissingCoordinates(stops: List<FrozenStopPoint>): Boolean =
        stops.any { it.lat == 0.0 && it.lon == 0.0 }

    fun needsGraphEnrichment(ticket: StoredTicket): Boolean {
        val frozen = ticket.frozenRoute ?: return false
        if (frozen.feedVersion != CUSTOM_FEED_VERSION) return false
        return frozen.estimatedKm <= 0 || frozen.legs.any { hasMissingCoordinates(it.stops) }
    }

    private fun resolveStopForRoute(
        stopName: String,
        graph: GtfsGraph,
        anchors: List<Pair<Double, Double>>
    ): Stop? {
        fun nearestAnchorDist(stop: Stop): Double {
            if (anchors.isEmpty()) return 0.0
            return anchors.minOf { (aLat, aLon) -> haversineMeters(stop.lat, stop.lon, aLat, aLon).toDouble() }
        }

        val primary = graph.findBestStop(stopName)
        if (primary != null) {
            if (anchors.isEmpty()) return primary
            val primaryDist = nearestAnchorDist(primary)
            if (primaryDist <= CORRIDOR_MAX_DISTANCE_M) return primary

            val queryCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(stopName))
            val closerCandidate = graph.stops
                .asSequence()
                .filter { cand ->
                    val candCanon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(cand.name))
                    candCanon == queryCanon ||
                        candCanon.startsWith("$queryCanon ") ||
                        candCanon.startsWith("$queryCanon-") ||
                        candCanon.startsWith("$queryCanon.")
                }
                .map { cand -> cand to nearestAnchorDist(cand) }
                .filter { (_, d) -> d <= CORRIDOR_MAX_DISTANCE_M && d < primaryDist }
                .minByOrNull { (_, d) -> d }
                ?.first
            return closerCandidate ?: primary
        }

        val stripped = TRAILING_QUALIFIER_REGEX.replace(StationNameMatcher.canonicalize(stopName), "").trim()
        if (stripped.isBlank() || stripped == StationNameMatcher.canonicalize(stopName)) return null
        val fallback = graph.findBestStop(stripped) ?: return null
        if (anchors.isNotEmpty() && nearestAnchorDist(fallback) > FALLBACK_MAX_DISTANCE_M) {
            return null
        }
        return fallback
    }

    /**
     * Fills missing stop coordinates from [graph] on custom historic train tickets and computes
     * (or self-heals previously baked partial-coordinate) distances without altering user-entered
     * names, times, trains, or explicit `distanceKm` values.
     *
     * When [railGraph] is provided, uses real OSM railway track distances instead of Haversine × 1.25.
     * Never writes a truncated distance while an origin or destination endpoint remains unresolved.
     */
    fun enrichWithGraph(
        ticket: StoredTicket,
        graph: GtfsGraph,
        railGraph: RailTrackGraph? = null
    ): StoredTicket {
        val frozen = ticket.frozenRoute ?: return ticket
        if (frozen.feedVersion != CUSTOM_FEED_VERSION || !needsGraphEnrichment(ticket)) {
            return ticket
        }

        var anyChanged = false
        val updatedFrozenLegs = ArrayList<FrozenTicketLeg>(frozen.legs.size)
        val updatedTicketLegs = ticket.legs.toMutableList()
        val updatedLegDistances = ArrayList<Int>(frozen.legs.size)

        frozen.legs.forEachIndexed { idx, frozenLeg ->
            val hadMissingCoords = hasMissingCoordinates(frozenLeg.stops)
            val oldPartialHaversineKm = estimateKmFromStops(frozenLeg.stops, railGraph = null)
            val oldPartialTrackKm = if (railGraph != null) {
                estimateKmFromStops(frozenLeg.stops, railGraph = railGraph)
            } else {
                oldPartialHaversineKm
            }

            val anchors = frozenLeg.stops
                .filter { it.lat != 0.0 || it.lon != 0.0 }
                .map { it.lat to it.lon }

            var legStopsChanged = false
            val resolvedStops = frozenLeg.stops.map { pt ->
                if (pt.lat == 0.0 && pt.lon == 0.0) {
                    val matched = resolveStopForRoute(pt.name, graph, anchors)
                    if (matched != null) {
                        legStopsChanged = true
                        pt.copy(lat = matched.lat, lon = matched.lon)
                    } else {
                        pt
                    }
                } else {
                    pt
                }
            }

            val endpointsResolved = resolvedStops.size >= 2 &&
                !(resolvedStops.first().lat == 0.0 && resolvedStops.first().lon == 0.0) &&
                !(resolvedStops.last().lat == 0.0 && resolvedStops.last().lon == 0.0)

            val resolvedKm = if (endpointsResolved) {
                estimateKmFromStops(resolvedStops, railGraph = railGraph)
            } else {
                0
            }

            val existingInfo = updatedTicketLegs.getOrNull(idx)?.info.orEmpty()
            val existingLegKm = KM_INFO_REGEX.find(existingInfo)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val matchesOldPartial = existingLegKm != null &&
                (existingLegKm == oldPartialHaversineKm || existingLegKm == oldPartialTrackKm)
            val shouldUpdateKm = resolvedKm > 0 && (
                existingLegKm == null ||
                    existingLegKm <= 0 ||
                    (hadMissingCoords && matchesOldPartial && resolvedKm != existingLegKm)
                )

            val effectiveLegKm = if (shouldUpdateKm) resolvedKm else (existingLegKm ?: 0)
            updatedLegDistances.add(effectiveLegKm)

            var newSubtitle = frozenLeg.subtitleInfo
            if (shouldUpdateKm) {
                newSubtitle = updateSubtitleKm(frozenLeg.subtitleInfo, resolvedKm)
                if (idx < updatedTicketLegs.size) {
                    val orig = updatedTicketLegs[idx]
                    updatedTicketLegs[idx] = orig.copy(info = updateLegInfoKm(orig.info, resolvedKm))
                }
                anyChanged = true
            }
            if (legStopsChanged) {
                anyChanged = true
            }

            updatedFrozenLegs.add(
                if (legStopsChanged || newSubtitle != frozenLeg.subtitleInfo) {
                    frozenLeg.copy(stops = resolvedStops, subtitleInfo = newSubtitle)
                } else {
                    frozenLeg
                }
            )
        }

        val totalUpdatedKm = updatedLegDistances.sum()
        val newEstimatedKm = if (totalUpdatedKm > 0) totalUpdatedKm else frozen.estimatedKm
        if (newEstimatedKm != frozen.estimatedKm) {
            anyChanged = true
        }
        if (!anyChanged) return ticket

        return ticket.copy(
            legs = updatedTicketLegs,
            frozenRoute = frozen.copy(
                estimatedKm = newEstimatedKm,
                legs = updatedFrozenLegs
            )
        )
    }

    private fun updateSubtitleKm(subtitle: String, km: Int): String {
        val trimmed = subtitle.trim()
        return when {
            trimmed.isBlank() -> "$km km"
            SUBTITLE_KM_REGEX.containsMatchIn(trimmed) -> SUBTITLE_KM_REGEX.replaceFirst(trimmed, "$km km")
            else -> "$km km • $trimmed"
        }
    }

    private fun updateLegInfoKm(info: String, km: Int): String {
        val trimmed = info.trim()
        return when {
            trimmed.isBlank() -> "Km: $km"
            KM_INFO_REGEX.containsMatchIn(trimmed) -> KM_INFO_REGEX.replaceFirst(trimmed, "Km: $km")
            else -> "Km: $km • $trimmed"
        }
    }

    fun isHistoricTrainJsonBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        val start = if (
            bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) 3 else 0
        var i = start
        while (i < bytes.size && bytes[i].toInt().toChar().isWhitespace()) {
            i++
        }
        if (i >= bytes.size || bytes[i] != '{'.code.toByte()) return false
        val previewLen = (bytes.size - i).coerceAtMost(4096)
        val preview = String(bytes, i, previewLen, StandardCharsets.UTF_8)
        return preview.contains(FORMAT_ID)
    }

    fun parse(
        bytes: ByteArray,
        nowMs: Long = System.currentTimeMillis()
    ): List<StoredTicket> {
        val rawText = stripBom(String(bytes, StandardCharsets.UTF_8)).trim()
        if (!rawText.startsWith("{")) return emptyList()
        val root = runCatching { JSONObject(rawText) }.getOrNull() ?: return emptyList()
        if (root.optString("format").trim() != FORMAT_ID) return emptyList()
        val schemaVersion = root.optInt("schemaVersion", SUPPORTED_SCHEMA_VERSION)
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) return emptyList()

        val tripsArray = root.optJSONArray("trips")
        val tripObjects = if (tripsArray != null) {
            buildList(tripsArray.length()) {
                for (i in 0 until tripsArray.length()) {
                    tripsArray.optJSONObject(i)?.let { add(it) }
                }
            }
        } else {
            listOf(root)
        }

        val defaultOrganizer = root.optString("organizer").trim()
        val defaultCarrier = root.optString("carrier").trim()
        val defaultPassenger = root.optString("passengerName").trim()

        val parsed = ArrayList<StoredTicket>(tripObjects.size)
        tripObjects.forEachIndexed { idx, obj ->
            parseSingleTrip(
                obj = obj,
                defaultOrganizer = defaultOrganizer,
                defaultCarrier = defaultCarrier,
                defaultPassenger = defaultPassenger,
                nowMs = nowMs + idx
            )?.let { parsed.add(it) }
        }
        return parsed
    }

    private fun parseSingleTrip(
        obj: JSONObject,
        defaultOrganizer: String,
        defaultCarrier: String,
        defaultPassenger: String,
        nowMs: Long
    ): StoredTicket? {
        val tripDate = parseDate(obj.optString("date")) ?: return null
        val rawCarrier = obj.optString("carrier").trim().ifBlank { defaultCarrier }
        val carrierId = if (rawCarrier.isBlank()) "historic" else Carrier.fromId(rawCarrier).id
        val organizer = obj.optString("organizer").trim().ifBlank { defaultOrganizer }
        val locomotive = obj.optString("locomotive").trim()
        val travelClass = obj.optString("travelClass").trim()
        val priceDisplay = obj.optString("price").trim()
        val tariff = obj.optString("tariff").trim().ifBlank { "Mimoriadny historický vlak" }
        val passengerName = obj.optString("passengerName").trim().ifBlank { defaultPassenger }
        val seatNote = obj.optString("seatNote").trim().take(60)
        val topLevelDistanceKm = optPositiveInt(obj, "distanceKm")

        val rawLegs = extractRawLegs(obj, organizer, carrierId, locomotive, travelClass)
        if (rawLegs.isEmpty()) return null

        val totalHaversineKm = rawLegs.sumOf { it.estimatedKmFromCoords }
        val legDistances = resolveLegDistances(rawLegs, topLevelDistanceKm, totalHaversineKm)

        val frozenLegs = ArrayList<FrozenTicketLeg>(rawLegs.size)
        val parsedLegs = ArrayList<ParsedTicketLeg>(rawLegs.size)

        var currentDayOffset = 0
        var prevArrSecOfDay: Int? = null
        var firstDepMillis = 0L
        var lastArrMillis = 0L
        var firstDepTimeStr = ""
        var lastArrTimeStr = ""

        rawLegs.forEachIndexed { idx, leg ->
            val legKm = legDistances[idx]
            val depSecRaw = parseTimeToSecOrNull(leg.depTime)
            val arrSecRaw = parseTimeToSecOrNull(leg.arrTime)

            if (depSecRaw != null) {
                if (prevArrSecOfDay != null && depSecRaw < prevArrSecOfDay!!) {
                    currentDayOffset++
                }
                val depLocalDate = tripDate.plusDays(currentDayOffset.toLong())
                val depMs = toEpochMillis(depLocalDate, depSecRaw)
                if (firstDepMillis == 0L) {
                    firstDepMillis = depMs
                    firstDepTimeStr = normalizeTimeDisplay(depSecRaw)
                }
                if (arrSecRaw != null) {
                    val arrDayOffset = if (arrSecRaw < depSecRaw) currentDayOffset + 1 else currentDayOffset
                    val arrLocalDate = tripDate.plusDays(arrDayOffset.toLong())
                    lastArrMillis = toEpochMillis(arrLocalDate, arrSecRaw)
                    lastArrTimeStr = normalizeTimeDisplay(arrSecRaw)
                    currentDayOffset = arrDayOffset
                    prevArrSecOfDay = arrSecRaw
                } else {
                    lastArrMillis = depMs
                    lastArrTimeStr = normalizeTimeDisplay(depSecRaw)
                    prevArrSecOfDay = depSecRaw
                }
            } else if (arrSecRaw != null) {
                if (prevArrSecOfDay != null && arrSecRaw < prevArrSecOfDay!!) {
                    currentDayOffset++
                }
                val arrLocalDate = tripDate.plusDays(currentDayOffset.toLong())
                lastArrMillis = toEpochMillis(arrLocalDate, arrSecRaw)
                lastArrTimeStr = normalizeTimeDisplay(arrSecRaw)
                prevArrSecOfDay = arrSecRaw
            }

            val legDurationMinutes = if (depSecRaw != null && arrSecRaw != null) {
                val diffSec = if (arrSecRaw >= depSecRaw) arrSecRaw - depSecRaw else (86_400 - depSecRaw + arrSecRaw)
                (diffSec / 60).takeIf { it > 0 }
            } else null

            val infoParts = ArrayList<String>()
            if (legKm > 0) infoParts.add("Km: $legKm")
            if (leg.travelClass.isNotBlank()) infoParts.add(leg.travelClass)
            if (leg.locomotive.isNotBlank()) infoParts.add(leg.locomotive)
            val legInfo = infoParts.joinToString(" • ")

            val subtitleParts = ArrayList<String>()
            if (legKm > 0) subtitleParts.add("$legKm km")
            if (leg.travelClass.isNotBlank()) subtitleParts.add(leg.travelClass)
            if (leg.locomotive.isNotBlank()) subtitleParts.add(leg.locomotive)
            val subtitleInfo = subtitleParts.joinToString(" • ")

            parsedLegs.add(
                ParsedTicketLeg(
                    from = leg.fromName,
                    to = leg.toName,
                    train = leg.trainCode,
                    info = legInfo
                )
            )
            frozenLegs.add(
                FrozenTicketLeg(
                    trainCode = leg.trainCode,
                    trainName = leg.trainName,
                    agencyName = leg.agencyName,
                    fromName = leg.fromName,
                    toName = leg.toName,
                    depTime = leg.depTime,
                    arrTime = leg.arrTime,
                    durationMinutes = legDurationMinutes,
                    subtitleInfo = subtitleInfo,
                    finalTerminal = leg.toName,
                    stops = leg.stops,
                    carrierId = leg.carrierId,
                    wheelchairAccessible = false
                )
            )
        }

        val origin = rawLegs.first().fromName
        val destination = rawLegs.last().toName
        if (origin.isBlank() || destination.isBlank()) return null

        val depTimeFallback = if (firstDepMillis == 0L) {
            firstDepMillis = tripDate.atStartOfDay(BRATISLAVA_ZONE).toInstant().toEpochMilli()
            lastArrMillis = firstDepMillis
            true
        } else false

        val validFromDisplay = if (!depTimeFallback && firstDepTimeStr.isNotBlank()) {
            formatDisplayDateTime(tripDate, firstDepTimeStr)
        } else {
            SlovakDateFormat.DATE_FMT.format(tripDate)
        }
        val validToDisplay = if (!depTimeFallback && lastArrMillis > 0L) {
            val arrDt = java.time.Instant.ofEpochMilli(lastArrMillis).atZone(BRATISLAVA_ZONE).toLocalDateTime()
            SlovakDateFormat.DATE_TIME_FMT.format(arrDt)
        } else ""

        val trainsSummary = rawLegs.mapNotNull { it.trainCode.takeIf { code -> code.isNotBlank() } }
            .distinct()
            .joinToString(", ")

        val explicitTitle = obj.optString("title").trim()
        val title = explicitTitle.ifBlank { "$origin → $destination" }

        val explicitId = obj.optString("id").trim()
        val docNumber = explicitId.ifBlank {
            buildDeterministicDocNumber(tripDate, trainsSummary, origin, destination)
        }

        val totalKm = legDistances.sum()
        val frozenRoute = FrozenTicketRouteSnapshot(
            feedVersion = CUSTOM_FEED_VERSION,
            frozenAtMillis = nowMs,
            estimatedKm = totalKm,
            legs = frozenLegs
        )

        return StoredTicket(
            id = UUID.randomUUID().toString(),
            title = title,
            matrixSize = 0,
            matrixBitsBase64 = "",
            addedAtMillis = nowMs,
            documentNumber = docNumber,
            origin = origin,
            destination = destination,
            validFromDisplay = validFromDisplay,
            validToDisplay = validToDisplay,
            departureEpochMillis = firstDepMillis,
            arrivalEpochMillis = if (lastArrMillis >= firstDepMillis) lastArrMillis else firstDepMillis,
            trainsSummary = trainsSummary,
            travelClass = travelClass,
            priceDisplay = priceDisplay,
            passengerName = passengerName,
            customerCardId = "",
            tariff = tariff,
            legs = parsedLegs,
            seatNote = seatNote,
            frozenRoute = frozenRoute,
            barcodeType = TicketBarcodeType.NONE,
            carrierId = carrierId,
            isSeatReservation = false
        )
    }

    private data class RawHistoricLeg(
        val trainCode: String,
        val trainName: String,
        val agencyName: String,
        val carrierId: String,
        val locomotive: String,
        val travelClass: String,
        val explicitDistanceKm: Int?,
        val stops: List<FrozenStopPoint>,
        val fromName: String,
        val toName: String,
        val depTime: String,
        val arrTime: String,
        val estimatedKmFromCoords: Int
    )

    private fun extractRawLegs(
        obj: JSONObject,
        defaultOrganizer: String,
        defaultCarrier: String,
        defaultLocomotive: String,
        defaultClass: String
    ): List<RawHistoricLeg> {
        val legsArr = obj.optJSONArray("legs")
        if (legsArr != null && legsArr.length() > 0) {
            return buildList(legsArr.length()) {
                for (i in 0 until legsArr.length()) {
                    val legObj = legsArr.optJSONObject(i) ?: continue
                    parseRawLeg(legObj, defaultOrganizer, defaultCarrier, defaultLocomotive, defaultClass)
                        ?.let { add(it) }
                }
            }
        }
        return listOfNotNull(
            parseRawLeg(obj, defaultOrganizer, defaultCarrier, defaultLocomotive, defaultClass)
        )
    }

    private fun parseRawLeg(
        obj: JSONObject,
        defaultOrganizer: String,
        defaultCarrier: String,
        defaultLocomotive: String,
        defaultClass: String
    ): RawHistoricLeg? {
        val stopsArr = obj.optJSONArray("stops") ?: return null
        val parsedStops = ArrayList<FrozenStopPoint>(stopsArr.length())
        for (i in 0 until stopsArr.length()) {
            val so = stopsArr.optJSONObject(i) ?: continue
            val name = so.optString("name").trim()
            if (name.isBlank()) continue
            val arr = so.optString("arr").trim().ifBlank { so.optString("arrivalTime").trim() }
            val dep = so.optString("dep").trim().ifBlank { so.optString("departureTime").trim() }
            val lat = optCoord(so, "lat")
            val lon = optCoord(so, "lon")
            parsedStops.add(
                FrozenStopPoint(
                    name = name,
                    arrivalTime = arr,
                    departureTime = dep,
                    lat = lat,
                    lon = lon,
                    isActiveSegment = true,
                    isBoardStop = false,
                    isAlightStop = false
                )
            )
        }
        if (parsedStops.size < 2) return null

        val normalizedStops = parsedStops.mapIndexed { idx, pt ->
            pt.copy(
                isBoardStop = idx == 0,
                isAlightStop = idx == parsedStops.lastIndex
            )
        }
        val first = normalizedStops.first()
        val last = normalizedStops.last()

        val trainCode = obj.optString("train").trim()
            .ifBlank { obj.optString("trainCode").trim() }
            .ifBlank { "Mimoriadny vlak" }
        val trainName = obj.optString("trainName").trim()
        val agencyName = obj.optString("organizer").trim()
            .ifBlank { defaultOrganizer }
            .ifBlank { "VVUŽ-ŽMSR" }
        val rawCarrier = obj.optString("carrier").trim().ifBlank { defaultCarrier }
        val carrierId = if (rawCarrier.isBlank()) "historic" else Carrier.fromId(rawCarrier).id
        val locomotive = obj.optString("locomotive").trim().ifBlank { defaultLocomotive }
        val travelClass = obj.optString("travelClass").trim().ifBlank { defaultClass }
        val explicitKm = optPositiveInt(obj, "distanceKm")

        val depTime = first.departureTime.ifBlank { first.arrivalTime }
        val arrTime = last.arrivalTime.ifBlank { last.departureTime }
        val coordKm = if (hasMissingCoordinates(normalizedStops)) 0 else estimateKmFromStops(normalizedStops)

        return RawHistoricLeg(
            trainCode = trainCode,
            trainName = trainName,
            agencyName = agencyName,
            carrierId = carrierId,
            locomotive = locomotive,
            travelClass = travelClass,
            explicitDistanceKm = explicitKm,
            stops = normalizedStops,
            fromName = first.name,
            toName = last.name,
            depTime = depTime,
            arrTime = arrTime,
            estimatedKmFromCoords = coordKm
        )
    }

    private fun resolveLegDistances(
        legs: List<RawHistoricLeg>,
        topLevelDistanceKm: Int?,
        totalHaversineKm: Int
    ): List<Int> {
        if (legs.all { (it.explicitDistanceKm ?: 0) > 0 }) {
            return legs.map { it.explicitDistanceKm ?: 0 }
        }
        if (legs.size == 1) {
            val singleKm = legs[0].explicitDistanceKm ?: topLevelDistanceKm ?: legs[0].estimatedKmFromCoords
            return listOf(singleKm.coerceAtLeast(0))
        }
        val explicitSum = legs.sumOf { it.explicitDistanceKm ?: 0 }
        if (topLevelDistanceKm != null && topLevelDistanceKm > 0 && explicitSum == 0) {
            if (totalHaversineKm > 0) {
                var assigned = 0
                return legs.mapIndexed { idx, leg ->
                    if (idx == legs.lastIndex) {
                        (topLevelDistanceKm - assigned).coerceAtLeast(0)
                    } else {
                        val share = ((leg.estimatedKmFromCoords.toDouble() / totalHaversineKm) * topLevelDistanceKm)
                            .roundToInt()
                            .coerceAtLeast(0)
                        assigned += share
                        share
                    }
                }
            }
            val perLeg = topLevelDistanceKm / legs.size
            val remainder = topLevelDistanceKm % legs.size
            return legs.mapIndexed { idx, _ -> perLeg + if (idx == 0) remainder else 0 }
        }
        return legs.map { leg -> leg.explicitDistanceKm ?: leg.estimatedKmFromCoords }
    }

    internal fun estimateKmFromStops(
        stops: List<FrozenStopPoint>,
        railGraph: RailTrackGraph? = null
    ): Int {
        var totalMeters = 0.0
        var prevLat = 0.0
        var prevLon = 0.0
        var hasPrev = false
        for (stop in stops) {
            if (stop.lat == 0.0 && stop.lon == 0.0) continue
            if (hasPrev) {
                val trackMeters = railGraph?.routeSegmentDistanceMeters(prevLat, prevLon, stop.lat, stop.lon)
                totalMeters += trackMeters ?: (haversineMeters(prevLat, prevLon, stop.lat, stop.lon) * 1.25)
            }
            prevLat = stop.lat
            prevLon = stop.lon
            hasPrev = true
        }
        if (totalMeters <= 0.0) return 0
        return (totalMeters / 1000.0).roundToInt().coerceAtLeast(1)
    }

    private fun buildDeterministicDocNumber(
        date: LocalDate,
        trainsSummary: String,
        origin: String,
        destination: String
    ): String {
        val cleanTrain = normalizeSk(trainsSummary).replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "vlak" }
        val cleanOrigin = normalizeSk(origin).replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val cleanDest = normalizeSk(destination).replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return "hist:$date:$cleanTrain:$cleanOrigin:$cleanDest"
    }

    private fun parseDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        ISO_DATE_REGEX.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val d = m.groupValues[3].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(y, mo, d) }.getOrNull()
        }
        SK_DATE_REGEX.matchEntire(trimmed)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val y = m.groupValues[3].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(y, mo, d) }.getOrNull()
        }
        return null
    }

    private fun parseTimeToSecOrNull(raw: String): Int? {
        val trimmed = raw.trim()
        val m = HHMM_REGEX.matchEntire(trimmed) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val s = m.groupValues[3].toIntOrNull() ?: 0
        if (h !in 0..23 || min !in 0..59 || s !in 0..59) return null
        return parseGtfsTimeToSec(trimmed)
    }

    private fun normalizeTimeDisplay(secOfDay: Int): String {
        val h = (secOfDay / 3600).coerceIn(0, 23)
        val m = ((secOfDay % 3600) / 60).coerceIn(0, 59)
        return "%02d:%02d".format(h, m)
    }

    private fun toEpochMillis(date: LocalDate, secOfDay: Int): Long {
        val time = LocalTime.ofSecondOfDay(secOfDay.coerceIn(0, 86_399).toLong())
        return LocalDateTime.of(date, time).atZone(BRATISLAVA_ZONE).toInstant().toEpochMilli()
    }

    private fun formatDisplayDateTime(date: LocalDate, timeStr: String): String {
        val sec = parseTimeToSecOrNull(timeStr) ?: return SlovakDateFormat.DATE_FMT.format(date)
        val dt = LocalDateTime.of(date, LocalTime.ofSecondOfDay(sec.toLong()))
        return SlovakDateFormat.DATE_TIME_FMT.format(dt)
    }

    private fun optPositiveInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optDouble(key, Double.NaN)
        if (v.isNaN() || v <= 0.0) return null
        return v.roundToInt()
    }

    private fun optCoord(obj: JSONObject, key: String): Double {
        if (!obj.has(key) || obj.isNull(key)) return 0.0
        val v = obj.optDouble(key, 0.0)
        return if (v.isFinite()) v else 0.0
    }

    private fun stripBom(s: String): String =
        if (s.startsWith('\uFEFF')) s.substring(1) else s

    /**
     * Converts a historic [Journey] found in the offline GTFS router into a barcode-free
     * [StoredTicket] with a frozen route snapshot so it can be stored in Tickets and counted in
     * Rail Stats / Wrapped (while respecting each carrier's `excludesFromCo2` flag).
     */
    fun fromHistoricJourney(
        journey: Journey,
        nowMs: Long = System.currentTimeMillis(),
        priceDisplay: String = "",
        tariff: String = ""
    ): StoredTicket {
        val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
        val firstLeg = trainLegs.first()
        val lastLeg = trainLegs.last()
        val date = journey.date

        val frozenLegs = ArrayList<FrozenTicketLeg>(trainLegs.size)
        val parsedLegs = ArrayList<ParsedTicketLeg>(trainLegs.size)
        var totalKm = 0

        for (leg in trainLegs) {
            val carrier = Carrier.detect(leg.trip.route, leg.trip.shortName, leg.trip.headsign)
            val trainCode = leg.trip.route.shortName.ifBlank { leg.trip.shortName }.trim()
            val trainName = leg.trip.route.longName.trim()
            val depTimeStr = formatGtfsTime(leg.depSec)
            val arrTimeStr = formatGtfsTime(leg.arrSec)
            val durMin = ((leg.arrSec - leg.depSec) / 60).coerceAtLeast(1)

            val stops = ArrayList<FrozenStopPoint>(leg.intermediateStops.size + 1)
            stops.add(
                FrozenStopPoint(
                    name = leg.fromStop.name,
                    arrivalTime = "",
                    departureTime = depTimeStr,
                    lat = leg.fromStop.lat,
                    lon = leg.fromStop.lon,
                    isActiveSegment = true,
                    isBoardStop = true,
                    isAlightStop = false
                )
            )
            leg.intermediateStops.forEachIndexed { idx, ist ->
                val isLast = idx == leg.intermediateStops.lastIndex
                stops.add(
                    FrozenStopPoint(
                        name = ist.stop.name,
                        arrivalTime = formatGtfsTime(ist.arrivalSec),
                        departureTime = if (isLast) "" else formatGtfsTime(ist.departureSec),
                        lat = ist.stop.lat,
                        lon = ist.stop.lon,
                        isActiveSegment = true,
                        isBoardStop = false,
                        isAlightStop = isLast
                    )
                )
            }
            val legKm = estimateKmFromStops(stops)
            totalKm += legKm
            val kmInfo = if (legKm > 0) "Km: $legKm" else ""
            frozenLegs.add(
                FrozenTicketLeg(
                    trainCode = trainCode,
                    trainName = trainName,
                    agencyName = leg.trip.route.agencyName.ifBlank { carrier.shortLabel },
                    fromName = leg.fromStop.name,
                    toName = leg.toStop.name,
                    depTime = depTimeStr,
                    arrTime = arrTimeStr,
                    durationMinutes = durMin,
                    subtitleInfo = if (legKm > 0) "$legKm km" else "",
                    finalTerminal = leg.trip.headsign.ifBlank { leg.toStop.name },
                    stops = stops,
                    carrierId = carrier.id,
                    wheelchairAccessible = leg.trip.wheelchairAccessible
                )
            )
            parsedLegs.add(
                ParsedTicketLeg(
                    from = leg.fromStop.name,
                    to = leg.toStop.name,
                    train = trainCode,
                    info = kmInfo
                )
            )
        }

        val primaryCarrier = Carrier.detect(firstLeg.trip.route, firstLeg.trip.shortName, firstLeg.trip.headsign)
        val trainsSummary = trainLegs.joinToString(" • ") {
            it.trip.route.shortName.ifBlank { it.trip.shortName }.trim()
        }
        val firstDepTime = formatGtfsTime(firstLeg.depSec)
        val lastArrTime = formatGtfsTime(lastLeg.arrSec)
        val depEpoch = toEpochMillis(date.plusDays((firstLeg.depSec / 86_400).toLong()), firstLeg.depSec % 86_400)
        val arrEpoch = toEpochMillis(date.plusDays((lastLeg.arrSec / 86_400).toLong()), lastLeg.arrSec % 86_400)
        val docSlug = trainsSummary.replace(Regex("""[^A-Za-z0-9]+"""), "-").trim('-').take(24)
        val depStamp = firstDepTime.replace(":", "").ifBlank { "0000" }

        return StoredTicket(
            id = UUID.randomUUID().toString(),
            title = "${firstLeg.fromStop.name} → ${lastLeg.toStop.name}",
            matrixSize = 0,
            matrixBitsBase64 = "",
            addedAtMillis = nowMs,
            documentNumber = "HIST-$date-$depStamp-$docSlug",
            origin = firstLeg.fromStop.name,
            destination = lastLeg.toStop.name,
            validFromDisplay = formatDisplayDateTime(date.plusDays((firstLeg.depSec / 86_400).toLong()), firstDepTime),
            validToDisplay = formatDisplayDateTime(date.plusDays((lastLeg.arrSec / 86_400).toLong()), lastArrTime),
            departureEpochMillis = depEpoch,
            arrivalEpochMillis = arrEpoch,
            trainsSummary = trainsSummary,
            travelClass = "",
            priceDisplay = priceDisplay.trim(),
            passengerName = "",
            customerCardId = "",
            tariff = tariff.trim().ifBlank { "Mimoriadny historický vlak" },
            legs = parsedLegs,
            seatNote = "",
            frozenRoute = FrozenTicketRouteSnapshot(
                feedVersion = CUSTOM_FEED_VERSION,
                frozenAtMillis = nowMs,
                estimatedKm = totalKm,
                legs = frozenLegs
            ),
            barcodeType = TicketBarcodeType.NONE,
            carrierId = primaryCarrier.id,
            isSeatReservation = false
        )
    }
}
