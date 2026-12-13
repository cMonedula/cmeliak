package sk.cmeliak.app.tickets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.gtfs.parseGtfsTimeToSec
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryLegModel
import sk.cmeliak.app.ui.ItineraryModel
import sk.cmeliak.app.ui.ItineraryStopPoint
import java.time.ZoneId

data class LegRouteOverride(
    val legIndex: Int,
    val enabled: Boolean = true,
    val customBoardStopName: String? = null,
    val customAlightStopName: String? = null,
    val replacementTrainCode: String? = null,
    val replacementTrainName: String? = null,
    val replacementAgencyName: String? = null,
    val replacementFromName: String? = null,
    val replacementToName: String? = null,
    val replacementDepTime: String? = null,
    val replacementArrTime: String? = null
)

data class TripRouteOverride(
    val routeKey: String,
    val legOverrides: List<LegRouteOverride>
) {
    fun hasAnyCustomizations(): Boolean = legOverrides.any {
        !it.enabled ||
            it.customBoardStopName != null ||
            it.customAlightStopName != null ||
            it.replacementTrainCode != null
    }
}

data class TicketOverlapInfo(
    val reason: String
)

/**
 * Stores user-defined route adjustments (shortened stop ranges, disabled overlapping legs,
 * or replacement trains) purely for the in-app itinerary and Now Bar notification.
 * Original StoredTicket records and Aztec codes are NEVER modified.
 */
class RouteOverrideStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(routeKey: String): TripRouteOverride? {
        val raw = prefs.getString("ov_$routeKey", null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            val list = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        LegRouteOverride(
                            legIndex = o.getInt("legIndex"),
                            enabled = o.optBoolean("enabled", true),
                            customBoardStopName = o.optString("board").takeIf { it.isNotBlank() },
                            customAlightStopName = o.optString("alight").takeIf { it.isNotBlank() },
                            replacementTrainCode = o.optString("repCode").takeIf { it.isNotBlank() },
                            replacementTrainName = o.optString("repName").takeIf { it.isNotBlank() },
                            replacementAgencyName = o.optString("repAgency").takeIf { it.isNotBlank() },
                            replacementFromName = o.optString("repFrom").takeIf { it.isNotBlank() },
                            replacementToName = o.optString("repTo").takeIf { it.isNotBlank() },
                            replacementDepTime = o.optString("repDep").takeIf { it.isNotBlank() },
                            replacementArrTime = o.optString("repArr").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
            TripRouteOverride(routeKey, list)
        }.getOrNull()
    }

    fun save(override: TripRouteOverride) {
        if (!override.hasAnyCustomizations()) {
            clear(override.routeKey)
            return
        }
        val arr = JSONArray()
        for (o in override.legOverrides) {
            arr.put(
                JSONObject().apply {
                    put("legIndex", o.legIndex)
                    put("enabled", o.enabled)
                    o.customBoardStopName?.let { put("board", it) }
                    o.customAlightStopName?.let { put("alight", it) }
                    o.replacementTrainCode?.let { put("repCode", it) }
                    o.replacementTrainName?.let { put("repName", it) }
                    o.replacementAgencyName?.let { put("repAgency", it) }
                    o.replacementFromName?.let { put("repFrom", it) }
                    o.replacementToName?.let { put("repTo", it) }
                    o.replacementDepTime?.let { put("repDep", it) }
                    o.replacementArrTime?.let { put("repArr", it) }
                }
            )
        }
        prefs.edit().putString("ov_${override.routeKey}", arr.toString()).apply()
    }

    fun clear(routeKey: String) {
        prefs.edit().remove("ov_$routeKey").apply()
    }

    companion object {
        private const val PREFS_NAME = "cmeliak_route_overrides"

        fun routeKeyForTickets(tickets: List<StoredTicket>): String {
            return tickets.map { it.id }.sorted().joinToString("|")
        }
    }
}

object RouteOverrideEngine {

