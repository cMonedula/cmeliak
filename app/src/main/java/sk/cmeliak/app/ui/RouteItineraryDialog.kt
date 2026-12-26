package sk.cmeliak.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.RectF
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.provider.CalendarContract
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.tickets.FrozenStopPoint
import sk.cmeliak.app.tickets.FrozenTicketRouteSnapshot
import sk.cmeliak.app.tickets.HistoricTrainJsonParser
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketArchiveSnapshotBuilder
import sk.cmeliak.app.trip.CalendarAppOption
import sk.cmeliak.app.trip.CalendarExporter
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.DisruptionTimelineAnalyzer
import sk.cmeliak.app.trip.ItineraryShareFormat
import sk.cmeliak.app.trip.ItineraryShareFormatter
import sk.cmeliak.app.trip.ItineraryShareStrings
import sk.cmeliak.app.trip.ScheduledTripAlarm
import sk.cmeliak.app.trip.StationNavigationHelper
import sk.cmeliak.app.trip.StopSegmentDisruptionKind
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.trip.TripAlarmKind
import sk.cmeliak.app.trip.TripAlarmLogic
import sk.cmeliak.app.trip.TripAlarmReceiver
import sk.cmeliak.app.trip.TripAlarmStore
import sk.cmeliak.app.trip.formatDisruptionBodyForDisplay
import sk.cmeliak.app.trip.formatPlannedClosureWindow
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiBlurTier
import sk.cmeliak.app.ui.theme.OneUiCheckbox
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiColorTokens
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiGlassCapsuleButton
import sk.cmeliak.app.ui.theme.OneUiGlassIconButton
import sk.cmeliak.app.ui.theme.OneUiGlassTokens
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiProgressiveEdgeBlur
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.oneUiGlass
import sk.cmeliak.app.ui.theme.oneUiRecoilScale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min

data class ItineraryStopPoint(
    val name: String,
    val arrivalTime: String,
    val departureTime: String,
    val lat: Double,
    val lon: Double,
    val isActiveSegment: Boolean,
    val isBoardStop: Boolean,
    val isAlightStop: Boolean,
    val isBorderPoint: Boolean = false,
    val isForeignContinuation: Boolean = false,
    val isSlovakStop: Boolean? = null
)

internal fun classifyItineraryStopSlovak(stop: ItineraryStopPoint): Boolean? {
    stop.isSlovakStop?.let { return it }
    if (stop.isForeignContinuation) return false
    if (StationNameMatcher.inferForeignCountry(stop.name, Carrier.ZSSK) != null) return false
    if (stop.lat != 0.0 && stop.lon != 0.0 && SlovakiaBasemap.isOutsideSlovakia(stop.lat, stop.lon)) return false
    if (StationNameMatcher.isSlovakBorderStationName(stop.name)) return true
    return null
}

internal fun shouldInsertBorderCrossingBefore(stops: List<ItineraryStopPoint>, index: Int): Boolean {
    if (index !in 1..stops.lastIndex) return false
    val prev = stops[index - 1]
    val curr = stops[index]
    if (prev.isBorderPoint || curr.isBorderPoint) return false
    val prevSk = classifyItineraryStopSlovak(prev) ?: return false
    val currSk = classifyItineraryStopSlovak(curr) ?: return false
    return prevSk != currSk
}

