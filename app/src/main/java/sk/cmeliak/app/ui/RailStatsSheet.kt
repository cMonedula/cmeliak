package sk.cmeliak.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.haversineMeters
import sk.cmeliak.app.tickets.HistoricTrainJsonParser
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiThickPillMetricBar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class RailStatsScope(@StringRes val labelRes: Int) {
    ALL_RECORDED(R.string.stats_scope_all),
    CURRENT_TIMETABLE(R.string.stats_scope_current)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RailStatsSheet(
    tickets: List<StoredTicket>,
    graph: GtfsGraph?,
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current),
    onOpenWrapped: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val activeWrappedPeriod = remember { WrappedPeriod.activeWrappedPeriod() }
    val currentTimetable = remember { WrappedPeriod.currentTimetable() }
    var selectedScope by remember { mutableStateOf(RailStatsScope.ALL_RECORDED) }
    val statsPairState by produceState<Pair<ComputedRailStats, ComputedRailStats>?>(
        initialValue = null,
        tickets,
        graph,
        currentTimetable
    ) {
        value = withContext(Dispatchers.Default) {
            val all = computeRailStats(tickets = tickets, graph = graph, period = null)
            val current = computeRailStats(tickets = tickets, graph = graph, period = currentTimetable)
            all to current
        }
    }
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        val statsPair = statsPairState
        if (statsPair == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            val allStats = statsPair.first
            val stats = if (selectedScope == RailStatsScope.CURRENT_TIMETABLE) {
                statsPair.second
            } else {
                statsPair.first
            }
            Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.stats_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold
            )

            // Seasonal Čmeliak Wrapped banner (only available 1 month before to 1 month after a timetable's end)
            if (activeWrappedPeriod != null) {
                val wrappedPalette = rememberWrappedGradientColors()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    wrappedPalette.start,
                                    wrappedPalette.end
                                )
                            )
                        )
                        .clickable(onClick = onOpenWrapped)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = wrappedPalette.primaryText,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.stats_wrapped_banner_title, activeWrappedPeriod.label),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = wrappedPalette.primaryText
                            )
                            Text(
                                text = stringResource(
                                    R.string.stats_wrapped_banner_subtitle,
                                    SlovakDateFormat.formatDate(activeWrappedPeriod.startDate),
                                    SlovakDateFormat.formatDate(activeWrappedPeriod.endDate)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = wrappedPalette.secondaryText
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = stringResource(R.string.stats_open_wrapped_cd),
                            tint = wrappedPalette.primaryText
                        )
                    }
                }
            }

            // Scope toggle: all recorded journeys vs current timetable only
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val scopeLabels = RailStatsScope.entries.map { stringResource(it.labelRes) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(RailStatsScope.entries.size) { idx ->
                        val scope = RailStatsScope.entries[idx]
                        val scopeLabel = scopeLabels[idx]
                        val isSelected = selectedScope == scope
                        if (isOneUi) {
                            OneUiChipPill(
                                label = scopeLabel,
                                selected = isSelected,
                                onClick = { selectedScope = scope }
                            )
                        } else {
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedScope = scope },
                                label = { Text(scopeLabel, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
                if (selectedScope == RailStatsScope.CURRENT_TIMETABLE) {
                    Text(
                        text = "${currentTimetable.label} (${SlovakDateFormat.formatDate(currentTimetable.startDate)} – ${SlovakDateFormat.formatDate(currentTimetable.endDate)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // High-contrast Device Care metric bars in One UI or metric cards in Material 3
            val kmText = stringResource(R.string.stats_value_km, stats.totalKm)
            val co2Formatted = String.format(Locale.getDefault(), "%.1f", stats.co2SavedKg)
            val co2Text = stringResource(R.string.stats_value_kg, co2Formatted)
            val distanceLabel = stringResource(R.string.stats_label_distance)
            val ticketsLabel = stringResource(R.string.stats_label_tickets)
            if (isOneUi) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.Route,
                        label = distanceLabel,
                        valueText = kmText,
                        fraction = computeMetricBarFraction(stats.totalKm.toDouble(), allStats.totalKm.toDouble()),
                        accentStart = Color(0xFF0E7490),
                        accentEnd = Color(0xFF1D4ED8)
                    )
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.ConfirmationNumber,
                        label = ticketsLabel,
                        valueText = "${stats.totalTickets}",
                        fraction = computeMetricBarFraction(stats.totalTickets.toDouble(), allStats.totalTickets.toDouble()),
                        accentStart = Color(0xFF1D4ED8),
                        accentEnd = Color(0xFF4F46E5)
                    )
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.Eco,
                        label = stringResource(R.string.stats_label_co2_saved),
                        valueText = co2Text,
                        fraction = computeMetricBarFraction(stats.co2SavedKg, allStats.co2SavedKg),
                        accentStart = Color(0xFF15803D),
                        accentEnd = Color(0xFF0F766E)
                    )
                }
                OneUiDottedDivider()
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatMetricCard(
                        value = kmText,
                        label = distanceLabel,
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricCard(
                        value = "${stats.totalTickets}",
                        label = ticketsLabel,
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricCard(
                        value = co2Text,
                        label = stringResource(R.string.stats_label_co2_vs_car),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (stats.topStation != null || stats.topTrain != null) {
                val statsSummaryContent: @Composable ColumnScope.() -> Unit = {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        stats.topStation?.let {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.stats_top_station), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        stats.topTrain?.let {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.stats_top_train), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (isOneUi) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f),
                        modifier = Modifier.fillMaxWidth(),
                        content = { Column(content = statsSummaryContent) }
                    )
                } else {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        content = statsSummaryContent
                    )
                }
            }

            Text(
                text = stringResource(R.string.stats_map_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            AllTimeSlovakiaMap(
                polylines = stats.routePolylines,
                mapFocusMode = mapFocusMode,
                interactiveZoomToggle = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(16.dp))
            )

            Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun StatMetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    ElevatedCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
            )
        }
    }
}

