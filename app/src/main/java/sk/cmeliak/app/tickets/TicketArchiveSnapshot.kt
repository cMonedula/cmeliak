package sk.cmeliak.app.tickets

import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.haversineMeters
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryLegModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.round
import kotlin.math.roundToInt

data class FrozenStopPoint(
    val name: String,
    val arrivalTime: String,
    val departureTime: String,
    val lat: Double,
    val lon: Double,
    val isActiveSegment: Boolean,
    val isBoardStop: Boolean,
    val isAlightStop: Boolean,
    val isBorderPoint: Boolean = false,
    val isForeignContinuation: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("arr", arrivalTime)
        put("dep", departureTime)
        put("lat", roundCoord(lat))
        put("lon", roundCoord(lon))
        put("active", isActiveSegment)
        put("board", isBoardStop)
        put("alight", isAlightStop)
        if (isBorderPoint) put("border", true)
        if (isForeignContinuation) put("foreignCont", true)
    }

    companion object {
        private fun roundCoord(v: Double): Double = round(v * 100_000.0) / 100_000.0

        fun fromJson(o: JSONObject?): FrozenStopPoint? {
            if (o == null) return null
            val name = o.optString("name", "")
            if (name.isBlank()) return null
            return FrozenStopPoint(
                name = name,
                arrivalTime = o.optString("arr", ""),
                departureTime = o.optString("dep", ""),
                lat = o.optDouble("lat", 0.0),
                lon = o.optDouble("lon", 0.0),
                isActiveSegment = o.optBoolean("active", false),
                isBoardStop = o.optBoolean("board", false),
                isAlightStop = o.optBoolean("alight", false),
                isBorderPoint = o.optBoolean("border", false),
                isForeignContinuation = o.optBoolean("foreignCont", false)
            )
        }
    }
}

data class FrozenTicketLeg(
    val trainCode: String,
    val trainName: String,
    val agencyName: String,
    val fromName: String,
    val toName: String,
    val depTime: String,
    val arrTime: String,
    val durationMinutes: Int?,
    val subtitleInfo: String,
    val finalTerminal: String,
    val stops: List<FrozenStopPoint>,
    val carrierId: String = "zssk",
    val wheelchairAccessible: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trainCode", trainCode)
        put("trainName", trainName)
        put("agencyName", agencyName)
        put("fromName", fromName)
        put("toName", toName)
        put("depTime", depTime)
        put("arrTime", arrTime)
        durationMinutes?.let { put("durationMinutes", it) }
        put("subtitleInfo", subtitleInfo)
        put("finalTerminal", finalTerminal)
        put("carrierId", carrierId)
        put("wheelchairAccessible", wheelchairAccessible)
        val stopsArr = JSONArray()
        stops.forEach { stopsArr.put(it.toJson()) }
        put("stops", stopsArr)
    }

    companion object {
        fun fromJson(o: JSONObject?): FrozenTicketLeg? {
            if (o == null) return null
            val stopsArr = o.optJSONArray("stops") ?: JSONArray()
            val stops = buildList(stopsArr.length()) {
                for (i in 0 until stopsArr.length()) {
                    FrozenStopPoint.fromJson(stopsArr.optJSONObject(i))?.let { add(it) }
                }
            }
            val dur = if (o.has("durationMinutes") && !o.isNull("durationMinutes")) {
                o.optInt("durationMinutes")
            } else null
            return FrozenTicketLeg(
                trainCode = o.optString("trainCode", ""),
                trainName = o.optString("trainName", ""),
                agencyName = o.optString("agencyName", "ZSSK"),
                fromName = o.optString("fromName", ""),
                toName = o.optString("toName", ""),
                depTime = o.optString("depTime", ""),
                arrTime = o.optString("arrTime", ""),
                durationMinutes = dur,
                subtitleInfo = o.optString("subtitleInfo", ""),
                finalTerminal = o.optString("finalTerminal", ""),
                stops = stops,
                carrierId = o.optString("carrierId", "zssk").ifBlank { "zssk" },
                wheelchairAccessible = o.optBoolean("wheelchairAccessible", false)
            )
        }
    }
}

data class FrozenTicketRouteSnapshot(
    val feedVersion: String = "",
    val frozenAtMillis: Long = 0L,
    val estimatedKm: Int = 0,
    val legs: List<FrozenTicketLeg> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("feedVersion", feedVersion)
        put("frozenAtMillis", frozenAtMillis)
        put("estimatedKm", estimatedKm)
        val legsArr = JSONArray()
        legs.forEach { legsArr.put(it.toJson()) }
        put("legs", legsArr)
    }

    companion object {
        fun fromJson(o: JSONObject?): FrozenTicketRouteSnapshot? {
            if (o == null) return null
            val legsArr = o.optJSONArray("legs") ?: JSONArray()
            val legs = buildList(legsArr.length()) {
                for (i in 0 until legsArr.length()) {
                    FrozenTicketLeg.fromJson(legsArr.optJSONObject(i))?.let { add(it) }
                }
            }
            val km = o.optInt("estimatedKm", 0)
            if (legs.isEmpty() && km <= 0) return null
            return FrozenTicketRouteSnapshot(
                feedVersion = o.optString("feedVersion", ""),
                frozenAtMillis = o.optLong("frozenAtMillis", 0L),
                estimatedKm = km,
                legs = legs
            )
        }
    }
}

