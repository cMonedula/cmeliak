package sk.cmeliak.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Paint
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.trip.CalendarExporter
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.TripAlarmReceiver
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiBlurTier
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiColorTokens
import sk.cmeliak.app.ui.theme.OneUiGlassCapsuleButton
import sk.cmeliak.app.ui.theme.OneUiGlassIconButton
import sk.cmeliak.app.ui.theme.OneUiGlassTokens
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
    val isAlightStop: Boolean
)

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
    val carrier: Carrier = Carrier.ZSSK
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

    private val SK_DAY_FMT = DateTimeFormatter.ofPattern("EEEE dd.MM.yyyy", Locale.forLanguageTag("sk-SK"))
    private val KM_REGEX = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val CLASS_REGEX = Regex("""([12])\.\s*tr\.?""", RegexOption.IGNORE_CASE)

    /**
     * Converts cryptic ZSSK tariff strings like "Km: 54 NO-R-2.tr." into clean Slovak "54 km • 2. trieda".
     */
    fun formatReadableLegInfo(rawInfo: String, fallbackClass: String = ""): String {
        val km = KM_REGEX.find(rawInfo)?.groupValues?.getOrNull(1)
        val clsNum = CLASS_REGEX.find(rawInfo)?.groupValues?.getOrNull(1)
            ?: CLASS_REGEX.find(fallbackClass)?.groupValues?.getOrNull(1)
        if (km != null || clsNum != null) {
            return listOfNotNull(
                km?.let { "$it km" },
                clsNum?.let { "$it. trieda" }
            ).joinToString(" • ")
        }
        return rawInfo.trim().ifBlank { fallbackClass.trim() }
    }

    fun fromJourney(journey: Journey, graph: GtfsGraph?): ItineraryModel {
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
                        isAlightStop = i == alightIdx
                    )
                }
            } else {
                listOf(
                    ItineraryStopPoint(leg.fromStop.name, "", formatGtfsTime(leg.depSec), leg.fromStop.lat, leg.fromStop.lon, true, true, false),
                    ItineraryStopPoint(leg.toStop.name, formatGtfsTime(leg.arrSec), "", leg.toStop.lat, leg.toStop.lon, true, false, true)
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
                carrier = Carrier.detect(leg.trip.route, leg.trainLabel, leg.trip.headsign)
            )
        }

        val durH = journey.durationMinutes / 60
        val durM = journey.durationMinutes % 60
        val durStr = if (durH > 0) "${durH}h ${durM}m" else "${durM} min"
        val trStr = if (journey.transfersCount == 0) "priamy spoj" else "${journey.transfersCount}× prestup"

        val zone = ZoneId.of("Europe/Bratislava")
        val dayStartMs = journey.date.atStartOfDay(zone).toInstant().toEpochMilli()
        val depMs = dayStartMs + journey.depSec * 1000L
        val arrMs = dayStartMs + journey.arrSec * 1000L

        return ItineraryModel(
            routeTitle = "${journey.origin.name} – ${journey.destination.name}",
            dateDisplay = journey.date.format(SK_DAY_FMT).replaceFirstChar { it.uppercase() },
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

    fun fromTickets(tickets: List<StoredTicket>, graph: GtfsGraph?): ItineraryModel {
        val first = tickets.firstOrNull()
        val last = tickets.lastOrNull()
        val routeTitle = if (first != null && last != null && first.origin.isNotBlank() && last.destination.isNotBlank()) {
            "${first.origin} – ${last.destination}"
        } else {
            first?.title ?: "Trasa"
        }

        val allLegModels = ArrayList<ItineraryLegModel>()
        val rawLegs = tickets.flatMap { t ->
            if (t.legs.isNotEmpty()) {
                t.legs.map { l -> Triple(t, l.train, l.from to l.to) to l.info }
            } else {
                listOf(Triple(t, t.trainsSummary.ifBlank { "Vlak" }, t.origin to t.destination) to t.travelClass)
            }
        }

        rawLegs.forEach { (triple, extraInfo) ->
            val (ticket, trainLabel, pair) = triple
            val (fromName, toName) = pair
            val matchedTrip = graph?.matchTicketLegToTrip(trainLabel, fromName, toName)
            val fullStops = matchedTrip?.let { graph.getFullStopsForTrip(it.index) }.orEmpty()

            val normFrom = normalizeSk(fromName)
            val normTo = normalizeSk(toName)
            val boardIdx = fullStops.indexOfFirst { it.stop.normalizedName.startsWith(normFrom) }
            val alightIdx = fullStops.indexOfLast { it.stop.normalizedName.startsWith(normTo) }

            // If exact train matched both origin & destination in GTFS, use full train stops directly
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
                allLegModels.add(
                    ItineraryLegModel(
                        trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                        trainName = matchedTrip?.route?.longName.orEmpty(),
                        agencyName = matchedTrip?.route?.agencyName ?: "ZSSK",
                        fromName = fullStops[boardIdx].stop.name,
                        toName = fullStops[alightIdx].stop.name,
                        depTime = formatGtfsTime(depSec),
                        arrTime = formatGtfsTime(arrSec),
                        durationMinutes = durMin,
                        subtitleInfo = formatReadableLegInfo(extraInfo, ticket.travelClass),
                        finalTerminal = fullStops.lastOrNull()?.stop?.name ?: toName,
                        allStops = stopPoints,
                        transferWaitMinutesAfter = null
                    )
                )
            } else {
                // Fallback: use CSA router on the ticket's date & departure time to resolve the actual route (e.g. R 933 split/reroute)
                val fallbackJourney = findFallbackJourneyForTicketLeg(graph, ticket, fromName, toName)
                if (fallbackJourney != null) {
                    val resolved = fromJourney(fallbackJourney, graph)
                    allLegModels.addAll(resolved.legs)
                } else {
                    // Still display available GTFS stops of the train if boardIdx was found, or origin->dest coordinates
                    val origStop = graph?.searchStops(fromName, 1)?.firstOrNull()
                    val destStop = graph?.searchStops(toName, 1)?.firstOrNull()
                    val depStr = ticket.validFromDisplay.substringAfter(' ', "")
                    val stopPoints = if (fullStops.isNotEmpty() && boardIdx >= 0) {
                        fullStops.mapIndexed { i, st ->
                            ItineraryStopPoint(
                                name = st.stop.name,
                                arrivalTime = formatGtfsTime(st.arrivalSec),
                                departureTime = formatGtfsTime(st.departureSec),
                                lat = st.stop.lat,
                                lon = st.stop.lon,
                                isActiveSegment = i >= boardIdx,
                                isBoardStop = i == boardIdx,
                                isAlightStop = i == fullStops.lastIndex
                            )
                        }
                    } else if (origStop != null && destStop != null) {
                        listOf(
                            ItineraryStopPoint(origStop.name, "", depStr, origStop.lat, origStop.lon, true, true, false),
                            ItineraryStopPoint(destStop.name, "", "", destStop.lat, destStop.lon, true, false, true)
                        )
                    } else emptyList()

                    allLegModels.add(
                        ItineraryLegModel(
                            trainCode = matchedTrip?.route?.shortName?.ifBlank { trainLabel } ?: trainLabel,
                            trainName = matchedTrip?.route?.longName.orEmpty(),
                            agencyName = matchedTrip?.route?.agencyName ?: "ZSSK",
                            fromName = origStop?.name ?: fromName,
                            toName = destStop?.name ?: toName,
                            depTime = depStr,
                            arrTime = "",
                            durationMinutes = null,
                            subtitleInfo = formatReadableLegInfo(extraInfo, ticket.travelClass),
                            finalTerminal = fullStops.lastOrNull()?.stop?.name ?: toName,
                            allStops = stopPoints,
                            transferWaitMinutesAfter = null
                        )
                    )
                }
            }
        }

        // Fill in transfer wait minutes between consecutive enriched legs
        val finalLegs = allLegModels.mapIndexed { idx, leg ->
            if (idx < allLegModels.lastIndex && leg.arrTime.contains(':') && allLegModels[idx + 1].depTime.contains(':')) {
                val arrS = parseGtfsTimeToSec(leg.arrTime)
                val nextDepS = parseGtfsTimeToSec(allLegModels[idx + 1].depTime)
                val diff = ((nextDepS - arrS) / 60).takeIf { it in 1..600 }
                leg.copy(transferWaitMinutesAfter = diff)
            } else leg
        }

        val transfers = (finalLegs.size - 1).coerceAtLeast(0)
        val firstDep = finalLegs.firstOrNull()?.depTime.orEmpty()
        val lastArr = finalLegs.lastOrNull()?.arrTime.orEmpty()

        val zone = ZoneId.of("Europe/Bratislava")
        val tripDate = if (first != null && first.departureEpochMillis > 0L) {
            Instant.ofEpochMilli(first.departureEpochMillis).atZone(zone).toLocalDate()
        } else LocalDate.now()
        val dayStartMs = tripDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val depMs = if (firstDep.contains(':')) dayStartMs + parseGtfsTimeToSec(firstDep) * 1000L else (first?.departureEpochMillis ?: 0L)
        val arrMs = if (lastArr.contains(':')) dayStartMs + parseGtfsTimeToSec(lastArr) * 1000L else (last?.arrivalEpochMillis ?: 0L)
        val lastStopPt = finalLegs.lastOrNull()?.allStops?.lastOrNull { it.isAlightStop }
            ?: finalLegs.lastOrNull()?.allStops?.lastOrNull()
        val arrHour = if (lastArr.contains(':')) (parseGtfsTimeToSec(lastArr) / 3600).coerceIn(0, 23) else 12

        return ItineraryModel(
            routeTitle = routeTitle,
            dateDisplay = first?.validFromDisplay?.substringBefore(' ') ?: "",
            summaryLeft = if (transfers == 0) "Priamy spoj" else "$transfers× prestup (${tickets.size} lístky)",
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

    private fun findFallbackJourneyForTicketLeg(
        graph: GtfsGraph?,
        ticket: StoredTicket,
        fromName: String,
        toName: String
    ): Journey? {
        if (graph == null) return null
        val origStop = graph.searchStops(fromName, 1).firstOrNull() ?: return null
        val destStop = graph.searchStops(toName, 1).firstOrNull() ?: return null
        val zone = java.time.ZoneId.of("Europe/Bratislava")
        val dt = if (ticket.departureEpochMillis > 0L) {
            java.time.Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(zone)
        } else {
            java.time.ZonedDateTime.now(zone)
        }
        val depSec = (dt.toLocalTime().toSecondOfDay() - 300).coerceAtLeast(0)
        val router = CsaRouter(graph)
        return router.search(
            originStopIndex = origStop.index,
            destStopIndex = destStop.index,
            date = dt.toLocalDate(),
            earliestDepSec = depSec,
            maxResults = 1
        ).journeys.firstOrNull()
    }
}

@Composable
fun RouteItineraryDialog(
    model: ItineraryModel,
    showTicketButton: Boolean,
    isPinnedToNowBar: Boolean = false,
    onOpenTicket: (() -> Unit)? = null,
    onPinToNowBar: (() -> Unit)? = null,
    onEditRoute: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var showFullSchedule by remember { mutableStateOf(false) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backFromLeft by remember { mutableStateOf(true) }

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
                onOpenTicket = onOpenTicket,
                onPinToNowBar = onPinToNowBar,
                onEditRoute = onEditRoute,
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
                    onBack = { showFullSchedule = false }
                )
            }
        }
    }
}

