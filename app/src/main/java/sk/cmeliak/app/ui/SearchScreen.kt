package sk.cmeliak.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.DisruptionMatcher
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class StopPickTarget { ORIGIN, VIA, DESTINATION }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    uiState: MainUiState,
    onSelectOrigin: (Stop) -> Unit,
    onSelectViaStop: (Stop?) -> Unit,
    onSelectDestination: (Stop) -> Unit,
    onSwapStops: () -> Unit,
    onShiftDateDays: (Long) -> Unit,
    onSelectDate: (LocalDate) -> Unit = {},
    onResetNow: () -> Unit,
    onShiftTimeMinutes: (Int) -> Unit,
    onSelectTimeMinutes: (Int, Int) -> Unit = { _, _ -> },
    onToggleDirectOnly: () -> Unit,
    onToggleSearchByArrival: () -> Unit,
    onCycleMaxWalkMeters: () -> Unit,
    onToggleExactStopsOnly: () -> Unit,
    onUpdateSearchFilters: ((SearchFilterOptions) -> SearchFilterOptions) -> Unit = {},
    onResetSearchFilters: () -> Unit = {},
    onSetReturnTripEnabled: (Boolean) -> Unit = {},
    onSelectReturnDate: (LocalDate) -> Unit = {},
    onSelectReturnTimeMinutes: (Int, Int) -> Unit = { _, _ -> },
    onCycleDiscountProfile: () -> Unit,
    onSearchReturnForJourney: (Journey) -> Unit,
    onFindNearestStop: () -> Unit,
    onFindNearestStopForTarget: (Boolean, Boolean) -> Unit = { _, _ -> onFindNearestStop() },
    onPinJourneyToNowBar: (Journey) -> Unit,
    onStopNowBar: () -> Unit,
    onShiftNowBarDelay: (Int) -> Unit = {},
    onSetNowBarDelay: (Int) -> Unit = {},
    onResetNowBarDelay: () -> Unit = {},
    onSearchAlternativeConnection: (MissedConnectionAlert) -> Unit = {},
    onBuyJourneyInWebShop: (Journey) -> Unit,
    onOpenJourneyItinerary: (Journey) -> Unit,
    onOpenDepartureItinerary: (StationDeparture) -> Unit,
    onAddCurrentToFavorites: () -> Unit,
    onRemoveFavorite: (Pair<Stop, Stop>) -> Unit,
    getStationDepartures: (Stop) -> List<StationDeparture>,
    searchStops: (String) -> List<Stop>
) {
    var pickTarget by remember { mutableStateOf<StopPickTarget?>(null) }
    var editingFavorites by remember { mutableStateOf(false) }
    var departureBoardStop by remember { mutableStateOf<Stop?>(null) }
    var inspectingStationInfo by remember { mutableStateOf<Stop?>(null) }
    var showCustomDelayDialog by remember { mutableStateOf(false) }
    var showAdvancedSheet by remember { mutableStateOf(false) }
    var pickingDateForReturn by remember { mutableStateOf<Boolean?>(null) }
    var pickingTimeForReturn by remember { mutableStateOf<Boolean?>(null) }
    var viewingReturnResults by remember { mutableStateOf(false) }
    val isWide = isExpandedWidthScreen()
    val largeFont = isLargeFontScale()
    val filters = uiState.searchFilters
    val activeAdvancedCount = remember(filters, uiState.returnTripEnabled) {
        filters.countActiveAdvancedFilters(uiState.returnTripEnabled)
    }
    LaunchedEffect(uiState.returnTripEnabled) {
        if (!uiState.returnTripEnabled) viewingReturnResults = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        if (uiState.isLoadingGtfs) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CmeliakLoadingVisual(
                        modifier = Modifier
                            .width(220.dp)
                            .height(104.dp)
                    )
                    Text(
                        "Načítavam grafikon ŽSR…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Column
        }

        val searchControlsBlock: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                StopSelectorRow(
                                    label = "Odkiaľ",
                                    stopName = uiState.origin?.name ?: "Vybrať stanicu",
                                    icon = Icons.Default.TripOrigin,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    onClick = { pickTarget = StopPickTarget.ORIGIN },
                                    onOpenInfo = uiState.origin?.let { st -> { inspectingStationInfo = st } }
                                )
                                if (uiState.viaStop != null) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    StopSelectorRow(
                                        label = "Cez (VIA)",
                                        stopName = uiState.viaStop.name,
                                        icon = Icons.AutoMirrored.Filled.AltRoute,
                                        iconTint = MaterialTheme.colorScheme.secondary,
                                        onClick = { pickTarget = StopPickTarget.VIA },
                                        onClear = { onSelectViaStop(null) }
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                StopSelectorRow(
                                    label = "Kam",
                                    stopName = uiState.destination?.name ?: "Vybrať stanicu",
                                    icon = Icons.Default.Place,
                                    iconTint = MaterialTheme.colorScheme.tertiary,
                                    onClick = { pickTarget = StopPickTarget.DESTINATION },
                                    onOpenInfo = uiState.destination?.let { st -> { inspectingStationInfo = st } }
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                FilledTonalIconButton(onClick = onSwapStops) {
                                    Icon(Icons.Default.SwapVert, contentDescription = "Vymeniť stanice Odkiaľ a Kam")
                                }
                                IconButton(onClick = onFindNearestStop) {
                                    Icon(
                                        Icons.Default.MyLocation,
                                        contentDescription = "Vybrať najbližšiu stanicu podľa GPS",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        // Date & Time quick controls + tap-to-pick exact calendar/clock
                        val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d. M.", Locale.forLanguageTag("sk-SK")) }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onShiftDateDays(-1) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Predchádzajúci deň")
                                }
                                AssistChip(
                                    onClick = { pickingDateForReturn = false },
                                    leadingIcon = {
                                        Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = {
                                        Text(
                                            text = uiState.selectedDate.format(dateFmt),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Zvolený dátum ${uiState.selectedDate.format(dateFmt)}. Ťuknutím otvoríš kalendár"
                                    }
                                )
                                IconButton(
                                    onClick = { onShiftDateDays(1) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.ChevronRight, contentDescription = "Nasledujúci deň")
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AssistChip(
                                    onClick = { onShiftTimeMinutes(-60) },
                                    label = { Text("-1h") },
                                    modifier = Modifier.semantics { contentDescription = "Posunúť čas o hodinu skôr" }
                                )
                                AssistChip(
                                    onClick = { pickingTimeForReturn = false },
                                    label = {
                                        Text(
                                            formatGtfsTime(uiState.departureSec),
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Zvolený čas ${formatGtfsTime(uiState.departureSec)}. Ťuknutím nastavíš presný čas"
                                    }
                                )
                                AssistChip(
                                    onClick = { onShiftTimeMinutes(60) },
                                    label = { Text("+1h") },
                                    modifier = Modifier.semantics { contentDescription = "Posunúť čas o hodinu neskôr" }
                                )
                            }
                        }

                        if (uiState.returnTripEnabled) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Návrat:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AssistChip(
                                    onClick = { pickingDateForReturn = true },
                                    label = { Text(uiState.returnDate.format(dateFmt)) }
                                )
                                AssistChip(
                                    onClick = { pickingTimeForReturn = true },
                                    label = { Text(formatGtfsTime(uiState.returnDepartureSec), fontWeight = FontWeight.Bold) }
                                )
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = { onSetReturnTripEnabled(false) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Zrušiť spiatočnú cestu", modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        // Clean primary filter bar with Rozšírené možnosti entry point
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                FilterChip(
                                    selected = uiState.searchByArrival,
                                    onClick = onToggleSearchByArrival,
                                    label = { Text(if (uiState.searchByArrival) "Príchod do" else "Odchod od") },
                                    modifier = Modifier.semantics {
                                        stateDescription = if (uiState.searchByArrival) "Vyhľadávanie podľa času príchodu" else "Vyhľadávanie podľa času odchodu"
                                    }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = uiState.viaStop != null,
                                    onClick = {
                                        if (uiState.viaStop != null) onSelectViaStop(null) else pickTarget = StopPickTarget.VIA
                                    },
                                    leadingIcon = {
                                        Icon(Icons.AutoMirrored.Filled.AltRoute, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = {
                                        Text(uiState.viaStop?.let { "Cez: ${it.name}" } ?: "Cez (VIA)")
                                    },
                                    modifier = Modifier.semantics {
                                        stateDescription = if (uiState.viaStop != null) "Nastavená prestupná stanica ${uiState.viaStop.name}" else "Bez prestupnej stanice"
                                    }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = uiState.discountProfile != ZsskDiscountProfile.STANDARD,
                                    onClick = onCycleDiscountProfile,
                                    leadingIcon = {
                                        Icon(Icons.Default.Euro, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text(uiState.discountProfile.shortLabel) },
                                    modifier = Modifier.semantics {
                                        stateDescription = "Zľava pre odhad ceny: ${uiState.discountProfile.fullLabel}"
                                    }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = activeAdvancedCount > 0,
                                    onClick = { showAdvancedSheet = true },
                                    leadingIcon = {
                                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = {
                                        Text(
                                            if (activeAdvancedCount > 0) {
                                                "Rozšírené ($activeAdvancedCount)"
                                            } else {
                                                "Rozšírené možnosti"
                                            }
                                        )
                                    },
                                    modifier = Modifier.semantics {
                                        stateDescription = if (activeAdvancedCount > 0) "Aktívne rozšírené filtre: $activeAdvancedCount" else "Štandardné vyhľadávanie"
                                    }
                                )
                            }
                            if (uiState.origin != null) {
                                item {
                                    AssistChip(
                                        onClick = { departureBoardStop = uiState.origin },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.DepartureBoard,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Tabuľa odchodov") }
                                    )
                                }
                            }
                        }
                    }
                }

                // Editable Favorite Routes
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(uiState.quickRoutes, key = { "${it.first.id}_${it.second.id}" }) { pair ->
                        val isCurrent = uiState.origin?.id == pair.first.id && uiState.destination?.id == pair.second.id
                        FilterChip(
                            selected = isCurrent,
                            onClick = {
                                if (editingFavorites) {
                                    onRemoveFavorite(pair)
                                } else {
                                    onSelectOrigin(pair.first)
                                    onSelectDestination(pair.second)
                                }
                            },
                            label = { Text("${pair.first.name} → ${pair.second.name}") },
                            trailingIcon = if (editingFavorites) {
                                { Icon(Icons.Default.Close, contentDescription = "Odstrániť obľúbenú trasu", modifier = Modifier.size(16.dp)) }
                            } else null,
                            modifier = Modifier.semantics {
                                contentDescription = if (editingFavorites) {
                                    "Odstrániť obľúbenú trasu z ${pair.first.name} do ${pair.second.name}"
                                } else {
                                    "Obľúbená trasa z ${pair.first.name} do ${pair.second.name}"
                                }
                            }
                        )
                    }
                    item {
                        val alreadySaved = uiState.origin != null && uiState.destination != null &&
                            uiState.quickRoutes.any { it.first.id == uiState.origin.id && it.second.id == uiState.destination.id }
                        if (!alreadySaved && uiState.origin != null && uiState.destination != null) {
                            AssistChip(
                                onClick = onAddCurrentToFavorites,
                                leadingIcon = { Icon(Icons.Default.StarBorder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Uložiť trasu") }
                            )
                        }
                    }
                    item {
                        AssistChip(
                            onClick = { editingFavorites = !editingFavorites },
                            leadingIcon = {
                                Icon(
                                    if (editingFavorites) Icons.Default.Check else Icons.Default.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(if (editingFavorites) "Hotovo" else "Upraviť") }
                        )
                    }
                }

                // Active Now Bar banner if pinned (with per-leg manual delay input & ±1/±5/±10 increments!)
                if (uiState.pinnedTripLabel != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.NotificationsActive, contentDescription = null)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    val trainTag = uiState.nowBarDelayTrainLabel?.let { " • $it" }.orEmpty()
                                    Text(
                                        text = if (uiState.nowBarDelayMinutes > 0) {
                                            "Pripnuté v Now Bar$trainTag (+${uiState.nowBarDelayMinutes} min)"
                                        } else {
                                            "Pripnuté v Now Bar$trainTag"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        uiState.pinnedTripLabel,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                TextButton(onClick = onStopNowBar) {
                                    Text("Zrušiť")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = uiState.nowBarDelayTrainLabel?.let { "Meškanie ($it):" } ?: "Meškanie spoja:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                                AssistChip(
                                    onClick = { showCustomDelayDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = if (uiState.nowBarDelayMinutes > 0) "+${uiState.nowBarDelayMinutes} min" else "Zadať min.",
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Ručne zadať presné meškanie v minútach. Aktuálne ${uiState.nowBarDelayMinutes} minút."
                                    }
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val canDec = uiState.nowBarDelayMinutes > 0
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(-10) },
                                    enabled = canDec,
                                    label = { Text("-10m") },
                                    modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 10 minút" }
                                )
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(-5) },
                                    enabled = canDec,
                                    label = { Text("-5m") },
                                    modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 5 minút" }
                                )
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(-1) },
                                    enabled = canDec,
                                    label = { Text("-1m") },
                                    modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 1 minútu" }
                                )
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(1) },
                                    label = { Text("+1m") },
                                    modifier = Modifier.semantics { contentDescription = "Pridať 1 minútu meškania" }
                                )
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(5) },
                                    label = { Text("+5m") },
                                    modifier = Modifier.semantics { contentDescription = "Pridať 5 minút meškania" }
                                )
                                AssistChip(
                                    onClick = { onShiftNowBarDelay(10) },
                                    label = { Text("+10m") },
                                    modifier = Modifier.semantics { contentDescription = "Pridať 10 minút meškania" }
                                )
                                if (canDec) {
                                    AssistChip(
                                        onClick = onResetNowBarDelay,
                                        label = { Text("0m") },
                                        modifier = Modifier.semantics { contentDescription = "Vynulovať meškanie" }
                                    )
                                }
                            }
                            uiState.missedConnectionAlert?.let { alert ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Stíhaš prípoj ${alert.missedTrainLabel}?",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = "Meškanie sa prekrýva s prestupom v ${alert.hubStationName}. Informuj sa u vlakvedúceho/sprievodcu, alebo si rovno vyber iný.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        FilledTonalButton(
                                            onClick = { onSearchAlternativeConnection(alert) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Vybrať iný prípoj")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isWide) {
            // Adaptive two-pane layout for tablets & unfolded foldables (>= 720dp)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { searchControlsBlock() }
                }
                LazyColumn(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val activeRes = if (uiState.returnTripEnabled && viewingReturnResults) {
                        uiState.lastReturnSearchResult
                    } else {
                        uiState.lastSearchResult
                    }
                    if (uiState.returnTripEnabled && uiState.lastSearchResult != null) {
                        item {
                            ReturnResultsDirectionTabs(
                                outboundCount = uiState.lastSearchResult.journeys.size,
                                returnCount = uiState.lastReturnSearchResult?.journeys?.size ?: 0,
                                viewingReturn = viewingReturnResults,
                                onSelectReturn = { viewingReturnResults = it }
                            )
                        }
                    }
                    if (activeRes == null) {
                        item {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "Vyber stanice vľavo",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Výsledky vyhľadávania, odhad ceny ZSSK a rozpis spojov sa zobrazia priamo v tomto paneli.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        item { SearchResultsHeaderRow(res = activeRes, largeFont = largeFont) }
                        if (activeRes.journeys.isEmpty()) {
                            item { EmptySearchResultsCard(uiState.feedInfoText) }
                        } else {
                            items(activeRes.journeys) { journey ->
                                JourneyCard(
                                    journey = journey,
                                    discountProfile = uiState.discountProfile,
                                    disruptions = uiState.disruptions,
                                    onPinToNowBar = { onPinJourneyToNowBar(journey) },
                                    onOpenItinerary = { onOpenJourneyItinerary(journey) },
                                    onBuyInWebShop = { onBuyJourneyInWebShop(journey) },
                                    onSearchReturn = { onSearchReturnForJourney(journey) }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item { searchControlsBlock() }

                val activeRes = if (uiState.returnTripEnabled && viewingReturnResults) {
                    uiState.lastReturnSearchResult
                } else {
                    uiState.lastSearchResult
                }
                if (uiState.returnTripEnabled && uiState.lastSearchResult != null) {
                    item {
                        ReturnResultsDirectionTabs(
                            outboundCount = uiState.lastSearchResult.journeys.size,
                            returnCount = uiState.lastReturnSearchResult?.journeys?.size ?: 0,
                            viewingReturn = viewingReturnResults,
                            onSelectReturn = { viewingReturnResults = it }
                        )
                    }
                }

                activeRes?.let { res ->
                    item { SearchResultsHeaderRow(res = res, largeFont = largeFont) }

                    if (res.journeys.isEmpty()) {
                        item { EmptySearchResultsCard(uiState.feedInfoText) }
                    } else {
                        items(res.journeys) { journey ->
                            JourneyCard(
                                journey = journey,
                                discountProfile = uiState.discountProfile,
                                disruptions = uiState.disruptions,
                                onPinToNowBar = { onPinJourneyToNowBar(journey) },
                                onOpenItinerary = { onOpenJourneyItinerary(journey) },
                                onBuyInWebShop = { onBuyJourneyInWebShop(journey) },
                                onSearchReturn = { onSearchReturnForJourney(journey) }
                            )
                        }
                    }
                }
            }
        }
    }

    pickTarget?.let { target ->
        val pickerTitle = when (target) {
            StopPickTarget.ORIGIN -> "Odkiaľ cestuješ?"
            StopPickTarget.VIA -> "Cez ktorú stanicu (VIA)?"
            StopPickTarget.DESTINATION -> "Kam cestuješ?"
        }
        StopPickerSheet(
            title = pickerTitle,
            searchStops = searchStops,
            onPickNearestStop = {
                onFindNearestStopForTarget(
                    target == StopPickTarget.ORIGIN,
                    target == StopPickTarget.VIA
                )
                pickTarget = null
            },
            onSelect = { stop ->
                when (target) {
                    StopPickTarget.ORIGIN -> onSelectOrigin(stop)
                    StopPickTarget.VIA -> onSelectViaStop(stop)
                    StopPickTarget.DESTINATION -> onSelectDestination(stop)
                }
                pickTarget = null
            },
            onDismiss = { pickTarget = null }
        )
    }

    pickingDateForReturn?.let { isReturn ->
        val currentLocal = if (isReturn) uiState.returnDate else uiState.selectedDate
        val initialMillis = currentLocal.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { pickingDateForReturn = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ms = dateState.selectedDateMillis
                        if (ms != null) {
                            val chosen = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                            if (isReturn) onSelectReturnDate(chosen) else onSelectDate(chosen)
                        }
                        pickingDateForReturn = null
                    }
                ) {
                    Text("Použiť")
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingDateForReturn = null }) {
                    Text("Zrušiť")
                }
            }
        ) {
            DatePicker(state = dateState)
        }
    }

    pickingTimeForReturn?.let { isReturn ->
        val baseSec = if (isReturn) uiState.returnDepartureSec else uiState.departureSec
        val timeState = rememberTimePickerState(
            initialHour = (baseSec / 3600).coerceIn(0, 23),
            initialMinute = ((baseSec % 3600) / 60).coerceIn(0, 59),
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { pickingTimeForReturn = null },
            title = { Text(if (isReturn) "Čas návratu" else "Čas cesty") },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isReturn) {
                        TextButton(
                            onClick = {
                                onResetNow()
                                pickingTimeForReturn = null
                            }
                        ) {
                            Text("Teraz")
                        }
                    }
                    Button(
                        onClick = {
                            if (isReturn) {
                                onSelectReturnTimeMinutes(timeState.hour, timeState.minute)
                            } else {
                                onSelectTimeMinutes(timeState.hour, timeState.minute)
                            }
                            pickingTimeForReturn = null
                        }
                    ) {
                        Text("Použiť")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingTimeForReturn = null }) {
                    Text("Zrušiť")
                }
            }
        )
    }

    if (showAdvancedSheet) {
        AdvancedSearchOptionsSheet(
            filters = filters,
            returnTripEnabled = uiState.returnTripEnabled,
            onUpdateFilters = onUpdateSearchFilters,
            onToggleReturnTrip = onSetReturnTripEnabled,
            onResetDefaults = onResetSearchFilters,
            onDismiss = { showAdvancedSheet = false }
        )
    }

    departureBoardStop?.let { stop ->
        StationDepartureBoardSheet(
            stop = stop,
            departures = remember(stop, uiState.selectedDate, uiState.departureSec) {
                getStationDepartures(stop)
            },
            onSelectDeparture = { dep ->
                departureBoardStop = null
                onOpenDepartureItinerary(dep)
            },
            onOpenStationInfo = {
                departureBoardStop = null
                inspectingStationInfo = stop
            },
            onDismiss = { departureBoardStop = null }
        )
    }

    inspectingStationInfo?.let { stop ->
        StationInfoSheet(
            stop = stop,
            onOpenDepartureBoard = { departureBoardStop = stop },
            onDismiss = { inspectingStationInfo = null }
        )
    }

    if (showCustomDelayDialog) {
        var draft by remember(uiState.nowBarDelayMinutes) {
            mutableStateOf(if (uiState.nowBarDelayMinutes > 0) uiState.nowBarDelayMinutes.toString() else "")
        }
        val trainSuffix = uiState.nowBarDelayTrainLabel?.let { " ($it)" }.orEmpty()
        AlertDialog(
            onDismissRequest = { showCustomDelayDialog = false },
            title = { Text("Meškanie spoja$trainSuffix") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Zadaj presný počet minút (0–240). Meškanie platí len pre aktuálny spoj a po príchode do cieľovej stanice sa automaticky vynuluje.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { raw -> draft = raw.filter { it.isDigit() }.take(3) },
                        label = { Text("Meškanie") },
                        placeholder = { Text("napr. 14") },
                        suffix = { Text("min") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = draft.toIntOrNull()?.coerceIn(0, 240) ?: 0
                        onSetNowBarDelay(parsed)
                        showCustomDelayDialog = false
                    }
                ) {
                    Text("Nastaviť")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDelayDialog = false }) {
                    Text("Zrušiť")
                }
            }
        )
    }
}