internal data class RouteMapViewport(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

private val STOP_CLOCK_HH_MM_REGEX = Regex("""^(\d{1,2}):(\d{2})""")

private fun parseStopClockMinutes(timeStr: String): Int? {
    val m = STOP_CLOCK_HH_MM_REGEX.find(timeStr.trim()) ?: return null
    val h = m.groupValues[1].toIntOrNull() ?: return null
    val min = m.groupValues[2].toIntOrNull() ?: return null
    if (h !in 0..47 || min !in 0..59) return null
    return h * 60 + min
}

internal fun filterImplausibleStopCoordinates(stops: List<ItineraryStopPoint>): List<ItineraryStopPoint> {
    val valid = stops.filter { it.lat != 0.0 && it.lon != 0.0 }
    if (valid.size <= 1) return valid

    fun isPlausibleStep(a: ItineraryStopPoint, b: ItineraryStopPoint): Boolean {
        val distKm = haversineMeters(a.lat, a.lon, b.lat, b.lon) / 1000.0
        val tA = parseStopClockMinutes(a.departureTime.ifBlank { a.arrivalTime })
        val tB = parseStopClockMinutes(b.arrivalTime.ifBlank { b.departureTime })
        val maxKm = if (tA != null && tB != null) {
            var dtMin = tB - tA
            if (dtMin < -60) dtMin += 1440
            if (dtMin in 1..720) maxOf(45.0, (dtMin / 60.0) * 240.0) else 180.0
        } else {
            180.0
        }
        return distKm <= maxKm
    }

    val startIdx = if (
        valid.size >= 3 &&
        !isPlausibleStep(valid[0], valid[1]) &&
        isPlausibleStep(valid[1], valid[2])
    ) {
        1
    } else {
        0
    }

    val accepted = ArrayList<ItineraryStopPoint>(valid.size - startIdx)
    accepted.add(valid[startIdx])
    for (i in (startIdx + 1) until valid.size) {
        val cand = valid[i]
        if (isPlausibleStep(accepted.last(), cand)) {
            accepted.add(cand)
        }
    }
    return accepted
}

internal fun computeRouteMapViewport(
    allPoints: List<ItineraryStopPoint>,
    showFullSlovakia: Boolean,
    mapFocusMode: MapFocusMode = MapFocusMode.SK_ONLY
): RouteMapViewport {
    if (showFullSlovakia || allPoints.isEmpty()) {
        val ov = mapFocusMode.overviewBounds()
        return RouteMapViewport(ov.minLat, ov.maxLat, ov.minLon, ov.maxLon)
    }
    val activePts = allPoints.filter { it.isActiveSegment }.ifEmpty { allPoints }
    val rawMinLat = activePts.minOf { it.lat }
    val rawMaxLat = activePts.maxOf { it.lat }
    val rawMinLon = activePts.minOf { it.lon }
    val rawMaxLon = activePts.maxOf { it.lon }
    val isSinglePoint = activePts.size == 1 ||
        (rawMaxLat - rawMinLat < 1e-5 && rawMaxLon - rawMinLon < 1e-5)
    val padLat = if (isSinglePoint) 0.65 else ((rawMaxLat - rawMinLat) * 0.45).coerceAtLeast(0.28)
    val padLon = if (isSinglePoint) 1.05 else ((rawMaxLon - rawMinLon) * 0.45).coerceAtLeast(0.45)
    return RouteMapViewport(
        minLat = rawMinLat - padLat,
        maxLat = rawMaxLat + padLat,
        minLon = rawMinLon - padLon,
        maxLon = rawMaxLon + padLon
    )
}

data class ItineraryLegModel(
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
    val allStops: List<ItineraryStopPoint>,
    val transferWaitMinutesAfter: Int? = null,
    val carrier: Carrier = Carrier.ZSSK,
    val wheelchairAccessible: Boolean = false
)

data class ItineraryModel(
    val routeTitle: String,
    val dateDisplay: String,
    val summaryLeft: String,
    val summaryRight: String,
    val legs: List<ItineraryLegModel>,
    val tripDate: LocalDate = LocalDate.now(),
    val departureEpochMs: Long = 0L,
    val arrivalEpochMs: Long = 0L,
    val destLat: Double = 0.0,
    val destLon: Double = 0.0,
    val destName: String = "",
    val arrivalHour: Int = 12
)

object ItineraryBuilder {

    const val BREAK_THRESHOLD_MINUTES = 90

    private val KM_REGEX = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val CLASS_REGEX = Regex("""([12])\.\s*tr\.?""", RegexOption.IGNORE_CASE)
    private val SINGLE_TRAIN_CODE_REGEX = Regex("""^\p{L}{1,6}\s*\d{1,6}\p{L}?$""")
    private val EXPLICIT_TIME_RANGE_REGEX = Regex("""\d{1,2}:\d{2}\s*(?:→|->|-)\s*\d{1,2}:\d{2}""")

    fun isReturnLegPair(prev: ItineraryLegModel, next: ItineraryLegModel): Boolean {
        if (prev.fromName.isNotBlank() && prev.toName.isNotBlank() &&
            next.fromName.isNotBlank() && next.toName.isNotBlank() &&
            sameStationName(prev.fromName, next.toName) &&
            sameStationName(prev.toName, next.fromName)
        ) {
            return true
        }
        val activePrev = prev.allStops.filter { it.isActiveSegment }.map { normalizeSk(it.name) }.distinct()
        val activeNext = next.allStops.filter { it.isActiveSegment }.map { normalizeSk(it.name) }.distinct()
        if (activePrev.size < 2 || activeNext.size < 2) return false
        val nextIndexByName = HashMap<String, Int>(activeNext.size)
        activeNext.forEachIndexed { idx, name -> nextIndexByName.putIfAbsent(name, idx) }
        val sharedIndices = activePrev.mapNotNull { name -> nextIndexByName[name] }
        return sharedIndices.size >= 2 && sharedIndices.first() > sharedIndices.last()
    }

    fun isBreakBetweenLegs(
        prev: ItineraryLegModel,
        next: ItineraryLegModel,
        waitMinutes: Int?
    ): Boolean = (waitMinutes != null && waitMinutes >= BREAK_THRESHOLD_MINUTES) || isReturnLegPair(prev, next)

    fun isBreakBetweenTickets(
        prev: StoredTicket,
        next: StoredTicket,
        waitMinutes: Int?
    ): Boolean {
        if (waitMinutes != null && waitMinutes >= BREAK_THRESHOLD_MINUTES) return true
        return prev.origin.isNotBlank() && prev.destination.isNotBlank() &&
            next.origin.isNotBlank() && next.destination.isNotBlank() &&
            sameStationName(prev.origin, next.destination) &&
            sameStationName(prev.destination, next.origin)
    }

    internal fun computeTransferWaitMinutes(prevArrTime: String, nextDepTime: String): Int? {
        if (!prevArrTime.contains(':') || !nextDepTime.contains(':')) return null
        val arrS = parseGtfsTimeToSec(prevArrTime)
        val nextDepS = parseGtfsTimeToSec(nextDepTime)
        val rawMin = (nextDepS - arrS) / 60
        if (rawMin in 0..1080) return rawMin
        if (rawMin < 0 && arrS >= 18 * 3600 && nextDepS <= 8 * 3600) {
            val overnightMin = (nextDepS + 86400 - arrS) / 60
            if (overnightMin in 0..720) return overnightMin
        }
        return null
    }

    internal fun hasStalePartialValidToArrival(
        ticket: StoredTicket,
        snapshot: FrozenTicketRouteSnapshot
    ): Boolean {
        if (ticket.carrierId != Carrier.ZSSK.id || snapshot.legs.size != 1) return false
        val leg = snapshot.legs.first()
        if (leg.stops.size < 2) return false
        val firstRawInfo = ticket.legs.firstOrNull()?.info.orEmpty()
        if (EXPLICIT_TIME_RANGE_REGEX.containsMatchIn(firstRawInfo)) return false
        val validToTime = SlovakDateFormat.extractTimePart(ticket.validToDisplay)
        if (validToTime.isBlank() || validToTime != leg.arrTime) return false
        val prevStop = leg.stops[leg.stops.lastIndex - 1]
        val prevTimeStr = prevStop.arrivalTime.ifBlank { prevStop.departureTime }
        val lastArrStr = leg.stops.last().arrivalTime.ifBlank { leg.arrTime }
        if (!prevTimeStr.contains(':') || !lastArrStr.contains(':')) return false
        return parseGtfsTimeToSec(lastArrStr) - parseGtfsTimeToSec(prevTimeStr) > 75 * 60
    }

    internal fun isSingleExplicitTrainCode(trainLabel: String): Boolean {
        val trimmed = trainLabel.trim()
        if (trimmed.isBlank() || trimmed.equals("Vlak", ignoreCase = true)) return false
        if (trimmed.contains(',') || trimmed.contains('+') || trimmed.contains('/')) return false
        return SINGLE_TRAIN_CODE_REGEX.matches(trimmed)
    }

    private fun sameStationName(a: String, b: String): Boolean {
        if (normalizeSk(a) == normalizeSk(b)) return true
        val ca = StationNameMatcher.canonicalize(a)
        val cb = StationNameMatcher.canonicalize(b)
        if (ca == cb) return true
        if (StationNameMatcher.wantsMainStation(ca) && StationNameMatcher.wantsMainStation(cb)) {
            val baseA = StationNameMatcher.extractCityBase(ca)
            if (baseA.isNotEmpty() && baseA == StationNameMatcher.extractCityBase(cb)) {
                return true
            }
        }
        return false
    }

    private fun canMergeCoupledFallbackLegs(
        legs: List<ItineraryLegModel>,
        trainLabel: String,
        expectedArrStr: String
    ): Boolean {
        if (legs.size < 2 || !isSingleExplicitTrainCode(trainLabel)) return false
        for (i in 0 until legs.lastIndex) {
            val cur = legs[i]
            val next = legs[i + 1]
            if (!sameStationName(cur.toName, next.fromName)) return false
            if (!cur.arrTime.contains(':') || !next.depTime.contains(':')) return false
            val waitMin = (parseGtfsTimeToSec(next.depTime) - parseGtfsTimeToSec(cur.arrTime)) / 60
            if (waitMin < 0 || waitMin > 30) return false
        }
        val lastArr = legs.last().arrTime
        if (expectedArrStr.contains(':') && lastArr.contains(':')) {
            val diffSec = kotlin.math.abs(parseGtfsTimeToSec(lastArr) - parseGtfsTimeToSec(expectedArrStr))
            if (diffSec > 20 * 60) return false
        }
        return true
    }

    private fun mergeCoupledFallbackLegs(
        legs: List<ItineraryLegModel>,
        trainLabel: String,
        readableInfo: String,
        detectedCarrier: Carrier
    ): ItineraryLegModel {
        val firstLeg = legs.first()
        val lastLeg = legs.last()
        val preStops = firstLeg.allStops
            .takeWhile { !it.isActiveSegment }
            .map { it.copy(isActiveSegment = false, isBoardStop = false, isAlightStop = false) }

        val activeMerged = ArrayList<ItineraryStopPoint>()
        for (leg in legs) {
            for (pt in leg.allStops) {
                if (!pt.isActiveSegment) continue
                val prev = activeMerged.lastOrNull()
                if (prev != null && sameStationName(prev.name, pt.name)) {
                    activeMerged[activeMerged.lastIndex] = prev.copy(
                        departureTime = pt.departureTime.ifBlank { prev.departureTime },
                        isBoardStop = false,
                        isAlightStop = false,
                        isBorderPoint = prev.isBorderPoint || pt.isBorderPoint
                    )
                } else {
                    activeMerged.add(pt.copy(isActiveSegment = true, isBoardStop = false, isAlightStop = false))
                }
            }
        }
        val finalActive = activeMerged.mapIndexed { idx, pt ->
            pt.copy(
                isBoardStop = idx == 0,
                isAlightStop = idx == activeMerged.lastIndex
            )
        }
        val lastActiveIdx = lastLeg.allStops.indexOfLast { it.isAlightStop || it.isActiveSegment }
        val postStops = if (lastActiveIdx >= 0 && lastActiveIdx < lastLeg.allStops.lastIndex) {
            lastLeg.allStops.subList(lastActiveIdx + 1, lastLeg.allStops.size)
                .filter { !it.isActiveSegment }
                .map { it.copy(isActiveSegment = false, isBoardStop = false, isAlightStop = false) }
        } else emptyList()

        val durMin = if (firstLeg.depTime.contains(':') && lastLeg.arrTime.contains(':')) {
            ((parseGtfsTimeToSec(lastLeg.arrTime) - parseGtfsTimeToSec(firstLeg.depTime)) / 60).takeIf { it > 0 }
        } else null
        val compactLineTag = lastLeg.trainCode.takeIf {
            it.isNotBlank() && !it.equals(trainLabel, ignoreCase = true) && it.length <= 16
        } ?: detectedCarrier.shortLabel

        return ItineraryLegModel(
            trainCode = trainLabel,
            trainName = compactLineTag,
            agencyName = detectedCarrier.shortLabel,
            fromName = firstLeg.fromName,
            toName = lastLeg.toName,
            depTime = firstLeg.depTime,
            arrTime = lastLeg.arrTime,
            durationMinutes = durMin,
            subtitleInfo = readableInfo.ifBlank { detectedCarrier.shortLabel },
            finalTerminal = lastLeg.finalTerminal,
            allStops = preStops + finalActive + postStops,
            transferWaitMinutesAfter = null,
            carrier = detectedCarrier,
            wheelchairAccessible = legs.all { it.wheelchairAccessible }
        )
    }

    internal fun hasStaleSplitTicketLegs(
        ticket: StoredTicket,
        snapshot: FrozenTicketRouteSnapshot
    ): Boolean {
        if (ticket.legs.isEmpty()) return false
        if (!ticket.legs.all { isSingleExplicitTrainCode(it.train) }) return false
        if (snapshot.legs.size <= ticket.legs.size) return false
        val snapshotCodes = snapshot.legs.map { it.trainCode.trim().lowercase() }.toSet()
        return ticket.legs.any { it.train.trim().lowercase() !in snapshotCodes }
    }

    /**
     * Converts cryptic ZSSK tariff strings like "Km: 54 NO-R-2.tr." into clean localized text such as "54 km • 2. trieda" / "54 km • Class 2".
     */
    fun formatReadableLegInfo(rawInfo: String, fallbackClass: String = "", context: Context? = null): String {
        val km = KM_REGEX.find(rawInfo)?.groupValues?.getOrNull(1)
        val clsNum = CLASS_REGEX.find(rawInfo)?.groupValues?.getOrNull(1)
            ?: CLASS_REGEX.find(fallbackClass)?.groupValues?.getOrNull(1)
        if (km != null || clsNum != null) {
            return listOfNotNull(
                km?.let { "$it km" },
                clsNum?.let { context?.getString(R.string.itin_class_ordinal, it) ?: "$it. trieda" }
            ).joinToString(" • ")
        }
        return rawInfo.trim().ifBlank { fallbackClass.trim() }
    }

    fun fromJourney(journey: Journey, graph: GtfsGraph?, context: Context? = null): ItineraryModel {
        val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
        val legModels = trainLegs.mapIndexed { idx, leg ->
            val fullStops = graph?.getFullStopsForTrip(leg.trip.index).orEmpty()
            val boardIdx = fullStops.indexOfFirst { it.stop.id == leg.fromStop.id }
            val alightIdx = fullStops.indexOfLast { it.stop.id == leg.toStop.id }

            val stopPoints = if (fullStops.isNotEmpty() && boardIdx >= 0 && alightIdx >= boardIdx) {
                fullStops.mapIndexed { i, st ->
                    ItineraryStopPoint(
                        name = st.stop.name,
                        arrivalTime = formatGtfsTime(st.arrivalSec),
                        departureTime = formatGtfsTime(st.departureSec),
                        lat = st.stop.lat,
                        lon = st.stop.lon,
                        isActiveSegment = i in boardIdx..alightIdx,
                        isBoardStop = i == boardIdx,
                        isAlightStop = i == alightIdx,
                        isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                    )
                }
            } else {
                listOf(
                    ItineraryStopPoint(
                        leg.fromStop.name,
                        "",
                        formatGtfsTime(leg.depSec),
                        leg.fromStop.lat,
                        leg.fromStop.lon,
                        true,
                        true,
                        false,
                        isSlovakStop = StationNameMatcher.isSlovakStop(leg.fromStop)
                    ),
                    ItineraryStopPoint(
                        leg.toStop.name,
                        formatGtfsTime(leg.arrSec),
                        "",
                        leg.toStop.lat,
                        leg.toStop.lon,
                        true,
                        false,
                        true,
                        isSlovakStop = StationNameMatcher.isSlovakStop(leg.toStop)
                    )
                )
            }

            val waitMin = if (idx < trainLegs.lastIndex) {
                ((trainLegs[idx + 1].depSec - leg.arrSec) / 60).coerceAtLeast(0)
            } else null

            ItineraryLegModel(
                trainCode = leg.trainLabel,
                trainName = leg.trip.route.longName,
                agencyName = leg.trip.route.agencyName,
                fromName = leg.fromStop.name,
                toName = leg.toStop.name,
                depTime = formatGtfsTime(leg.depSec),
                arrTime = formatGtfsTime(leg.arrSec),
                durationMinutes = ((leg.arrSec - leg.depSec) / 60).coerceAtLeast(1),
                subtitleInfo = leg.trip.route.agencyName,
                finalTerminal = fullStops.lastOrNull()?.stop?.name ?: leg.trip.headsign.ifBlank { leg.toStop.name },
                allStops = stopPoints,
                transferWaitMinutesAfter = waitMin,
                carrier = Carrier.detect(leg.trip.route, leg.trainLabel, leg.trip.headsign),
                wheelchairAccessible = leg.trip.wheelchairAccessible
            )
        }

        val durH = journey.durationMinutes / 60
        val durM = journey.durationMinutes % 60
        val durStr = if (context != null) {
            if (durH > 0) context.getString(R.string.search_duration_hm, durH, durM) else context.getString(R.string.search_duration_m, durM)
        } else {
            if (durH > 0) "${durH}h ${durM}m" else "${durM} min"
        }
        val trStr = if (context != null) {
            if (journey.transfersCount == 0) {
                context.getString(R.string.itin_direct_connection_lower)
            } else {
                context.getString(R.string.itin_transfer_count_short, journey.transfersCount)
            }
        } else {
            if (journey.transfersCount == 0) "priamy spoj" else "${journey.transfersCount}× prestup"
        }

        val zone = ZoneId.of("Europe/Bratislava")
        val dayStartMs = journey.date.atStartOfDay(zone).toInstant().toEpochMilli()
        val depMs = dayStartMs + journey.depSec * 1000L
        val arrMs = dayStartMs + journey.arrSec * 1000L
        val dateLocale = if (context != null) Locale.getDefault() else Locale.forLanguageTag("sk-SK")

        return ItineraryModel(
            routeTitle = "${journey.origin.name} – ${journey.destination.name}",
            dateDisplay = SlovakDateFormat.formatWeekdayDate(journey.date, dateLocale),
            summaryLeft = "$trStr • $durStr",
            summaryRight = "${formatGtfsTime(journey.depSec)} → ${formatGtfsTime(journey.arrSec)}",
            legs = legModels,
            tripDate = journey.date,
            departureEpochMs = depMs,
            arrivalEpochMs = arrMs,
            destLat = journey.destination.lat,
            destLon = journey.destination.lon,
            destName = journey.destination.name,
            arrivalHour = ((journey.arrSec % 86400) / 3600).coerceIn(0, 23)
        )
    }

    fun fromTickets(
        tickets: List<StoredTicket>,
        graph: GtfsGraph?,
        nowMs: Long = System.currentTimeMillis(),
        context: Context? = null
    ): ItineraryModel {
        val first = tickets.firstOrNull()
        val last = tickets.lastOrNull()
        val routeTitle = if (first != null && last != null && first.origin.isNotBlank() && last.destination.isNotBlank()) {
            "${first.origin} – ${last.destination}"
        } else {
            first?.title ?: (context?.getString(R.string.itin_default_route_title) ?: "Trasa")
        }

        val allLegModels = ArrayList<ItineraryLegModel>()
        for (ticket in tickets) {
            val frozen = ticket.frozenRoute?.takeIf { it.legs.any { leg -> leg.stops.size >= 2 } }
            if (frozen != null) {
                val isCustomHistoric = frozen.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION
                val ticketDate = TicketArchiveSnapshotBuilder.ticketTravelDate(ticket)
                val needsHeal = !isCustomHistoric &&
                    !ticket.isExpired(nowMs) &&
                    graph != null &&
                    (hasInvalidDomesticBorderFlags(frozen, graph) ||
                        hasStaleSplitTicketLegs(ticket, frozen) ||
                        hasStalePartialValidToArrival(ticket, frozen))
                val shouldUseFrozenOnly = isCustomHistoric || (!needsHeal && (
                    ticket.isExpired(nowMs) ||
                        graph == null ||
                        (ticketDate != null && !graph.coversDate(ticketDate)) ||
                        graph.feedVersion.isBlank() ||
                        graph.feedVersion == frozen.feedVersion
                    ))
                if (shouldUseFrozenOnly) {
                    val effectiveFrozen = if (isCustomHistoric && graph != null) {
                        HistoricTrainJsonParser.enrichWithGraph(ticket, graph).frozenRoute ?: frozen
                    } else {
                        frozen
                    }
                    allLegModels.addAll(legsFromFrozenSnapshot(effectiveFrozen, graph, ticketCarrierId = ticket.carrierId))
                } else {
                    val live = resolveLiveLegsForTicket(ticket, graph, context)
                    if (live.any { it.allStops.size >= 2 }) {
                        allLegModels.addAll(live)
                    } else {
                        allLegModels.addAll(legsFromFrozenSnapshot(frozen, graph, ticketCarrierId = ticket.carrierId))
                    }
                }
            } else {
                allLegModels.addAll(resolveLiveLegsForTicket(ticket, graph, context))
            }
        }

        // Fill in transfer wait minutes between consecutive enriched legs
        val finalLegs = allLegModels.mapIndexed { idx, leg ->
            if (idx < allLegModels.lastIndex) {
                leg.copy(transferWaitMinutesAfter = computeTransferWaitMinutes(leg.arrTime, allLegModels[idx + 1].depTime))
            } else leg
        }

        val transfers = (0 until finalLegs.lastIndex).count { idx ->
            !isBreakBetweenLegs(finalLegs[idx], finalLegs[idx + 1], finalLegs[idx].transferWaitMinutesAfter)
        }
        val firstDep = finalLegs.firstOrNull()?.depTime.orEmpty()
        val lastArr = finalLegs.lastOrNull()?.arrTime.orEmpty()

        val zone = ZoneId.of("Europe/Bratislava")
        val tripDate = if (first != null && first.departureEpochMillis > 0L) {
            Instant.ofEpochMilli(first.departureEpochMillis).atZone(zone).toLocalDate()
        } else LocalDate.now()
        val dayStartMs = tripDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val depMs = if (firstDep.contains(':')) dayStartMs + parseGtfsTimeToSec(firstDep) * 1000L else (first?.departureEpochMillis ?: 0L)
        var arrMs = if (lastArr.contains(':')) dayStartMs + parseGtfsTimeToSec(lastArr) * 1000L else (last?.arrivalEpochMillis ?: 0L)
        if (depMs > 0L && arrMs in 1L until depMs) {
            arrMs += 86_400_000L
        }
        val lastStopPt = finalLegs.lastOrNull()?.allStops?.lastOrNull {
            it.isAlightStop && it.lat != 0.0 && it.lon != 0.0
        } ?: finalLegs.lastOrNull()?.allStops?.lastOrNull {
            it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0
        } ?: finalLegs.lastOrNull()?.allStops?.lastOrNull { it.lat != 0.0 && it.lon != 0.0 }
        val arrHour = if (lastArr.contains(':')) (parseGtfsTimeToSec(lastArr) / 3600).coerceIn(0, 23) else 12

        val summaryLeftText = if (transfers == 0 && tickets.size > 1) {
            context?.resources?.getQuantityString(R.plurals.common_ticket_count, tickets.size, tickets.size)
                ?: "${tickets.size} lístky"
        } else if (transfers == 0) {
            context?.getString(R.string.itin_direct_connection) ?: "Priamy spoj"
        } else if (context != null) {
            val ticketStr = context.resources.getQuantityString(R.plurals.common_ticket_count, tickets.size, tickets.size)
            context.getString(R.string.itin_transfers_with_tickets, transfers, ticketStr)
        } else {
            "$transfers× prestup (${tickets.size} lístky)"
        }

        return ItineraryModel(
            routeTitle = routeTitle,
            dateDisplay = first?.validFromDisplay?.let { SlovakDateFormat.extractDatePart(it) }.orEmpty(),
            summaryLeft = summaryLeftText,
            summaryRight = if (firstDep.isNotBlank() && lastArr.isNotBlank()) "$firstDep → $lastArr" else firstDep,
            legs = finalLegs,
            tripDate = tripDate,
            departureEpochMs = depMs,
            arrivalEpochMs = arrMs,
            destLat = lastStopPt?.lat ?: 0.0,
            destLon = lastStopPt?.lon ?: 0.0,
            destName = last?.destination?.ifBlank { finalLegs.lastOrNull()?.toName ?: "" } ?: "",
            arrivalHour = arrHour
        )
    }

    private fun isGenuineForeignFrozenStop(pt: FrozenStopPoint, graph: GtfsGraph?): Boolean {
        val matched = graph?.findBestStop(pt.name)
        if (matched != null) return !StationNameMatcher.isSlovakStop(matched)
        return pt.isForeignContinuation
    }

    private fun isValidFrozenBorderPoint(
        stops: List<FrozenStopPoint>,
        idx: Int,
        graph: GtfsGraph?
    ): Boolean {
        val pt = stops[idx]
        if (StationNameMatcher.isSlovakBorderStationName(pt.name)) return true
        val adjacentToForeign =
            (idx > 0 && isGenuineForeignFrozenStop(stops[idx - 1], graph)) ||
                (idx < stops.lastIndex && isGenuineForeignFrozenStop(stops[idx + 1], graph))
        if (!adjacentToForeign) return false
        return graph == null || graph.findBestStop(pt.name)?.let(StationNameMatcher::isSlovakStop) != false
    }

    internal fun hasInvalidDomesticBorderFlags(
        snapshot: FrozenTicketRouteSnapshot,
        graph: GtfsGraph?
    ): Boolean {
        return snapshot.legs.any { leg ->
            val duplicateTerminalSkStop = if (graph != null && leg.stops.size >= 2) {
                val prev = leg.stops[leg.stops.lastIndex - 1]
                val last = leg.stops.last()
                val prevStop = graph.findBestStop(prev.name)?.takeIf(StationNameMatcher::isSlovakStop)
                val lastStop = graph.findBestStop(last.name)?.takeIf(StationNameMatcher::isSlovakStop)
                prevStop != null && lastStop != null && prevStop.index == lastStop.index
            } else false
            duplicateTerminalSkStop || leg.stops.withIndex().any { (idx, pt) ->
                (pt.isBorderPoint && !isValidFrozenBorderPoint(leg.stops, idx, graph)) ||
                    (pt.isForeignContinuation &&
                        graph != null &&
                        (graph.findBestStop(pt.name)?.let(StationNameMatcher::isSlovakStop) == true ||
                            StationNameMatcher.isLikelySlovakStationName(pt.name, graph)))
            }
        }
    }

    internal fun resolveLegCarrierForTicket(
        detectedCarrier: Carrier,
        ticketCarrierId: String?
    ): Carrier {
        val ticketCarrier = ticketCarrierId
            ?.takeIf { it.isNotBlank() }
            ?.let(Carrier::fromId)
            ?: return detectedCarrier
        return if (ticketCarrier != Carrier.ZSSK && detectedCarrier == Carrier.ZSSK) {
            ticketCarrier
        } else {
            detectedCarrier
        }
    }

    private fun resolveLegAgencyName(
        matchedAgencyName: String?,
        resolvedCarrier: Carrier
    ): String {
        val raw = matchedAgencyName?.takeIf { it.isNotBlank() } ?: return resolvedCarrier.shortLabel
        return if (resolvedCarrier != Carrier.ZSSK && raw.equals("ZSSK", ignoreCase = true)) {
            resolvedCarrier.shortLabel
        } else {
            raw
        }
    }

    internal fun legsFromFrozenSnapshot(
        snapshot: FrozenTicketRouteSnapshot,
        graph: GtfsGraph? = null,
        ticketCarrierId: String? = null
    ): List<ItineraryLegModel> {
        return snapshot.legs.map { leg ->
            val resolvedCarrier = resolveLegCarrierForTicket(Carrier.fromId(leg.carrierId), ticketCarrierId)
            val resolvedAgencyName = resolveLegAgencyName(leg.agencyName, resolvedCarrier)
            ItineraryLegModel(
                trainCode = leg.trainCode,
                trainName = leg.trainName,
                agencyName = resolvedAgencyName,
                fromName = leg.fromName,
                toName = leg.toName,
                depTime = leg.depTime,
                arrTime = leg.arrTime,
                durationMinutes = leg.durationMinutes,
                subtitleInfo = leg.subtitleInfo,
                finalTerminal = leg.finalTerminal,
                allStops = leg.stops.mapIndexed { idx, pt ->
                    val resolvedSkStop = if (pt.isForeignContinuation && graph != null) {
                        graph.findBestStop(pt.name)?.takeIf(StationNameMatcher::isSlovakStop)
                    } else null
                    val fallbackCoordStop = if (pt.lat == 0.0 && pt.lon == 0.0 && graph != null) {
                        resolvedSkStop ?: graph.findBestStop(pt.name)
                    } else null
                    val fixedForeign = pt.isForeignContinuation &&
                        resolvedSkStop == null &&
                        !StationNameMatcher.isLikelySlovakStationName(pt.name, graph)
                    val fixedBorder = pt.isBorderPoint && isValidFrozenBorderPoint(leg.stops, idx, graph)
                    val fixedLat = if (pt.lat == 0.0 && fallbackCoordStop != null) fallbackCoordStop.lat else pt.lat
                    val fixedLon = if (pt.lon == 0.0 && fallbackCoordStop != null) fallbackCoordStop.lon else pt.lon
                    ItineraryStopPoint(
                        name = pt.name,
                        arrivalTime = pt.arrivalTime,
                        departureTime = pt.departureTime,
                        lat = fixedLat,
                        lon = fixedLon,
                        isActiveSegment = pt.isActiveSegment,
                        isBoardStop = pt.isBoardStop,
                        isAlightStop = pt.isAlightStop,
                        isBorderPoint = fixedBorder,
                        isForeignContinuation = fixedForeign,
                        isSlovakStop = if (fixedForeign) false else fallbackCoordStop?.let(StationNameMatcher::isSlovakStop)
                            ?: graph?.findBestStop(pt.name)?.let(StationNameMatcher::isSlovakStop)
                    )
                },
                transferWaitMinutesAfter = null,
                carrier = resolvedCarrier,
                wheelchairAccessible = leg.wheelchairAccessible
            )
        }
    }

    internal fun resolveLiveLegsForTicket(
        ticket: StoredTicket,
        graph: GtfsGraph?,
        context: Context? = null
    ): List<ItineraryLegModel> {
        val outLegs = ArrayList<ItineraryLegModel>()
        val trainFallback = context?.getString(R.string.itin_train_fallback) ?: "Vlak"
        val rawLegs = if (ticket.legs.isNotEmpty()) {
            ticket.legs.map { l -> Triple(l.train, l.from to l.to, l.info) }
        } else {
            listOf(Triple(ticket.trainsSummary.ifBlank { trainFallback }, ticket.origin to ticket.destination, ticket.travelClass))
        }

        val ticketDate = TicketArchiveSnapshotBuilder.ticketTravelDate(ticket)
        rawLegs.forEach { (trainLabel, pair, extraInfo) ->
            val (fromName, toName) = pair
            val matchedTrip = graph?.matchTicketLegToTrip(trainLabel, fromName, toName, ticketDate)
            val fullStops = matchedTrip?.let { graph.getFullStopsForTrip(it.index) }.orEmpty()

            val origStopInGraph = graph?.findBestStop(fromName)
            val destStopInGraph = graph?.findBestStop(toName)

            var boardIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, fromName, preferLast = false)
            if (boardIdx < 0 && origStopInGraph != null) {
                boardIdx = fullStops.indexOfFirst { it.stop.index == origStopInGraph.index }
            }
            var alightIdx = StationNameMatcher.findStopIndexOnTrip(fullStops, toName, preferLast = true)
            if (alightIdx < 0 && destStopInGraph != null) {
                alightIdx = fullStops.indexOfLast { it.stop.index == destStopInGraph.index }
            }
            val rawDetectedCarrier = if (matchedTrip != null) {
                Carrier.detect(
                    matchedTrip.route,
                    matchedTrip.route.shortName.ifBlank { trainLabel },
                    matchedTrip.headsign
                )
            } else if (ticket.carrierId != Carrier.ZSSK.id) {
                Carrier.fromId(ticket.carrierId)
            } else {
                Carrier.detect(route = null, trainCode = trainLabel)
            }
            val detectedCarrier = resolveLegCarrierForTicket(rawDetectedCarrier, ticket.carrierId)

            val timesFromInfo = Regex("""(\d{1,2}:\d{2})(?:\s*(?:→|->|-)\s*(\d{1,2}:\d{2}))?""").find(extraInfo)
            val depStr = timesFromInfo?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: SlovakDateFormat.extractTimePart(ticket.validFromDisplay)
            val arrStr = timesFromInfo?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
                ?: SlovakDateFormat.extractTimePart(ticket.validToDisplay).takeIf { ticket.legs.size <= 1 }.orEmpty()
            val readableInfo = formatReadableLegInfo(extraInfo, ticket.travelClass, context)
            val fromIsDomesticSk = when {
                origStopInGraph != null -> StationNameMatcher.isSlovakStop(origStopInGraph)
                ticket.carrierId == Carrier.ZSSK.id &&
                    StationNameMatcher.inferForeignCountry(fromName, Carrier.ZSSK) == null &&
                    (StationNameMatcher.isLikelySlovakStationName(fromName, graph) || KM_REGEX.containsMatchIn(extraInfo)) -> true
                else -> false
            }
            val toIsDomesticSk = when {
                destStopInGraph != null -> StationNameMatcher.isSlovakStop(destStopInGraph)
                ticket.carrierId == Carrier.ZSSK.id &&
                    StationNameMatcher.inferForeignCountry(toName, Carrier.ZSSK) == null &&
                    (StationNameMatcher.isLikelySlovakStationName(toName, graph) || KM_REGEX.containsMatchIn(extraInfo)) -> true
                else -> false
            }

            when {
                fullStops.isNotEmpty() && boardIdx >= 0 && alightIdx > boardIdx -> {
                    val activeCrossesBorder = fullStops.subList(boardIdx, alightIdx + 1).let { sub ->
                        sub.any { StationNameMatcher.isSlovakStop(it.stop) } &&
                            sub.any { !StationNameMatcher.isSlovakStop(it.stop) }
                    }
                    val stopPoints = fullStops.mapIndexed { i, st ->
                        ItineraryStopPoint(
                            name = st.stop.name,
                            arrivalTime = formatGtfsTime(st.arrivalSec),
                            departureTime = formatGtfsTime(st.departureSec),
                            lat = st.stop.lat,
                            lon = st.stop.lon,
                            isActiveSegment = i in boardIdx..alightIdx,
                            isBoardStop = i == boardIdx,
                            isAlightStop = i == alightIdx,
                            isBorderPoint = activeCrossesBorder &&
                                i in (boardIdx + 1) until alightIdx &&
                                StationNameMatcher.isSlovakBorderStation(st.stop),
                            isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                        )
                    }
                    val depSec = fullStops[boardIdx].departureSec
                    val arrSec = fullStops[alightIdx].arrivalSec
                    val durMin = ((arrSec - depSec) / 60).takeIf { it > 0 }
                    outLegs.add(
                        ItineraryLegModel(
                            trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                            trainName = matchedTrip?.route?.longName.orEmpty(),
                            agencyName = resolveLegAgencyName(matchedTrip?.route?.agencyName, detectedCarrier),
                            fromName = fullStops[boardIdx].stop.name,
                            toName = fullStops[alightIdx].stop.name,
                            depTime = formatGtfsTime(depSec),
                            arrTime = formatGtfsTime(arrSec),
                            durationMinutes = durMin,
                            subtitleInfo = readableInfo,
                            finalTerminal = fullStops.lastOrNull()?.stop?.name ?: toName,
                            allStops = stopPoints,
                            transferWaitMinutesAfter = null,
                            carrier = detectedCarrier,
                            wheelchairAccessible = matchedTrip?.wheelchairAccessible == true
                        )
                    )
                }

                fullStops.isNotEmpty() && boardIdx >= 0 -> {
                    val terminalStop = fullStops.last()
                    val continuationJourney = if (toIsDomesticSk && destStopInGraph != null && graph != null) {
                        findDomesticContinuationFromTerminal(
                            graph = graph,
                            ticket = ticket,
                            terminalStop = terminalStop.stop,
                            terminalArrSec = terminalStop.arrivalSec,
                            destStop = destStopInGraph
                        )
                    } else null
                    if (continuationJourney != null) {
                        val stopPoints = fullStops.mapIndexed { i, st ->
                            ItineraryStopPoint(
                                name = st.stop.name,
                                arrivalTime = formatGtfsTime(st.arrivalSec),
                                departureTime = formatGtfsTime(st.departureSec),
                                lat = st.stop.lat,
                                lon = st.stop.lon,
                                isActiveSegment = i >= boardIdx,
                                isBoardStop = i == boardIdx,
                                isAlightStop = i == fullStops.lastIndex,
                                isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                            )
                        }
                        val depSec = fullStops[boardIdx].departureSec
                        val arrSec = terminalStop.arrivalSec
                        val durMin = ((arrSec - depSec) / 60).takeIf { it > 0 }
                        outLegs.add(
                            ItineraryLegModel(
                                trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                                trainName = matchedTrip?.route?.longName.orEmpty(),
                                agencyName = resolveLegAgencyName(matchedTrip?.route?.agencyName, detectedCarrier),
                                fromName = fullStops[boardIdx].stop.name,
                                toName = terminalStop.stop.name,
                                depTime = formatGtfsTime(depSec),
                                arrTime = formatGtfsTime(arrSec),
                                durationMinutes = durMin,
                                subtitleInfo = readableInfo,
                                finalTerminal = terminalStop.stop.name,
                                allStops = stopPoints,
                                transferWaitMinutesAfter = null,
                                carrier = detectedCarrier,
                                wheelchairAccessible = matchedTrip?.wheelchairAccessible == true
                            )
                        )
                        val contLegs = fromJourney(continuationJourney, graph, context).legs.map { contLeg ->
                            contLeg.copy(subtitleInfo = readableInfo.ifBlank { contLeg.subtitleInfo })
                        }
                        outLegs.addAll(contLegs)
                    } else {
                        val coupledJourney = if (!toIsDomesticSk && origStopInGraph != null && destStopInGraph != null) {
                            findFallbackJourneyForTicketLeg(
                                graph = graph,
                                ticket = ticket,
                                fromName = fromName,
                                toName = toName,
                                legDepStr = depStr,
                                legArrStr = arrStr,
                                preResolvedOrigStop = origStopInGraph,
                                preResolvedDestStop = destStopInGraph
                            )
                        } else null
                        val coupledLegs = coupledJourney?.let { fromJourney(it, graph, context).legs }
                        if (coupledLegs != null && canMergeCoupledFallbackLegs(coupledLegs, trainLabel, arrStr)) {
                            outLegs.add(
                                mergeCoupledFallbackLegs(
                                    legs = coupledLegs,
                                    trainLabel = trainLabel,
                                    readableInfo = readableInfo,
                                    detectedCarrier = detectedCarrier
                                )
                            )
                        } else {
                            val hasExplicitLegArr = !timesFromInfo?.groupValues?.getOrNull(2).isNullOrBlank()
                            val safeArrStr = if (
                                toIsDomesticSk &&
                                !hasExplicitLegArr &&
                                ticket.carrierId == Carrier.ZSSK.id &&
                                arrStr.contains(':') &&
                                (parseGtfsTimeToSec(arrStr) - terminalStop.arrivalSec) > 75 * 60
                            ) {
                                ""
                            } else arrStr
                            outLegs.add(
                                buildOutgoingCrossBorderLeg(
                                    fullStops = fullStops,
                                    boardIdx = boardIdx,
                                    toName = toName,
                                    arrStr = safeArrStr,
                                    trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                                    trainName = matchedTrip?.route?.longName.orEmpty(),
                                    agencyName = resolveLegAgencyName(matchedTrip?.route?.agencyName, detectedCarrier),
                                    subtitleInfo = readableInfo,
                                    carrier = detectedCarrier,
                                    wheelchairAccessible = matchedTrip?.wheelchairAccessible == true,
                                    isForeignDestination = !toIsDomesticSk,
                                    destStopInGraph = destStopInGraph
                                )
                            )
                        }
                    }
                }

                fullStops.isNotEmpty() && alightIdx >= 0 -> {
                    outLegs.add(
                        buildIncomingCrossBorderLeg(
                            fullStops = fullStops,
                            alightIdx = alightIdx,
                            fromName = fromName,
                            depStr = depStr,
                            trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                            trainName = matchedTrip?.route?.longName.orEmpty(),
                            agencyName = resolveLegAgencyName(matchedTrip?.route?.agencyName, detectedCarrier),
                            subtitleInfo = readableInfo,
                            carrier = detectedCarrier,
                            wheelchairAccessible = matchedTrip?.wheelchairAccessible == true,
                            isForeignOrigin = !fromIsDomesticSk,
                            origStopInGraph = origStopInGraph
                        )
                    )
                }

                fullStops.isNotEmpty() -> {
                    val crossesBorder = (!fromIsDomesticSk || !toIsDomesticSk ||
                        fullStops.any { !StationNameMatcher.isSlovakStop(it.stop) }) &&
                        (fromIsDomesticSk || toIsDomesticSk || fullStops.any { StationNameMatcher.isSlovakStop(it.stop) })
                    val stopPoints = ArrayList<ItineraryStopPoint>(fullStops.size + 2)
                    stopPoints.add(
                        ItineraryStopPoint(
                            name = origStopInGraph?.name ?: fromName,
                            arrivalTime = "",
                            departureTime = depStr,
                            lat = origStopInGraph?.lat ?: 0.0,
                            lon = origStopInGraph?.lon ?: 0.0,
                            isActiveSegment = true,
                            isBoardStop = true,
                            isAlightStop = false,
                            isForeignContinuation = !fromIsDomesticSk,
                            isSlovakStop = origStopInGraph?.let(StationNameMatcher::isSlovakStop) ?: fromIsDomesticSk
                        )
                    )
                    fullStops.forEach { st ->
                        stopPoints.add(
                            ItineraryStopPoint(
                                name = st.stop.name,
                                arrivalTime = formatGtfsTime(st.arrivalSec),
                                departureTime = formatGtfsTime(st.departureSec),
                                lat = st.stop.lat,
                                lon = st.stop.lon,
                                isActiveSegment = true,
                                isBoardStop = false,
                                isAlightStop = false,
                                isBorderPoint = crossesBorder && StationNameMatcher.isSlovakBorderStation(st.stop),
                                isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                            )
                        )
                    }
                    stopPoints.add(
                        ItineraryStopPoint(
                            name = destStopInGraph?.name ?: toName,
                            arrivalTime = arrStr,
                            departureTime = "",
                            lat = destStopInGraph?.lat ?: 0.0,
                            lon = destStopInGraph?.lon ?: 0.0,
                            isActiveSegment = true,
                            isBoardStop = false,
                            isAlightStop = true,
                            isForeignContinuation = !toIsDomesticSk,
                            isSlovakStop = destStopInGraph?.let(StationNameMatcher::isSlovakStop) ?: toIsDomesticSk
                        )
                    )
                    val durMin = if (depStr.contains(':') && arrStr.contains(':')) {
                        ((parseGtfsTimeToSec(arrStr) - parseGtfsTimeToSec(depStr)) / 60).takeIf { it > 0 }
                    } else null
                    outLegs.add(
                        ItineraryLegModel(
                            trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                            trainName = matchedTrip?.route?.longName.orEmpty(),
                            agencyName = resolveLegAgencyName(matchedTrip?.route?.agencyName, detectedCarrier),
                            fromName = fromName,
                            toName = toName,
                            depTime = depStr,
                            arrTime = arrStr,
                            durationMinutes = durMin,
                            subtitleInfo = readableInfo,
                            finalTerminal = toName,
                            allStops = stopPoints,
                            transferWaitMinutesAfter = null,
                            carrier = detectedCarrier,
                            wheelchairAccessible = matchedTrip?.wheelchairAccessible == true
                        )
                    )
                }

                else -> {
                    val origStop = origStopInGraph
                    val destStop = destStopInGraph
                    val fallbackJourney = if (origStop != null && destStop != null && graph != null) {
                        findFallbackJourneyForTicketLeg(graph, ticket, fromName, toName, depStr, arrStr, origStop, destStop)
                    } else null
                    if (fallbackJourney != null) {
                        val resolved = fromJourney(fallbackJourney, graph, context)
                        val adapted = when {
                            resolved.legs.size == 1 && trainLabel.isNotBlank() && trainLabel != "Vlak" && trainLabel != trainFallback -> {
                                val single = resolved.legs.first()
                                val compactName = single.trainCode.takeIf {
                                    it.isNotBlank() && !it.equals(trainLabel, ignoreCase = true) && it.length <= 16
                                } ?: single.trainName.takeIf {
                                    single.trainCode.isNotBlank() && it.length <= 24
                                }.orEmpty()
                                listOf(
                                    single.copy(
                                        trainCode = trainLabel,
                                        trainName = compactName,
                                        subtitleInfo = readableInfo.ifBlank { single.subtitleInfo },
                                        carrier = detectedCarrier
                                    )
                                )
                            }

                            canMergeCoupledFallbackLegs(resolved.legs, trainLabel, arrStr) -> {
                                listOf(
                                    mergeCoupledFallbackLegs(
                                        legs = resolved.legs,
                                        trainLabel = trainLabel,
                                        readableInfo = readableInfo,
                                        detectedCarrier = detectedCarrier
                                    )
                                )
                            }

                            else -> resolved.legs
                        }
                        outLegs.addAll(adapted)
                    } else {
                        val oneEndSlovakOnly = graph != null &&
                            ((origStop != null && destStop == null && StationNameMatcher.isSlovakStop(origStop)) ||
                                (destStop != null && origStop == null && StationNameMatcher.isSlovakStop(destStop)))
                        val crossBorderLeg = if (oneEndSlovakOnly) {
                            resolveCrossBorderFallbackLeg(
                                graph = graph!!,
                                ticket = ticket,
                                trainLabel = trainLabel,
                                readableInfo = readableInfo,
                                fromName = fromName,
                                toName = toName,
                                depStr = depStr,
                                arrStr = arrStr,
                                origStop = origStop,
                                destStop = destStop,
                                detectedCarrier = detectedCarrier,
                                context = context
                            )
                        } else null

                        if (crossBorderLeg != null) {
                            outLegs.add(crossBorderLeg)
                        } else {
                            val durMin = if (depStr.contains(':') && arrStr.contains(':')) {
                                ((parseGtfsTimeToSec(arrStr) - parseGtfsTimeToSec(depStr)) / 60).takeIf { it > 0 }
                            } else null
                            val stopPoints = if (origStop != null || destStop != null) {
                                listOf(
                                    ItineraryStopPoint(
                                        name = origStop?.name ?: fromName,
                                        arrivalTime = "",
                                        departureTime = depStr,
                                        lat = origStop?.lat ?: 0.0,
                                        lon = origStop?.lon ?: 0.0,
                                        isActiveSegment = true,
                                        isBoardStop = true,
                                        isAlightStop = false,
                                        isForeignContinuation = origStop == null,
                                        isSlovakStop = origStop?.let(StationNameMatcher::isSlovakStop) ?: false
                                    ),
                                    ItineraryStopPoint(
                                        name = destStop?.name ?: toName,
                                        arrivalTime = arrStr,
                                        departureTime = "",
                                        lat = destStop?.lat ?: 0.0,
                                        lon = destStop?.lon ?: 0.0,
                                        isActiveSegment = true,
                                        isBoardStop = false,
                                        isAlightStop = true,
                                        isForeignContinuation = destStop == null,
                                        isSlovakStop = destStop?.let(StationNameMatcher::isSlovakStop) ?: false
                                    )
                                )
                            } else emptyList()

                            outLegs.add(
                                ItineraryLegModel(
                                    trainCode = trainLabel,
                                    trainName = "",
                                    agencyName = detectedCarrier.shortLabel,
                                    fromName = origStop?.name ?: fromName,
                                    toName = destStop?.name ?: toName,
                                    depTime = depStr,
                                    arrTime = arrStr,
                                    durationMinutes = durMin,
                                    subtitleInfo = readableInfo,
                                    finalTerminal = toName,
                                    allStops = stopPoints,
                                    transferWaitMinutesAfter = null,
                                    carrier = detectedCarrier,
                                    wheelchairAccessible = false
                                )
                            )
                        }
                    }
                }
            }
        }
        return outLegs
    }

    private fun buildOutgoingCrossBorderLeg(
        fullStops: List<IntermediateStop>,
        boardIdx: Int,
        toName: String,
        arrStr: String,
        trainCode: String,
        trainName: String,
        agencyName: String,
        subtitleInfo: String,
        carrier: Carrier,
        wheelchairAccessible: Boolean,
        isForeignDestination: Boolean = true,
        destStopInGraph: Stop? = null
    ): ItineraryLegModel {
        val explicitBorderIdx = (boardIdx..fullStops.lastIndex).lastOrNull {
            StationNameMatcher.isSlovakBorderStation(fullStops[it].stop)
        }
        val tripHasForeignStop = fullStops.any { !StationNameMatcher.isSlovakStop(it.stop) }
        val lastSkIdx = (boardIdx..fullStops.lastIndex).lastOrNull {
            StationNameMatcher.isSlovakStop(fullStops[it].stop)
        }
        val borderIdx = if (isForeignDestination) {
            explicitBorderIdx ?: lastSkIdx?.takeIf { tripHasForeignStop && it < fullStops.lastIndex }
        } else null

        if (destStopInGraph != null && fullStops.lastOrNull()?.stop?.index == destStopInGraph.index) {
            val stopPoints = fullStops.mapIndexed { i, st ->
                ItineraryStopPoint(
                    name = st.stop.name,
                    arrivalTime = formatGtfsTime(st.arrivalSec),
                    departureTime = formatGtfsTime(st.departureSec),
                    lat = st.stop.lat,
                    lon = st.stop.lon,
                    isActiveSegment = i >= boardIdx,
                    isBoardStop = i == boardIdx,
                    isAlightStop = i == fullStops.lastIndex,
                    isBorderPoint = (borderIdx != null && i == borderIdx && i != boardIdx && i != fullStops.lastIndex),
                    isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                )
            }
            val depSec = fullStops[boardIdx].departureSec
            val lastArrSec = fullStops.last().arrivalSec
            val durMin = ((lastArrSec - depSec) / 60).takeIf { it > 0 }
            val lastStop = fullStops.last().stop
            return ItineraryLegModel(
                trainCode = trainCode,
                trainName = trainName,
                agencyName = agencyName,
                fromName = fullStops[boardIdx].stop.name,
                toName = lastStop.name,
                depTime = formatGtfsTime(depSec),
                arrTime = formatGtfsTime(lastArrSec),
                durationMinutes = durMin,
                subtitleInfo = subtitleInfo,
                finalTerminal = lastStop.name,
                allStops = stopPoints,
                transferWaitMinutesAfter = null,
                carrier = carrier,
                wheelchairAccessible = wheelchairAccessible
            )
        }

        val resolvedToName = destStopInGraph?.name ?: toName
        val stopPoints = ArrayList<ItineraryStopPoint>(fullStops.size + 1)
        fullStops.forEachIndexed { i, st ->
            stopPoints.add(
                ItineraryStopPoint(
                    name = st.stop.name,
                    arrivalTime = formatGtfsTime(st.arrivalSec),
                    departureTime = formatGtfsTime(st.departureSec),
                    lat = st.stop.lat,
                    lon = st.stop.lon,
                    isActiveSegment = i >= boardIdx,
                    isBoardStop = i == boardIdx,
                    isAlightStop = false,
                    isBorderPoint = (borderIdx != null && i == borderIdx && i != boardIdx),
                    isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                )
            )
        }
        stopPoints.add(
            ItineraryStopPoint(
                name = resolvedToName,
                arrivalTime = arrStr,
                departureTime = "",
                lat = destStopInGraph?.lat ?: 0.0,
                lon = destStopInGraph?.lon ?: 0.0,
                isActiveSegment = true,
                isBoardStop = false,
                isAlightStop = true,
                isForeignContinuation = isForeignDestination,
                isSlovakStop = destStopInGraph?.let(StationNameMatcher::isSlovakStop) ?: !isForeignDestination
            )
        )
        val depSec = fullStops[boardIdx].departureSec
        val durMin = if (arrStr.contains(':')) {
            ((parseGtfsTimeToSec(arrStr) - depSec) / 60).takeIf { it > 0 }
        } else null
        return ItineraryLegModel(
            trainCode = trainCode,
            trainName = trainName,
            agencyName = agencyName,
            fromName = fullStops[boardIdx].stop.name,
            toName = resolvedToName,
            depTime = formatGtfsTime(depSec),
            arrTime = arrStr,
            durationMinutes = durMin,
            subtitleInfo = subtitleInfo,
            finalTerminal = resolvedToName,
            allStops = stopPoints,
            transferWaitMinutesAfter = null,
            carrier = carrier,
            wheelchairAccessible = wheelchairAccessible
        )
    }

    private fun buildIncomingCrossBorderLeg(
        fullStops: List<IntermediateStop>,
        alightIdx: Int,
        fromName: String,
        depStr: String,
        trainCode: String,
        trainName: String,
        agencyName: String,
        subtitleInfo: String,
        carrier: Carrier,
        wheelchairAccessible: Boolean,
        isForeignOrigin: Boolean = true,
        origStopInGraph: Stop? = null
    ): ItineraryLegModel {
        val explicitBorderIdx = (0..alightIdx).firstOrNull {
            StationNameMatcher.isSlovakBorderStation(fullStops[it].stop)
        }
        val tripHasForeignStop = fullStops.any { !StationNameMatcher.isSlovakStop(it.stop) }
        val firstSkIdx = (0..alightIdx).firstOrNull {
            StationNameMatcher.isSlovakStop(fullStops[it].stop)
        }
        val borderIdx = if (isForeignOrigin) {
            explicitBorderIdx ?: firstSkIdx?.takeIf { tripHasForeignStop && it > 0 }
        } else null

        val resolvedFromName = origStopInGraph?.name ?: fromName
        val stopPoints = ArrayList<ItineraryStopPoint>(fullStops.size + 1)
        stopPoints.add(
            ItineraryStopPoint(
                name = resolvedFromName,
                arrivalTime = "",
                departureTime = depStr,
                lat = origStopInGraph?.lat ?: 0.0,
                lon = origStopInGraph?.lon ?: 0.0,
                isActiveSegment = true,
                isBoardStop = true,
                isAlightStop = false,
                isForeignContinuation = isForeignOrigin,
                isSlovakStop = origStopInGraph?.let(StationNameMatcher::isSlovakStop) ?: !isForeignOrigin
            )
        )
        fullStops.forEachIndexed { i, st ->
            stopPoints.add(
                ItineraryStopPoint(
                    name = st.stop.name,
                    arrivalTime = formatGtfsTime(st.arrivalSec),
                    departureTime = formatGtfsTime(st.departureSec),
                    lat = st.stop.lat,
                    lon = st.stop.lon,
                    isActiveSegment = i <= alightIdx,
                    isBoardStop = false,
                    isAlightStop = i == alightIdx,
                    isBorderPoint = (borderIdx != null && i == borderIdx && i != alightIdx),
                    isSlovakStop = StationNameMatcher.isSlovakStop(st.stop)
                )
            )
        }
        val arrSec = fullStops[alightIdx].arrivalSec
        val durMin = if (depStr.contains(':')) {
            ((arrSec - parseGtfsTimeToSec(depStr)) / 60).takeIf { it > 0 }
        } else null
        return ItineraryLegModel(
            trainCode = trainCode,
            trainName = trainName,
            agencyName = agencyName,
            fromName = resolvedFromName,
            toName = fullStops[alightIdx].stop.name,
            depTime = depStr,
            arrTime = formatGtfsTime(arrSec),
            durationMinutes = durMin,
            subtitleInfo = subtitleInfo,
            finalTerminal = fullStops.lastOrNull()?.stop?.name ?: fullStops[alightIdx].stop.name,
            allStops = stopPoints,
            transferWaitMinutesAfter = null,
            carrier = carrier,
            wheelchairAccessible = wheelchairAccessible
        )
    }

    private fun resolveCrossBorderFallbackLeg(
        graph: GtfsGraph,
        ticket: StoredTicket,
        trainLabel: String,
        readableInfo: String,
        fromName: String,
        toName: String,
        depStr: String,
        arrStr: String,
        origStop: Stop?,
        destStop: Stop?,
        detectedCarrier: Carrier,
        context: Context? = null
    ): ItineraryLegModel? {
        val isOutgoing = origStop != null
        val knownStop = origStop ?: destStop ?: return null
        val foreignName = if (isOutgoing) toName else fromName
        val country = StationNameMatcher.inferForeignCountry(foreignName, detectedCarrier)
        val approxSec = (if (isOutgoing) depStr else arrStr).takeIf { it.contains(':') }?.let { parseGtfsTimeToSec(it) }

        val timeMatchedTrip = graph.findCrossBorderTripByStationAndTime(
            stationStop = knownStop,
            isBoarding = isOutgoing,
            approxTimeSec = approxSec,
            carrier = detectedCarrier,
            targetCountry = country
        )
        if (timeMatchedTrip != null) {
            val fullStops = graph.getFullStopsForTrip(timeMatchedTrip.index)
            val knownIdx = fullStops.indexOfFirst { it.stop.index == knownStop.index }
            if (knownIdx >= 0) {
                return if (isOutgoing) {
                    buildOutgoingCrossBorderLeg(
                        fullStops = fullStops,
                        boardIdx = knownIdx,
                        toName = toName,
                        arrStr = arrStr,
                        trainCode = trainLabel,
                        trainName = timeMatchedTrip.route.longName,
                        agencyName = detectedCarrier.shortLabel,
                        subtitleInfo = readableInfo,
                        carrier = detectedCarrier,
                        wheelchairAccessible = timeMatchedTrip.wheelchairAccessible
                    )
                } else {
                    buildIncomingCrossBorderLeg(
                        fullStops = fullStops,
                        alightIdx = knownIdx,
                        fromName = fromName,
                        depStr = depStr,
                        trainCode = trainLabel,
                        trainName = timeMatchedTrip.route.longName,
                        agencyName = detectedCarrier.shortLabel,
                        subtitleInfo = readableInfo,
                        carrier = detectedCarrier,
                        wheelchairAccessible = timeMatchedTrip.wheelchairAccessible
                    )
                }
            }
        }

        val borderStops = StationNameMatcher.slovakBorderStationsFor(country, graph)
        if (borderStops.isEmpty()) return null

        val durMin = if (depStr.contains(':') && arrStr.contains(':')) {
            ((parseGtfsTimeToSec(arrStr) - parseGtfsTimeToSec(depStr)) / 60).takeIf { it > 0 }
        } else null

        if (borderStops.any { it.index == knownStop.index }) {
            val borderNote = context?.getString(R.string.itin_border_point_named, knownStop.name)
                ?: "Hraničný bod SR (${knownStop.name})"
            val subtitle = listOfNotNull(
                readableInfo.takeIf { it.isNotBlank() },
                borderNote
            ).joinToString(" • ")
            val stopPoints = if (isOutgoing) {
                listOf(
                    ItineraryStopPoint(knownStop.name, "", depStr, knownStop.lat, knownStop.lon, true, true, false, isBorderPoint = true, isSlovakStop = true),
                    ItineraryStopPoint(toName, arrStr, "", 0.0, 0.0, true, false, true, isForeignContinuation = true, isSlovakStop = false)
                )
            } else {
                listOf(
                    ItineraryStopPoint(fromName, "", depStr, 0.0, 0.0, true, true, false, isForeignContinuation = true, isSlovakStop = false),
                    ItineraryStopPoint(knownStop.name, arrStr, "", knownStop.lat, knownStop.lon, true, false, true, isBorderPoint = true, isSlovakStop = true)
                )
            }
            return ItineraryLegModel(
                trainCode = trainLabel,
                trainName = "",
                agencyName = detectedCarrier.shortLabel,
                fromName = if (isOutgoing) knownStop.name else fromName,
                toName = if (isOutgoing) toName else knownStop.name,
                depTime = depStr,
                arrTime = arrStr,
                durationMinutes = durMin,
                subtitleInfo = subtitle,
                finalTerminal = if (isOutgoing) toName else knownStop.name,
                allStops = stopPoints,
                transferWaitMinutesAfter = null,
                carrier = detectedCarrier
            )
        }

        val zone = ZoneId.of("Europe/Bratislava")
        val rawDate = if (ticket.departureEpochMillis > 0L) {
            Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(zone).toLocalDate()
        } else {
            LocalDate.now(zone)
        }
        val routingDate = effectiveRoutingDate(graph, rawDate)
        val router = graph.sharedRouter
        val candidates = borderStops
            .sortedBy { haversineMeters(knownStop.lat, knownStop.lon, it.lat, it.lon) }
            .take(3)

        var bestBorder: Stop? = null
        var bestJourney: Journey? = null
        var bestScore = Long.MAX_VALUE

        for (borderStop in candidates) {
            val originIdx = if (isOutgoing) knownStop.index else borderStop.index
            val destIdx = if (isOutgoing) borderStop.index else knownStop.index
            val earliestSec = if (isOutgoing) {
                ((approxSec ?: (8 * 3600)) - 600).coerceAtLeast(0)
            } else {
                ((approxSec ?: (14 * 3600)) - 5 * 3600).coerceAtLeast(0)
            }
            val journeys = router.search(
                originStopIndex = originIdx,
                destStopIndex = destIdx,
                date = routingDate,
                earliestDepSec = earliestSec,
                maxResults = 3
            ).journeys
            for (j in journeys) {
                val penalty = if (approxSec != null) {
                    if (isOutgoing) kotlin.math.abs(j.depSec - approxSec).toLong()
                    else kotlin.math.abs(j.arrSec - approxSec).toLong()
                } else 0L
                val score = penalty + j.transfersCount.toLong() * 3600L + j.durationMinutes.toLong() * 60L
                if (score < bestScore) {
                    bestScore = score
                    bestJourney = j
                    bestBorder = borderStop
                }
            }
        }

        val chosenJourney = bestJourney ?: return null
        val chosenBorder = bestBorder ?: return null
        val resolvedModel = fromJourney(chosenJourney, graph)
        val flatDomesticStops = ArrayList<ItineraryStopPoint>()
        for (jLeg in resolvedModel.legs) {
            val active = jLeg.allStops.filter { it.isActiveSegment }
            for (pt in active) {
                val prev = flatDomesticStops.lastOrNull()
                if (prev != null && normalizeSk(prev.name) == normalizeSk(pt.name)) {
                    flatDomesticStops[flatDomesticStops.lastIndex] = prev.copy(
                        departureTime = pt.departureTime.ifBlank { prev.departureTime },
                        isAlightStop = pt.isAlightStop
                    )
                } else {
                    flatDomesticStops.add(pt.copy(isBoardStop = false, isAlightStop = false))
                }
            }
        }
        if (flatDomesticStops.isEmpty()) return null

        val combinedStops = ArrayList<ItineraryStopPoint>(flatDomesticStops.size + 1)
        if (isOutgoing) {
            flatDomesticStops.forEachIndexed { i, pt ->
                combinedStops.add(
                    pt.copy(
                        isActiveSegment = true,
                        isBoardStop = i == 0,
                        isAlightStop = false,
                        isBorderPoint = i == flatDomesticStops.lastIndex
                    )
                )
            }
            combinedStops.add(
                ItineraryStopPoint(
                    name = toName,
                    arrivalTime = arrStr,
                    departureTime = "",
                    lat = 0.0,
                    lon = 0.0,
                    isActiveSegment = true,
                    isBoardStop = false,
                    isAlightStop = true,
                    isForeignContinuation = true,
                    isSlovakStop = false
                )
            )
        } else {
            combinedStops.add(
                ItineraryStopPoint(
                    name = fromName,
                    arrivalTime = "",
                    departureTime = depStr,
                    lat = 0.0,
                    lon = 0.0,
                    isActiveSegment = true,
                    isBoardStop = true,
                    isAlightStop = false,
                    isForeignContinuation = true,
                    isSlovakStop = false
                )
            )
            flatDomesticStops.forEachIndexed { i, pt ->
                combinedStops.add(
                    pt.copy(
                        isActiveSegment = true,
                        isBoardStop = false,
                        isAlightStop = i == flatDomesticStops.lastIndex,
                        isBorderPoint = i == 0
                    )
                )
            }
        }

        val borderNote = if (isOutgoing) {
            context?.getString(R.string.itin_route_to_border, chosenBorder.name)
                ?: "Priebeh po hraničný bod SR (${chosenBorder.name})"
        } else {
            context?.getString(R.string.itin_route_from_border, chosenBorder.name)
                ?: "Priebeh od hraničného bodu SR (${chosenBorder.name})"
        }
        val subtitle = listOfNotNull(
            readableInfo.takeIf { it.isNotBlank() },
            borderNote
        ).joinToString(" • ")

        return ItineraryLegModel(
            trainCode = trainLabel,
            trainName = "",
            agencyName = detectedCarrier.shortLabel,
            fromName = if (isOutgoing) flatDomesticStops.first().name else fromName,
            toName = if (isOutgoing) toName else flatDomesticStops.last().name,
            depTime = depStr.ifBlank { resolvedModel.legs.firstOrNull()?.depTime.orEmpty() },
            arrTime = arrStr.ifBlank { resolvedModel.legs.lastOrNull()?.arrTime.orEmpty() },
            durationMinutes = durMin,
            subtitleInfo = subtitle,
            finalTerminal = if (isOutgoing) toName else flatDomesticStops.last().name,
            allStops = combinedStops,
            transferWaitMinutesAfter = null,
            carrier = detectedCarrier,
            wheelchairAccessible = resolvedModel.legs.all { it.wheelchairAccessible }
        )
    }

    private fun effectiveRoutingDate(graph: GtfsGraph, targetDate: LocalDate): LocalDate {
        if (graph.coversDate(targetDate)) return targetDate
        val start = graph.effectiveStartDate ?: return targetDate
        val end = graph.effectiveEndDate ?: return targetDate
        if (end.isBefore(start)) return targetDate
        var candidate = if (targetDate.isAfter(end)) end else start
        val step = if (targetDate.isAfter(end)) -1L else 1L
        repeat(7) {
            if (candidate.dayOfWeek == targetDate.dayOfWeek && !candidate.isBefore(start) && !candidate.isAfter(end)) {
                return candidate
            }
            candidate = candidate.plusDays(step)
        }
        return if (targetDate.isAfter(end)) end else start
    }

    private fun findDomesticContinuationFromTerminal(
        graph: GtfsGraph,
        ticket: StoredTicket,
        terminalStop: Stop,
        terminalArrSec: Int,
        destStop: Stop
    ): Journey? {
        if (terminalStop.index == destStop.index) return null
        val zone = ZoneId.of("Europe/Bratislava")
        val rawDate = if (ticket.departureEpochMillis > 0L) {
            Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(zone).toLocalDate()
        } else {
            LocalDate.now(zone)
        }
        val routingDate = effectiveRoutingDate(graph, rawDate)
        val candidates = graph.sharedRouter.search(
            originStopIndex = terminalStop.index,
            destStopIndex = destStop.index,
            date = routingDate,
            earliestDepSec = terminalArrSec + 60,
            maxResults = 3,
            directOnly = true
        ).journeys
        return candidates.firstOrNull { j ->
            (j.depSec - terminalArrSec) in 60..(90 * 60)
        }
    }

    private fun findFallbackJourneyForTicketLeg(
        graph: GtfsGraph?,
        ticket: StoredTicket,
        fromName: String,
        toName: String,
        legDepStr: String = "",
        legArrStr: String = "",
        preResolvedOrigStop: Stop? = null,
        preResolvedDestStop: Stop? = null
    ): Journey? {
        if (graph == null) return null
        val origStop = preResolvedOrigStop ?: graph.findBestStop(fromName) ?: return null
        val destStop = preResolvedDestStop ?: graph.findBestStop(toName) ?: return null
        val zone = java.time.ZoneId.of("Europe/Bratislava")
        val dt = if (ticket.departureEpochMillis > 0L) {
            java.time.Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(zone)
        } else {
            java.time.ZonedDateTime.now(zone)
        }
        val routingDate = effectiveRoutingDate(graph, dt.toLocalDate())
        val targetDepSec = if (legDepStr.contains(':')) {
            parseGtfsTimeToSec(legDepStr)
        } else {
            dt.toLocalTime().toSecondOfDay()
        }
        val expectedArrSec = if (legArrStr.contains(':')) parseGtfsTimeToSec(legArrStr) else null
        val router = graph.sharedRouter
        val directCandidates = router.search(
            originStopIndex = origStop.index,
            destStopIndex = destStop.index,
            date = routingDate,
            earliestDepSec = (targetDepSec - 45 * 60).coerceAtLeast(0),
            maxResults = 6,
            directOnly = true
        ).journeys
        val bestDirect = directCandidates.minByOrNull { kotlin.math.abs(it.depSec - targetDepSec) }
        if (bestDirect != null && kotlin.math.abs(bestDirect.depSec - targetDepSec) <= 45 * 60) {
            return bestDirect
        }
        val multiCandidates = router.search(
            originStopIndex = origStop.index,
            destStopIndex = destStop.index,
            date = routingDate,
            earliestDepSec = (targetDepSec - 300).coerceAtLeast(0),
            maxResults = 4,
            directOnly = false
        ).journeys
        return multiCandidates.minByOrNull { j ->
            val depDiff = kotlin.math.abs(j.depSec - targetDepSec).toLong()
            val arrDiff = expectedArrSec?.let { kotlin.math.abs(j.arrSec - it).toLong() } ?: 0L
            depDiff + arrDiff
        }
    }
}