private data class AllTimeRailOverlayData(
    val fadedBgBands: List<FadedRailBand>,
    val routedPolylines: List<List<Pair<Double, Double>>>
)

internal data class MapCanvasProjection(
    val cosLat: Double,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val mapPixelW: Float,
    val mapPixelH: Float
)

internal fun computeMapCanvasProjection(
    viewport: RouteMapViewport,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    horizontalPadPx: Float,
    topPadPx: Float,
    bottomPadPx: Float,
    bottomOverlayInsetPx: Float = 0f
): MapCanvasProjection {
    val usableBottomY = (canvasHeightPx - bottomOverlayInsetPx).coerceAtLeast(topPadPx + bottomPadPx + 1f)
    val availW = (canvasWidthPx - horizontalPadPx * 2f).coerceAtLeast(1f)
    val availH = (usableBottomY - topPadPx - bottomPadPx).coerceAtLeast(1f)
    val cosLat = cos(Math.toRadians((viewport.minLat + viewport.maxLat) * 0.5))
    val geoW = ((viewport.maxLon - viewport.minLon) * cosLat).coerceAtLeast(1e-6)
    val geoH = (viewport.maxLat - viewport.minLat).coerceAtLeast(1e-6)
    val scale = min(availW / geoW.toFloat(), availH / geoH.toFloat())
    val mapPixelW = geoW.toFloat() * scale
    val mapPixelH = geoH.toFloat() * scale
    val offsetX = (canvasWidthPx - mapPixelW) / 2f
    val offsetY = topPadPx + (availH - mapPixelH) / 2f
    return MapCanvasProjection(
        cosLat = cosLat,
        scale = scale,
        offsetX = offsetX,
        offsetY = offsetY,
        mapPixelW = mapPixelW,
        mapPixelH = mapPixelH
    )
}

