package sk.cmeliak.app.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsRailway
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import sk.cmeliak.app.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.trip.PersonalStatEvent
import sk.cmeliak.app.trip.PersonalStatsLogic
import sk.cmeliak.app.trip.PersonalStatsSummary
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.LocalOneUiRootHazeState
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiSwitch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class WrappedGradientSpec(
    val startArgb: Int,
    val endArgb: Int,
    val primaryTextArgb: Int,
    val secondaryTextArgb: Int
)

internal data class WrappedGradientColors(
    val start: Color,
    val end: Color,
    val primaryText: Color,
    val secondaryText: Color
)

internal object WrappedGradientLogic {
    private const val DARK_MAX_STOP_LUMINANCE = 0.095
    private const val LIGHT_MIN_STOP_LUMINANCE = 0.62

    fun resolve(
        primaryContainerArgb: Int,
        tertiaryContainerArgb: Int,
        isDark: Boolean
    ): WrappedGradientSpec {
        val start = normalizeStop(primaryContainerArgb, isDark)
        val end = normalizeStop(tertiaryContainerArgb, isDark)
        return if (isDark) {
            WrappedGradientSpec(
                startArgb = start,
                endArgb = end,
                primaryTextArgb = 0xFFFFFFFF.toInt(),
                secondaryTextArgb = 0xE6EEF4FF.toInt()
            )
        } else {
            WrappedGradientSpec(
                startArgb = start,
                endArgb = end,
                primaryTextArgb = 0xFF0E1726.toInt(),
                secondaryTextArgb = 0xD9162236.toInt()
            )
        }
    }

    private fun normalizeStop(argb: Int, isDark: Boolean): Int {
        val lum = WrappedPosterLogic.relativeLuminance(argb)
        val (h, s, v) = argbToHsv(argb)
        return if (isDark) {
            if (lum <= DARK_MAX_STOP_LUMINANCE) {
                argb or (0xFF shl 24)
            } else {
                val richSat = maxOf(s, minOf(0.52, s * 1.9))
                var lo = 0.0
                var hi = v.coerceIn(0.0, 1.0)
                repeat(18) {
                    val mid = (lo + hi) * 0.5
                    val candidate = hsvToArgb(h, richSat, mid)
                    if (WrappedPosterLogic.relativeLuminance(candidate) <= DARK_MAX_STOP_LUMINANCE) {
                        lo = mid
                    } else {
                        hi = mid
                    }
                }
                hsvToArgb(h, richSat, lo)
            }
        } else {
            if (lum >= LIGHT_MIN_STOP_LUMINANCE) {
                argb or (0xFF shl 24)
            } else {
                val brightSat = hsvToArgb(h, s, 1.0)
                if (WrappedPosterLogic.relativeLuminance(brightSat) >= LIGHT_MIN_STOP_LUMINANCE) {
                    var lo = v.coerceIn(0.0, 1.0)
                    var hi = 1.0
                    repeat(18) {
                        val mid = (lo + hi) * 0.5
                        val candidate = hsvToArgb(h, s, mid)
                        if (WrappedPosterLogic.relativeLuminance(candidate) >= LIGHT_MIN_STOP_LUMINANCE) {
                            hi = mid
                        } else {
                            lo = mid
                        }
                    }
                    hsvToArgb(h, s, hi)
                } else {
                    var lo = 0.0
                    var hi = s.coerceIn(0.0, 1.0)
                    repeat(18) {
                        val mid = (lo + hi) * 0.5
                        val candidate = hsvToArgb(h, mid, 1.0)
                        if (WrappedPosterLogic.relativeLuminance(candidate) >= LIGHT_MIN_STOP_LUMINANCE) {
                            lo = mid
                        } else {
                            hi = mid
                        }
                    }
                    hsvToArgb(h, lo, 1.0)
                }
            }
        }
    }