internal data class SegmentAlarmTarget(
    val legIndex: Int,
    val trainCode: String,
    val fromName: String,
    val toName: String,
    val depTime: String,
    val arrTime: String,
    val departureEpochMs: Long,
    val arrivalEpochMs: Long,
    val isTransferBefore: Boolean,
    val isTransferAfter: Boolean
) {
    fun targetEventMillis(kind: TripAlarmKind): Long =
        if (kind == TripAlarmKind.ARRIVAL_WAKEUP) arrivalEpochMs else departureEpochMs

    fun stationName(kind: TripAlarmKind): String =
        if (kind == TripAlarmKind.ARRIVAL_WAKEUP) toName else fromName

    fun isTransferEvent(kind: TripAlarmKind): Boolean =
        if (kind == TripAlarmKind.ARRIVAL_WAKEUP) isTransferAfter else isTransferBefore
}

internal object ItineraryAlarmResolver {

    fun resolveSegmentTargets(
        model: ItineraryModel,
        zone: ZoneId = TripAlarmLogic.BRATISLAVA_ZONE
    ): List<SegmentAlarmTarget> {
        val originFallback = model.routeTitle.substringBefore("–").trim().ifBlank { model.routeTitle }
        val destFallback = model.destName.ifBlank {
            model.routeTitle.substringAfter("–").trim().ifBlank { model.routeTitle }
        }
        if (model.legs.isEmpty()) {
            return listOf(
                SegmentAlarmTarget(
                    legIndex = 0,
                    trainCode = "",
                    fromName = originFallback,
                    toName = destFallback,
                    depTime = if (model.departureEpochMs > 0L) TripAlarmLogic.formatClockTime(model.departureEpochMs, zone) else "",
                    arrTime = if (model.arrivalEpochMs > 0L) TripAlarmLogic.formatClockTime(model.arrivalEpochMs, zone) else "",
                    departureEpochMs = model.departureEpochMs,
                    arrivalEpochMs = model.arrivalEpochMs,
                    isTransferBefore = false,
                    isTransferAfter = false
                )
            )
        }

        val dayStartMs = model.tripDate.atStartOfDay(zone).toInstant().toEpochMilli()
        var prevEpochMs = 0L
        val lastIdx = model.legs.lastIndex

        return model.legs.mapIndexed { idx, leg ->
            var depMs = when {
                leg.depTime.contains(':') -> dayStartMs + parseGtfsTimeToSec(leg.depTime) * 1000L
                idx == 0 -> model.departureEpochMs
                else -> 0L
            }
            if (depMs > 0L && leg.depTime.contains(':') && prevEpochMs > 0L) {
                while (depMs < prevEpochMs - 10 * 60_000L) {
                    depMs += 86_400_000L
                }
            }

            var arrMs = when {
                leg.arrTime.contains(':') -> dayStartMs + parseGtfsTimeToSec(leg.arrTime) * 1000L
                depMs > 0L && (leg.durationMinutes ?: 0) > 0 -> depMs + leg.durationMinutes!! * 60_000L
                idx == lastIdx -> model.arrivalEpochMs
                else -> 0L
            }
            if (arrMs > 0L && leg.arrTime.contains(':')) {
                val anchor = if (depMs > 0L) depMs else prevEpochMs
                while (anchor > 0L && arrMs < anchor) {
                    arrMs += 86_400_000L
                }
            }

            prevEpochMs = maxOf(prevEpochMs, arrMs, depMs)

            SegmentAlarmTarget(
                legIndex = idx,
                trainCode = leg.trainCode,
                fromName = leg.fromName.ifBlank { originFallback },
                toName = leg.toName.ifBlank { if (idx == lastIdx) destFallback else originFallback },
                depTime = leg.depTime.ifBlank {
                    if (depMs > 0L) TripAlarmLogic.formatClockTime(depMs, zone) else ""
                },
                arrTime = leg.arrTime.ifBlank {
                    if (arrMs > 0L) TripAlarmLogic.formatClockTime(arrMs, zone) else ""
                },
                departureEpochMs = depMs,
                arrivalEpochMs = arrMs,
                isTransferBefore = idx > 0,
                isTransferAfter = idx < lastIdx
            )
        }
    }

