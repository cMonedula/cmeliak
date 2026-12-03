package sk.cmeliak.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.haversineMeters
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiThickPillMetricBar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RailStatsSheet(
    tickets: List<StoredTicket>,
    graph: GtfsGraph?,
    onDismiss: () -> Unit
) {
    val stats = remember(tickets, graph) { computeRailStats(tickets, graph) }
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Železničný denník Čmeliaka",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold
            )

            // KPI grid or Device Care thick metric pill bars in One UI 9
            if (isOneUi) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.Route,
                        label = "Precestované",
                        valueText = "${stats.totalKm} km",
                        fraction = (stats.totalKm / 1000f).coerceIn(0.24f, 1f),
                        accentStart = Color(0xFF2EC4B6),
                        accentEnd = Color(0xFF3E91FF)
                    )
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.ConfirmationNumber,
                        label = "Lístkov",
                        valueText = "${stats.totalTickets}",
                        fraction = (stats.totalTickets / 30f).coerceIn(0.22f, 1f),
                        accentStart = Color(0xFF3E91FF),
                        accentEnd = Color(0xFF6366F1)
                    )
                    OneUiThickPillMetricBar(
                        icon = Icons.Default.Eco,
                        label = "Úspora CO₂",
                        valueText = String.format(Locale.forLanguageTag("sk-SK"), "%.1f kg", stats.co2SavedKg),
                        fraction = (stats.co2SavedKg.toFloat() / 150f).coerceIn(0.22f, 1f),
                        accentStart = Color(0xFF2ECC71),
                        accentEnd = Color(0xFF10B981)
                    )
                }
                OneUiDottedDivider()
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatMetricCard(
                        value = "${stats.totalKm} km",
                        label = "Precestované",
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricCard(
                        value = "${stats.totalTickets}",
                        label = "Lístkov",
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricCard(
                        value = String.format(Locale.forLanguageTag("sk-SK"), "%.1f kg", stats.co2SavedKg),
                        label = "CO₂ vs auto",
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
                                Text("Najčastejšia stanica", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        stats.topTrain?.let {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Najčastejší vlak", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                text = "Mapa tvojich trás po Slovensku",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            AllTimeSlovakiaMap(
                polylines = stats.routePolylines,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(16.dp))
            )

            Spacer(Modifier.height(12.dp))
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
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AllTimeSlovakiaMap(
    polylines: List<List<Pair<Double, Double>>>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val regions = remember { SlovakiaBasemap.loadRegions(context) }
    val railOverlay by produceState<Pair<RailTrackGraph?, List<List<Pair<Double, Double>>>>>(
        initialValue = null to polylines,
        context,
        polylines
    ) {
        value = withContext(Dispatchers.Default) {
            val rail = RailTrackNetwork.load(context)
            if (rail == null) {
                null to polylines
            } else {
                val routed = polylines.map { pts ->
                    if (pts.size >= 2) rail.routeStopsFlattened(pts) else pts
                }
                rail to routed
            }
        }
    }
    val seaBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val landFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val border = MaterialTheme.colorScheme.outlineVariant
    val bgRailColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
    val trackColor = MaterialTheme.colorScheme.primary
    val dotCenter = MaterialTheme.colorScheme.onPrimary

    Canvas(modifier = modifier.background(seaBg)) {
        val cosLat = cos(Math.toRadians(48.7))
        val minLat = 47.65
        val maxLat = 49.68
        val minLon = 16.75
        val maxLon = 22.65
        val padPx = 12.dp.toPx()
        val availW = (size.width - padPx * 2).coerceAtLeast(1f)
        val availH = (size.height - padPx * 2).coerceAtLeast(1f)
        val geoW = (maxLon - minLon) * cosLat
        val geoH = maxLat - minLat
        val scale = min(availW / geoW.toFloat(), availH / geoH.toFloat())
        val offsetX = (size.width - geoW.toFloat() * scale) / 2f
        val offsetY = (size.height - geoH.toFloat() * scale) / 2f

        fun toOffset(lat: Double, lon: Double): Offset = Offset(
            offsetX + ((lon - minLon) * cosLat).toFloat() * scale,
            offsetY + (maxLat - lat).toFloat() * scale
        )

        for (region in regions) {
            for (ring in region.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val o = toOffset(lat, lon)
                    if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                }
                p.close()
                drawPath(p, landFill)
                drawPath(p, border, style = Stroke(width = 1.dp.toPx()))
            }
        }

        val bgRails = railOverlay.first?.backgroundPolylines().orEmpty()
        if (bgRails.isNotEmpty()) {
            val railStroke = Stroke(width = 0.8.dp.toPx(), cap = StrokeCap.Round)
            for (poly in bgRails) {
                if (poly.size < 2) continue
                val p = Path()
                poly.forEachIndexed { idx, (lat, lon) ->
                    val o = toOffset(lat, lon)
                    if (idx == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                }
                drawPath(p, bgRailColor, style = railStroke)
            }
        }

        for (line in railOverlay.second) {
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
}

private data class ComputedRailStats(
    val totalKm: Int,
    val totalTickets: Int,
    val co2SavedKg: Double,
    val topStation: String?,
    val topTrain: String?,
    val routePolylines: List<List<Pair<Double, Double>>>
)

private fun computeRailStats(tickets: List<StoredTicket>, graph: GtfsGraph?): ComputedRailStats {
    var totalKm = 0
    val stationCounts = HashMap<String, Int>()
    val trainCounts = HashMap<String, Int>()
    val polylines = ArrayList<List<Pair<Double, Double>>>()

    val kmRegex = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)

    for (t in tickets) {
        if (t.origin.isNotBlank()) stationCounts[t.origin] = (stationCounts[t.origin] ?: 0) + 1
        if (t.destination.isNotBlank()) stationCounts[t.destination] = (stationCounts[t.destination] ?: 0) + 1

        var ticketKm = 0
        for (leg in t.legs) {
            if (leg.train.isNotBlank()) trainCounts[leg.train] = (trainCounts[leg.train] ?: 0) + 1
            val km = kmRegex.find(leg.info)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (km != null) ticketKm += km
        }
        if (ticketKm == 0 && graph != null && t.origin.isNotBlank() && t.destination.isNotBlank()) {
            val a = graph.searchStops(t.origin, 1).firstOrNull()
            val b = graph.searchStops(t.destination, 1).firstOrNull()
            if (a != null && b != null) {
                ticketKm = ((haversineMeters(a.lat, a.lon, b.lat, b.lon) / 1000.0) * 1.25).roundToInt()
            }
        }
        totalKm += ticketKm

        if (graph != null) {
            val model = ItineraryBuilder.fromTickets(listOf(t), graph)
            for (leg in model.legs) {
                val pts = leg.allStops.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    .map { it.lat to it.lon }
                if (pts.size >= 2) polylines.add(pts)
            }
        }
    }

    return ComputedRailStats(
        totalKm = totalKm,
        totalTickets = tickets.size,
        co2SavedKg = totalKm * 0.145, // Avg car ~165g CO2/km vs electric/rail ~20g -> ~145g saved/km
        topStation = stationCounts.maxByOrNull { it.value }?.key,
        topTrain = trainCounts.maxByOrNull { it.value }?.key,
        routePolylines = polylines
    )
}