    /**
     * Detects whether merged tickets have overlapping stops, duplicate segments, or overlapping
     * travel time windows so we can prompt the user to choose which stops/legs apply.
     */
    fun detectOverlap(
        tickets: List<StoredTicket>,
        graph: GtfsGraph?,
        context: Context? = null
    ): TicketOverlapInfo? {
        if (tickets.size < 2) return null
        val model = ItineraryBuilder.fromTickets(tickets, graph)
        val legs = model.legs
        if (legs.size < 2) return null

        // 1. Check stop overlap (2+ shared active stops between any pair of legs)
        for (i in 0 until legs.size) {
            val stopsA = legs[i].allStops.filter { it.isActiveSegment }.map { normalizeSk(it.name) }.toSet()
            for (j in i + 1 until legs.size) {
                val gapMin: Int? = if (legs[i].arrTime.contains(':') && legs[j].depTime.contains(':')) {
                    val arrSec = parseGtfsTimeToSec(legs[i].arrTime)
                    val depSec = parseGtfsTimeToSec(legs[j].depTime)
                    if (depSec >= arrSec) (depSec - arrSec) / 60 else null
                } else {
                    null
                }
                val isBreakGap = gapMin != null && gapMin >= ItineraryBuilder.BREAK_THRESHOLD_MINUTES
                val isNonOverlappingReturn = ItineraryBuilder.isReturnLegPair(legs[i], legs[j]) &&
                    (gapMin != null || (!legs[i].arrTime.contains(':') && !legs[j].depTime.contains(':')))
                if (isBreakGap || isNonOverlappingReturn) {
                    continue
                }

                val stopsB = legs[j].allStops.filter { it.isActiveSegment }.map { normalizeSk(it.name) }.toSet()
                val shared = stopsA.intersect(stopsB)
                if (shared.size >= 2) {
                    val sample = legs[i].allStops.filter { it.isActiveSegment && normalizeSk(it.name) in shared }
                        .map { it.name }
                        .take(2)
                        .joinToString(" – ")
                    return TicketOverlapInfo(
                        reason = context?.getString(
                            R.string.override_overlap_legs,
                            legs[i].trainCode,
                            legs[j].trainCode,
                            sample
                        ) ?: "Spoje ${legs[i].trainCode} a ${legs[j].trainCode} sa prekrývajú na úseku ($sample)."
                    )
                }
                if (normalizeSk(legs[i].fromName) == normalizeSk(legs[j].fromName) &&
                    normalizeSk(legs[i].toName) == normalizeSk(legs[j].toName)
                ) {
                    return TicketOverlapInfo(
                        reason = context?.getString(
                            R.string.override_overlap_duplicate_route,
                            legs[i].fromName,
                            legs[i].toName
                        ) ?: "Lístky obsahujú rovnakú trasu ${legs[i].fromName} → ${legs[i].toName}."
                    )
                }
            }
        }

        // 2. Check time overlap between consecutive legs (previous arrives after next departs)
        for (i in 0 until legs.lastIndex) {
            val a = legs[i]
            val b = legs[i + 1]
            if (a.arrTime.contains(':') && b.depTime.contains(':')) {
                val arrSec = parseGtfsTimeToSec(a.arrTime)
                val depSec = parseGtfsTimeToSec(b.depTime)
                if (arrSec > depSec && (arrSec - depSec) < 12 * 3600) {
                    return TicketOverlapInfo(
                        reason = context?.getString(
                            R.string.override_overlap_time,
                            a.trainCode,
                            a.arrTime,
                            b.trainCode,
                            b.depTime
                        ) ?: "Čas príchodu ${a.trainCode} (${a.arrTime}) sa prekrýva s odchodom ${b.trainCode} (${b.depTime})."
                    )
                }
            }
        }

        return null
    }