    fun alarmIdFor(
        target: SegmentAlarmTarget,
        kind: TripAlarmKind,
        routeTitle: String
    ): String = TripAlarmLogic.buildAlarmId(
        kind = kind,
        targetEventMillis = target.targetEventMillis(kind),
        stationName = target.stationName(kind),
        routeTitle = routeTitle
    )

    fun defaultSelectedSegmentIndex(
        targets: List<SegmentAlarmTarget>,
        kind: TripAlarmKind,
        routeTitle: String,
        activeAlarms: List<ScheduledTripAlarm>,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (targets.size <= 1) return 0
        val activeIds = activeAlarms.map { it.id }.toHashSet()
        val firstFutureUnset = targets.indexOfFirst { t ->
            t.targetEventMillis(kind) > nowMs && alarmIdFor(t, kind, routeTitle) !in activeIds
        }
        if (firstFutureUnset >= 0) return firstFutureUnset
        val firstFuture = targets.indexOfFirst { it.targetEventMillis(kind) > nowMs }
        if (firstFuture >= 0) return firstFuture
        return if (kind == TripAlarmKind.ARRIVAL_WAKEUP) targets.lastIndex else 0
    }
}

internal data class LayoverWeatherTarget(
    val legIndex: Int,
    val stationName: String,
    val lat: Double,
    val lon: Double,
    val date: LocalDate,
    val hour: Int,
    val arrivalTimeDisplay: String,
    val nextDepartureTimeDisplay: String,
    val waitMinutes: Int
)

internal object ItineraryWeatherResolver {

    const val LONG_LAYOVER_MIN_MINUTES = 60