    private fun argbToHsv(argb: Int): Triple<Double, Double, Double> {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val d = maxC - minC
        val h = if (d < 1e-6) {
            0.0
        } else {
            var deg = when (maxC) {
                r -> ((g - b) / d) % 6.0
                g -> ((b - r) / d) + 2.0
                else -> ((r - g) / d) + 4.0
            } * 60.0
            if (deg < 0.0) deg += 360.0
            deg
        }
        val s = if (maxC < 1e-6) 0.0 else d / maxC
        return Triple(h, s, maxC)
    }

    private fun hsvToArgb(h: Double, s: Double, v: Double): Int {
        val c = v * s
        val x = c * (1.0 - abs((h / 60.0) % 2.0 - 1.0))
        val m = v - c
        val (r1, g1, b1) = when ((h / 60.0).toInt() % 6) {
            0 -> Triple(c, x, 0.0)
            1 -> Triple(x, c, 0.0)
            2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c)
            4 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val r = ((r1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

@Composable
internal fun rememberWrappedGradientColors(): WrappedGradientColors {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val primaryArgb = scheme.primaryContainer.toArgb()
    val tertiaryArgb = scheme.tertiaryContainer.toArgb()
    return remember(primaryArgb, tertiaryArgb, isDark) {
        val spec = WrappedGradientLogic.resolve(primaryArgb, tertiaryArgb, isDark)
        WrappedGradientColors(
            start = Color(spec.startArgb),
            end = Color(spec.endArgb),
            primaryText = Color(spec.primaryTextArgb),
            secondaryText = Color(spec.secondaryTextArgb)
        )
    }
}

@Composable
fun CmeliakWrappedDialog(
    tickets: List<StoredTicket>,
    tripGroups: List<ResolvedTripGroup>,
    graph: GtfsGraph?,
    personalStatsEnabled: Boolean,
    personalStatsEvents: List<PersonalStatEvent>,
    onTogglePersonalStats: (Boolean) -> Unit,
    onClearPersonalStats: () -> Unit,
    onDismiss: () -> Unit,
    period: WrappedPeriod = WrappedPeriod.activeWrappedPeriod() ?: WrappedPeriod.GVD_2025_2026,
    mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(LocalContext.current)
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val context = LocalContext.current
    val neighborCountries = remember { SlovakiaBasemap.loadNeighborCountries(context) }
    val wrappedStrings = remember(context) { WrappedStrings.fromContext(context) }
    var showExportSheet by remember { mutableStateOf(false) }
    val statsState by produceState<CmeliakWrappedStats?>(
        initialValue = null,
        tickets,
        tripGroups,
        graph,
        period,
        personalStatsEvents,
        neighborCountries,
        wrappedStrings
    ) {
        value = withContext(Dispatchers.Default) {
            CmeliakWrappedEngine.compute(
                tickets = tickets,
                tripGroups = tripGroups,
                graph = graph,
                period = period,
                personalEvents = personalStatsEvents,
                neighborCountries = neighborCountries,
                strings = wrappedStrings
            )
        }
    }

    val wrappedHazeState = remember { HazeState() }
    BackHandler(enabled = !showExportSheet, onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isOneUi) Modifier.hazeSource(state = wrappedHazeState) else Modifier),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.wrapped_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${period.label} • ${SlovakDateFormat.formatDate(period.startDate)} – ${SlovakDateFormat.formatDate(period.endDate)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if ((statsState?.totalJourneys ?: 0) > 0) {
                        IconButton(onClick = { showExportSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.wrapped_export_cd)
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.wrapped_close_cd)
                        )
                    }
                }

                val stats = statsState
                if (stats == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (stats.totalJourneys == 0) {
                            WrappedSectionCard(isOneUi = isOneUi) {
                                Text(
                                    text = stringResource(R.string.wrapped_empty_title, stats.period.label),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(
                                        R.string.wrapped_empty_desc,
                                        SlovakDateFormat.formatDate(stats.period.startDate),
                                        SlovakDateFormat.formatDate(stats.period.endDate)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            WrappedHeroCard(stats = stats)

                            WrappedTimeCard(stats = stats, isOneUi = isOneUi)

                            if (stats.longestJourney != null) {
                                WrappedLongestShortestAndTransfersCard(
                                    stats = stats,
                                    longest = stats.longestJourney,
                                    shortest = stats.shortestJourney,
                                    isOneUi = isOneUi
                                )
                            }

                            WrappedRhythmAndMonthsCard(stats = stats, isOneUi = isOneUi)

                            if (stats.topStations.isNotEmpty() || stats.geoExtremes != null || stats.visitedCountries.isNotEmpty()) {
                                if (stats.topStations.isNotEmpty()) {
                                    WrappedTopListCard(
                                        title = stringResource(R.string.wrapped_top_stations_title),
                                        icon = Icons.Default.Place,
                                        items = stats.topStations,
                                        accentColor = MaterialTheme.colorScheme.primary,
                                        isOneUi = isOneUi
                                    )
                                }
                                WrappedGeoAndBordersCard(stats = stats, isOneUi = isOneUi)
                            }

                            if (stats.topTrains.isNotEmpty()) {
                                WrappedTopListCard(
                                    title = stringResource(R.string.wrapped_top_trains_title),
                                    icon = Icons.Default.DirectionsRailway,
                                    items = stats.topTrains,
                                    accentColor = MaterialTheme.colorScheme.tertiary,
                                    isOneUi = isOneUi
                                )
                            }

                            if (stats.trainCategoryBreakdown.isNotEmpty() ||
                                stats.carrierBreakdown.isNotEmpty() ||
                                stats.travelClassBreakdown.isNotEmpty()
                            ) {
                                WrappedTrainsAndCarriersCard(stats = stats, isOneUi = isOneUi)
                            }

                            if (stats.spending.hasAnyData) {
                                WrappedSpendingCard(stats = stats, isOneUi = isOneUi)
                            }

                            if (stats.routePolylines.isNotEmpty()) {
                                WrappedSectionCard(isOneUi = isOneUi) {
                                    Text(
                                        text = stringResource(R.string.wrapped_map_period_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    AllTimeSlovakiaMap(
                                        polylines = stats.routePolylines,
                                        mapFocusMode = mapFocusMode,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(210.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                    )
                                }
                            }
                        }

                        // Export 9:16 Spotify-Wrapped-style story graphic button
                        if (stats.totalJourneys > 0) {
                            val exportBtnText = stringResource(R.string.wrapped_export_btn)
                            if (isOneUi) {
                                OneUiPillButton(
                                    text = exportBtnText,
                                    icon = Icons.Default.Share,
                                    primary = true,
                                    onClick = { showExportSheet = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Button(
                                    onClick = { showExportSheet = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(exportBtnText, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Opt-in Personal Stats Card (toggle + explanation only inside Wrapped)
                        PersonalStatsSectionCard(
                            summary = stats.personalStats,
                            enabled = personalStatsEnabled,
                            hasStoredEvents = personalStatsEvents.isNotEmpty(),
                            isOneUi = isOneUi,
                            showMetrics = false,
                            onToggle = onTogglePersonalStats,
                            onClear = onClearPersonalStats
                        )

                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }

        val loadedStats = statsState
        if (showExportSheet && loadedStats != null && loadedStats.totalJourneys > 0) {
            CompositionLocalProvider(LocalOneUiRootHazeState provides wrappedHazeState) {
                WrappedExportPreviewSheet(
                    stats = loadedStats,
                    mapFocusMode = mapFocusMode,
                    isOneUi = isOneUi,
                    onDismiss = { showExportSheet = false }
                )
            }
        }
    }
}

@Composable
private fun WrappedExportPreviewSheet(
    stats: CmeliakWrappedStats,
    mapFocusMode: MapFocusMode,
    isOneUi: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTheme by remember { mutableStateOf(WrappedPosterTheme.CMELIAK_CLASSIC) }
    val availableBlocks = remember(stats) { WrappedPosterLogic.availableBlocks(stats) }
    var selectedBlocks by remember(stats) { mutableStateOf(WrappedPosterLogic.defaultBlocks(stats)) }
    var isWorking by remember { mutableStateOf(false) }

    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        context,
        stats,
        mapFocusMode,
        selectedTheme,
        selectedBlocks
    ) {
        value = withContext(Dispatchers.Default) {
            CmeliakWrappedExporter.renderStoryBitmap(
                context = context,
                stats = stats,
                theme = selectedTheme,
                selectedBlocks = selectedBlocks,
                mapFocusMode = mapFocusMode
            )
        }
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .then(if (isOneUi) Modifier.padding(bottom = 18.dp) else Modifier.navigationBarsPadding().padding(bottom = 16.dp)),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.wrapped_export_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "1080 × 1920",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Box(
                modifier = Modifier
                    .height(268.dp)
                    .aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                val bmp = previewBitmap
                if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.wrapped_export_preview_cd),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(WrappedPosterTheme.entries.size) { idx ->
                    val themeOpt = WrappedPosterTheme.entries[idx]
                    val themeLabel = stringResource(themeOpt.labelRes)
                    val selected = themeOpt == selectedTheme
                    if (isOneUi) {
                        OneUiChipPill(
                            label = themeLabel,
                            selected = selected,
                            onClick = { selectedTheme = themeOpt }
                        )
                    } else {
                        FilterChip(
                            selected = selected,
                            onClick = { selectedTheme = themeOpt },
                            label = { Text(themeLabel, maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.wrapped_export_blocks_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${selectedBlocks.size}/${WrappedPosterLogic.MAX_SELECTED_BLOCKS}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(availableBlocks.size) { idx ->
                    val block = availableBlocks[idx]
                    val blockLabel = stringResource(block.labelRes)
                    val isSelected = block in selectedBlocks
                    val atLimit = !isSelected && selectedBlocks.size >= WrappedPosterLogic.MAX_SELECTED_BLOCKS
                    val onToggleBlockClick: () -> Unit = {
                        if (atLimit) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.wrapped_export_max_blocks_toast, WrappedPosterLogic.MAX_SELECTED_BLOCKS),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            selectedBlocks = WrappedPosterLogic.toggleBlock(selectedBlocks, block, availableBlocks)
                        }
                    }
                    if (isOneUi) {
                        OneUiChipPill(
                            label = blockLabel,
                            selected = isSelected,
                            onClick = onToggleBlockClick,
                            modifier = Modifier.alpha(if (atLimit) 0.55f else 1f)
                        )
                    } else {
                        FilterChip(
                            selected = isSelected,
                            onClick = onToggleBlockClick,
                            label = { Text(blockLabel, maxLines = 1, softWrap = false) },
                            modifier = Modifier.alpha(if (atLimit) 0.55f else 1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val canExport = previewBitmap != null && !isWorking
                val saveBtnLabel = stringResource(R.string.common_save)
                val shareBtnLabel = stringResource(R.string.itin_share_btn)
                val onSaveClick: () -> Unit = {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        scope.launch {
                            isWorking = true
                            val res = CmeliakWrappedExporter.saveStoryImageToGallery(context, bmp, stats.period)
                            isWorking = false
                            res.onSuccess {
                                Toast.makeText(context, context.getString(R.string.wrapped_export_saved_toast), Toast.LENGTH_LONG).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.wrapped_export_save_failed, err.message ?: ""),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                val onShareClick: () -> Unit = {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        scope.launch {
                            isWorking = true
                            val res = CmeliakWrappedExporter.shareStoryImage(context, bmp, stats.period)
                            isWorking = false
                            res.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.wrapped_export_share_failed, err.message ?: ""),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                if (isOneUi) {
                    OneUiPillButton(
                        text = saveBtnLabel,
                        icon = Icons.Default.Download,
                        enabled = canExport,
                        onClick = onSaveClick,
                        modifier = Modifier.weight(1f)
                    )
                    OneUiPillButton(
                        text = shareBtnLabel,
                        icon = Icons.Default.Share,
                        primary = true,
                        enabled = canExport,
                        onClick = onShareClick,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    OutlinedButton(
                        enabled = canExport,
                        onClick = onSaveClick,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(saveBtnLabel)
                    }
                    Button(
                        enabled = canExport,
                        onClick = onShareClick,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(shareBtnLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedSectionCard(
    isOneUi: Boolean,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    if (isOneUi) {
        OneUiFocusBlock {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    } else {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

@Composable
private fun WrappedHeroCard(stats: CmeliakWrappedStats) {
    val palette = rememberWrappedGradientColors()
    val gradient = Brush.linearGradient(
        colors = listOf(palette.start, palette.end)
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(gradient)
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Route,
                    contentDescription = null,
                    tint = palette.primaryText,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.wrapped_hero_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryText
                )
            }
            Text(
                text = stringResource(R.string.stats_value_km, stats.totalKm),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Black,
                color = palette.primaryText
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeroStatPill(
                    pluralStringResource(R.plurals.common_trip_count, stats.totalJourneys, stats.totalJourneys),
                    Modifier.weight(1f)
                )
                HeroStatPill(
                    pluralStringResource(R.plurals.common_ticket_count, stats.totalTickets, stats.totalTickets),
                    Modifier.weight(1f)
                )
                HeroStatPill(
                    stringResource(
                        R.string.wrapped_hero_co2,
                        String.format(Locale.getDefault(), "%.1f", stats.co2SavedKg)
                    ),
                    Modifier.weight(1f)
                )
            }
            if (stats.avgJourneyKm > 0 || stats.avgSpeedKmh != null) {
                val extra = buildList {
                    if (stats.avgJourneyKm > 0) add(stringResource(R.string.wrapped_hero_avg_distance, stats.avgJourneyKm))
                    stats.avgSpeedKmh?.let { add(stringResource(R.string.wrapped_hero_avg_speed, it)) }
                }.joinToString(" • ")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = palette.secondaryText,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = extra,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.secondaryText,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStatPill(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun WrappedTimeCard(stats: CmeliakWrappedStats, isOneUi: Boolean) {
    val context = LocalContext.current
    WrappedSectionCard(isOneUi = isOneUi) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.wrapped_time_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = formatWrappedDuration(context, stats.totalTravelMinutes),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.primary
        )
        val totalSafe = stats.totalTravelMinutes.coerceAtLeast(1)
        val trainFraction = (stats.onTrainMinutes.toFloat() / totalSafe).coerceIn(0f, 1f)
        if (stats.totalTravelMinutes > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                if (trainFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(trainFraction.coerceAtLeast(0.05f))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                val waitFraction = 1f - trainFraction
                if (waitFraction > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(waitFraction.coerceAtLeast(0.05f))
                            .background(MaterialTheme.colorScheme.tertiary)
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TimeBreakdownTile(
                icon = Icons.Default.Train,
                label = stringResource(R.string.wrapped_time_on_train),
                value = formatWrappedDuration(context, stats.onTrainMinutes),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            TimeBreakdownTile(
                icon = Icons.Default.HourglassEmpty,
                label = stringResource(R.string.wrapped_time_waiting),
                value = formatWrappedDuration(context, stats.waitingMinutes),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
        }
        val activeTod = stats.timeOfDayStats.filter { it.journeyCount > 0 }
        if (activeTod.isNotEmpty()) {
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.wrapped_time_of_day_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                stats.dominantTimeOfDay?.let { dom ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = stringResource(dom.bucket.personaLabelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                stats.timeOfDayStats.forEach { slot ->
                    val isDom = stats.dominantTimeOfDay?.bucket == slot.bucket
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isDom) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "${slot.journeyCount}×",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isDom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(slot.bucket.shortLabelRes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
        if (stats.earliestDeparture != null || stats.latestArrival != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                stats.earliestDeparture?.let { ed ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(stringResource(R.string.wrapped_earliest_dep), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(ed.timeDisplay, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = "${ed.stationName} • ${SlovakDateFormat.formatDate(ed.date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                stats.latestArrival?.let { la ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(stringResource(R.string.wrapped_latest_arr), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(la.timeDisplay, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = "${la.stationName} • ${SlovakDateFormat.formatDate(la.date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeBreakdownTile(
    icon: ImageVector,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun WrappedLongestShortestAndTransfersCard(
    stats: CmeliakWrappedStats,
    longest: WrappedJourneyHighlight,
    shortest: WrappedJourneyHighlight?,
    isOneUi: Boolean
) {
    val context = LocalContext.current
    WrappedSectionCard(isOneUi = isOneUi) {
        JourneyHighlightRow(
            title = stringResource(R.string.wrapped_longest_journey),
            icon = Icons.AutoMirrored.Filled.TrendingUp,
            tint = MaterialTheme.colorScheme.primary,
            highlight = longest
        )
        if (shortest != null) {
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            JourneyHighlightRow(
                title = stringResource(R.string.wrapped_shortest_journey),
                icon = Icons.Default.NearMe,
                tint = MaterialTheme.colorScheme.tertiary,
                highlight = shortest
            )
        }
        if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TimeBreakdownTile(
                icon = Icons.Default.Route,
                label = stringResource(R.string.wrapped_direct_vs_transfer),
                value = "${stats.directJourneysCount} / ${stats.transferJourneysCount}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            TimeBreakdownTile(
                icon = Icons.Default.DirectionsRailway,
                label = stringResource(R.string.wrapped_total_transfers),
                value = "${stats.totalTransfersCount}×",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
        }
        stats.longestLayover?.let { ll ->
            Text(
                text = stringResource(
                    R.string.wrapped_longest_layover,
                    formatWrappedDuration(context, ll.waitMinutes),
                    ll.stationName,
                    SlovakDateFormat.formatDate(ll.date)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun JourneyHighlightRow(
    title: String,
    icon: ImageVector,
    tint: Color,
    highlight: WrappedJourneyHighlight
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            shape = CircleShape,
            color = tint.copy(alpha = 0.14f),
            modifier = Modifier.size(34.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = highlight.routeTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            val details = buildList {
                add(SlovakDateFormat.formatDate(highlight.date))
                if (highlight.distanceKm > 0) add("${highlight.distanceKm} km")
                if (highlight.totalMinutes > 0) add(formatWrappedDuration(context, highlight.totalMinutes))
            }.joinToString(" • ")
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (highlight.trainSummary.isNotBlank()) {
                Text(
                    text = highlight.trainSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun WrappedRhythmAndMonthsCard(stats: CmeliakWrappedStats, isOneUi: Boolean) {
    WrappedSectionCard(isOneUi = isOneUi) {
        if (stats.busiestMonth != null || stats.recordDay != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                stats.busiestMonth?.let { bm ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.wrapped_busiest_month), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(bm.fullLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                            Text(
                                "${bm.distanceKm} km • ${pluralStringResource(R.plurals.common_trip_count, bm.journeyCount, bm.journeyCount)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                stats.recordDay?.let { rd ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.wrapped_record_day), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(SlovakDateFormat.formatDate(rd.date), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.tertiary)
                            Text(
                                "${rd.distanceKm} km • ${pluralStringResource(R.plurals.common_trip_count, rd.journeyCount, rd.journeyCount)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
        }

        if (stats.monthlyStats.any { it.distanceKm > 0 }) {
            Text(
                text = stringResource(R.string.wrapped_monthly_km_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            val maxM = stats.monthlyStats.maxOfOrNull { it.distanceKm }?.coerceAtLeast(1) ?: 1
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
            ) {
                items(stats.monthlyStats.size) { idx ->
                    val m = stats.monthlyStats[idx]
                    val isPeak = stats.busiestMonth?.yearMonth == m.yearMonth
                    val frac = if (m.distanceKm == 0) 0.08f else (m.distanceKm.toFloat() / maxM).coerceIn(0.16f, 1f)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                        modifier = Modifier.width(34.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height((48f * frac).dp)
                                .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                .background(
                                    when {
                                        isPeak -> MaterialTheme.colorScheme.primary
                                        m.distanceKm > 0 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                )
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = m.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Normal,
                            color = if (isPeak) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.CalendarToday,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.wrapped_busiest_weekday_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        val busiest = stats.busiestWeekday
        if (busiest != null) {
            val countStr = pluralStringResource(R.plurals.common_trip_count, busiest.journeyCount, busiest.journeyCount)
            Text(
                text = stringResource(R.string.wrapped_busiest_weekday_value, busiest.fullLabel, countStr),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        val maxCount = stats.weekdayStats.maxOfOrNull { it.journeyCount }?.coerceAtLeast(1) ?: 1
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            stats.weekdayStats.forEach { day ->
                val isBusiest = busiest != null && day.dayOfWeek == busiest.dayOfWeek
                val fraction = if (day.journeyCount == 0) 0.08f else (day.journeyCount.toFloat() / maxCount).coerceIn(0.16f, 1f)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    if (day.journeyCount > 0) {
                        Text(
                            text = "${day.journeyCount}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isBusiest) FontWeight.Bold else FontWeight.Normal,
                            color = if (isBusiest) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.62f)
                            .height((50f * fraction).dp)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(
                                when {
                                    isBusiest -> MaterialTheme.colorScheme.primary
                                    day.journeyCount > 0 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            )
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = day.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isBusiest) FontWeight.Bold else FontWeight.Medium,
                        color = if (isBusiest) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedGeoAndBordersCard(stats: CmeliakWrappedStats, isOneUi: Boolean) {
    WrappedSectionCard(isOneUi = isOneUi) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.wrapped_places_borders_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TimeBreakdownTile(
                icon = Icons.Default.Place,
                label = stringResource(R.string.wrapped_unique_stations),
                value = "${stats.uniqueStationsCount}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            TimeBreakdownTile(
                icon = Icons.Default.Public,
                label = stringResource(R.string.wrapped_cross_border_trips),
                value = "${stats.crossBorderJourneysCount}",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
        }
        if (stats.visitedCountries.isNotEmpty()) {
            Text(
                text = stringResource(R.string.wrapped_visited_countries, stats.visitedCountries.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
        }
        stats.geoExtremes?.let { geo ->
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            Text(
                text = stringResource(R.string.wrapped_geo_extremes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.wrapped_geo_north, geo.north.name), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.wrapped_geo_south, geo.south.name), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.wrapped_geo_west, geo.west.name), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.wrapped_geo_east, geo.east.name), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WrappedTrainsAndCarriersCard(stats: CmeliakWrappedStats, isOneUi: Boolean) {
    WrappedSectionCard(isOneUi = isOneUi) {
        if (stats.trainCategoryBreakdown.isNotEmpty()) {
            Text(stringResource(R.string.wrapped_train_categories), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stats.trainCategoryBreakdown.size) { idx ->
                    val item = stats.trainCategoryBreakdown[idx]
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(
                            text = "${item.label} • ${item.count}×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        if (stats.carrierBreakdown.isNotEmpty()) {
            if (stats.trainCategoryBreakdown.isNotEmpty()) {
                if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            }
            Text(stringResource(R.string.wrapped_carriers), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stats.carrierBreakdown.size) { idx ->
                    val item = stats.carrierBreakdown[idx]
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(
                            text = "${item.label} • ${item.count}×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        if (stats.travelClassBreakdown.isNotEmpty()) {
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            Text(stringResource(R.string.wrapped_travel_classes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stats.travelClassBreakdown.size) { idx ->
                    val item = stats.travelClassBreakdown[idx]
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(
                            text = "${item.label} • ${item.count}×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedSpendingCard(stats: CmeliakWrappedStats, isOneUi: Boolean) {
    val s = stats.spending
    WrappedSectionCard(isOneUi = isOneUi) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Payments, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.wrapped_spending_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        val amounts = buildList {
            if (s.totalEur > 0.0) {
                add(String.format(Locale.getDefault(), "%.2f €", s.totalEur))
            }
            if (s.totalCzk > 0.0) {
                add(String.format(Locale.getDefault(), "%.0f Kč", s.totalCzk))
            }
        }.ifEmpty { listOf(String.format(Locale.getDefault(), "%.2f €", 0.0)) }.joinToString(" + ")
        Text(
            text = amounts,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = stringResource(R.string.wrapped_spending_summary, s.paidTicketsCount, s.freeTicketsCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WrappedTopListCard(
    title: String,
    icon: ImageVector,
    items: List<RankedStatItem>,
    accentColor: Color,
    isOneUi: Boolean
) {
    WrappedSectionCard(isOneUi = isOneUi) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        val maxVal = items.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
        items.forEachIndexed { idx, item ->
            val ratio = (item.count.toFloat() / maxVal).coerceIn(0.12f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accentColor.copy(alpha = if (idx == 0) 0.22f else 0.12f),
                        modifier = Modifier.size(22.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.subtitle.isNotBlank()) {
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = "${item.count}×",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(ratio)
                            .background(accentColor.copy(alpha = if (idx == 0) 0.9f else 0.55f))
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalStatsSheet(
    enabled: Boolean,
    events: List<PersonalStatEvent>,
    onToggle: (Boolean) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val currentTimetable = remember { WrappedPeriod.currentTimetable() }
    var selectedScope by remember { mutableStateOf(RailStatsScope.ALL_RECORDED) }
    val activeFilterPeriod = if (selectedScope == RailStatsScope.CURRENT_TIMETABLE) currentTimetable else null
    val summary = remember(events, activeFilterPeriod) {
        PersonalStatsLogic.summarize(
            events = events,
            startDate = activeFilterPeriod?.startDate,
            endDate = activeFilterPeriod?.endDate
        )
    }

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
                text = stringResource(R.string.settings_personal_stats_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold
            )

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

            PersonalStatsSectionCard(
                summary = summary,
                enabled = enabled,
                hasStoredEvents = events.isNotEmpty(),
                isOneUi = isOneUi,
                showMetrics = true,
                onToggle = onToggle,
                onClear = onClear
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun PersonalStatsSectionCard(
    summary: PersonalStatsSummary,
    enabled: Boolean,
    hasStoredEvents: Boolean,
    isOneUi: Boolean,
    showMetrics: Boolean = true,
    onToggle: (Boolean) -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    WrappedSectionCard(isOneUi = isOneUi) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.wrapped_personal_toggle_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (isOneUi) {
                OneUiSwitch(checked = enabled, onCheckedChange = onToggle)
            } else {
                Switch(checked = enabled, onCheckedChange = onToggle)
            }
        }
        Text(
            text = stringResource(R.string.wrapped_personal_toggle_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (showMetrics) {
            val p = summary
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PersonalMetricRow(
                    icon = Icons.Default.Timer,
                    label = stringResource(R.string.wrapped_personal_cum_delay),
                    value = formatWrappedDuration(context, p.totalDelayMinutes)
                )
                PersonalMetricRow(
                    icon = Icons.AutoMirrored.Filled.TrendingUp,
                    label = stringResource(R.string.wrapped_personal_max_delay),
                    value = if (p.maxSingleDelayMinutes > 0) {
                        stringResource(R.string.wrapped_personal_max_delay_val, p.maxSingleDelayMinutes)
                    } else {
                        stringResource(R.string.wrapped_duration_m, 0)
                    }
                )
                PersonalMetricRow(
                    icon = Icons.Default.CheckCircle,
                    label = stringResource(R.string.wrapped_personal_punctuality),
                    value = p.onTimePercent?.let {
                        stringResource(R.string.wrapped_personal_on_time_val, it, p.onTimeArrivalsCount, p.totalRecordedArrivals)
                    } ?: stringResource(R.string.wrapped_personal_no_arrival)
                )
                PersonalMetricRow(
                    icon = Icons.Default.Alarm,
                    label = stringResource(R.string.wrapped_personal_alight_alarms),
                    value = "${p.arrivalAlarmsCount}"
                )
                PersonalMetricRow(
                    icon = Icons.Default.NotificationsActive,
                    label = stringResource(R.string.wrapped_personal_dep_alerts),
                    value = "${p.departureRemindersCount}"
                )
                PersonalMetricRow(
                    icon = Icons.Default.WarningAmber,
                    label = stringResource(R.string.wrapped_personal_missed_conn),
                    value = "${p.missedConnectionAlertsCount}"
                )
            }
            if (hasStoredEvents) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onClear) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.wrapped_personal_clear))
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonalMetricRow(
    icon: ImageVector,
    label: String,
    value: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