internal fun computeAllTimeRoutesViewport(
    coords: List<Pair<Double, Double>>,
    showFullOverview: Boolean,
    mapFocusMode: MapFocusMode = MapFocusMode.SK_ONLY
): RouteMapViewport {
    val validPts = coords.filter { (lat, lon) -> lat != 0.0 && lon != 0.0 }
    if (showFullOverview || validPts.isEmpty()) {
        val baseBounds = mapFocusMode.overviewBounds()
        val hasCrossBorderPts = validPts.any { (lat, lon) ->
            mapFocusMode.isOutsideFocusArea(lat, lon)
        }
        return if (hasCrossBorderPts) {
            RouteMapViewport(
                minLat = minOf(baseBounds.minLat, validPts.minOf { it.first } - 0.35).coerceAtLeast(45.8),
                maxLat = maxOf(baseBounds.maxLat, validPts.maxOf { it.first } + 0.35).coerceAtMost(53.8),
                minLon = minOf(baseBounds.minLon, validPts.minOf { it.second } - 0.45).coerceAtLeast(10.5),
                maxLon = maxOf(baseBounds.maxLon, validPts.maxOf { it.second } + 0.45).coerceAtMost(24.8)
            )
        } else {
            RouteMapViewport(baseBounds.minLat, baseBounds.maxLat, baseBounds.minLon, baseBounds.maxLon)
        }
    }
    val rawMinLat = validPts.minOf { it.first }
    val rawMaxLat = validPts.maxOf { it.first }
    val rawMinLon = validPts.minOf { it.second }
    val rawMaxLon = validPts.maxOf { it.second }
    val isSinglePoint = validPts.size == 1 ||
        (rawMaxLat - rawMinLat < 1e-5 && rawMaxLon - rawMinLon < 1e-5)
    val padLat = if (isSinglePoint) 0.35 else ((rawMaxLat - rawMinLat) * 0.08).coerceIn(0.06, 0.16)
    val padLon = if (isSinglePoint) 0.55 else ((rawMaxLon - rawMinLon) * 0.08).coerceIn(0.10, 0.24)
    return RouteMapViewport(
        minLat = rawMinLat - padLat,
        maxLat = rawMaxLat + padLat,
        minLon = rawMinLon - padLon,
        maxLon = rawMaxLon + padLon
    )
}