    fun findLongLayoverTargets(
        model: ItineraryModel,
        zone: ZoneId = TripAlarmLogic.BRATISLAVA_ZONE
    ): List<LayoverWeatherTarget> {
        if (model.legs.size < 2) return emptyList()
        val segTargets = ItineraryAlarmResolver.resolveSegmentTargets(model, zone)
        return buildList {
            for (idx in 0 until model.legs.lastIndex) {
                val leg = model.legs[idx]
                val nextLeg = model.legs[idx + 1]
                val waitMin = leg.transferWaitMinutesAfter
                    ?: ItineraryBuilder.computeTransferWaitMinutes(leg.arrTime, nextLeg.depTime)
                    ?: continue
                if (waitMin <= LONG_LAYOVER_MIN_MINUTES) continue

                val coordStop = leg.allStops.lastOrNull { it.isAlightStop && it.lat != 0.0 && it.lon != 0.0 }
                    ?: leg.allStops.lastOrNull { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    ?: nextLeg.allStops.firstOrNull { it.isBoardStop && it.lat != 0.0 && it.lon != 0.0 }
                    ?: nextLeg.allStops.firstOrNull { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    ?: continue

                val segArrMs = segTargets.getOrNull(idx)?.arrivalEpochMs ?: 0L
                val (date, hour) = if (segArrMs > 0L) {
                    val midMs = segArrMs + (waitMin / 2L) * 60_000L
                    val midZdt = Instant.ofEpochMilli(midMs).atZone(zone)
                    midZdt.toLocalDate() to midZdt.hour
                } else {
                    val h = if (leg.arrTime.contains(':')) {
                        (parseGtfsTimeToSec(leg.arrTime) / 3600).coerceIn(0, 23)
                    } else 12
                    model.tripDate to h
                }

                add(
                    LayoverWeatherTarget(
                        legIndex = idx,
                        stationName = leg.toName.ifBlank { nextLeg.fromName },
                        lat = coordStop.lat,
                        lon = coordStop.lon,
                        date = date,
                        hour = hour,
                        arrivalTimeDisplay = leg.arrTime,
                        nextDepartureTimeDisplay = nextLeg.depTime,
                        waitMinutes = waitMin
                    )
                )
            }
        }
    }
}

@Composable
fun RouteItineraryDialog(
    model: ItineraryModel,
    showTicketButton: Boolean,
    isPinnedToNowBar: Boolean = false,
    isArchived: Boolean = false,
    showPerLegAlarmButtons: Boolean = true,
    showStationNavigationButtons: Boolean = true,
    showAlightingConnections: Boolean = true,
    graph: GtfsGraph? = null,
    activeDelayMinutes: Int = 0,
    disruptions: List<TrainDisruption> = emptyList(),
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current),
    onOpenTicket: (() -> Unit)? = null,
    onPinToNowBar: (() -> Unit)? = null,
    onEditRoute: (() -> Unit)? = null,
    onBeforeScheduleAlarm: () -> Unit = {},
    onOpenAlarmsOverview: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var showFullSchedule by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var calendarPickerApps by remember { mutableStateOf<List<CalendarAppOption>>(emptyList()) }
    var alarmConfigRequest by remember { mutableStateOf<Pair<TripAlarmKind, Int?>?>(null) }
    val activeAlarms by TripAlarmStore.activeAlarms.collectAsState()
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backFromLeft by remember { mutableStateOf(true) }
    val context = LocalContext.current

    val onCalendarClick: () -> Unit = {
        val apps = CalendarExporter.resolveCalendarApps(context)
        val preferred = CalendarExporter.selectPreferredCalendarApp(
            apps,
            CalendarExporter.getPreferredCalendarPackage(context)
        )
        when {
            preferred != null -> CalendarExporter.exportToCalendarApp(context, model, preferred)
            apps.size >= 2 -> calendarPickerApps = apps
            apps.size == 1 -> CalendarExporter.exportToCalendarApp(context, model, apps.first())
            else -> CalendarExporter.exportWithSystemChooser(context, model)
        }
    }

    CompatPredictiveBackHandler(
        onSimpleBack = {
            if (showFullSchedule) showFullSchedule = false else onDismiss()
        },
        onPredictiveBack = { progressFlow ->
            try {
                progressFlow.collect { event ->
                    backProgress = event.progress
                    backFromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                }
                backProgress = 0f
                if (showFullSchedule) showFullSchedule = false else onDismiss()
            } catch (_: CancellationException) {
                backProgress = 0f
            }
        }
    )

    val peekScale = 1f - backProgress * 0.10f
    val peekCorner = (backProgress * 28f).dp
    val peekShiftPx = (if (backFromLeft) 1f else -1f) * backProgress * 48f

    Box(modifier = Modifier.fillMaxSize()) {
        // Underlying RouteOverviewScreen stays visible behind FullScheduleScreen so Predictive Back peeks into it!
        val segmentTargets = remember(model) { ItineraryAlarmResolver.resolveSegmentTargets(model) }
        val activeAlarmById = remember(activeAlarms) { activeAlarms.associateBy { it.id } }
        val arrivalAlarmsByLeg = remember(segmentTargets, activeAlarmById, model.routeTitle) {
            buildMap {
                segmentTargets.forEach { t ->
                    val id = ItineraryAlarmResolver.alarmIdFor(t, TripAlarmKind.ARRIVAL_WAKEUP, model.routeTitle)
                    activeAlarmById[id]?.let { put(t.legIndex, it) }
                }
            }
        }
        val departureAlarmsByLeg = remember(segmentTargets, activeAlarmById, model.routeTitle) {
            buildMap {
                segmentTargets.forEach { t ->
                    val id = ItineraryAlarmResolver.alarmIdFor(t, TripAlarmKind.DEPARTURE_REMINDER, model.routeTitle)
                    activeAlarmById[id]?.let { put(t.legIndex, it) }
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (!showFullSchedule && backProgress > 0f) {
                        scaleX = peekScale
                        scaleY = peekScale
                        translationX = peekShiftPx
                        shadowElevation = 18f
                    }
                }
                .clip(if (!showFullSchedule && backProgress > 0f) RoundedCornerShape(peekCorner) else RoundedCornerShape(0.dp)),
            color = MaterialTheme.colorScheme.surface
        ) {
            RouteOverviewScreen(
                model = model,
                showTicketButton = showTicketButton,
                isPinnedToNowBar = isPinnedToNowBar,
                isArchived = isArchived,
                showPerLegAlarmButtons = showPerLegAlarmButtons,
                showStationNavigationButtons = showStationNavigationButtons,
                showAlightingConnections = showAlightingConnections,
                graph = graph,
                activeDelayMinutes = activeDelayMinutes,
                arrivalAlarmsByLeg = arrivalAlarmsByLeg,
                departureAlarmsByLeg = departureAlarmsByLeg,
                onOpenTicket = onOpenTicket,
                onPinToNowBar = onPinToNowBar,
                onEditRoute = onEditRoute,
                onConfigureAlarm = { kind, legIndex ->
                    TripAlarmStore.loadActive(context)
                    alarmConfigRequest = kind to legIndex
                },
                onOpenShareSheet = { showShareSheet = true },
                onCalendarClick = onCalendarClick,
                onOpenFullSchedule = { showFullSchedule = true },
                onBack = onDismiss
            )
        }

        if (showFullSchedule) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (backProgress > 0f) {
                            scaleX = peekScale
                            scaleY = peekScale
                            translationX = peekShiftPx
                            shadowElevation = 18f
                        }
                    }
                    .clip(if (backProgress > 0f) RoundedCornerShape(peekCorner) else RoundedCornerShape(0.dp)),
                color = MaterialTheme.colorScheme.surface
            ) {
                FullScheduleScreen(
                    model = model,
                    disruptions = disruptions,
                    mapFocusMode = mapFocusMode,
                    onBack = { showFullSchedule = false }
                )
            }
        }

        if (showShareSheet) {
            ShareItinerarySheet(
                model = model,
                activeDelayMinutes = activeDelayMinutes,
                onDismiss = { showShareSheet = false }
            )
        }

        if (calendarPickerApps.isNotEmpty()) {
            CalendarAppPickerSheet(
                apps = calendarPickerApps,
                onSelect = { chosen, rememberChoice ->
                    calendarPickerApps = emptyList()
                    if (rememberChoice) {
                        CalendarExporter.setPreferredCalendarPackage(context, chosen.packageName)
                    }
                    CalendarExporter.exportToCalendarApp(context, model, chosen)
                },
                onDismiss = { calendarPickerApps = emptyList() }
            )
        }