object TicketArchiveSnapshotBuilder {
    private val BRATISLAVA_ZONE = ZoneId.of("Europe/Bratislava")
    private val KM_REGEX = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)

    fun ticketTravelDate(
        ticket: StoredTicket,
        zone: ZoneId = BRATISLAVA_ZONE
    ): LocalDate? {
        if (ticket.departureEpochMillis <= 0L) return null
        return Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(zone).toLocalDate()
    }

    /**
     * Returns `true` when [ticket] should have its resolved GTFS route captured or refreshed
     * against [graph]. Expired tickets that already have a frozen snapshot NEVER return `true`.
     */
    fun shouldFreezeWithGraph(
        ticket: StoredTicket,
        graph: GtfsGraph,
        nowMs: Long = System.currentTimeMillis(),
        forceUnfrozen: Boolean = false
    ): Boolean {
        val existing = ticket.frozenRoute
        if (existing?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION) return false
        val ticketDate = ticketTravelDate(ticket)
        val expired = ticket.isExpired(nowMs)
        if (existing != null && existing.legs.isNotEmpty()) {
            if (expired) return false
            if (ItineraryBuilder.hasInvalidDomesticBorderFlags(existing, graph) ||
                ItineraryBuilder.hasStaleSplitTicketLegs(ticket, existing) ||
                ItineraryBuilder.hasStalePartialValidToArrival(ticket, existing)
            ) return true
            return ticketDate != null &&
                graph.coversDate(ticketDate) &&
                graph.feedVersion.isNotBlank() &&
                graph.feedVersion != existing.feedVersion
        }
        return forceUnfrozen || expired || ticketDate == null || graph.coversDate(ticketDate)
    }

    fun captureSnapshot(
        ticket: StoredTicket,
        graph: GtfsGraph,
        nowMs: Long = System.currentTimeMillis()
    ): FrozenTicketRouteSnapshot? {
        val resolvedLegs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        val estimatedKm = computeEstimatedKm(ticket, graph, resolvedLegs)

        val frozenLegs = resolvedLegs.map { leg ->
            FrozenTicketLeg(
                trainCode = leg.trainCode,
                trainName = leg.trainName,
                agencyName = leg.agencyName,
                fromName = leg.fromName,
                toName = leg.toName,
                depTime = leg.depTime,
                arrTime = leg.arrTime,
                durationMinutes = leg.durationMinutes,
                subtitleInfo = leg.subtitleInfo,
                finalTerminal = leg.finalTerminal,
                stops = leg.allStops.map { pt ->
                    FrozenStopPoint(
                        name = pt.name,
                        arrivalTime = pt.arrivalTime,
                        departureTime = pt.departureTime,
                        lat = pt.lat,
                        lon = pt.lon,
                        isActiveSegment = pt.isActiveSegment,
                        isBoardStop = pt.isBoardStop,
                        isAlightStop = pt.isAlightStop,
                        isBorderPoint = pt.isBorderPoint,
                        isForeignContinuation = pt.isForeignContinuation
                    )
                },
                carrierId = leg.carrier.id,
                wheelchairAccessible = leg.wheelchairAccessible
            )
        }

        val hasUsableStops = frozenLegs.any { leg -> leg.stops.size >= 2 }
        if (!hasUsableStops && estimatedKm <= 0) return null

        return FrozenTicketRouteSnapshot(
            feedVersion = graph.feedVersion,
            frozenAtMillis = nowMs,
            estimatedKm = estimatedKm,
            legs = frozenLegs
        )
    }

    private fun computeEstimatedKm(
        ticket: StoredTicket,
        graph: GtfsGraph,
        resolvedLegs: List<ItineraryLegModel>
    ): Int {
        var ticketKm = 0
        for (leg in ticket.legs) {
            val km = KM_REGEX.find(leg.info)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (km != null) ticketKm += km
        }
        if (ticketKm > 0) return ticketKm

        if (ticket.origin.isNotBlank() && ticket.destination.isNotBlank()) {
            val a = graph.findBestStop(ticket.origin)
            val b = graph.findBestStop(ticket.destination)
            if (a != null && b != null) {
                return ((haversineMeters(a.lat, a.lon, b.lat, b.lon) / 1000.0) * 1.25).roundToInt()
            }
        }

        var legGeoKm = 0
        for (leg in resolvedLegs) {
            val activePts = leg.allStops.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
            if (activePts.size >= 2) {
                val firstPt = activePts.first()
                val lastPt = activePts.last()
                legGeoKm += ((haversineMeters(firstPt.lat, firstPt.lon, lastPt.lat, lastPt.lon) / 1000.0) * 1.25).roundToInt()
            }
        }
        return legGeoKm
    }
}