@Composable
private fun RouteOverviewScreen(
    model: ItineraryModel,
    showTicketButton: Boolean,
    isPinnedToNowBar: Boolean,
    onOpenTicket: (() -> Unit)?,
    onPinToNowBar: (() -> Unit)?,
    onEditRoute: (() -> Unit)?,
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        ) {
            HeroRailwayBanner(
                banner = heroBanner,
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
                    tintColorOverride = pillTint,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(12.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Späť",
                        tint = MaterialTheme.colorScheme.onSurface,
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
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Späť", tint = Color.White)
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
                        color = Color.White
                    )
                    if (model.dateDisplay.isNotBlank()) {
                        Text(
                            text = model.dateDisplay,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
                if (showTicketButton && onOpenTicket != null) {
                    Spacer(Modifier.width(8.dp))
                    if (isOneUi) {
                        OneUiGlassCapsuleButton(
                            hazeState = heroHazeState,
                            onClick = onOpenTicket,
                            blurRadius = OneUiGlassTokens.BLUR_MD_DP.dp,
                            shadowElevation = 6.dp,
                            isCompactPod = false,
                            tintColorOverride = pillTint
                        ) {
                            Icon(
                                Icons.Default.ConfirmationNumber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Doklad",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onOpenTicket,
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.35f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Default.ConfirmationNumber, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Doklad", fontWeight = FontWeight.Bold)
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
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val onAlarmClick = {
                        val ok = TripAlarmReceiver.scheduleAlarm(
                            context = context,
                            triggerAtMillis = model.arrivalEpochMs - 5 * 60_000L,
                            title = "Priprav sa na výstup: ${model.destName}",
                            body = "Vlak prichádza o 5 minút (${model.legs.lastOrNull()?.arrTime ?: ""}).",
                            requestCode = 8811
                        )
                        Toast.makeText(
                            context,
                            if (ok) "Budík nastavený 5 min pred príchodom do ${model.destName}" else "Čas príchodu už uplynul.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    val onReminderClick = {
                        val ok = TripAlarmReceiver.scheduleAlarm(
                            context = context,
                            triggerAtMillis = model.departureEpochMs - 15 * 60_000L,
                            title = "Odchod o 15 min: ${model.routeTitle}",
                            body = "Vlak ${model.legs.firstOrNull()?.trainCode ?: ""} odchádza o ${model.legs.firstOrNull()?.depTime ?: ""}.",
                            requestCode = 8812
                        )
                        Toast.makeText(
                            context,
                            if (ok) "Pripomienka nastavená 15 min pred odchodom" else "Čas odchodu už uplynul.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    val onShareClick = {
                        val legsSummary = model.legs.joinToString(" → ") {
                            "${it.trainCode} (${it.depTime} ${it.fromName} → ${it.arrTime} ${it.toName})"
                        }
                        val shareText = "${model.routeTitle} (${model.dateDisplay})\n$legsSummary"
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Zdieľať spoj"))
                    }
                    val onCalendarClick = { CalendarExporter.exportToCalendar(context, model) }

                    if (isOneUi) {
                        item {
                            OneUiChipPill(
                                label = "Budík výstup",
                                leadingIcon = Icons.Default.Alarm,
                                onClick = onAlarmClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = "-15m odchod",
                                leadingIcon = Icons.Default.Notifications,
                                onClick = onReminderClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = "Zdieľať",
                                leadingIcon = Icons.Default.Share,
                                onClick = onShareClick
                            )
                        }
                        item {
                            OneUiChipPill(
                                label = "Kalendár",
                                leadingIcon = Icons.Default.CalendarMonth,
                                onClick = onCalendarClick
                            )
                        }
                        if (onEditRoute != null) {
                            item {
                                OneUiChipPill(
                                    label = "Upraviť trasu",
                                    leadingIcon = Icons.Default.EditRoad,
                                    onClick = onEditRoute
                                )
                            }
                        }
                    } else {
                        item {
                            AssistChip(
                                onClick = onAlarmClick,
                                leadingIcon = { Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Budík výstup") }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onReminderClick,
                                leadingIcon = { Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("-15m odchod") }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onShareClick,
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Zdieľať") }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onCalendarClick,
                                leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Kalendár") }
                            )
                        }
                        if (onEditRoute != null) {
                            item {
                                AssistChip(
                                    onClick = onEditRoute,
                                    leadingIcon = { Icon(Icons.Default.EditRoad, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    label = { Text("Upraviť trasu") }
                                )
                            }
                        }
                    }
                }
            }

            // Open-Meteo Destination Arrival Weather Card
            arrivalWeather?.let { w ->
                item {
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
                                contentDescription = w.descriptionSk,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${w.temperatureC} °C • ${w.descriptionSk} v ${model.destName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "Predpoveď na príchod (${model.legs.lastOrNull()?.arrTime ?: "${model.arrivalHour}:00"}) • zrážky ${w.precipProbability} %",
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
                    text = "Spojenia",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }

            model.legs.forEachIndexed { idx, leg ->
                item(key = "leg_$idx") {
                    OverviewLegCard(leg)
                }
                val wait = leg.transferWaitMinutesAfter
                if (wait != null) {
                    item(key = "wait_$idx") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (wait >= 60) "Prestup / zastávka ${wait / 60}h ${wait % 60}m" else "Prestup $wait minút",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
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
                                    contentDescription = "Živá notifikácia aktívna – ťuknutím zrušíš",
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
                                    contentDescription = "Pripnúť do Now Bar",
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
                        Text("ROZPIS CESTY", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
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
                            contentDescription = if (isPinnedToNowBar) "Živá notifikácia aktívna – ťuknutím zrušíš" else "Pripnúť do Now Bar",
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
                        text = "ROZPIS CESTY",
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
private fun OverviewLegCard(leg: ItineraryLegModel) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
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
                    val dur = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "$mins min"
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
                Text(
                    text = leg.arrTime,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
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
            Toast.makeText(context, "Povoľ polohu cez tlačidlo GPS na hlavnej obrazovke.", Toast.LENGTH_SHORT).show()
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
        model.legs.flatMap { it.allStops }.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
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

    val scheduleList: @Composable (Modifier, PaddingValues) -> Unit = { listModifier, listPadding ->
        LazyColumn(
            modifier = listModifier,
            contentPadding = listPadding
        ) {
            // Offline Vector GPS Route Map with Slovakia 8-region basemap + optional on-demand GPS dot
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    OfflineRouteMapCanvas(
                        legs = model.legs,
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
                        if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) {
                            OneUiChipPill(
                                selected = trackGps,
                                onClick = { trackGps = !trackGps },
                                leadingIcon = Icons.Default.MyLocation,
                                label = if (trackGps) "GPS zapnuté" else "Kde som? (GPS)"
                            )
                        } else {
                            FilterChip(
                                selected = trackGps,
                                onClick = { trackGps = !trackGps },
                                leadingIcon = {
                                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = {
                                    Text(if (trackGps) "GPS zapnuté" else "Kde som? (GPS)")
                                }
                            )
                        }
                        if (trackGps) {
                            val telemetry = if (nearestInfo != null) {
                                val (stName, distM, spd) = nearestInfo
                                val distStr = if (distM >= 1000) String.format(Locale.forLanguageTag("sk-SK"), "%.1f km", distM / 1000.0) else "$distM m"
                                val spdStr = spd?.let { "$it km/h • " }.orEmpty()
                                "$spdStr$stName ($distStr)"
                            } else {
                                "Hľadám satelity…"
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
                    FullTrainTimelineCard(leg)
                }
                val wait = leg.transferWaitMinutesAfter
                if (wait != null) {
                    item(key = "sched_wait_$idx") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (wait >= 60) "${wait / 60}h ${wait % 60}m" else "$wait minút",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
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
                            contentDescription = "Späť",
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
                                contentDescription = "Späť",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        Text(
                            text = "Rozpis cesty",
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
private fun FullTrainTimelineCard(leg: ItineraryLegModel) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(leg.trainCode, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    if (leg.trainName.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(leg.trainName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                leg.durationMinutes?.let { m ->
                    val d = if (m >= 60) "${m / 60}h ${m % 60}m" else "$m min"
                    Text(d, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (leg.subtitleInfo.isNotBlank()) {
                Text(
                    text = leg.subtitleInfo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            val primaryColor = MaterialTheme.colorScheme.primary
            val mutedColor = MaterialTheme.colorScheme.outlineVariant

            leg.allStops.forEachIndexed { i, stop ->
                val isFirst = i == 0
                val isLast = i == leg.allStops.lastIndex
                val prevActive = i > 0 && leg.allStops[i - 1].isActiveSegment && stop.isActiveSegment
                val nextActive = i < leg.allStops.lastIndex && stop.isActiveSegment && leg.allStops[i + 1].isActiveSegment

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
                                .background(if (isFirst) Color.Transparent else if (prevActive) primaryColor else mutedColor)
                        )
                        when {
                            stop.isBoardStop -> Icon(
                                Icons.Default.TripOrigin,
                                contentDescription = null,
                                tint = primaryColor,
                                modifier = Modifier.size(18.dp)
                            )
                            stop.isAlightStop -> Icon(
                                Icons.Default.Place,
                                contentDescription = null,
                                tint = primaryColor,
                                modifier = Modifier.size(18.dp)
                            )
                            else -> Box(
                                modifier = Modifier
                                    .size(if (stop.isActiveSegment) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(if (stop.isActiveSegment) primaryColor else mutedColor)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .weight(1f)
                                .background(if (isLast) Color.Transparent else if (nextActive) primaryColor else mutedColor)
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Text(
                        text = stop.name,
                        style = if (stop.isBoardStop || stop.isAlightStop) {
                            MaterialTheme.typography.bodyMedium
                        } else {
                            MaterialTheme.typography.bodySmall
                        },
                        fontWeight = if (stop.isBoardStop || stop.isAlightStop) FontWeight.Bold else FontWeight.Normal,
                        color = if (stop.isActiveSegment) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 6.dp)
                    )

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
                            text = "Cieľová stanica vlaku",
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
    val legFullPaths: List<List<Pair<Double, Double>>>,
    val legActivePaths: List<List<Pair<Double, Double>>>
)

@Composable
private fun OfflineRouteMapCanvas(
    legs: List<ItineraryLegModel>,
    modifier: Modifier = Modifier,
    liveLat: Double? = null,
    liveLon: Double? = null
) {
    val context = LocalContext.current
    val regions = remember { SlovakiaBasemap.loadRegions(context) }
    var showFullSlovakia by remember { mutableStateOf(false) }

    val allPoints = remember(legs) {
        legs.flatMap { it.allStops }.filter { it.lat != 0.0 && it.lon != 0.0 }
    }
    val initialRailData = remember(legs) {
        MapRailOverlayData(
            rail = null,
            legFullPaths = legs.map { leg ->
                leg.allStops.filter { it.lat != 0.0 && it.lon != 0.0 }.map { it.lat to it.lon }
            },
            legActivePaths = legs.map { leg ->
                leg.allStops.filter { it.lat != 0.0 && it.lon != 0.0 && it.isActiveSegment }.map { it.lat to it.lon }
            }
        )
    }
    val railData by produceState(initialValue = initialRailData, context, legs) {
        val loaded = withContext(Dispatchers.Default) {
            val rail = RailTrackNetwork.load(context)
            if (rail == null) {
                initialRailData
            } else {
                MapRailOverlayData(
                    rail = rail,
                    legFullPaths = legs.map { leg ->
                        val pts = leg.allStops.filter { it.lat != 0.0 && it.lon != 0.0 }.map { it.lat to it.lon }
                        if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                    },
                    legActivePaths = legs.map { leg ->
                        val pts = leg.allStops.filter { it.lat != 0.0 && it.lon != 0.0 && it.isActiveSegment }.map { it.lat to it.lon }
                        if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                    }
                )
            }
        }
        value = loaded
    }

    val seaBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val landFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val regionBorder = MaterialTheme.colorScheme.outlineVariant
    val countryBorder = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    val backgroundRailColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val inactivePathColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val activePathColor = MaterialTheme.colorScheme.primary
    val markerCenterColor = MaterialTheme.colorScheme.onPrimary
    val cityDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val cityTextArgb = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val stopTextArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    val haloArgb = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f).toArgb()

    Box(modifier = modifier.background(seaBg)) {
        if (allPoints.size < 2 && regions.isEmpty()) {
            Text(
                text = "GPS trasa nie je dostupná",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
            return@Box
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val cosLat = cos(Math.toRadians(48.7))

            // Bounding box: either whole Slovakia or focused around the active route with generous margin
            val minLat: Double
            val maxLat: Double
            val minLon: Double
            val maxLon: Double
            if (showFullSlovakia || allPoints.size < 2) {
                minLat = 47.65
                maxLat = 49.68
                minLon = 16.75
                maxLon = 22.65
            } else {
                val activePts = allPoints.filter { it.isActiveSegment }.ifEmpty { allPoints }
                val rawMinLat = activePts.minOf { it.lat }
                val rawMaxLat = activePts.maxOf { it.lat }
                val rawMinLon = activePts.minOf { it.lon }
                val rawMaxLon = activePts.maxOf { it.lon }
                val padLat = ((rawMaxLat - rawMinLat) * 0.45).coerceAtLeast(0.28)
                val padLon = ((rawMaxLon - rawMinLon) * 0.45).coerceAtLeast(0.45)
                minLat = rawMinLat - padLat
                maxLat = rawMaxLat + padLat
                minLon = rawMinLon - padLon
                maxLon = rawMaxLon + padLon
            }

            val padPx = 14.dp.toPx()
            val availW = (size.width - padPx * 2).coerceAtLeast(1f)
            val availH = (size.height - padPx * 2).coerceAtLeast(1f)

            val geoW = (maxLon - minLon) * cosLat
            val geoH = (maxLat - minLat)
            val scale = min(availW / geoW.toFloat(), availH / geoH.toFloat())
            val mapPixelW = geoW.toFloat() * scale
            val mapPixelH = geoH.toFloat() * scale
            val offsetX = (size.width - mapPixelW) / 2f
            val offsetY = (size.height - mapPixelH) / 2f

            fun toOffset(lat: Double, lon: Double): Offset {
                val x = offsetX + ((lon - minLon) * cosLat).toFloat() * scale
                val y = offsetY + (maxLat - lat).toFloat() * scale
                return Offset(x, y)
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

            // Subtle outer emphasis on Slovakia polygons
            for (region in regions) {
                for (ring in region.rings) {
                    val polyPath = Path()
                    ring.forEachIndexed { idx, (lon, lat) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) polyPath.moveTo(o.x, o.y) else polyPath.lineTo(o.x, o.y)
                    }
                    polyPath.close()
                    drawPath(polyPath, countryBorder, style = Stroke(width = 0.7.dp.toPx()))
                }
            }

            // 1b. Subtle background OSM railway network clipped to view bounds
            val bgRails = railData.rail?.backgroundPolylines().orEmpty()
            if (bgRails.isNotEmpty()) {
                val railStroke = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round)
                for (poly in bgRails) {
                    var inView = false
                    for (pt in poly) {
                        if (pt.first in minLat..maxLat && pt.second in minLon..maxLon) {
                            inView = true
                            break
                        }
                    }
                    if (!inView || poly.size < 2) continue
                    val p = Path()
                    poly.forEachIndexed { idx, (lat, lon) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                    }
                    drawPath(p, backgroundRailColor, style = railStroke)
                }
            }

            // 2. Reference major cities
            val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cityTextArgb
                textSize = 9.5.dp.toPx()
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

            for (city in SlovakiaBasemap.majorCities) {
                val o = toOffset(city.lat, city.lon)
                if (o.x in 8f..(size.width - 42f) && o.y in 12f..(size.height - 8f)) {
                    drawCircle(cityDotColor, radius = 2.2.dp.toPx(), center = o)
                    drawContext.canvas.nativeCanvas.drawText(city.name, o.x + 5.dp.toPx(), o.y + 3.dp.toPx(), cityPaint)
                }
            }

            // 3. Draw train paths (full dashed train + bold active journey segment along OSM rails)
            val dashed = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            val labeledStops = HashSet<String>()

            legs.forEachIndexed { legIdx, leg ->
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

                // Boarding & alighting nodes with crisp haloed labels
                val pts = leg.allStops.filter { it.lat != 0.0 && it.lon != 0.0 }
                pts.filter { it.isBoardStop || it.isAlightStop }.forEach { p ->
                    val o = toOffset(p.lat, p.lon)
                    drawCircle(activePathColor, radius = 6.dp.toPx(), center = o)
                    drawCircle(markerCenterColor, radius = 2.6.dp.toPx(), center = o)
                    if (labeledStops.add(p.name)) {
                        val lx = (o.x + 8.dp.toPx()).coerceAtMost(size.width - 78.dp.toPx())
                        val ly = (o.y - 6.dp.toPx()).coerceIn(14.dp.toPx(), size.height - 6.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(p.name, lx, ly, haloPaint)
                        drawContext.canvas.nativeCanvas.drawText(p.name, lx, ly, stopPaint)
                    }
                }
            }

            // 4. Optional live GPS position dot (on-demand only)
            if (liveLat != null && liveLon != null) {
                val liveOffset = toOffset(liveLat, liveLon)
                drawCircle(Color(0xFF3E91FF).copy(alpha = 0.25f), radius = 14.dp.toPx(), center = liveOffset)
                drawCircle(Color.White, radius = 7.dp.toPx(), center = liveOffset)
                drawCircle(Color(0xFF1A73E8), radius = 5.dp.toPx(), center = liveOffset)
            }
        }

        if (railData.rail != null) {
            Text(
                text = "© OSM",
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        // 1-tap toggle between zoomed route and full Slovakia overview
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            shape = RoundedCornerShape(10.dp),
            tonalElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { showFullSlovakia = !showFullSlovakia }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Icon(
                    imageVector = if (showFullSlovakia) Icons.Default.ZoomIn else Icons.Default.Map,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (showFullSlovakia) "Detail trasy" else "Celé Slovensko",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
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
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Image(
            painter = painterResource(banner.drawableRes),
            contentDescription = banner.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // Subtle top gradient for back-button legibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.28f)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent)
                    )
                )
        )
        // Bottom dark scrim for crisp white title text readability
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                    )
                )
        )
    }
}