@Composable
internal fun AllTimeSlovakiaMap(
    polylines: List<List<Pair<Double, Double>>>,
    modifier: Modifier = Modifier,
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current),
    interactiveZoomToggle: Boolean = false
) {
    val context = LocalContext.current
    val basemap = remember(mapFocusMode) { SlovakiaBasemap.loadBasemapForMode(context, mapFocusMode) }
    var showFullOverview by remember(interactiveZoomToggle) { mutableStateOf(!interactiveZoomToggle) }
    val railOverlay by produceState(
        initialValue = AllTimeRailOverlayData(emptyList(), polylines),
        context,
        polylines,
        basemap,
        mapFocusMode
    ) {
        value = withContext(Dispatchers.Default) {
            val rail = RailTrackNetwork.load(
                context = context,
                includeSlovakia = mapFocusMode.includeSlovakia,
                includeCzechia = mapFocusMode.includeCzechia
            )
            if (rail == null) {
                AllTimeRailOverlayData(emptyList(), polylines)
            } else {
                val routed = polylines.map { pts ->
                    if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                }
                AllTimeRailOverlayData(
                    fadedBgBands = BackgroundRailFade.getCachedBands(rail, basemap.primaryRegions),
                    routedPolylines = routed
                )
            }
        }
    }
    val isLightMap = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val seaBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val neighborLandFill = MaterialTheme.colorScheme.surfaceContainer
    val neighborBorder = if (isLightMap) {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val landFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val border = if (isLightMap) {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val countryBorder = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    val bgRailColor = if (isLightMap) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
    }
    val trackColor = MaterialTheme.colorScheme.primary
    val dotCenter = MaterialTheme.colorScheme.onPrimary
    var toggleButtonHeightPx by remember { mutableIntStateOf(0) }
    val flatRoutedCoords = remember(railOverlay.routedPolylines) {
        railOverlay.routedPolylines.flatten()
    }
    val hasValidPoint = remember(flatRoutedCoords) {
        flatRoutedCoords.any { it.first != 0.0 && it.second != 0.0 }
    }
    val showToggleButton = interactiveZoomToggle && hasValidPoint

    Box(modifier = modifier.background(seaBg)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val viewport = computeAllTimeRoutesViewport(
                coords = flatRoutedCoords,
                showFullOverview = showFullOverview,
                mapFocusMode = mapFocusMode
            )
            val minLat = viewport.minLat
            val maxLat = viewport.maxLat
            val minLon = viewport.minLon
            val maxLon = viewport.maxLon
            val bottomOverlayInsetPx = if (showToggleButton) {
                if (toggleButtonHeightPx > 0) toggleButtonHeightPx.toFloat() + 8.dp.toPx() else 36.dp.toPx()
            } else {
                0f
            }
            val projection = computeMapCanvasProjection(
                viewport = viewport,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                horizontalPadPx = if (interactiveZoomToggle) 8.dp.toPx() else 12.dp.toPx(),
                topPadPx = if (showToggleButton) 6.dp.toPx() else 12.dp.toPx(),
                bottomPadPx = if (showToggleButton) 6.dp.toPx() else 12.dp.toPx(),
                bottomOverlayInsetPx = bottomOverlayInsetPx
            )
            val cosLat = projection.cosLat
            val scale = projection.scale
            val offsetX = projection.offsetX
            val offsetY = projection.offsetY

        fun toOffset(lat: Double, lon: Double): Offset = Offset(
            offsetX + ((lon - minLon) * cosLat).toFloat() * scale,
            offsetY + (maxLat - lat).toFloat() * scale
        )

        val neighborStroke = Stroke(width = 0.85.dp.toPx())
        for (country in basemap.neighborCountries) {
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
                if (rMaxLon < minLon - 0.5 || rMinLon > maxLon + 0.5 || rMaxLat < minLat - 0.5 || rMinLat > maxLat + 0.5) {
                    continue
                }
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val o = toOffset(lat, lon)
                    if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                }
                p.close()
                drawPath(p, neighborLandFill)
                drawPath(p, neighborBorder, style = neighborStroke)
            }
        }

        val regionStroke = Stroke(width = 1.dp.toPx())
        for (region in basemap.primaryRegions) {
            for (ring in region.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val o = toOffset(lat, lon)
                    if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                }
                p.close()
                drawPath(p, landFill)
                drawPath(p, border, style = regionStroke)
            }
        }

        val countryOutlineStroke = Stroke(width = 0.95.dp.toPx())
        for (country in basemap.primaryCountryOutlines) {
            for (ring in country.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val o = toOffset(lat, lon)
                    if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                }
                p.close()
                drawPath(p, countryBorder, style = countryOutlineStroke)
            }
        }

        val fadedBgBands = railOverlay.fadedBgBands
        if (fadedBgBands.isNotEmpty()) {
            val railStroke = Stroke(width = 0.8.dp.toPx(), cap = StrokeCap.Round)
            for (band in fadedBgBands) {
                val p = Path()
                for (poly in band.polylines) {
                    poly.points.forEachIndexed { idx, (lat, lon) ->
                        val o = toOffset(lat, lon)
                        if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                    }
                }
                drawPath(
                    p,
                    bgRailColor.copy(alpha = bgRailColor.alpha * band.alphaMultiplier),
                    style = railStroke
                )
            }
        }

        for (line in railOverlay.routedPolylines) {
            if (line.size < 2) continue
            val p = Path()
            line.forEachIndexed { i, (lat, lon) ->
                val o = toOffset(lat, lon)
                if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
            }
            drawPath(p, trackColor, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
            listOf(line.first(), line.last()).forEach { (lat, lon) ->
                val o = toOffset(lat, lon)
                drawCircle(trackColor, radius = 4.5.dp.toPx(), center = o)
                drawCircle(dotCenter, radius = 2.dp.toPx(), center = o)
            }
        }
        }

        if (interactiveZoomToggle) {
            val attribution = buildList {
                if (railOverlay.fadedBgBands.isNotEmpty()) add("© OSM")
                if (basemap.neighborCountries.isNotEmpty()) add("Natural Earth")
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

            if (showToggleButton) {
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
                                if (showFullOverview) R.string.stats_map_zoom_routes else overviewLabelRes
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

internal data class ComputedRailStats(
    val totalKm: Int,
    val totalTickets: Int,
    val co2SavedKg: Double,
    val topStation: String?,
    val topTrain: String?,
    val routePolylines: List<List<Pair<Double, Double>>>
)

internal fun computeRailStats(
    tickets: List<StoredTicket>,
    graph: GtfsGraph?,
    nowMs: Long = System.currentTimeMillis(),
    period: WrappedPeriod? = null
): ComputedRailStats {
    var totalKm = 0
    var co2EligibleKm = 0
    val stationCounts = HashMap<String, Int>()
    val trainCounts = HashMap<String, Int>()
    val polylines = ArrayList<List<Pair<Double, Double>>>()

    val kmRegex = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)
    val filteredTickets = tickets.filter { t ->
        if (t.isSeatReservation) return@filter false
        if (period == null) return@filter true
        val d = CmeliakWrappedEngine.extractTicketDate(t) ?: return@filter false
        !d.isBefore(period.startDate) && !d.isAfter(period.endDate)
    }

    for (rawTicket in filteredTickets) {
        val t = if (graph != null &&
            rawTicket.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION
        ) {
            HistoricTrainJsonParser.enrichWithGraph(rawTicket, graph)
        } else {
            rawTicket
        }
        if (t.origin.isNotBlank()) stationCounts[t.origin] = (stationCounts[t.origin] ?: 0) + 1
        if (t.destination.isNotBlank()) stationCounts[t.destination] = (stationCounts[t.destination] ?: 0) + 1

        var ticketKm = 0
        for (leg in t.legs) {
            if (leg.train.isNotBlank()) trainCounts[leg.train] = (trainCounts[leg.train] ?: 0) + 1
            val km = kmRegex.find(leg.info)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (km != null) ticketKm += km
        }
        val frozenKm = t.frozenRoute?.estimatedKm ?: 0
        if (ticketKm == 0 && frozenKm > 0 && (t.isExpired(nowMs) || graph == null)) {
            ticketKm = frozenKm
        } else if (ticketKm == 0 && graph != null && t.origin.isNotBlank() && t.destination.isNotBlank()) {
            val a = graph.findBestStop(t.origin)
            val b = graph.findBestStop(t.destination)
            if (a != null && b != null) {
                ticketKm = ((haversineMeters(a.lat, a.lon, b.lat, b.lon) / 1000.0) * 1.25).roundToInt()
            }
        }
        if (ticketKm == 0 && frozenKm > 0) {
            ticketKm = frozenKm
        }
        totalKm += ticketKm
        co2EligibleKm += CmeliakWrappedEngine.estimateCo2EligibleTicketKm(t, graph, nowMs)

        if (graph != null || t.frozenRoute != null) {
            val model = ItineraryBuilder.fromTickets(listOf(t), graph, nowMs)
            for (leg in model.legs) {
                val pts = leg.allStops.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    .map { it.lat to it.lon }
                if (pts.size >= 2) polylines.add(pts)
            }
        }
    }

    return ComputedRailStats(
        totalKm = totalKm,
        totalTickets = filteredTickets.size,
        co2SavedKg = co2EligibleKm * 0.145, // Avg car ~165g CO2/km vs electric/rail ~20g -> ~145g saved/km
        topStation = stationCounts.maxByOrNull { it.value }?.key,
        topTrain = trainCounts.maxByOrNull { it.value }?.key,
        routePolylines = polylines
    )
}

internal fun computeMetricBarFraction(currentValue: Double, allTimeValue: Double): Float {
    if (currentValue <= 0.0 || allTimeValue <= 0.0) return 0f
    return (currentValue / allTimeValue).toFloat().coerceIn(0f, 1f)
}