    /**
     * Applies user route customizations (disabled legs, shortened stop ranges, or replacement trains)
     * to a base ItineraryModel, recomputing transfer layovers, summary times, and destination metadata.
     */
    fun applyOverrides(
        baseModel: ItineraryModel,
        override: TripRouteOverride?,
        graph: GtfsGraph?,
        context: Context? = null
    ): ItineraryModel {
        if (override == null || !override.hasAnyCustomizations()) return baseModel
        val byIndex = override.legOverrides.associateBy { it.legIndex }

        val updatedLegs = ArrayList<ItineraryLegModel>()
        baseModel.legs.forEachIndexed { idx, baseLeg ->
            val ov = byIndex[idx]
            if (ov != null && !ov.enabled) return@forEachIndexed

            // 1. Replacement train (if user swapped this leg for another GTFS train)
            var leg = if (ov?.replacementTrainCode != null) {
                buildReplacementLeg(baseLeg, ov, graph, context)
            } else {
                baseLeg
            }

            // 2. Shortened / custom board & alight stops
            if (ov != null && (ov.customBoardStopName != null || ov.customAlightStopName != null) && leg.allStops.size >= 2) {
                leg = applyStopSpan(leg, ov.customBoardStopName, ov.customAlightStopName)
            }

            updatedLegs.add(leg)
        }

        if (updatedLegs.isEmpty()) return baseModel

        // Recompute layover minutes between remaining legs
        val finalLegs = updatedLegs.mapIndexed { idx, leg ->
            val wait = if (idx < updatedLegs.lastIndex) {
                ItineraryBuilder.computeTransferWaitMinutes(leg.arrTime, updatedLegs[idx + 1].depTime)
            } else null
            leg.copy(transferWaitMinutesAfter = wait)
        }

        val firstLeg = finalLegs.first()
        val lastLeg = finalLegs.last()
        val transfers = (finalLegs.size - 1).coerceAtLeast(0)
        val zone = ZoneId.of("Europe/Bratislava")
        val dayStartMs = baseModel.tripDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val depMs = if (firstLeg.depTime.contains(':')) {
            dayStartMs + parseGtfsTimeToSec(firstLeg.depTime) * 1000L
        } else baseModel.departureEpochMs
        val arrMs = if (lastLeg.arrTime.contains(':')) {
            dayStartMs + parseGtfsTimeToSec(lastLeg.arrTime) * 1000L
        } else baseModel.arrivalEpochMs
        val lastStop = lastLeg.allStops.lastOrNull { it.isAlightStop } ?: lastLeg.allStops.lastOrNull()
        val arrHour = if (lastLeg.arrTime.contains(':')) {
            (parseGtfsTimeToSec(lastLeg.arrTime) / 3600).coerceIn(0, 23)
        } else baseModel.arrivalHour

        val summaryLeft = if (transfers == 0) {
            context?.getString(R.string.override_summary_direct) ?: "Upravená trasa • priamy"
        } else {
            val tStr = context?.resources?.getQuantityString(R.plurals.common_transfer_count, transfers, transfers)
                ?: "$transfers× prestup"
            context?.getString(R.string.override_summary_transfers, tStr) ?: "Upravená trasa • $tStr"
        }
        return baseModel.copy(
            routeTitle = "${firstLeg.fromName} – ${lastLeg.toName}",
            summaryLeft = summaryLeft,
            summaryRight = if (firstLeg.depTime.isNotBlank() && lastLeg.arrTime.isNotBlank()) {
                "${firstLeg.depTime} → ${lastLeg.arrTime}"
            } else firstLeg.depTime,
            legs = finalLegs,
            departureEpochMs = depMs,
            arrivalEpochMs = arrMs,
            destLat = lastStop?.lat ?: baseModel.destLat,
            destLon = lastStop?.lon ?: baseModel.destLon,
            destName = lastLeg.toName,
            arrivalHour = arrHour
        )
    }