@Composable
private fun SearchResultsHeaderRow(res: SearchResult, largeFont: Boolean) {
    val telemetry = String.format(
        Locale.forLanguageTag("sk-SK"),
        "⚡ %.2f ms • %,d úsekov • offline",
        res.searchTimeMs,
        res.scannedConnections
    )
    if (largeFont) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Nájdené spoje (${res.journeys.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = telemetry,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Nájdené spoje (${res.journeys.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = telemetry,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun EmptySearchResultsCard(feedInfoText: String) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "Pre zvolený čas a dátum sa nenašlo žiadne spojenie.",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Skús posunúť čas na skoršiu hodinu (-1h), zrušiť filter VIA alebo skontroluj platnosť GVD ($feedInfoText).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationDepartureBoardSheet(
    stop: Stop,
    departures: List<StationDeparture>,
    onSelectDeparture: (StationDeparture) -> Unit,
    onOpenStationInfo: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isSlovakStop = remember(stop.id) { ZsrStationInfoParser.computeZsrStationId(stop.id) != null }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.DepartureBoard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tabuľa odchodov • ${stop.name}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Najbližších ${departures.size} vlakov • 100 % offline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onOpenStationInfo) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "Detail a vybavenie stanice ${stop.name}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (isSlovakStop) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    item {
                        FilledTonalButton(
                            onClick = { ZsrLiveBoardLauncher.openLiveBoard(context) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Živá tabuľa ŽSR (nástupištia)")
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = { ZsrLiveBoardLauncher.openLiveTrainMap(context) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mapa vlakov")
                        }
                    }
                }
            }
            HorizontalDivider()
            if (departures.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Pre zvolený čas už zo stanice nejde žiadny ďalší vlak.")
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(departures) { dep ->
                        val trainText = dep.combinedTrainLabel ?: dep.trip.route.shortName.ifBlank { dep.trip.shortName }
                        val carrier = remember(dep.trip.route, trainText, dep.headsign) {
                            Carrier.detect(dep.trip.route, trainText, dep.headsign)
                        }
                        val bgColor = Color(carrier.brandBgArgb)
                        val fgColor = Color(carrier.brandFgArgb)
                        val borderStroke = carrier.brandBorderArgb?.let { BorderStroke(1.dp, Color(it)) }
                        val depTimeStr = formatGtfsTime(dep.departureSec)
                        val rowA11y = "Odchod $depTimeStr, vlak $trainText (${carrier.shortLabel}) smer ${dep.headsign}" +
                            (dep.continuationNote?.let { ", $it" } ?: "")
                        ListItem(
                            leadingContent = {
                                Text(
                                    text = depTimeStr,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            },
                            headlineContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = bgColor,
                                        contentColor = fgColor,
                                        border = borderStroke
                                    ) {
                                        Text(
                                            text = trainText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(dep.headsign, fontWeight = FontWeight.SemiBold)
                                }
                            },
                            supportingContent = {
                                val extra = listOfNotNull(
                                    dep.trip.route.longName.takeIf { it.isNotBlank() },
                                    dep.continuationNote,
                                    dep.trip.route.agencyName
                                ).joinToString(" • ")
                                if (extra.isNotBlank()) Text(extra)
                            },
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {
                                    contentDescription = rowA11y
                                }
                                .clickable(role = Role.Button) { onSelectDeparture(dep) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun CmeliakLoadingVisual(modifier: Modifier = Modifier) {
    val reducedMotion = rememberReducedMotionEnabled()
    val trackPhase: Float
    val bob: Float
    if (reducedMotion) {
        trackPhase = 0.25f
        bob = 0f
    } else {
        val transition = rememberInfiniteTransition(label = "cmeliak_loading")
        val animatedPhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "track_phase"
        )
        val animatedBob by transition.animateFloat(
            initialValue = -1.2f,
            targetValue = 1.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 350, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "loco_bob"
        )
        trackPhase = animatedPhase
        bob = animatedBob
    }

    val bodyColor = MaterialTheme.colorScheme.primary
    val cabColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
    val windowColor = MaterialTheme.colorScheme.surface
    val stripeColor = Color(0xFFFFB703)
    val railColor = MaterialTheme.colorScheme.outlineVariant
    val wheelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val smokeColor = MaterialTheme.colorScheme.onSurfaceVariant

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val railY = h * 0.84f

        // Continuous rail track
        drawLine(
            color = railColor,
            start = Offset(w * 0.04f, railY),
            end = Offset(w * 0.96f, railY),
            strokeWidth = 2.5.dp.toPx()
        )

        // Smoothly scrolling railway sleepers (moving left-to-right opposite to loco travel left, or right-to-left for travel right)
        val sleeperSpacing = 18.dp.toPx()
        val shift = trackPhase * sleeperSpacing
        var sx = w * 0.06f + shift
        while (sx < w * 0.94f) {
            drawLine(
                color = railColor.copy(alpha = 0.7f),
                start = Offset(sx, railY + 2.dp.toPx()),
                end = Offset(sx - 4.dp.toPx(), railY + 7.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
            sx += sleeperSpacing
        }

        // Subtle rising exhaust puffs drifting back from exhaust stack
        val locoLeft = w * 0.20f
        val locoW = w * 0.60f
        val baseY = railY - 6.dp.toPx() + bob.dp.toPx()
        val stackX = locoLeft + locoW * 0.28f
        val stackTopY = baseY - 34.dp.toPx()

        for (i in 0..2) {
            val p = (trackPhase + i / 3f) % 1f
            val puffX = stackX + p * 38.dp.toPx()
            val puffY = stackTopY - p * 18.dp.toPx()
            val puffR = (3.5f + p * 6.5f).dp.toPx()
            val puffAlpha = ((1f - p) * 0.32f).coerceIn(0f, 1f)
            drawCircle(
                color = smokeColor.copy(alpha = puffAlpha),
                radius = puffR,
                center = Offset(puffX, puffY)
            )
        }

        // Underframe / chassis
        drawRoundRect(
            color = wheelColor,
            topLeft = Offset(locoLeft - 3.dp.toPx(), baseY - 7.dp.toPx()),
            size = Size(locoW + 6.dp.toPx(), 6.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx())
        )

        // Long front hood (left)
        drawRoundRect(
            color = bodyColor,
            topLeft = Offset(locoLeft + 2.dp.toPx(), baseY - 26.dp.toPx()),
            size = Size(locoW * 0.54f, 20.dp.toPx()),
            cornerRadius = CornerRadius(3.dp.toPx())
        )
        // Exhaust stack
        drawRoundRect(
            color = wheelColor,
            topLeft = Offset(stackX - 3.dp.toPx(), baseY - 31.dp.toPx()),
            size = Size(6.dp.toPx(), 6.dp.toPx()),
            cornerRadius = CornerRadius(1.5.dp.toPx())
        )

        // Tall offset driver's cab (right-center)
        val cabX = locoLeft + locoW * 0.56f
        val cabW = locoW * 0.25f
        drawRoundRect(
            color = cabColor,
            topLeft = Offset(cabX, baseY - 37.dp.toPx()),
            size = Size(cabW, 31.dp.toPx()),
            cornerRadius = CornerRadius(3.dp.toPx())
        )
        // Cab windows
        val winW = cabW * 0.34f
        drawRoundRect(
            color = windowColor,
            topLeft = Offset(cabX + cabW * 0.12f, baseY - 32.dp.toPx()),
            size = Size(winW, 8.dp.toPx()),
            cornerRadius = CornerRadius(1.5.dp.toPx())
        )
        drawRoundRect(
            color = windowColor,
            topLeft = Offset(cabX + cabW * 0.54f, baseY - 32.dp.toPx()),
            size = Size(winW, 8.dp.toPx()),
            cornerRadius = CornerRadius(1.5.dp.toPx())
        )

        // Short rear hood (far right)
        drawRoundRect(
            color = bodyColor,
            topLeft = Offset(cabX + cabW, baseY - 24.dp.toPx()),
            size = Size(locoW * 0.17f, 18.dp.toPx()),
            cornerRadius = CornerRadius(3.dp.toPx())
        )

        // Signature golden Čmeliak safety band across full body
        drawRect(
            color = stripeColor,
            topLeft = Offset(locoLeft + 2.dp.toPx(), baseY - 13.dp.toPx()),
            size = Size(locoW - 4.dp.toPx(), 4.dp.toPx())
        )

        // Co'Co' 6 wheels (3+3 bogies)
        val wheelR = 4.2.dp.toPx()
        val wheelY = railY - wheelR
        val bogie1Start = locoLeft + locoW * 0.14f
        val bogie2Start = locoLeft + locoW * 0.64f
        val axleGap = 10.5.dp.toPx()
        for (k in 0..2) {
            drawCircle(wheelColor, wheelR, Offset(bogie1Start + k * axleGap, wheelY))
            drawCircle(windowColor, wheelR * 0.4f, Offset(bogie1Start + k * axleGap, wheelY))
            drawCircle(wheelColor, wheelR, Offset(bogie2Start + k * axleGap, wheelY))
            drawCircle(windowColor, wheelR * 0.4f, Offset(bogie2Start + k * axleGap, wheelY))
        }
    }
}

@Composable
private fun StopSelectorRow(
    label: String,
    stopName: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
    onOpenInfo: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: $stopName. Ťuknutím vyberieš stanicu."
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stopName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (onClear != null) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Zrušiť stanicu $label",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else if (onOpenInfo != null) {
            IconButton(
                onClick = onOpenInfo,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = "Detail stanice $stopName",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyCard(
    journey: Journey,
    discountProfile: ZsskDiscountProfile,
    disruptions: List<TrainDisruption>,
    onPinToNowBar: () -> Unit,
    onOpenItinerary: () -> Unit,
    onBuyInWebShop: () -> Unit,
    onSearchReturn: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val largeFont = isLargeFontScale()
    val matchedDisruptions = remember(journey, disruptions) {
        DisruptionMatcher.matchForJourney(journey, disruptions)
    }
    val tariff = remember(journey, discountProfile) {
        ZsskTariffCalculator.estimateForJourney(journey, discountProfile)
    }
    val durH = journey.durationMinutes / 60
    val durM = journey.durationMinutes % 60
    val durStr = if (durH > 0) "${durH}h ${durM}m" else "${durM} min"
    val depStr = formatGtfsTime(journey.depSec)
    val arrStr = formatGtfsTime(journey.arrSec)
    val trainSummaryA11y = remember(journey) {
        journey.legs.filterIsInstance<JourneyLeg.TrainLeg>().joinToString(", ") { it.trainLabel }
    }
    val transfersA11y = when (journey.transfersCount) {
        0 -> "priamy spoj"
        1 -> "1 prestup"
        else -> "${journey.transfersCount} prestupy"
    }
    val cardA11ySummary = buildString {
        append("Odchod $depStr z ${journey.origin.name}, príchod $arrStr do ${journey.destination.name}, ")
        append("trvanie $durStr, $transfersA11y, ")
        if (trainSummaryA11y.isNotBlank()) append("vlaky $trainSummaryA11y, ")
        append(tariff.formatAccessibleDescription())
        if (journey.isWheelchairAccessible) append(", bezbariérový spoj")
        if (matchedDisruptions.isNotEmpty()) append(". Pozor, hlásená mimoriadnosť na trati")
    }

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.padding(if (isOneUi) 16.dp else 14.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription = cardA11ySummary
                        stateDescription = if (expanded) "Rozbalené" else "Zbalené"
                    }
            ) {
                if (largeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "$depStr → $arrStr",
                            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = if (journey.transfersCount == 0) "$durStr • priamy" else "$durStr • ${journey.transfersCount}× prestup",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$depStr → $arrStr",
                            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = if (journey.transfersCount == 0) "$durStr • priamy" else "$durStr • ${journey.transfersCount}× prestup",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Train badges + ZSSK Tariff/km estimate wrapping cleanly onto 2+ rows without squashing
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    journey.legs.forEachIndexed { idx, leg ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (idx > 0) {
                                Text(
                                    "›",
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            when (leg) {
                                is JourneyLeg.TrainLeg -> TrainBadge(leg)
                                is JourneyLeg.WalkLeg -> {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.DirectionsWalk,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                " ${leg.distanceMeters}m",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
                    ) {
                        Text(
                            text = tariff.formatChipText(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    if (journey.isWheelchairAccessible) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Accessible,
                                contentDescription = "Bezbariérový spoj",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                                    .size(15.dp)
                            )
                        }
                    }
                }
            }

            if (matchedDisruptions.isNotEmpty()) {
                val primaryAlert = matchedDisruptions.first()
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(
                            text = primaryAlert.shortBadge(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (expanded) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = primaryAlert.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))

                    journey.legs.forEachIndexed { idx, leg ->
                        if (idx > 0) {
                            val prevArr = journey.legs[idx - 1].arrSec
                            val waitMin = ((leg.depSec - prevArr) / 60).coerceAtLeast(0)
                            if (waitMin > 0 && leg is JourneyLeg.TrainLeg) {
                                Text(
                                    text = "⏱ Čakanie na prestup: $waitMin min v stanici ${leg.fromStop.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                )
                            }
                        }

                        when (leg) {
                            is JourneyLeg.TrainLeg -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TrainBadge(leg)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = buildString {
                                            if (leg.trip.route.longName.isNotBlank()) append("${leg.trip.route.longName} • ")
                                            append("smer ${leg.trip.headsign.ifBlank { leg.toStop.name }} (${leg.trip.route.agencyName})")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${formatGtfsTime(leg.depSec)}  ${leg.fromStop.name}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                // Intermediate stops (excluding final destination which is printed prominently below)
                                val mids = leg.intermediateStops.dropLast(1)
                                if (mids.isNotEmpty()) {
                                    Column(modifier = Modifier.padding(start = 12.dp, top = 2.dp, bottom = 2.dp)) {
                                        mids.forEach { mid ->
                                            Text(
                                                text = "• ${formatGtfsTime(mid.departureSec)} ${mid.stop.name}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${formatGtfsTime(leg.arrSec)}  ${leg.toStop.name}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            is JourneyLeg.WalkLeg -> {
                                Text(
                                    text = "🚶 Peší presun ${leg.fromStop.name} → ${leg.toStop.name} (${leg.distanceMeters} m)",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    val context = LocalContext.current
                    val trainCarriers = remember(journey) {
                        journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
                            .map { Carrier.detect(it.trip.route, it.trainLabel, it.trip.headsign) }
                            .distinct()
                    }
                    val hasZssk = trainCarriers.contains(Carrier.ZSSK)
                    val externalCarriers = trainCarriers.filter { !it.usesBuiltInWebShop }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedIconButton(onClick = onPinToNowBar) {
                            Icon(
                                Icons.Default.NotificationsActive,
                                contentDescription = "Pripnúť spoj do Now Bar",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        OutlinedButton(
                            onClick = onSearchReturn,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Spiatočné", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onOpenItinerary,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Rozpis", maxLines = 1, softWrap = false)
                        }
                        if (hasZssk) {
                            Button(
                                onClick = onBuyInWebShop,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.ShoppingCart, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kúpiť", maxLines = 1, softWrap = false)
                            }
                        } else if (externalCarriers.isNotEmpty()) {
                            val primaryCarrier = externalCarriers.first()
                            Button(
                                onClick = { CarrierLauncher.openCarrier(context, primaryCarrier) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(primaryCarrier.shortLabel, maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    if (hasZssk && externalCarriers.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            externalCarriers.forEach { ext ->
                                FilledTonalButton(
                                    onClick = { CarrierLauncher.openCarrier(context, ext) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(ext.shortLabel, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isOneUi) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable { expanded = !expanded },
            content = cardContent
        )
    } else {
        OutlinedCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            content = cardContent
        )
    }
}

@Composable
private fun TrainBadge(leg: JourneyLeg.TrainLeg) {
    val carrier = remember(leg.trip.route, leg.trainLabel, leg.trip.headsign) {
        Carrier.detect(leg.trip.route, leg.trainLabel, leg.trip.headsign)
    }
    val bgColor = Color(carrier.brandBgArgb)
    val fgColor = Color(carrier.brandFgArgb)
    val borderStroke = carrier.brandBorderArgb?.let { BorderStroke(1.dp, Color(it)) }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor,
        contentColor = fgColor,
        border = borderStroke
    ) {
        Text(
            text = leg.trainLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopPickerSheet(
    title: String,
    searchStops: (String) -> List<Stop>,
    onPickNearestStop: () -> Unit = {},
    onSelect: (Stop) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val results = remember(query) { searchStops(query) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 16.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Zadaj názov stanice (aj bez dĺžňov a mäkčeňov)…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            AssistChip(
                onClick = onPickNearestStop,
                leadingIcon = {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                label = { Text("Použiť najbližšiu stanicu (GPS)") }
            )
            Spacer(Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { stop ->
                    ListItem(
                        headlineContent = { Text(stop.name, fontWeight = FontWeight.Medium) },
                        supportingContent = { Text("UIC ${stop.id}") },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        },
                        modifier = Modifier.clickable { onSelect(stop) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ReturnResultsDirectionTabs(
    outboundCount: Int,
    returnCount: Int,
    viewingReturn: Boolean,
    onSelectReturn: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = !viewingReturn,
            onClick = { onSelectReturn(false) },
            label = { Text("Cesta tam ($outboundCount)") },
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = viewingReturn,
            onClick = { onSelectReturn(true) },
            label = { Text("Spiatočná cesta ($returnCount)") },
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AdvancedSearchOptionsSheet(
    filters: SearchFilterOptions,
    returnTripEnabled: Boolean,
    onUpdateFilters: ((SearchFilterOptions) -> SearchFilterOptions) -> Unit,
    onToggleReturnTrip: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Rozšírené možnosti vyhľadávania",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // Return trip & transfer section
            Text(
                "Prestupy a trasa",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = "Spiatočná cesta",
                subtitle = "Vyhľadať zároveň aj spoje naspäť",
                checked = returnTripEnabled,
                onCheckedChange = onToggleReturnTrip
            )
            SwitchSettingRow(
                title = "Iba priame spojenie",
                checked = filters.effectiveDirectOnly,
                onCheckedChange = { direct ->
                    onUpdateFilters {
                        it.copy(
                            directOnly = direct,
                            maxTransfers = if (direct) 0 else it.maxTransfers.coerceAtLeast(1)
                        )
                    }
                }
            )
            Text("Maximálny počet prestupov", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                (0..4).forEach { count ->
                    FilterChip(
                        selected = filters.effectiveMaxTransfers == count,
                        onClick = {
                            onUpdateFilters {
                                it.copy(
                                    maxTransfers = count,
                                    directOnly = count == 0
                                )
                            }
                        },
                        label = { Text("$count") }
                    )
                }
            }

            Text(
                "Čas na prestup: od ${filters.minTransferMinutes} min do ${
                    if (filters.maxTransferMinutes >= 60) "${filters.maxTransferMinutes / 60} hod" else "${filters.maxTransferMinutes} min"
                }",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text("Minimálne čakanie", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SearchFilterOptions.MIN_TRANSFER_PRESETS.forEach { mins ->
                    FilterChip(
                        selected = filters.minTransferMinutes == mins,
                        onClick = {
                            onUpdateFilters {
                                it.copy(
                                    minTransferMinutes = mins,
                                    maxTransferMinutes = it.maxTransferMinutes.coerceAtLeast(mins)
                                )
                            }
                        },
                        label = { Text("$mins min") }
                    )
                }
            }
            Text("Maximálne čakanie", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SearchFilterOptions.MAX_TRANSFER_PRESETS.forEach { mins ->
                    val label = if (mins >= 60) "${mins / 60} hod" else "$mins min"
                    FilterChip(
                        selected = filters.maxTransferMinutes == mins,
                        onClick = {
                            onUpdateFilters {
                                it.copy(
                                    maxTransferMinutes = mins,
                                    minTransferMinutes = it.minTransferMinutes.coerceAtMost(mins)
                                )
                            }
                        },
                        label = { Text(label) }
                    )
                }
            }
            SwitchSettingRow(
                title = "Len z uvedených staníc",
                subtitle = "Nepoužiť peší prechod pri štarte ani v cieli",
                checked = filters.exactStopsOnly,
                onCheckedChange = { exact -> onUpdateFilters { it.copy(exactStopsOnly = exact) } }
            )

            HorizontalDivider()

            // Walking transfer section (200 m .. 1400 m in 200 m increments)
            Text(
                "Peší prechod",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = "Povoliť peší prechod",
                subtitle = "Medzi blízkymi stanicami (napr. Zvolen os.st. ↔ Zvolen mesto)",
                checked = filters.allowWalkTransfers,
                onCheckedChange = { allow -> onUpdateFilters { it.copy(allowWalkTransfers = allow) } }
            )
            if (filters.allowWalkTransfers) {
                Text(
                    "Max. pešia vzdialenosť: ${filters.maxWalkMeters} m",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Slider(
                    value = filters.maxWalkMeters.coerceIn(200, 1400).toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 200f).roundToInt() * 200).coerceIn(200, 1400)
                        onUpdateFilters { it.copy(maxWalkMeters = snapped) }
                    },
                    valueRange = 200f..1400f,
                    steps = 5
                )
            }

            HorizontalDivider()

            // Accessibility section
            Text(
                "Služby vo vlaku",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = "Preprava osôb na vozíku",
                subtitle = "Len bezbariérové spoje podľa dát ŽSR",
                checked = filters.wheelchairOnly,
                onCheckedChange = { wc -> onUpdateFilters { it.copy(wheelchairOnly = wc) } }
            )

            HorizontalDivider()

            // Train types section
            val allSelected = filters.allowedCategories.size == TrainCategory.entries.size
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Typy spojov",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(
                    onClick = {
                        onUpdateFilters {
                            it.copy(
                                allowedCategories = if (allSelected) emptySet() else TrainCategory.entries.toSet()
                            )
                        }
                    }
                ) {
                    Text(if (allSelected) "Zrušiť výber" else "Označiť všetko")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrainCategory.entries.forEach { cat ->
                    val checked = cat in filters.allowedCategories
                    FilterChip(
                        selected = checked,
                        onClick = {
                            onUpdateFilters {
                                val next = if (checked) it.allowedCategories - cat else it.allowedCategories + cat
                                it.copy(allowedCategories = next)
                            }
                        },
                        leadingIcon = if (checked) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        label = { Text("${cat.titleSk} (${cat.codeLabel})") }
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Obnoviť predvolené", maxLines = 1)
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Hotovo")
                }
            }
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