        alarmConfigRequest?.let { (kind, requestedLegIndex) ->
            val alarmsForKind = if (kind == TripAlarmKind.ARRIVAL_WAKEUP) arrivalAlarmsByLeg else departureAlarmsByLeg
            val initialLegIdx = requestedLegIndex ?: ItineraryAlarmResolver.defaultSelectedSegmentIndex(
                targets = segmentTargets,
                kind = kind,
                routeTitle = model.routeTitle,
                activeAlarms = activeAlarms
            )
            TripAlarmConfigSheet(
                kind = kind,
                routeTitle = model.routeTitle,
                targets = segmentTargets,
                initialLegIndex = initialLegIdx,
                activeAlarmsByLeg = alarmsForKind,
                totalActiveAlarms = activeAlarms.size,
                onConfirmSingle = { target, chosenLeadMin ->
                    onBeforeScheduleAlarm()
                    TripAlarmStore.setPreferredLeadMinutes(context, kind, chosenLeadMin)
                    val scheduled = TripAlarmReceiver.schedulePersistentAlarm(
                        context = context,
                        kind = kind,
                        targetEventMillis = target.targetEventMillis(kind),
                        leadMinutes = chosenLeadMin,
                        routeTitle = model.routeTitle,
                        stationName = target.stationName(kind),
                        trainCode = target.trainCode,
                        isTransfer = target.isTransferEvent(kind)
                    )
                    alarmConfigRequest = null
                    if (scheduled != null) {
                        val triggerClock = TripAlarmLogic.formatClockTime(scheduled.triggerAtMillis)
                        val targetClock = TripAlarmLogic.formatClockTime(scheduled.targetEventMillis)
                        val stationLbl = target.stationName(kind)
                        val msg = when {
                            kind == TripAlarmKind.ARRIVAL_WAKEUP && target.isTransferEvent(kind) ->
                                context.getString(R.string.itin_alarm_toast_transfer_wakeup, stationLbl, triggerClock, chosenLeadMin, targetClock)
                            kind == TripAlarmKind.ARRIVAL_WAKEUP ->
                                context.getString(R.string.itin_alarm_toast_wakeup, stationLbl, triggerClock, chosenLeadMin, targetClock)
                            target.isTransferEvent(kind) ->
                                context.getString(R.string.itin_alarm_toast_transfer_dep, stationLbl, triggerClock, chosenLeadMin, targetClock)
                            else ->
                                context.getString(R.string.itin_alarm_toast_dep, stationLbl, triggerClock, chosenLeadMin, targetClock)
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, context.getString(R.string.itin_alarm_toast_elapsed), Toast.LENGTH_SHORT).show()
                    }
                },
                onConfirmAllFuture = { chosenLeadMin ->
                    onBeforeScheduleAlarm()
                    TripAlarmStore.setPreferredLeadMinutes(context, kind, chosenLeadMin)
                    val nowMs = System.currentTimeMillis()
                    var scheduledCount = 0
                    for (t in segmentTargets) {
                        val targetMs = t.targetEventMillis(kind)
                        if (TripAlarmLogic.computeTriggerMillis(targetMs, chosenLeadMin) > nowMs) {
                            val ok = TripAlarmReceiver.schedulePersistentAlarm(
                                context = context,
                                kind = kind,
                                targetEventMillis = targetMs,
                                leadMinutes = chosenLeadMin,
                                routeTitle = model.routeTitle,
                                stationName = t.stationName(kind),
                                trainCode = t.trainCode,
                                isTransfer = t.isTransferEvent(kind),
                                nowMs = nowMs
                            )
                            if (ok != null) scheduledCount++
                        }
                    }
                    alarmConfigRequest = null
                    val msg = if (scheduledCount > 0) {
                        val pluralRes = when (kind) {
                            TripAlarmKind.ARRIVAL_WAKEUP -> R.plurals.itin_alarm_bulk_wakeup
                            TripAlarmKind.DEPARTURE_REMINDER -> R.plurals.itin_alarm_bulk_dep
                        }
                        context.resources.getQuantityString(pluralRes, scheduledCount, scheduledCount, chosenLeadMin)
                    } else {
                        context.getString(R.string.itin_alarm_bulk_none)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                },
                onCancelExisting = { active ->
                    TripAlarmReceiver.cancelAlarm(context, active.id)
                    Toast.makeText(
                        context,
                        context.getString(
                            if (kind == TripAlarmKind.ARRIVAL_WAKEUP) {
                                R.string.itin_alarm_toast_wakeup_cancelled
                            } else {
                                R.string.itin_alarm_toast_dep_cancelled
                            }
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onOpenAlarmsOverview = onOpenAlarmsOverview?.let { openOverview ->
                    {
                        alarmConfigRequest = null
                        openOverview()
                    }
                },
                onDismiss = { alarmConfigRequest = null }
            )
        }
    }
}

@Composable
private fun TripAlarmConfigSheet(
    kind: TripAlarmKind,
    routeTitle: String,
    targets: List<SegmentAlarmTarget>,
    initialLegIndex: Int,
    activeAlarmsByLeg: Map<Int, ScheduledTripAlarm>,
    totalActiveAlarms: Int,
    onConfirmSingle: (SegmentAlarmTarget, Int) -> Unit,
    onConfirmAllFuture: (Int) -> Unit,
    onCancelExisting: (ScheduledTripAlarm) -> Unit,
    onOpenAlarmsOverview: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val options = if (kind == TripAlarmKind.ARRIVAL_WAKEUP) {
        TripAlarmLogic.ARRIVAL_LEAD_OPTIONS
    } else {
        TripAlarmLogic.DEPARTURE_LEAD_OPTIONS
    }
    var selectedLegIdx by remember(kind, initialLegIndex, targets) {
        mutableIntStateOf(initialLegIndex.coerceIn(0, targets.lastIndex.coerceAtLeast(0)))
    }
    val target = targets.getOrElse(selectedLegIdx) { targets.first() }
    val existingAlarm = activeAlarmsByLeg[target.legIndex]
    val targetEventMillis = target.targetEventMillis(kind)
    val stationName = target.stationName(kind)
    val trainCode = target.trainCode
    val isTransferEvent = target.isTransferEvent(kind)

    var selectedLead by remember(kind, selectedLegIdx, targetEventMillis, existingAlarm?.id) {
        mutableIntStateOf(
            existingAlarm?.leadMinutes
                ?: TripAlarmStore.getPreferredLeadMinutes(context, kind)
        )
    }
    val nowMs = System.currentTimeMillis()
    val triggerMs = TripAlarmLogic.computeTriggerMillis(targetEventMillis, selectedLead)
    val isFuture = triggerMs > nowMs
    val futureSegmentCount = targets.count { t ->
        TripAlarmLogic.computeTriggerMillis(t.targetEventMillis(kind), selectedLead) > nowMs
    }
    val targetClock = TripAlarmLogic.formatClockTime(targetEventMillis)
    val triggerClock = TripAlarmLogic.formatClockTime(triggerMs)
    val fullTriggerText = TripAlarmLogic.formatFullActivationDateTime(context, triggerMs)
    val targetFullText = TripAlarmLogic.formatFullActivationDateTime(context, targetEventMillis)
    val isWakeup = kind == TripAlarmKind.ARRIVAL_WAKEUP
    val sheetTitle = stringResource(if (isWakeup) R.string.alarm_kind_wakeup else R.string.alarm_kind_departure)
    val targetDesc = stringResource(
        when {
            isWakeup && isTransferEvent -> R.string.itin_alarm_target_transfer_arr
            isWakeup -> R.string.itin_alarm_target_arr
            isTransferEvent -> R.string.itin_alarm_target_transfer_dep
            else -> R.string.itin_alarm_target_dep
        },
        stationName,
        targetFullText
    )

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .then(if (isOneUi) Modifier.padding(bottom = 22.dp) else Modifier.navigationBarsPadding().padding(bottom = 16.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (isWakeup) Icons.Default.Alarm else Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sheetTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (trainCode.isNotBlank()) "$trainCode • $routeTitle" else routeTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (targets.size >= 2) {
                Text(
                    text = stringResource(R.string.itin_alarm_segment_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val transferSuffix = stringResource(R.string.itin_alarm_segment_transfer_suffix)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(targets.size) { idx ->
                        val segTarget = targets[idx]
                        val segActive = activeAlarmsByLeg[segTarget.legIndex] != null
                        val segStation = segTarget.stationName(kind)
                        val segClock = if (kind == TripAlarmKind.ARRIVAL_WAKEUP) segTarget.arrTime else segTarget.depTime
                        val segRole = if (segTarget.isTransferEvent(kind)) transferSuffix else ""
                        val trainPrefix = if (segTarget.trainCode.isNotBlank()) "${segTarget.trainCode}: " else ""
                        val chipLabel = if (segClock.isNotBlank()) {
                            "$trainPrefix$segStation ($segClock)$segRole"
                        } else {
                            "$trainPrefix$segStation$segRole"
                        }
                        if (isOneUi) {
                            OneUiChipPill(
                                label = chipLabel,
                                selected = idx == selectedLegIdx,
                                leadingIcon = if (segActive) Icons.Default.Check else null,
                                onClick = { selectedLegIdx = idx }
                            )
                        } else {
                            FilterChip(
                                selected = idx == selectedLegIdx,
                                onClick = { selectedLegIdx = idx },
                                leadingIcon = if (segActive) {
                                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text(chipLabel, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }

            Text(
                text = targetDesc,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )

            Text(
                text = stringResource(R.string.itin_alarm_when_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(options.size) { idx ->
                    val mins = options[idx]
                    val optClock = TripAlarmLogic.formatClockTime(
                        TripAlarmLogic.computeTriggerMillis(targetEventMillis, mins)
                    )
                    val label = stringResource(R.string.itin_alarm_lead_option, mins, optClock)
                    if (isOneUi) {
                        OneUiChipPill(
                            label = label,
                            selected = selectedLead == mins,
                            onClick = { selectedLead = mins }
                        )
                    } else {
                        FilterChip(
                            selected = selectedLead == mins,
                            onClick = { selectedLead = mins },
                            label = { Text(label, maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }

            val previewContent: @Composable ColumnScope.() -> Unit = {
                if (targetEventMillis <= 0L) {
                    Text(
                        text = stringResource(R.string.itin_alarm_no_exact_time),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (isFuture) {
                    val countdownStr = TripAlarmLogic.formatCountdown(context, triggerMs, nowMs)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = triggerClock,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.alarms_activates_at, fullTriggerText),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.itin_alarm_countdown_before, countdownStr, selectedLead, targetClock),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.itin_alarm_time_passed, triggerClock),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (isOneUi) {
                OneUiFocusBlock(content = previewContent)
            } else {
                OutlinedCard(
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        content = previewContent
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (existingAlarm != null) {
                    val cancelAlarmLabel = stringResource(R.string.itin_alarm_cancel_btn)
                    if (isOneUi) {
                        OneUiPillButton(
                            text = cancelAlarmLabel,
                            icon = Icons.Default.Close,
                            destructive = true,
                            onClick = { onCancelExisting(existingAlarm) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        OutlinedButton(
                            onClick = { onCancelExisting(existingAlarm) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(cancelAlarmLabel)
                        }
                    }
                }
                val actionLabel = stringResource(
                    if (existingAlarm != null) R.string.itin_alarm_save_clock else R.string.itin_alarm_set_clock,
                    triggerClock
                )
                if (isOneUi) {
                    OneUiPillButton(
                        text = actionLabel,
                        icon = if (isWakeup) Icons.Default.AlarmOn else Icons.Default.NotificationsActive,
                        primary = true,
                        enabled = targetEventMillis > 0L && isFuture,
                        onClick = { onConfirmSingle(target, selectedLead) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Button(
                        onClick = { onConfirmSingle(target, selectedLead) },
                        enabled = targetEventMillis > 0L && isFuture,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(actionLabel)
                    }
                }
            }

            if (targets.size >= 2 && futureSegmentCount >= 2) {
                TextButton(
                    onClick = { onConfirmAllFuture(selectedLead) },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Icon(
                        imageVector = if (isWakeup) Icons.Default.AlarmOn else Icons.Default.NotificationsActive,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.itin_alarm_set_all_legs, futureSegmentCount))
                }
            }

            if (onOpenAlarmsOverview != null && totalActiveAlarms > 0) {
                TextButton(
                    onClick = onOpenAlarmsOverview,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.itin_alarm_view_all_active, totalActiveAlarms))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarAppPickerSheet(
    apps: List<CalendarAppOption>,
    onSelect: (CalendarAppOption, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val labelCounts = remember(apps) { apps.groupingBy { it.label.lowercase() }.eachCount() }
    var rememberChoice by remember(apps) { mutableStateOf(false) }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.itin_cal_picker_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.itin_cal_picker_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            apps.forEach { app ->
                val hasDuplicate = (labelCounts[app.label.lowercase()] ?: 0) > 1
                val providerHint = CalendarExporter.providerHintForPackage(app.packageName, hasDuplicate, context)
                val iconBitmap = remember(app.packageName) {
                    runCatching {
                        context.packageManager
                            .getApplicationIcon(app.packageName)
                            .toBitmap(96, 96)
                            .asImageBitmap()
                    }.getOrNull()
                }
                Surface(
                    onClick = { onSelect(app, rememberChoice) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.CalendarMonth,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!providerHint.isNullOrBlank()) {
                                Text(
                                    text = providerHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .toggleable(
                        value = rememberChoice,
                        role = Role.Checkbox,
                        onValueChange = { rememberChoice = it }
                    )
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isOneUi) {
                    OneUiCheckbox(
                        checked = rememberChoice,
                        onCheckedChange = null
                    )
                } else {
                    Checkbox(
                        checked = rememberChoice,
                        onCheckedChange = null
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.itin_cal_picker_remember),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.itin_cal_picker_remember_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ShareItinerarySheet(
    model: ItineraryModel,
    activeDelayMinutes: Int,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    var selectedFormat by remember { mutableStateOf(ItineraryShareFormat.COMPACT) }
    val shareStrings = remember(context) { ItineraryShareStrings.fromContext(context) }
    val formattedText = remember(model, selectedFormat, activeDelayMinutes, shareStrings) {
        ItineraryShareFormatter.format(
            model = model,
            format = selectedFormat,
            delayMinutes = activeDelayMinutes,
            strings = shareStrings
        )
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .then(if (isOneUi) Modifier.padding(bottom = 8.dp) else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Share,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.itin_share_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(selectedFormat.descriptionRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ItineraryShareFormat.entries.forEach { fmt ->
                    item(key = fmt.name) {
                        val isSelected = selectedFormat == fmt
                        val fmtLabel = stringResource(fmt.labelRes)
                        if (isOneUi) {
                            OneUiChipPill(
                                label = fmtLabel,
                                selected = isSelected,
                                onClick = { selectedFormat = fmt }
                            )
                        } else {
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedFormat = fmt },
                                label = { Text(fmtLabel, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(if (isOneUi) 18.dp else 12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 240.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    Text(
                        text = formattedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            val copyLabel = stringResource(R.string.itin_share_copy)
            val shareLabel = stringResource(R.string.itin_share_btn)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val onCopy = {
                    val cb = context.getSystemService(ClipboardManager::class.java)
                    cb?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.itin_share_clip_label), formattedText))
                    Toast.makeText(context, context.getString(R.string.itin_share_copied_toast), Toast.LENGTH_SHORT).show()
                }
                val onShare = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, formattedText)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.itin_share_chooser_title)))
                    onDismiss()
                }
                if (isOneUi) {
                    OneUiPillButton(
                        text = copyLabel,
                        icon = Icons.Default.ContentCopy,
                        onClick = onCopy,
                        modifier = Modifier.weight(1f)
                    )
                    OneUiPillButton(
                        text = shareLabel,
                        icon = Icons.Default.Share,
                        primary = true,
                        onClick = onShare,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    OutlinedButton(
                        onClick = onCopy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(copyLabel)
                    }
                    Button(
                        onClick = onShare,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(shareLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteOverviewScreen(
    model: ItineraryModel,
    showTicketButton: Boolean,
    isPinnedToNowBar: Boolean,
    isArchived: Boolean,
    showPerLegAlarmButtons: Boolean,
    showStationNavigationButtons: Boolean,
    showAlightingConnections: Boolean,
    graph: GtfsGraph?,
    activeDelayMinutes: Int,
    arrivalAlarmsByLeg: Map<Int, ScheduledTripAlarm>,
    departureAlarmsByLeg: Map<Int, ScheduledTripAlarm>,
    onOpenTicket: (() -> Unit)?,
    onPinToNowBar: (() -> Unit)?,
    onEditRoute: (() -> Unit)?,
    onConfigureAlarm: (TripAlarmKind, Int?) -> Unit,
    onOpenShareSheet: () -> Unit,
    onCalendarClick: () -> Unit,
    onOpenFullSchedule: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillTint = OneUiColorTokens.floatingChrome(isDark)
    val heroHazeState = remember { HazeState() }
    val contentHazeState = remember { HazeState() }

    var arrivalWeather by remember(model.destLat, model.destLon, model.tripDate, model.arrivalHour) {
        mutableStateOf<ArrivalWeather?>(null)
    }
    LaunchedEffect(model.destLat, model.destLon, model.tripDate, model.arrivalHour) {
        if (model.destLat != 0.0 && model.destLon != 0.0) {
            arrivalWeather = WeatherRepository.getArrivalWeather(
                lat = model.destLat,
                lon = model.destLon,
                date = model.tripDate,
                arrivalHour = model.arrivalHour
            )
        }
    }

    val longLayoverTargets = remember(model) { ItineraryWeatherResolver.findLongLayoverTargets(model) }
    var layoverWeatherByLeg by remember(longLayoverTargets) {
        mutableStateOf<Map<Int, ArrivalWeather>>(emptyMap())
    }
    LaunchedEffect(longLayoverTargets) {
        for (target in longLayoverTargets) {
            val w = WeatherRepository.getArrivalWeather(
                lat = target.lat,
                lon = target.lon,
                date = target.date,
                arrivalHour = target.hour
            )
            if (w != null) {
                layoverWeatherByLeg = layoverWeatherByLeg + (target.legIndex to w)
            }
        }
    }

    val shouldResolveAlighting = showAlightingConnections &&
        graph != null &&
        model.legs.isNotEmpty() &&
        AlightingConnectionsResolver.shouldShowForItinerary(
            isArchived = isArchived,
            arrivalEpochMs = model.arrivalEpochMs,
            activeDelayMinutes = activeDelayMinutes
        )
    var selectedAlightingLegIdx by remember(model) {
        mutableIntStateOf(model.legs.lastIndex.coerceAtLeast(0))
    }
    val alightingTargets by produceState<List<Triple<Int, ItineraryLegModel, AlightingConnectionsResult>>>(
        initialValue = emptyList(),
        shouldResolveAlighting,
        graph,
        model.legs,
        model.tripDate,
        activeDelayMinutes
    ) {
        if (!shouldResolveAlighting) {
            value = emptyList()
            return@produceState
        }
        val activeGraph = graph!!
        value = withContext(Dispatchers.Default) {
            model.legs.mapIndexedNotNull { idx, leg ->
                val resolved = AlightingConnectionsResolver.resolve(
                    graph = activeGraph,
                    stationName = leg.toName,
                    tripDate = model.tripDate,
                    arrivalTimeDisplay = leg.arrTime,
                    arrivingTrainCodes = setOf(leg.trainCode),
                    activeDelayMinutes = activeDelayMinutes
                ) ?: return@mapIndexedNotNull null
                Triple(idx, leg, resolved)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = if (isOneUi) {
            Modifier
                .fillMaxSize()
                .hazeSource(state = contentHazeState)
                .background(MaterialTheme.colorScheme.background)
        } else {
            Modifier.fillMaxSize()
        }
    ) {
        // Railway hero banner from local illustration bank
        val heroBanner = remember(model.routeTitle, model.tripDate, model.legs) {
            RouteBannerCatalog.selectBanner(model)
        }
        val heroSurfaceBg = MaterialTheme.colorScheme.background
        val heroTitleColor = if (isDark) Color.White else MaterialTheme.colorScheme.onBackground
        val heroSubtitleColor = if (isDark) Color.White.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant
        val heroPillTint = if (isDark) pillTint else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f)
        val heroPillContent = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        ) {
            HeroRailwayBanner(
                banner = heroBanner,
                isDark = isDark,
                surfaceBg = heroSurfaceBg,
                modifier = if (isOneUi) {
                    Modifier
                        .fillMaxSize()
                        .hazeSource(state = heroHazeState)
                } else {
                    Modifier.fillMaxSize()
                }
            )

            if (isOneUi) {
                OneUiGlassIconButton(
                    hazeState = heroHazeState,
                    onClick = onBack,
                    blurRadius = OneUiGlassTokens.BLUR_SM_DP.dp,
                    shadowElevation = 6.dp,
                    isCompactPod = false,
                    tintColorOverride = heroPillTint,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(12.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = heroPillContent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = heroTitleColor)
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.routeTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = heroTitleColor
                    )
                    if (model.dateDisplay.isNotBlank()) {
                        Text(
                            text = model.dateDisplay,
                            style = MaterialTheme.typography.bodyMedium,
                            color = heroSubtitleColor
                        )
                    }
                }
                if (showTicketButton && onOpenTicket != null) {
                    val ticketBtnText = stringResource(R.string.itin_ticket_btn)
                    Spacer(Modifier.width(8.dp))
                    if (isOneUi) {
                        OneUiGlassCapsuleButton(
                            hazeState = heroHazeState,
                            onClick = onOpenTicket,
                            blurRadius = OneUiGlassTokens.BLUR_MD_DP.dp,
                            shadowElevation = 6.dp,
                            isCompactPod = false,
                            tintColorOverride = heroPillTint
                        ) {
                            Icon(
                                Icons.Default.ConfirmationNumber,
                                contentDescription = null,
                                tint = heroPillContent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                ticketBtnText,
                                fontWeight = FontWeight.Bold,
                                color = heroPillContent
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onOpenTicket,
                            border = BorderStroke(
                                1.dp,
                                if (isDark) Color.White.copy(alpha = 0.28f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isDark) Color.Black.copy(alpha = 0.38f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                contentColor = heroPillContent
                            )
                        ) {
                            Icon(Icons.Default.ConfirmationNumber, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(ticketBtnText, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        val listBottomPadding = if (isOneUi) {
            96.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        } else {
            16.dp
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = listBottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Quick QoL actions: Arrival Wake-up Alarm, Departure Reminder, Share Text, Calendar
            item {
                val onAlarmClick = { onConfigureAlarm(TripAlarmKind.ARRIVAL_WAKEUP, null) }
                val onReminderClick = { onConfigureAlarm(TripAlarmKind.DEPARTURE_REMINDER, null) }
                val alarmChipLabel = when (arrivalAlarmsByLeg.size) {
                    0 -> stringResource(R.string.itin_chip_alarm_alight)
                    1 -> stringResource(R.string.itin_chip_alarm_at, TripAlarmLogic.formatClockTime(arrivalAlarmsByLeg.values.first().triggerAtMillis))
                    else -> stringResource(R.string.itin_chip_alarms_count, arrivalAlarmsByLeg.size)
                }
                val alarmChipIcon = if (arrivalAlarmsByLeg.isNotEmpty()) {
                    Icons.Default.AlarmOn
                } else {
                    Icons.Default.Alarm
                }
                val reminderChipLabel = when (departureAlarmsByLeg.size) {
                    0 -> stringResource(R.string.itin_chip_dep_alert)
                    1 -> stringResource(R.string.itin_chip_dep_at, TripAlarmLogic.formatClockTime(departureAlarmsByLeg.values.first().triggerAtMillis))
                    else -> stringResource(R.string.itin_chip_deps_count, departureAlarmsByLeg.size)
                }
                val reminderChipIcon = if (departureAlarmsByLeg.isNotEmpty()) {
                    Icons.Default.NotificationsActive
                } else {
                    Icons.Default.Notifications
                }
                val shareChipLabel = stringResource(R.string.itin_chip_share)
                val calendarChipLabel = stringResource(R.string.itin_chip_calendar)
                val editRouteChipLabel = stringResource(R.string.itin_chip_edit_route)
                val onShareClick = onOpenShareSheet

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isOneUi) {
                        item {
                            OneUiChipPill(
                                label = alarmChipLabel,
                                selected = arrivalAlarmsByLeg.isNotEmpty(),
                                leadingIcon = alarmChipIcon,
                                onClick = onAlarmClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = reminderChipLabel,
                                selected = departureAlarmsByLeg.isNotEmpty(),
                                leadingIcon = reminderChipIcon,
                                onClick = onReminderClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = shareChipLabel,
                                leadingIcon = Icons.Default.Share,
                                onClick = onShareClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = calendarChipLabel,
                                leadingIcon = Icons.Default.CalendarMonth,
                                onClick = onCalendarClick
                            )
                        }
                        if (onEditRoute != null) {
                            item {
                                OneUiChipPill(
                                    label = editRouteChipLabel,
                                    leadingIcon = Icons.Default.EditRoad,
                                    onClick = onEditRoute
                                )
                            }
                        }
                    } else {
                        item {
                            FilterChip(
                                selected = arrivalAlarmsByLeg.isNotEmpty(),
                                onClick = onAlarmClick,
                                leadingIcon = { Icon(alarmChipIcon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(alarmChipLabel) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = departureAlarmsByLeg.isNotEmpty(),
                                onClick = onReminderClick,
                                leadingIcon = { Icon(reminderChipIcon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(reminderChipLabel) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onShareClick,
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(shareChipLabel) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onCalendarClick,
                                leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(calendarChipLabel) }
                            )
                        }
                        if (onEditRoute != null) {
                            item {
                                AssistChip(
                                    onClick = onEditRoute,
                                    leadingIcon = { Icon(Icons.Default.EditRoad, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    label = { Text(editRouteChipLabel) }
                                )
                            }
                        }
                    }
                }
            }

            // Open-Meteo Destination Arrival Weather Card
            arrivalWeather?.let { w ->
                item {
                    val wDesc = stringResource(w.descriptionRes)
                    val arrTimeDisplay = model.legs.lastOrNull()?.arrTime ?: "${model.arrivalHour}:00"
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(if (isOneUi) 22.dp else 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = w.condition.toIcon(),
                                contentDescription = wDesc,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.itin_weather_at_station, w.temperatureC, wDesc, model.destName),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = stringResource(R.string.itin_weather_arrival_forecast, arrTimeDisplay, w.precipProbability),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.itin_connections_header),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }

            model.legs.forEachIndexed { idx, leg ->
                item(key = "leg_$idx") {
                    OverviewLegCard(
                        leg = leg,
                        showPerLegAlarmActions = showPerLegAlarmButtons && model.legs.size >= 2,
                        showStationNavigationButtons = showStationNavigationButtons,
                        departureAlarm = departureAlarmsByLeg[idx],
                        arrivalAlarm = arrivalAlarmsByLeg[idx],
                        onConfigureDeparture = { onConfigureAlarm(TripAlarmKind.DEPARTURE_REMINDER, idx) },
                        onConfigureArrival = { onConfigureAlarm(TripAlarmKind.ARRIVAL_WAKEUP, idx) }
                    )
                }
                if (idx < model.legs.lastIndex) {
                    val wait = leg.transferWaitMinutesAfter
                    val isBreak = ItineraryBuilder.isBreakBetweenLegs(leg, model.legs[idx + 1], wait)
                    val gapIcon = if (isBreak) Icons.Default.FreeBreakfast else Icons.AutoMirrored.Filled.DirectionsWalk
                    val layoverTarget = longLayoverTargets.firstOrNull { it.legIndex == idx }
                    val layoverWeather = layoverWeatherByLeg[idx]
                    item(key = "wait_$idx") {
                        val gapTint = if (isBreak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    gapIcon,
                                    contentDescription = null,
                                    tint = gapTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = formatTransferWaitText(context, wait, leg.toName, compact = false, isBreak = isBreak),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = gapTint,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (layoverTarget != null && layoverWeather != null) {
                                val layDesc = stringResource(layoverWeather.descriptionRes)
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(if (isOneUi) 22.dp else 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = layoverWeather.condition.toIcon(),
                                            contentDescription = layDesc,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(26.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.itin_weather_at_station, layoverWeather.temperatureC, layDesc, layoverTarget.stationName),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            Text(
                                                text = stringResource(
                                                    if (isBreak) R.string.itin_weather_break_forecast else R.string.itin_weather_layover_forecast,
                                                    layoverTarget.arrivalTimeDisplay,
                                                    layoverTarget.nextDepartureTimeDisplay,
                                                    layoverWeather.precipProbability
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (alightingTargets.isNotEmpty()) {
                item(key = "alighting_connections_section") {
                    AlightingConnectionsCard(
                        availableTargets = alightingTargets,
                        lastLegIndex = model.legs.lastIndex,
                        selectedTargetLegIdx = selectedAlightingLegIdx,
                        onSelectTargetLeg = { selectedAlightingLegIdx = it },
                        isOneUi = isOneUi
                    )
                }
            }
        }

        if (!isOneUi) {
            Surface(tonalElevation = 4.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onPinToNowBar != null) {
                        if (isPinnedToNowBar) {
                            FilledIconButton(
                                onClick = onPinToNowBar,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .size(44.dp)
                                    .semantics { selected = true }
                            ) {
                                Icon(
                                    Icons.Default.NotificationsActive,
                                    contentDescription = stringResource(R.string.cd_nowbar_active_tap_cancel),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            OutlinedIconButton(
                                onClick = onPinToNowBar,
                                modifier = Modifier
                                    .size(44.dp)
                                    .semantics { selected = false }
                            ) {
                                Icon(
                                    Icons.Outlined.Notifications,
                                    contentDescription = stringResource(R.string.cd_nowbar_pin),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    Button(
                        onClick = onOpenFullSchedule,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.itin_full_schedule_btn), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    if (isOneUi) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            OneUiProgressiveEdgeBlur(
                hazeState = contentHazeState,
                isTop = false,
                modifier = Modifier.matchParentSize()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onPinToNowBar != null) {
                    val activeBellTint = MaterialTheme.colorScheme.primary
                    val bellInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .oneUiRecoilScale(bellInteraction, OneUiRecoilPreset.ICON_BUTTON)
                            .oneUiGlass(
                                hazeState = contentHazeState,
                                shape = CircleShape,
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 6.dp,
                                isCompactPod = false,
                                tintColorOverride = if (isPinnedToNowBar) activeBellTint else pillTint
                            )
                            .semantics { selected = isPinnedToNowBar }
                            .clickable(
                                interactionSource = bellInteraction,
                                indication = LocalIndication.current,
                                role = Role.Button
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPinToNowBar()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPinnedToNowBar) Icons.Default.NotificationsActive else Icons.Outlined.Notifications,
                            contentDescription = stringResource(
                                if (isPinnedToNowBar) R.string.cd_nowbar_active_tap_cancel else R.string.cd_nowbar_pin
                            ),
                            tint = if (isPinnedToNowBar) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                val scheduleInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .oneUiRecoilScale(scheduleInteraction, OneUiRecoilPreset.BUTTON)
                        .oneUiGlass(
                            hazeState = contentHazeState,
                            shape = CircleShape,
                            blurTier = OneUiBlurTier.MD,
                            shadowElevation = 6.dp,
                            isCompactPod = false,
                            tintColorOverride = pillTint
                        )
                        .clickable(
                            interactionSource = scheduleInteraction,
                            indication = LocalIndication.current,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenFullSchedule()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.itin_full_schedule_btn),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun AlightingConnectionsCard(
    availableTargets: List<Triple<Int, ItineraryLegModel, AlightingConnectionsResult>>,
    lastLegIndex: Int,
    selectedTargetLegIdx: Int,
    onSelectTargetLeg: (Int) -> Unit,
    isOneUi: Boolean
) {
    if (availableTargets.isEmpty()) return
    val (safeLegIdx, _, result) = availableTargets.firstOrNull { it.first == selectedTargetLegIdx }
        ?: availableTargets.last()

    val cardBody: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.TransferWithinAStation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.itin_alighting_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    val subtitle = if (result.delayMinutes > 0) {
                        stringResource(
                            R.string.itin_alighting_subtitle_delay,
                            result.stationName,
                            result.delayMinutes,
                            result.effectiveArrivalDisplay
                        )
                    } else {
                        stringResource(
                            R.string.itin_alighting_subtitle_ontime,
                            result.stationName,
                            result.baseArrivalDisplay
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.delayMinutes > 0) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            if (availableTargets.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableTargets.forEach { (idx, leg, _) ->
                        item(key = "alight_target_$idx") {
                            val isDest = idx == lastLegIndex
                            val chipLabel = stringResource(
                                if (isDest) R.string.itin_alighting_chip_dest else R.string.itin_alighting_chip_transfer,
                                leg.toName
                            )
                            val selected = idx == safeLegIdx
                            if (isOneUi) {
                                OneUiChipPill(
                                    label = chipLabel,
                                    selected = selected,
                                    onClick = { onSelectTargetLeg(idx) }
                                )
                            } else {
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectTargetLeg(idx) },
                                    label = { Text(chipLabel, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                    }
                }
            }

            if (result.connections.isEmpty()) {
                Text(
                    text = stringResource(R.string.itin_alighting_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.connections.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            if (isOneUi) {
                                OneUiInsetDivider()
                            } else {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ) {
                                Text(
                                    text = item.trainLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "→ ${item.headsign}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.agencyName.isNotBlank()) {
                                    Text(
                                        text = item.agencyName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = if (item.isNextDay) {
                                        stringResource(R.string.itin_alighting_next_day, item.depTimeDisplay)
                                    } else {
                                        item.depTimeDisplay
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.itin_alighting_wait_in, item.waitMinutes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isOneUi) {
        OneUiFocusBlock(content = cardBody)
    } else {
        OutlinedCard(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                content = cardBody
            )
        }
    }
}

@Composable
private fun OverviewLegCard(
    leg: ItineraryLegModel,
    showPerLegAlarmActions: Boolean = false,
    showStationNavigationButtons: Boolean = true,
    departureAlarm: ScheduledTripAlarm? = null,
    arrivalAlarm: ScheduledTripAlarm? = null,
    onConfigureDeparture: () -> Unit = {},
    onConfigureArrival: () -> Unit = {}
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val boardStop = remember(leg.allStops) {
        leg.allStops.firstOrNull { it.isBoardStop } ?: leg.allStops.firstOrNull()
    }
    val alightStop = remember(leg.allStops) {
        leg.allStops.lastOrNull { it.isAlightStop } ?: leg.allStops.lastOrNull()
    }
    val legBody: @Composable ColumnScope.() -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = Color(leg.carrier.brandBgArgb),
                    contentColor = Color(leg.carrier.brandFgArgb),
                    border = leg.carrier.brandBorderArgb?.let { BorderStroke(1.dp, Color(it)) }
                ) {
                    Text(
                        text = leg.trainCode,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                if (leg.trainName.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = leg.trainName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (leg.carrier != Carrier.ZSSK) {
                    if (isOneUi) {
                        OneUiChipPill(
                            label = leg.carrier.shortLabel,
                            leadingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                            onClick = { CarrierLauncher.openCarrier(context, leg.carrier) }
                        )
                    } else {
                        AssistChip(
                            onClick = { CarrierLauncher.openCarrier(context, leg.carrier) },
                            label = { Text(leg.carrier.shortLabel, maxLines = 1, softWrap = false) },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.TripOrigin,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = leg.fromName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (showStationNavigationButtons && boardStop != null && StationNavigationHelper.hasValidCoordinates(boardStop.lat, boardStop.lon)) {
                    IconButton(
                        onClick = {
                            StationNavigationHelper.openStationNavigation(
                                context = context,
                                stationName = boardStop.name.ifBlank { leg.fromName },
                                lat = boardStop.lat,
                                lon = boardStop.lon
                            )
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Default.Directions,
                            contentDescription = stringResource(R.string.itin_nav_station_cd, leg.fromName),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = leg.depTime,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(34.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                )
                Spacer(Modifier.width(20.dp))
                Text(
                    text = leg.subtitleInfo.ifBlank { leg.agencyName },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                leg.durationMinutes?.let { mins ->
                    val dur = if (mins >= 60) {
                        stringResource(R.string.search_duration_hm, mins / 60, mins % 60)
                    } else {
                        stringResource(R.string.search_duration_m, mins)
                    }
                    Text(
                        text = dur,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = leg.toName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (showStationNavigationButtons && alightStop != null && StationNavigationHelper.hasValidCoordinates(alightStop.lat, alightStop.lon)) {
                    IconButton(
                        onClick = {
                            StationNavigationHelper.openStationNavigation(
                                context = context,
                                stationName = alightStop.name.ifBlank { leg.toName },
                                lat = alightStop.lat,
                                lon = alightStop.lon
                            )
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Default.Directions,
                            contentDescription = stringResource(R.string.itin_nav_station_cd, leg.toName),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = leg.arrTime,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            if (showPerLegAlarmActions) {
                Spacer(Modifier.height(10.dp))
                if (isOneUi) {
                    OneUiInsetDivider()
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val depLabel = departureAlarm?.let {
                        stringResource(R.string.itin_leg_dep_at, TripAlarmLogic.formatClockTime(it.triggerAtMillis))
                    } ?: stringResource(R.string.itin_leg_dep_btn)
                    val depIcon = if (departureAlarm != null) Icons.Default.NotificationsActive else Icons.Outlined.Notifications
                    val arrLabel = arrivalAlarm?.let {
                        stringResource(R.string.itin_leg_arr_at, TripAlarmLogic.formatClockTime(it.triggerAtMillis))
                    } ?: stringResource(R.string.itin_leg_arr_btn)
                    val arrIcon = if (arrivalAlarm != null) Icons.Default.AlarmOn else Icons.Default.Alarm

                    if (isOneUi) {
                        OneUiChipPill(
                            label = depLabel,
                            selected = departureAlarm != null,
                            leadingIcon = depIcon,
                            onClick = onConfigureDeparture
                        )
                        OneUiChipPill(
                            label = arrLabel,
                            selected = arrivalAlarm != null,
                            leadingIcon = arrIcon,
                            onClick = onConfigureArrival
                        )
                    } else {
                        FilterChip(
                            selected = departureAlarm != null,
                            onClick = onConfigureDeparture,
                            leadingIcon = { Icon(depIcon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(depLabel, maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = arrivalAlarm != null,
                            onClick = onConfigureArrival,
                            leadingIcon = { Icon(arrIcon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(arrLabel, maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }
    }
    if (isOneUi) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), content = legBody)
        }
    } else {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), content = legBody)
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun FullScheduleScreen(
    model: ItineraryModel,
    disruptions: List<TrainDisruption> = emptyList(),
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current),
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillTint = OneUiColorTokens.floatingChrome(isDark)
    var trackGps by remember { mutableStateOf(false) }
    var liveLocation by remember { mutableStateOf<Location?>(null) }

    // On-demand, battery-safe GPS: runs ONLY while this screen is open AND user toggled tracking ON
    DisposableEffect(trackGps) {
        if (!trackGps) {
            liveLocation = null
            return@DisposableEffect onDispose {}
        }
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            Toast.makeText(context, context.getString(R.string.itin_gps_permission_toast), Toast.LENGTH_SHORT).show()
            trackGps = false
            return@DisposableEffect onDispose {}
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            trackGps = false
            return@DisposableEffect onDispose {}
        }
        val listener = LocationListener { loc -> liveLocation = loc }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val lastKnown = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (lastKnown != null) liveLocation = lastKnown

        providers.forEach { p ->
            runCatching { lm.requestLocationUpdates(p, 5_000L, 50f, listener) }
        }
        onDispose {
            runCatching { lm.removeUpdates(listener) }
        }
    }

    val activeRouteStops = remember(model) {
        model.legs.flatMap { filterImplausibleStopCoordinates(it.allStops) }.filter { it.isActiveSegment }
    }
    val nearestInfo = remember(liveLocation, activeRouteStops) {
        val loc = liveLocation ?: return@remember null
        val nearest = activeRouteStops.minByOrNull { st ->
            haversineMeters(loc.latitude, loc.longitude, st.lat, st.lon)
        } ?: return@remember null
        val distM = haversineMeters(loc.latitude, loc.longitude, nearest.lat, nearest.lon)
        val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt().coerceAtLeast(0) else null
        Triple(nearest.name, distM, speedKmh)
    }

    val knownMapPoints = remember(model.legs) {
        model.legs.flatMap { filterImplausibleStopCoordinates(it.allStops) }
    }
    val scheduleList: @Composable (Modifier, PaddingValues) -> Unit = { listModifier, listPadding ->
        LazyColumn(
            modifier = listModifier,
            contentPadding = listPadding
        ) {
            // Offline Vector GPS Route Map with Slovakia 8-region basemap + optional on-demand GPS dot
            if (knownMapPoints.isNotEmpty()) item {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    OfflineRouteMapCanvas(
                        legs = model.legs,
                        mapFocusMode = mapFocusMode,
                        liveLat = liveLocation?.latitude,
                        liveLon = liveLocation?.longitude,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(225.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val gpsLabel = stringResource(if (trackGps) R.string.itin_gps_on else R.string.itin_gps_off)
                        if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) {
                            OneUiChipPill(
                                selected = trackGps,
                                onClick = { trackGps = !trackGps },
                                leadingIcon = Icons.Default.MyLocation,
                                label = gpsLabel
                            )
                        } else {
                            FilterChip(
                                selected = trackGps,
                                onClick = { trackGps = !trackGps },
                                leadingIcon = {
                                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = {
                                    Text(gpsLabel)
                                }
                            )
                        }
                        if (trackGps) {
                            val telemetry = if (nearestInfo != null) {
                                val (stName, distM, spd) = nearestInfo
                                val distStr = if (distM >= 1000) {
                                    stringResource(
                                        R.string.itin_gps_km,
                                        String.format(Locale.getDefault(), "%.1f", distM / 1000.0)
                                    )
                                } else {
                                    stringResource(R.string.itin_gps_m, distM)
                                }
                                val spdStr = spd?.let { stringResource(R.string.itin_gps_kmh_prefix, it) }.orEmpty()
                                "$spdStr$stName ($distStr)"
                            } else {
                                stringResource(R.string.itin_gps_searching)
                            }
                            Text(
                                text = telemetry,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            model.legs.forEachIndexed { idx, leg ->
                item(key = "sched_leg_$idx") {
                    FullTrainTimelineCard(
                        leg = leg,
                        tripDate = model.tripDate,
                        disruptions = disruptions
                    )
                }
                if (idx < model.legs.lastIndex) {
                    val wait = leg.transferWaitMinutesAfter
                    val isBreak = ItineraryBuilder.isBreakBetweenLegs(leg, model.legs[idx + 1], wait)
                    val gapIcon = if (isBreak) Icons.Default.FreeBreakfast else Icons.AutoMirrored.Filled.DirectionsWalk
                    item(key = "sched_wait_$idx") {
                        val gapTint = if (isBreak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                gapIcon,
                                contentDescription = null,
                                tint = gapTint,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = formatTransferWaitText(context, wait, leg.toName, compact = true, isBreak = isBreak),
                                style = MaterialTheme.typography.labelLarge,
                                color = gapTint,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }

    if (isOneUi) {
        val scheduleHazeState = remember { HazeState() }
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

        Box(modifier = Modifier.fillMaxSize()) {
            scheduleList(
                Modifier
                    .fillMaxSize()
                    .hazeSource(state = scheduleHazeState)
                    .background(MaterialTheme.colorScheme.background),
                PaddingValues(
                    top = statusTop + 76.dp,
                    bottom = 28.dp + navBottom
                )
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
            ) {
                OneUiProgressiveEdgeBlur(
                    hazeState = scheduleHazeState,
                    isTop = true,
                    modifier = Modifier.matchParentSize()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OneUiGlassIconButton(
                        hazeState = scheduleHazeState,
                        onClick = onBack,
                        blurRadius = OneUiGlassTokens.BLUR_SM_DP.dp,
                        shadowElevation = 6.dp,
                        isCompactPod = false,
                        tintColorOverride = pillTint,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .oneUiGlass(
                                hazeState = scheduleHazeState,
                                shape = RoundedCornerShape(26.dp),
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 6.dp,
                                isCompactPod = false,
                                tintColorOverride = pillTint
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = model.routeTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = model.summaryLeft,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.padding(start = 10.dp)
                        ) {
                            Text(
                                text = model.summaryRight,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = model.dateDisplay,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            // Colored summary top header inspired by ZSSK "Rozpis cesty"
            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        Text(
                            text = stringResource(R.string.itin_full_schedule_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.routeTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(model.summaryLeft, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(model.summaryRight, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(model.dateDisplay, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f))
                        }
                    }
                }
            }

            scheduleList(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                PaddingValues(bottom = 28.dp)
            )
        }
    }
}

@Composable
private fun FullTrainTimelineCard(
    leg: ItineraryLegModel,
    tripDate: LocalDate = LocalDate.now(),
    disruptions: List<TrainDisruption> = emptyList()
) {
    val context = LocalContext.current
    val overlay = remember(leg, tripDate, disruptions, context) {
        val activeIndices = leg.allStops.indices.filter { leg.allStops[it].isActiveSegment }.toSet()
        DisruptionTimelineAnalyzer.analyzeLeg(
            legTrainCode = leg.trainCode,
            stopNames = leg.allStops.map { it.name },
            activeStopIndices = activeIndices,
            allDisruptions = disruptions,
            tripDate = tripDate,
            depTime = leg.depTime,
            arrTime = leg.arrTime,
            context = context
        )
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(leg.trainCode, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    if (leg.trainName.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(leg.trainName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    leg.durationMinutes?.let { m ->
                        val d = if (m >= 60) {
                            stringResource(R.string.search_duration_hm, m / 60, m % 60)
                        } else {
                            stringResource(R.string.search_duration_m, m)
                        }
                        Text(d, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (leg.subtitleInfo.isNotBlank() || leg.wheelchairAccessible) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (leg.subtitleInfo.isNotBlank()) {
                        Text(
                            text = leg.subtitleInfo,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (leg.wheelchairAccessible) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Accessible,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = stringResource(R.string.itin_wheelchair_accessible),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }
            }

            if (overlay != null) {
                val topDisruption = overlay.disruptions.first()
                val (alertBg, alertFg, alertIcon) = when (overlay.primaryKind) {
                    StopSegmentDisruptionKind.CANCELLED -> Triple(
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                        Icons.Default.Cancel
                    )
                    StopSegmentDisruptionKind.NAD -> Triple(
                        Color(0xFFFFF3E0),
                        Color(0xFF9A3412),
                        Icons.Default.DirectionsBus
                    )
                    StopSegmentDisruptionKind.COACH_ORDER -> Triple(
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                        Icons.Default.SwapHoriz
                    )
                    StopSegmentDisruptionKind.PLANNED_INFO -> Triple(
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                        Icons.Default.Info
                    )
                    else -> Triple(
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                        MaterialTheme.colorScheme.onErrorContainer,
                        Icons.Default.Schedule
                    )
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = alertBg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(alertIcon, contentDescription = null, tint = alertFg, modifier = Modifier.size(16.dp))
                                Text(
                                    text = overlay.summaryBadge,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = alertFg
                                )
                            }
                            val ts = formatPlannedClosureWindow(context, topDisruption)
                            if (ts.isNotBlank()) {
                                Text(
                                    text = ts,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = alertFg.copy(alpha = 0.8f)
                                )
                            }
                        }
                        Text(
                            text = formatDisruptionBodyForDisplay(topDisruption, includeSectionPrefix = true),
                            style = MaterialTheme.typography.bodySmall,
                            color = alertFg
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            val primaryColor = MaterialTheme.colorScheme.primary
            val mutedColor = MaterialTheme.colorScheme.outlineVariant
            val nadColor = Color(0xFFE67E22)
            val cancelColor = MaterialTheme.colorScheme.error

            leg.allStops.forEachIndexed { i, stop ->
                val isFirst = i == 0
                val isLast = i == leg.allStops.lastIndex
                val isAffected = overlay != null && i in overlay.affectedStopIndices
                val prevAffected = overlay != null && (i - 1) in overlay.affectedStopIndices && isAffected
                val nextAffected = overlay != null && (i + 1) in overlay.affectedStopIndices && isAffected
                val prevActive = i > 0 && leg.allStops[i - 1].isActiveSegment && stop.isActiveSegment
                val nextActive = i < leg.allStops.lastIndex && stop.isActiveSegment && leg.allStops[i + 1].isActiveSegment
                val prevForeign = i > 0 && (leg.allStops[i - 1].isForeignContinuation || stop.isForeignContinuation)
                val nextForeign = i < leg.allStops.lastIndex && (stop.isForeignContinuation || leg.allStops[i + 1].isForeignContinuation)

                val affectedAccent = when (overlay?.primaryKind) {
                    StopSegmentDisruptionKind.NAD -> nadColor
                    StopSegmentDisruptionKind.CANCELLED -> cancelColor
                    else -> primaryColor
                }

                if (shouldInsertBorderCrossingBefore(leg.allStops, i)) {
                    val lineTint = when {
                        prevAffected -> affectedAccent
                        prevActive && prevForeign -> primaryColor.copy(alpha = 0.45f)
                        prevActive -> primaryColor
                        else -> mutedColor
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .width(26.dp)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .weight(1f)
                                    .background(lineTint)
                            )
                            Icon(
                                Icons.Default.Public,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(
                                    alpha = if (prevActive) 0.85f else 0.55f
                                ),
                                modifier = Modifier
                                    .padding(vertical = 2.dp)
                                    .size(14.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .weight(1f)
                                    .background(lineTint)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(
                                    alpha = if (prevActive) 0.72f else 0.42f
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.itin_border_crossing_separator),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Vertical timeline track (line stops cleanly at icon edges without crossing hollow centers)
                    Column(
                        modifier = Modifier
                            .width(26.dp)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .weight(1f)
                                .background(
                                    when {
                                        isFirst -> Color.Transparent
                                        prevAffected -> affectedAccent
                                        prevActive && prevForeign -> primaryColor.copy(alpha = 0.45f)
                                        prevActive -> primaryColor
                                        else -> mutedColor
                                    }
                                )
                        )
                        when {
                            stop.isBoardStop -> Icon(
                                Icons.Default.TripOrigin,
                                contentDescription = null,
                                tint = when {
                                    isAffected -> affectedAccent
                                    stop.isForeignContinuation -> primaryColor.copy(alpha = 0.65f)
                                    else -> primaryColor
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            stop.isAlightStop -> Icon(
                                Icons.Default.Place,
                                contentDescription = null,
                                tint = when {
                                    isAffected -> affectedAccent
                                    stop.isForeignContinuation -> primaryColor.copy(alpha = 0.65f)
                                    else -> primaryColor
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            else -> Box(
                                modifier = Modifier
                                    .size(if (stop.isActiveSegment) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isAffected -> affectedAccent
                                            stop.isActiveSegment && stop.isForeignContinuation -> primaryColor.copy(alpha = 0.65f)
                                            stop.isActiveSegment -> primaryColor
                                            else -> mutedColor
                                        }
                                    )
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .weight(1f)
                                .background(
                                    when {
                                        isLast -> Color.Transparent
                                        nextAffected -> affectedAccent
                                        nextActive && nextForeign -> primaryColor.copy(alpha = 0.45f)
                                        nextActive -> primaryColor
                                        else -> mutedColor
                                    }
                                )
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isStrikeCancelled = isAffected && overlay?.primaryKind == StopSegmentDisruptionKind.CANCELLED
                        Text(
                            text = stop.name,
                            style = if (stop.isBoardStop || stop.isAlightStop) {
                                MaterialTheme.typography.bodyMedium
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                            fontWeight = if (stop.isBoardStop || stop.isAlightStop) FontWeight.Bold else FontWeight.Normal,
                            textDecoration = if (isStrikeCancelled) TextDecoration.LineThrough else TextDecoration.None,
                            color = when {
                                isStrikeCancelled -> cancelColor
                                stop.isActiveSegment -> MaterialTheme.colorScheme.onSurface
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f)
                            },
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (stop.isBorderPoint) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.itin_border_point_tag),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (stop.isForeignContinuation) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = stringResource(R.string.itin_beyond_border_tag),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (isAffected && overlay?.primaryKind == StopSegmentDisruptionKind.NAD) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = nadColor.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = stringResource(R.string.itin_nad_tag),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF9A3412),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        val showBoth = stop.arrivalTime.isNotBlank() &&
                            stop.departureTime.isNotBlank() &&
                            stop.arrivalTime != stop.departureTime &&
                            !isFirst && !isLast
                        if (showBoth) {
                            Text(
                                text = stop.arrivalTime,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (stop.isActiveSegment) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Text(
                                text = stop.departureTime,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (stop.isBoardStop || stop.isAlightStop) FontWeight.Bold else FontWeight.Medium,
                                color = if (stop.isActiveSegment) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                            )
                        } else {
                            val singleTime = if (isLast || stop.isAlightStop) {
                                stop.arrivalTime.ifBlank { stop.departureTime }
                            } else {
                                stop.departureTime.ifBlank { stop.arrivalTime }
                            }
                            Text(
                                text = singleTime,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (stop.isBoardStop || stop.isAlightStop) FontWeight.Bold else FontWeight.Normal,
                                color = if (stop.isActiveSegment) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                            )
                        }
                    }
                }
            }

            if (leg.finalTerminal.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.itin_train_final_dest),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = leg.finalTerminal,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

private data class MapRailOverlayData(
    val rail: RailTrackGraph?,
    val fadedBgBands: List<FadedRailBand> = emptyList(),
    val legFullPaths: List<List<Pair<Double, Double>>>,
    val legActivePaths: List<List<Pair<Double, Double>>>
)

@Composable
private fun OfflineRouteMapCanvas(
    legs: List<ItineraryLegModel>,
    modifier: Modifier = Modifier,
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current),
    liveLat: Double? = null,
    liveLon: Double? = null
) {
    val context = LocalContext.current
    val basemap = remember(mapFocusMode) { SlovakiaBasemap.loadBasemapForMode(context, mapFocusMode) }
    val regions = basemap.primaryRegions
    val neighborCountries = basemap.neighborCountries
    var showFullOverview by remember { mutableStateOf(false) }

    val sanitizedLegStops = remember(legs) {
        legs.map { filterImplausibleStopCoordinates(it.allStops) }
    }
    val allPoints = remember(sanitizedLegStops) {
        sanitizedLegStops.flatten()
    }
    val initialRailData = remember(sanitizedLegStops) {
        MapRailOverlayData(
            rail = null,
            legFullPaths = sanitizedLegStops.map { pts -> pts.map { it.lat to it.lon } },
            legActivePaths = sanitizedLegStops.map { pts -> pts.filter { it.isActiveSegment }.map { it.lat to it.lon } }
        )
    }
    val railData by produceState(initialValue = initialRailData, context, sanitizedLegStops, regions, mapFocusMode) {
        val loaded = withContext(Dispatchers.Default) {
            val rail = RailTrackNetwork.load(
                context = context,
                includeSlovakia = mapFocusMode.includeSlovakia,
                includeCzechia = mapFocusMode.includeCzechia
            )
            if (rail == null) {
                initialRailData
            } else {
                MapRailOverlayData(
                    rail = rail,
                    fadedBgBands = BackgroundRailFade.getCachedBands(rail, regions),
                    legFullPaths = sanitizedLegStops.map { rawStops ->
                        val pts = rawStops.map { it.lat to it.lon }
                        if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                    },
                    legActivePaths = sanitizedLegStops.map { rawStops ->
                        val pts = rawStops.filter { it.isActiveSegment }.map { it.lat to it.lon }
                        if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                    }
                )
            }
        }
        value = loaded
    }

    val isLightMap = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val seaBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val neighborLandFill = MaterialTheme.colorScheme.surfaceContainer
    val neighborBorder = if (isLightMap) {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.32f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
    }
    val landFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val regionBorder = if (isLightMap) {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.38f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val countryBorder = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    val backgroundRailColor = if (isLightMap) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.40f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val inactivePathColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val activePathColor = MaterialTheme.colorScheme.primary
    val markerCenterColor = MaterialTheme.colorScheme.onPrimary
    val cityDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val foreignCityDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
    val cityTextArgb = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val foreignCityTextArgb = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f).toArgb()
    val stopTextArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    val haloArgb = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f).toArgb()

    var toggleButtonHeightPx by remember { mutableIntStateOf(0) }

    Box(modifier = modifier.background(seaBg)) {
        if (allPoints.size < 2 && regions.isEmpty()) {
            Text(
                text = stringResource(R.string.itin_gps_map_unavailable),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
            return@Box
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val viewport = computeRouteMapViewport(allPoints, showFullOverview, mapFocusMode)
            val minLat = viewport.minLat
            val maxLat = viewport.maxLat
            val minLon = viewport.minLon
            val maxLon = viewport.maxLon

            val bottomOverlayInsetPx = if (toggleButtonHeightPx > 0) {
                toggleButtonHeightPx.toFloat() + 8.dp.toPx()
            } else {
                36.dp.toPx()
            }
            val projection = computeMapCanvasProjection(
                viewport = viewport,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                horizontalPadPx = 10.dp.toPx(),
                topPadPx = 8.dp.toPx(),
                bottomPadPx = 8.dp.toPx(),
                bottomOverlayInsetPx = bottomOverlayInsetPx
            )
            val cosLat = projection.cosLat
            val scale = projection.scale
            val offsetX = projection.offsetX
            val offsetY = projection.offsetY

            fun toOffset(lat: Double, lon: Double): Offset {
                val x = offsetX + ((lon - minLon) * cosLat).toFloat() * scale
                val y = offsetY + (maxLat - lat).toFloat() * scale
                return Offset(x, y)
            }

            // 0. Draw Central European neighboring countries underneath Slovakia
            val cullMinLon = minLon - 0.5
            val cullMaxLon = maxLon + 0.5
            val cullMinLat = minLat - 0.5
            val cullMaxLat = maxLat + 0.5
            val neighborStroke = Stroke(width = 0.95.dp.toPx())
            for (country in neighborCountries) {
                for (ring in country.rings) {
                    var rMinLon = Double.POSITIVE_INFINITY
                    var rMaxLon = Double.NEGATIVE_INFINITY
                    var rMinLat = Double.POSITIVE_INFINITY
                    var rMaxLat = Double.NEGATIVE_INFINITY
                    for ((lon, lat) in ring) {
                        if (lon < rMinLon) rMinLon = lon
                        if (lon > rMaxLon) rMaxLon = lon
                        if (lat < rMinLat) rMinLat = lat
                        if (lat > rMaxLat) rMaxLat = lat
                    }
                    if (rMaxLon < cullMinLon || rMinLon > cullMaxLon || rMaxLat < cullMinLat || rMinLat > cullMaxLat) {
                        continue
                    }
                    val polyPath = Path()
                    ring.forEachIndexed { idx, (lon, lat) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) polyPath.moveTo(o.x, o.y) else polyPath.lineTo(o.x, o.y)
                    }
                    polyPath.close()
                    drawPath(polyPath, neighborLandFill)
                    drawPath(polyPath, neighborBorder, style = neighborStroke)
                }
            }

            // 1. Draw Slovakia's 8 regions (land fill + regional borders)
            for (region in regions) {
                for (ring in region.rings) {
                    val polyPath = Path()
                    ring.forEachIndexed { idx, (lon, lat) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) polyPath.moveTo(o.x, o.y) else polyPath.lineTo(o.x, o.y)
                    }
                    polyPath.close()
                    drawPath(polyPath, landFill)
                    drawPath(polyPath, regionBorder, style = Stroke(width = 1.1.dp.toPx()))
                }
            }

            // Subtle outer emphasis on primary country polygons (SK / CZ national border)
            val outlineStroke = Stroke(width = 0.95.dp.toPx())
            for (country in basemap.primaryCountryOutlines) {
                for (ring in country.rings) {
                    val polyPath = Path()
                    ring.forEachIndexed { idx, (lon, lat) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) polyPath.moveTo(o.x, o.y) else polyPath.lineTo(o.x, o.y)
                    }
                    polyPath.close()
                    drawPath(polyPath, countryBorder, style = outlineStroke)
                }
            }

            // 1b. Subtle background OSM railway network clipped to view bounds and faded outside Slovakia
            val fadedBgBands = railData.fadedBgBands
            if (fadedBgBands.isNotEmpty()) {
                val railStroke = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round)
                for (band in fadedBgBands) {
                    val p = Path()
                    var hasVisible = false
                    for (poly in band.polylines) {
                        if (poly.maxLat < minLat || poly.minLat > maxLat ||
                            poly.maxLon < minLon || poly.minLon > maxLon
                        ) {
                            continue
                        }
                        hasVisible = true
                        poly.points.forEachIndexed { idx, (lat, lon) ->
                            val o = toOffset(lat, lon)
                            if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                        }
                    }
                    if (hasVisible) {
                        drawPath(
                            p,
                            backgroundRailColor.copy(alpha = backgroundRailColor.alpha * band.alphaMultiplier),
                            style = railStroke
                        )
                    }
                }
            }

            // 2. Text paints & collision tracking
            val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cityTextArgb
                textSize = 9.5.dp.toPx()
            }
            val foreignCityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = foreignCityTextArgb
                textSize = 9.2.dp.toPx()
            }
            val stopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stopTextArgb
                textSize = 11.dp.toPx()
                isFakeBoldText = true
            }
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = haloArgb
                style = Paint.Style.STROKE
                strokeWidth = 3.dp.toPx()
                textSize = 11.dp.toPx()
                isFakeBoldText = true
            }

            fun overlapArea(a: RectF, b: RectF): Float {
                val ix = minOf(a.right, b.right) - maxOf(a.left, b.left)
                if (ix <= 0f) return 0f
                val iy = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                if (iy <= 0f) return 0f
                return ix * iy
            }

            fun totalOverlapArea(rect: RectF, others: List<RectF>): Float {
                var sum = 0f
                for (oRect in others) {
                    sum += overlapArea(rect, oRect)
                }
                return sum
            }

            // 3. Draw train paths (full dashed train + bold active journey segment along OSM rails)
            val dashed = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            val occupiedRects = ArrayList<RectF>()
            val dotPad = 7.dp.toPx()
            data class StopLabelCandidate(val name: String, val offset: Offset, val priority: Int)
            val stopLabelCandidates = LinkedHashMap<String, StopLabelCandidate>()

            sanitizedLegStops.forEachIndexed { legIdx, pts ->
                val fullPts = railData.legFullPaths.getOrNull(legIdx).orEmpty()
                if (fullPts.size >= 2) {
                    val fullPath = Path()
                    fullPts.forEachIndexed { i, (lat, lon) ->
                        val o = toOffset(lat, lon)
                        if (i == 0) fullPath.moveTo(o.x, o.y) else fullPath.lineTo(o.x, o.y)
                    }
                    drawPath(fullPath, inactivePathColor, style = Stroke(width = 2.6.dp.toPx(), pathEffect = dashed, cap = StrokeCap.Round))
                }

                val activePts = railData.legActivePaths.getOrNull(legIdx).orEmpty()
                if (activePts.size >= 2) {
                    val activePath = Path()
                    activePts.forEachIndexed { i, (lat, lon) ->
                        val o = toOffset(lat, lon)
                        if (i == 0) activePath.moveTo(o.x, o.y) else activePath.lineTo(o.x, o.y)
                    }
                    drawPath(activePath, activePathColor, style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round))
                }

                // Boarding, border & alighting nodes
                val activeGeoPts = pts.filter { it.isActiveSegment }
                val firstActiveGeo = activeGeoPts.firstOrNull()
                val lastActiveGeo = activeGeoPts.lastOrNull()
                pts.filter { p ->
                    p.isBoardStop || p.isAlightStop || p.isBorderPoint ||
                        p === firstActiveGeo || p === lastActiveGeo
                }.forEach { p ->
                    val o = toOffset(p.lat, p.lon)
                    if (o.x !in -12f..(size.width + 12f) || o.y !in -12f..(size.height + 12f)) return@forEach
                    drawCircle(activePathColor, radius = 6.dp.toPx(), center = o)
                    drawCircle(markerCenterColor, radius = 2.6.dp.toPx(), center = o)
                    occupiedRects.add(RectF(o.x - dotPad, o.y - dotPad, o.x + dotPad, o.y + dotPad))
                    val priority = when {
                        p.isBoardStop || p.isAlightStop -> 0
                        p.isBorderPoint -> 1
                        else -> 2
                    }
                    val existing = stopLabelCandidates[p.name]
                    if (existing == null || priority < existing.priority) {
                        stopLabelCandidates[p.name] = StopLabelCandidate(p.name, o, priority)
                    }
                }
            }

            // 3b. Place unique stop labels using 4-corner collision avoidance
            val stopFm = stopPaint.fontMetrics
            val stopAscent = -stopFm.ascent
            val stopDescent = stopFm.descent
            val stopTextH = stopAscent + stopDescent
            val marginX = 6.dp.toPx()
            val marginTop = 6.dp.toPx()
            val marginBottom = 6.dp.toPx()
            val offsetXGap = 8.dp.toPx()
            val offsetYGap = 6.dp.toPx()
            val padRect = 2.dp.toPx()

            val orderedStopLabels = stopLabelCandidates.values.sortedBy { it.priority }
            for (cand in orderedStopLabels) {
                val textW = stopPaint.measureText(cand.name)
                val maxLeft = (size.width - marginX - textW).coerceAtLeast(marginX)
                val maxTop = (size.height - marginBottom - stopTextH).coerceAtLeast(marginTop)
                val rawPositions = arrayOf(
                    // 1. right-above
                    (cand.offset.x + offsetXGap) to (cand.offset.y - offsetYGap - stopTextH),
                    // 2. right-below
                    (cand.offset.x + offsetXGap) to (cand.offset.y + offsetYGap),
                    // 3. left-above
                    (cand.offset.x - offsetXGap - textW) to (cand.offset.y - offsetYGap - stopTextH),
                    // 4. left-below
                    (cand.offset.x - offsetXGap - textW) to (cand.offset.y + offsetYGap)
                )
                var bestRect: RectF? = null
                var bestBaselineY = 0f
                var bestOverlap = Float.POSITIVE_INFINITY
                for ((rawLeft, rawTop) in rawPositions) {
                    val left = rawLeft.coerceIn(marginX, maxLeft)
                    val top = rawTop.coerceIn(marginTop, maxTop)
                    val rect = RectF(left, top, left + textW, top + stopTextH)
                    val ov = totalOverlapArea(rect, occupiedRects)
                    if (ov < bestOverlap) {
                        bestOverlap = ov
                        bestRect = rect
                        bestBaselineY = top + stopAscent
                        if (ov == 0f) break
                    }
                }
                val chosen = bestRect ?: continue
                drawContext.canvas.nativeCanvas.drawText(cand.name, chosen.left, bestBaselineY, haloPaint)
                drawContext.canvas.nativeCanvas.drawText(cand.name, chosen.left, bestBaselineY, stopPaint)
                occupiedRects.add(
                    RectF(
                        chosen.left - padRect,
                        chosen.top - padRect,
                        chosen.right + padRect,
                        chosen.bottom + padRect
                    )
                )
            }

            // 3c. Reference major cities drawn AFTER stop labels, skipping any overlap with occupied rects
            fun drawReferenceCities(
                cities: List<CityMarker>,
                dotColor: Color,
                textPaint: Paint
            ) {
                val fm = textPaint.fontMetrics
                val ascent = -fm.ascent
                val descent = fm.descent
                val cityGap = 5.dp.toPx()
                val dotRadius = 2.1.dp.toPx()
                val cityPad = 2.dp.toPx()
                for (city in cities) {
                    val o = toOffset(city.lat, city.lon)
                    val cityW = textPaint.measureText(city.name)
                    val baselineY = o.y + 3.dp.toPx()
                    val left = o.x - dotRadius
                    val right = o.x + cityGap + cityW
                    val top = minOf(o.y - dotRadius, baselineY - ascent)
                    val bottom = maxOf(o.y + dotRadius, baselineY + descent)
                    if (left < 6.dp.toPx() || right > size.width - 6.dp.toPx() ||
                        top < 4.dp.toPx() || bottom > size.height - 4.dp.toPx()
                    ) continue
                    val cityRect = RectF(left, top, right, bottom)
                    if (occupiedRects.any { RectF.intersects(cityRect, it) }) continue
                    drawCircle(dotColor, radius = dotRadius, center = o)
                    drawContext.canvas.nativeCanvas.drawText(city.name, o.x + cityGap, baselineY, textPaint)
                    occupiedRects.add(
                        RectF(
                            left - cityPad,
                            top - cityPad,
                            right + cityPad,
                            bottom + cityPad
                        )
                    )
                }
            }

            val primaryCities = when (mapFocusMode) {
                MapFocusMode.SK_ONLY -> SlovakiaBasemap.majorCities
                MapFocusMode.CS_BOTH -> SlovakiaBasemap.majorCities + SlovakiaBasemap.majorCzechCities
                MapFocusMode.CZ_ONLY -> SlovakiaBasemap.majorCzechCities
            }
            val foreignCities = when (mapFocusMode) {
                MapFocusMode.SK_ONLY -> SlovakiaBasemap.europeanCities
                MapFocusMode.CS_BOTH -> SlovakiaBasemap.nonCsEuropeanCities
                MapFocusMode.CZ_ONLY -> SlovakiaBasemap.majorCities + SlovakiaBasemap.nonCsEuropeanCities
            }
            drawReferenceCities(primaryCities, cityDotColor, cityPaint)
            if (neighborCountries.isNotEmpty()) {
                drawReferenceCities(foreignCities, foreignCityDotColor, foreignCityPaint)
            }

            // 4. Optional live GPS position dot (on-demand only)
            if (liveLat != null && liveLon != null) {
                val liveOffset = toOffset(liveLat, liveLon)
                drawCircle(Color(0xFF3E91FF).copy(alpha = 0.25f), radius = 14.dp.toPx(), center = liveOffset)
                drawCircle(Color.White, radius = 7.dp.toPx(), center = liveOffset)
                drawCircle(Color(0xFF1A73E8), radius = 5.dp.toPx(), center = liveOffset)
            }
        }

        val attribution = buildList {
            if (railData.rail != null) add("© OSM")
            if (neighborCountries.isNotEmpty()) add("Natural Earth")
            if (mapFocusMode.includeCzechia) add("geoBoundaries")
        }.joinToString(" • ").takeIf { it.isNotEmpty() }
        if (attribution != null) {
            Text(
                text = attribution,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        // 1-tap toggle between zoomed route and full overview (SK / CZ & SK / CZ)
        val overviewLabelRes = when (mapFocusMode) {
            MapFocusMode.SK_ONLY -> R.string.itin_map_full_sk
            MapFocusMode.CS_BOTH -> R.string.itin_map_full_cs
            MapFocusMode.CZ_ONLY -> R.string.itin_map_full_cz
        }
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            shape = RoundedCornerShape(10.dp),
            tonalElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .onSizeChanged { toggleButtonHeightPx = it.height }
                .clip(RoundedCornerShape(10.dp))
                .clickable { showFullOverview = !showFullOverview }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Icon(
                    imageVector = if (showFullOverview) Icons.Default.ZoomIn else Icons.Default.Map,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(
                        if (showFullOverview) R.string.itin_map_route_detail else overviewLabelRes
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private fun formatTransferWaitText(
    context: Context,
    waitMinutes: Int?,
    transferStation: String,
    compact: Boolean,
    isBreak: Boolean = false
): String {
    if (isBreak) {
        if (waitMinutes == null) {
            return if (transferStation.isNotBlank()) {
                context.getString(R.string.itin_break_named, transferStation)
            } else {
                context.getString(R.string.itin_break_plain)
            }
        }
        val dur = if (waitMinutes >= 60) {
            context.getString(R.string.search_duration_hm, waitMinutes / 60, waitMinutes % 60)
        } else {
            context.resources.getQuantityString(R.plurals.itin_transfer_wait_minutes, waitMinutes, waitMinutes)
        }
        return if (compact) dur else context.getString(R.string.itin_break_hm, dur)
    }
    if (waitMinutes == null) {
        return if (transferStation.isNotBlank()) {
            context.getString(R.string.itin_transfer_named, transferStation)
        } else {
            context.getString(R.string.itin_transfer_plain)
        }
    }
    if (waitMinutes >= 60) {
        val hm = context.getString(R.string.search_duration_hm, waitMinutes / 60, waitMinutes % 60)
        return if (compact) hm else context.getString(R.string.itin_transfer_layover_hm, hm)
    }
    val unit = context.resources.getQuantityString(R.plurals.itin_transfer_wait_minutes, waitMinutes, waitMinutes)
    return if (compact) unit else context.getString(R.string.itin_transfer_wait_full, unit)
}

private fun WeatherCondition.toIcon() = when (this) {
    WeatherCondition.CLEAR -> Icons.Default.WbSunny
    WeatherCondition.PARTLY_CLOUDY -> Icons.Default.WbCloudy
    WeatherCondition.CLOUDY -> Icons.Default.Cloud
    WeatherCondition.FOG -> Icons.Default.Dehaze
    WeatherCondition.DRIZZLE -> Icons.Default.Grain
    WeatherCondition.RAIN -> Icons.Default.WaterDrop
    WeatherCondition.SNOW -> Icons.Default.AcUnit
    WeatherCondition.THUNDERSTORM -> Icons.Default.Thunderstorm
    WeatherCondition.VARIABLE -> Icons.Default.FilterDrama
}

@Composable
private fun HeroRailwayBanner(
    banner: RouteBannerAsset,
    isDark: Boolean,
    surfaceBg: Color = MaterialTheme.colorScheme.background,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Image(
            painter = painterResource(banner.drawableRes),
            contentDescription = stringResource(banner.titleRes),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // Theme-matched top gradient so status bar icons and back button stay legible
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (isDark) 0.30f else 0.34f)
                .align(Alignment.TopCenter)
                .background(
                    if (isDark) {
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.44f), Color.Transparent)
                        )
                    } else {
                        Brush.verticalGradient(
                            0.0f to surfaceBg.copy(alpha = 0.82f),
                            0.55f to surfaceBg.copy(alpha = 0.42f),
                            1.0f to Color.Transparent
                        )
                    }
                )
        )
        // Theme-matched bottom scrim melting smoothly into the detail surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (isDark) 0.56f else 0.58f)
                .align(Alignment.BottomCenter)
                .background(
                    if (isDark) {
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.45f to Color.Black.copy(alpha = 0.46f),
                            1.0f to surfaceBg.copy(alpha = 0.92f)
                        )
                    } else {
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.42f to surfaceBg.copy(alpha = 0.66f),
                            0.78f to surfaceBg.copy(alpha = 0.90f),
                            1.0f to surfaceBg
                        )
                    }
                )
        )
    }
}