    private fun buildReplacementLeg(
        baseLeg: ItineraryLegModel,
        ov: LegRouteOverride,
        graph: GtfsGraph?,
        context: Context? = null
    ): ItineraryLegModel {
        val code = ov.replacementTrainCode ?: return baseLeg
        val fromName = ov.replacementFromName ?: baseLeg.fromName
        val toName = ov.replacementToName ?: baseLeg.toName
        val matchedTrip = graph?.matchTicketLegToTrip(code, fromName, toName)
        val fullStops = matchedTrip?.let { graph.getFullStopsForTrip(it.index) }.orEmpty()
        val boardIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, fromName, preferLast = false)
        val alightIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, toName, preferLast = true)

        if (fullStops.isNotEmpty() && boardIdx >= 0 && alightIdx > boardIdx) {
            val stopPoints = fullStops.mapIndexed { i, st ->
                ItineraryStopPoint(
                    name = st.stop.name,
                    arrivalTime = formatGtfsTime(st.arrivalSec),
                    departureTime = formatGtfsTime(st.departureSec),
                    lat = st.stop.lat,
                    lon = st.stop.lon,
                    isActiveSegment = i in boardIdx..alightIdx,
                    isBoardStop = i == boardIdx,
                    isAlightStop = i == alightIdx
                )
            }
            val depSec = fullStops[boardIdx].departureSec
            val arrSec = fullStops[alightIdx].arrivalSec
            val durMin = ((arrSec - depSec) / 60).takeIf { it > 0 }
            val carrier = Carrier.detect(matchedTrip?.route, code, fullStops.last().stop.name)
            return baseLeg.copy(
                trainCode = matchedTrip?.route?.shortName?.ifBlank { code } ?: code,
                trainName = matchedTrip?.route?.longName ?: ov.replacementTrainName.orEmpty(),
                agencyName = matchedTrip?.route?.agencyName ?: ov.replacementAgencyName ?: baseLeg.agencyName,
                fromName = fullStops[boardIdx].stop.name,
                toName = fullStops[alightIdx].stop.name,
                depTime = formatGtfsTime(depSec),
                arrTime = formatGtfsTime(arrSec),
                durationMinutes = durMin,
                subtitleInfo = context?.getString(R.string.override_replacement_subtitle)
                    ?: "Náhradný spoj (lístok nezmenený)",
                finalTerminal = fullStops.last().stop.name,
                allStops = stopPoints,
                carrier = carrier
            )
        }

        val dep = ov.replacementDepTime ?: baseLeg.depTime
        val arr = ov.replacementArrTime ?: baseLeg.arrTime
        val dur = if (dep.contains(':') && arr.contains(':')) {
            ((parseGtfsTimeToSec(arr) - parseGtfsTimeToSec(dep)) / 60).takeIf { it > 0 }
        } else baseLeg.durationMinutes
        val carrier = Carrier.detect(agencyName = ov.replacementAgencyName.orEmpty(), trainCode = code)
        return baseLeg.copy(
            trainCode = code,
            trainName = ov.replacementTrainName.orEmpty(),
            agencyName = ov.replacementAgencyName ?: baseLeg.agencyName,
            fromName = fromName,
            toName = toName,
            depTime = dep,
            arrTime = arr,
            durationMinutes = dur,
            subtitleInfo = "Náhradný spoj (lístok nezmenený)",
            carrier = carrier
        )
    }

    private fun applyStopSpan(
        leg: ItineraryLegModel,
        customBoardName: String?,
        customAlightName: String?
    ): ItineraryLegModel {
        val curBoard = leg.allStops.indexOfFirst { it.isBoardStop }.coerceAtLeast(0)
        val curAlight = leg.allStops.indexOfLast { it.isAlightStop }.let { if (it > curBoard) it else leg.allStops.lastIndex }

        val targetBoard = if (customBoardName != null) {
            leg.allStops.indexOfFirst { normalizeSk(it.name) == normalizeSk(customBoardName) }.takeIf { it >= 0 } ?: curBoard
        } else curBoard
        val targetAlight = if (customAlightName != null) {
            leg.allStops.indexOfLast { normalizeSk(it.name) == normalizeSk(customAlightName) }.takeIf { it >= 0 } ?: curAlight
        } else curAlight

        if (targetBoard >= targetAlight) return leg

        val newStops = leg.allStops.mapIndexed { idx, st ->
            st.copy(
                isActiveSegment = idx in targetBoard..targetAlight,
                isBoardStop = idx == targetBoard,
                isAlightStop = idx == targetAlight
            )
        }
        val bStop = newStops[targetBoard]
        val aStop = newStops[targetAlight]
        val depStr = bStop.departureTime.ifBlank { bStop.arrivalTime }
        val arrStr = aStop.arrivalTime.ifBlank { aStop.departureTime }
        val dur = if (depStr.contains(':') && arrStr.contains(':')) {
            ((parseGtfsTimeToSec(arrStr) - parseGtfsTimeToSec(depStr)) / 60).takeIf { it > 0 }
        } else leg.durationMinutes

        return leg.copy(
            fromName = bStop.name,
            toName = aStop.name,
            depTime = depStr.ifBlank { leg.depTime },
            arrTime = arrStr.ifBlank { leg.arrTime },
            durationMinutes = dur,
            allStops = newStops
        )
    }

    fun buildCompactPreview(model: ItineraryModel): CompactRoutePreview? {
        if (model.legs.isEmpty()) return null
        val firstLeg = model.legs.first()
        val lastLeg = model.legs.last()
        val datePart = SlovakDateFormat.formatDate(model.tripDate)
        val firstDep = firstLeg.depTime.trim()
        val firstDepartureDisplay = if (firstDep.isNotEmpty()) "$datePart $firstDep" else datePart
        val legs = model.legs.mapIndexed { idx, leg ->
            val isBreak = idx < model.legs.lastIndex &&
                ItineraryBuilder.isBreakBetweenLegs(leg, model.legs[idx + 1], leg.transferWaitMinutesAfter)
            CompactRouteLeg(
                fromName = leg.fromName,
                toName = leg.toName,
                depTime = leg.depTime,
                trainCode = leg.trainCode,
                waitMinutesAfter = leg.transferWaitMinutesAfter,
                isBreakAfter = isBreak
            )
        }
        val viaHubs = model.legs.dropLast(1)
            .mapNotNull { it.toName.trim().takeIf { s -> s.isNotEmpty() } }
            .distinct()
        return CompactRoutePreview(
            origin = firstLeg.fromName,
            destination = lastLeg.toName,
            departureEpochMillis = model.departureEpochMs,
            arrivalEpochMillis = model.arrivalEpochMs,
            firstDepartureDisplay = firstDepartureDisplay,
            legs = legs,
            viaHubs = viaHubs
        )
    }
}
