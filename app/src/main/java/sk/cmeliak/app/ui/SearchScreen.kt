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
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.DisruptionMatcher
import sk.cmeliak.app.trip.LiveTripTimeline
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiDialogWindowBlur
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillBar
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillItem
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.OneUiSwitch
import sk.cmeliak.app.ui.theme.OneUiThickPillSlider
import sk.cmeliak.app.ui.theme.oneUiRecoilScale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
    searchStops: (String) -> List<Stop>,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    listState: LazyListState = rememberLazyListState()
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val haptic = LocalHapticFeedback.current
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
    LaunchedEffect(uiState.canAdjustNowBarDelay) {
        if (!uiState.canAdjustNowBarDelay) showCustomDelayDialog = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        if (uiState.isLoadingGtfs) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CmeliakLoadingVisual(
                        modifier = Modifier
                            .width(248.dp)
                            .height(116.dp)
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
                val searchCardContent: @Composable ColumnScope.() -> Unit = {
                    Column(modifier = Modifier.padding(if (isOneUi) 16.dp else 14.dp)) {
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
                                    if (isOneUi) {
                                        OneUiInsetDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    } else {
                                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    }
                                    StopSelectorRow(
                                        label = "Cez (VIA)",
                                        stopName = uiState.viaStop.name,
                                        icon = Icons.AutoMirrored.Filled.AltRoute,
                                        iconTint = MaterialTheme.colorScheme.secondary,
                                        onClick = { pickTarget = StopPickTarget.VIA },
                                        onClear = { onSelectViaStop(null) }
                                    )
                                }
                                if (isOneUi) {
                                    OneUiInsetDivider(modifier = Modifier.padding(vertical = 4.dp))
                                } else {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                }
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
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(if (isOneUi) 6.dp else 0.dp)
                            ) {
                                if (isOneUi) {
                                    val swapInteraction = remember { MutableInteractionSource() }
                                    val gpsInteraction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .oneUiRecoilScale(swapInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            .clickable(
                                                interactionSource = swapInteraction,
                                                indication = LocalIndication.current,
                                                role = Role.Button
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSwapStops()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.SwapVert,
                                            contentDescription = "Vymeniť stanice Odkiaľ a Kam",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .oneUiRecoilScale(gpsInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            .clickable(
                                                interactionSource = gpsInteraction,
                                                indication = LocalIndication.current,
                                                role = Role.Button
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onFindNearestStop()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.MyLocation,
                                            contentDescription = "Vybrať najbližšiu stanicu podľa GPS",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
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
                        }

                        Spacer(Modifier.height(10.dp))

                        // Single-row compact segmented Date & Time controls
                        val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d. M.", Locale.forLanguageTag("sk-SK")) }
                        val pillShape = CircleShape
                        val pillBg = MaterialTheme.colorScheme.surfaceContainerHigh
                        val pillBorder = if (isOneUi) null else BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                        val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isOneUi) 0.45f else 0.6f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = pillShape,
                                color = pillBg,
                                border = pillBorder,
                                modifier = Modifier
                                    .weight(1.12f)
                                    .height(38.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(32.dp)
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { onShiftDateDays(-1) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.ChevronLeft,
                                            contentDescription = "Predchádzajúci deň",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { pickingDateForReturn = false }
                                            .semantics {
                                                contentDescription = "Zvolený dátum ${uiState.selectedDate.format(dateFmt)}. Ťuknutím otvoríš kalendár"
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = uiState.selectedDate.format(dateFmt),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(32.dp)
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { onShiftDateDays(1) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.ChevronRight,
                                            contentDescription = "Nasledujúci deň",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = pillShape,
                                color = pillBg,
                                border = pillBorder,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { onShiftTimeMinutes(-60) }
                                            .padding(horizontal = 8.dp)
                                            .semantics { contentDescription = "Posunúť čas o hodinu skôr" },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "-1h",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(18.dp)
                                            .background(dividerColor)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { pickingTimeForReturn = false }
                                            .semantics {
                                                contentDescription = "Zvolený čas ${formatGtfsTime(uiState.departureSec)}. Ťuknutím nastavíš presný čas"
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = formatGtfsTime(uiState.departureSec),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(18.dp)
                                            .background(dividerColor)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { onShiftTimeMinutes(60) }
                                            .padding(horizontal = 8.dp)
                                            .semantics { contentDescription = "Posunúť čas o hodinu neskôr" },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "+1h",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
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
                                if (isOneUi) {
                                    OneUiChipPill(
                                        label = uiState.returnDate.format(dateFmt),
                                        onClick = { pickingDateForReturn = true }
                                    )
                                    OneUiChipPill(
                                        selected = true,
                                        label = formatGtfsTime(uiState.returnDepartureSec),
                                        onClick = { pickingTimeForReturn = true }
                                    )
                                } else {
                                    AssistChip(
                                        onClick = { pickingDateForReturn = true },
                                        label = { Text(uiState.returnDate.format(dateFmt)) }
                                    )
                                    AssistChip(
                                        onClick = { pickingTimeForReturn = true },
                                        label = { Text(formatGtfsTime(uiState.returnDepartureSec), fontWeight = FontWeight.Bold) }
                                    )
                                }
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
                        if (isOneUi) {
                            OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                                OneUiOutlinedPillItem(
                                    selected = uiState.searchByArrival,
                                    onClick = onToggleSearchByArrival,
                                    label = if (uiState.searchByArrival) "Príchod do" else "Odchod od"
                                )
                                OneUiOutlinedPillItem(
                                    selected = uiState.viaStop != null,
                                    onClick = {
                                        if (uiState.viaStop != null) onSelectViaStop(null) else pickTarget = StopPickTarget.VIA
                                    },
                                    icon = Icons.AutoMirrored.Filled.AltRoute,
                                    label = uiState.viaStop?.let { "Cez: ${it.name}" } ?: "Cez"
                                )
                                OneUiOutlinedPillItem(
                                    selected = uiState.discountProfile != ZsskDiscountProfile.STANDARD,
                                    onClick = onCycleDiscountProfile,
                                    icon = Icons.Default.Euro,
                                    label = uiState.discountProfile.shortLabel
                                )
                                OneUiOutlinedPillItem(
                                    selected = activeAdvancedCount > 0,
                                    onClick = { showAdvancedSheet = true },
                                    icon = Icons.Default.Tune,
                                    label = if (activeAdvancedCount > 0) "Rozšírené ($activeAdvancedCount)" else "Rozšírené"
                                )
                                if (uiState.origin != null) {
                                    OneUiOutlinedPillItem(
                                        selected = false,
                                        onClick = { departureBoardStop = uiState.origin },
                                        icon = Icons.Default.DepartureBoard,
                                        label = "Tabuľa"
                                    )
                                }
                            }
                        } else {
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
                }
                if (isOneUi) {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                        content = { Column(content = searchCardContent) }
                    )
                } else {
                    ElevatedCard(modifier = Modifier.fillMaxWidth(), content = searchCardContent)
                }

                // Editable Favorite Routes
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(uiState.quickRoutes, key = { "${it.first.id}_${it.second.id}" }) { pair ->
                        val isCurrent = uiState.origin?.id == pair.first.id && uiState.destination?.id == pair.second.id
                        if (isOneUi) {
                            OneUiChipPill(
                                selected = isCurrent,
                                onClick = {
                                    if (editingFavorites) {
                                        onRemoveFavorite(pair)
                                    } else {
                                        onSelectOrigin(pair.first)
                                        onSelectDestination(pair.second)
                                    }
                                },
                                label = "${pair.first.name} → ${pair.second.name}",
                                trailingIcon = if (editingFavorites) Icons.Default.Close else null,
                                modifier = Modifier.semantics {
                                    contentDescription = if (editingFavorites) {
                                        "Odstrániť obľúbenú trasu z ${pair.first.name} do ${pair.second.name}"
                                    } else {
                                        "Obľúbená trasa z ${pair.first.name} do ${pair.second.name}"
                                    }
                                }
                            )
                        } else {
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
                    }
                    item {
                        val alreadySaved = uiState.origin != null && uiState.destination != null &&
                            uiState.quickRoutes.any { it.first.id == uiState.origin.id && it.second.id == uiState.destination.id }
                        if (!alreadySaved && uiState.origin != null && uiState.destination != null) {
                            if (isOneUi) {
                                OneUiChipPill(
                                    onClick = onAddCurrentToFavorites,
                                    leadingIcon = Icons.Default.StarBorder,
                                    label = "Uložiť trasu"
                                )
                            } else {
                                AssistChip(
                                    onClick = onAddCurrentToFavorites,
                                    leadingIcon = { Icon(Icons.Default.StarBorder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    label = { Text("Uložiť trasu") }
                                )
                            }
                        }
                    }
                    item {
                        if (isOneUi) {
                            OneUiChipPill(
                                selected = editingFavorites,
                                onClick = { editingFavorites = !editingFavorites },
                                leadingIcon = if (editingFavorites) Icons.Default.Check else Icons.Default.Edit,
                                label = if (editingFavorites) "Hotovo" else "Upraviť"
                            )
                        } else {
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
                }

                // Active Now Bar banner if pinned (with per-leg manual delay input & ±1/±5/±10 increments!)
                if (uiState.pinnedTripLabel != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                if (isOneUi) {
                                    OneUiPillButton(
                                        text = "Zrušiť",
                                        compact = true,
                                        outlined = true,
                                        onClick = onStopNowBar
                                    )
                                } else {
                                    TextButton(onClick = onStopNowBar) {
                                        Text("Zrušiť")
                                    }
                                }
                            }
                            if (uiState.canAdjustNowBarDelay) {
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
                                    if (isOneUi) {
                                        OneUiChipPill(
                                            selected = uiState.nowBarDelayMinutes > 0,
                                            onClick = { showCustomDelayDialog = true },
                                            leadingIcon = Icons.Default.Edit,
                                            label = if (uiState.nowBarDelayMinutes > 0) "+${uiState.nowBarDelayMinutes} min" else "Zadať min.",
                                            modifier = Modifier.semantics {
                                                contentDescription = "Ručne zadať presné meškanie v minútach. Aktuálne ${uiState.nowBarDelayMinutes} minút."
                                            }
                                        )
                                    } else {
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
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val canDec = uiState.nowBarDelayMinutes > 0
                                    if (isOneUi) {
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(-10) },
                                            enabled = canDec,
                                            label = "-10m",
                                            modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 10 minút" }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(-5) },
                                            enabled = canDec,
                                            label = "-5m",
                                            modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 5 minút" }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(-1) },
                                            enabled = canDec,
                                            label = "-1m",
                                            modifier = Modifier.semantics { contentDescription = "Znížiť meškanie o 1 minútu" }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(1) },
                                            label = "+1m",
                                            modifier = Modifier.semantics { contentDescription = "Pridať 1 minútu meškania" }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(5) },
                                            label = "+5m",
                                            modifier = Modifier.semantics { contentDescription = "Pridať 5 minút meškania" }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(10) },
                                            label = "+10m",
                                            modifier = Modifier.semantics { contentDescription = "Pridať 10 minút meškania" }
                                        )
                                        if (canDec) {
                                            OneUiChipPill(
                                                onClick = onResetNowBarDelay,
                                                label = "0m",
                                                modifier = Modifier.semantics { contentDescription = "Vynulovať meškanie" }
                                            )
                                        }
                                    } else {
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
                                }
                            }
                            uiState.missedConnectionAlert?.let { alert ->
                                Surface(
                                    shape = RoundedCornerShape(if (isOneUi) 18.dp else 10.dp),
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
                                        if (isOneUi) {
                                            OneUiPillButton(
                                                text = "Vybrať iný prípoj",
                                                icon = Icons.Default.Search,
                                                primary = true,
                                                compact = true,
                                                onClick = { onSearchAlternativeConnection(alert) }
                                            )
                                        } else {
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
        }

        val listContentPadding = PaddingValues(
            top = 12.dp + contentPadding.calculateTopPadding(),
            bottom = 12.dp + contentPadding.calculateBottomPadding()
        )

        if (isWide) {
            // Adaptive two-pane layout for tablets & unfolded foldables (>= 720dp)
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight(),
                    contentPadding = listContentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { searchControlsBlock() }
                }
                LazyColumn(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight(),
                    contentPadding = listContentPadding,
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
                            if (isOneUi) {
                                OneUiFocusBlock {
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
                            } else {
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
                                    isPinnedToNowBar = uiState.activeTripSnapshot?.matchesTripKey(journeyMatchKey(journey)) == true,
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
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = listContentPadding,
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
                                isPinnedToNowBar = uiState.activeTripSnapshot?.matchesTripKey(journeyMatchKey(journey)) == true,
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
            shape = if (isOneUi) RoundedCornerShape(26.dp) else AlertDialogDefaults.shape,
            title = { Text(if (isReturn) "Čas návratu" else "Čas cesty") },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isOneUi) {
                        if (!isReturn) {
                            OneUiPillButton(
                                text = "Teraz",
                                compact = true,
                                onClick = {
                                    onResetNow()
                                    pickingTimeForReturn = null
                                }
                            )
                        }
                        OneUiPillButton(
                            text = "Použiť",
                            primary = true,
                            compact = true,
                            onClick = {
                                if (isReturn) {
                                    onSelectReturnTimeMinutes(timeState.hour, timeState.minute)
                                } else {
                                    onSelectTimeMinutes(timeState.hour, timeState.minute)
                                }
                                pickingTimeForReturn = null
                            }
                        )
                    } else {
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
                }
            },
            dismissButton = {
                if (isOneUi) {
                    OneUiPillButton(
                        text = "Zrušiť",
                        outlined = true,
                        compact = true,
                        onClick = { pickingTimeForReturn = null }
                    )
                } else {
                    TextButton(onClick = { pickingTimeForReturn = null }) {
                        Text("Zrušiť")
                    }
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
            shape = if (isOneUi) RoundedCornerShape(26.dp) else AlertDialogDefaults.shape,
            title = { Text("Meškanie spoja$trainSuffix") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Zadaj presný počet minút (0–${LiveTripTimeline.MAX_DELAY_MINUTES}). Meškanie platí len pre aktuálny spoj a po príchode do cieľovej stanice sa automaticky vynuluje.",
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
                        shape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                if (isOneUi) {
                    OneUiPillButton(
                        text = "Nastaviť",
                        primary = true,
                        compact = true,
                        onClick = {
                            val parsed = draft.toIntOrNull()?.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES) ?: 0
                            onSetNowBarDelay(parsed)
                            showCustomDelayDialog = false
                        }
                    )
                } else {
                    Button(
                        onClick = {
                            val parsed = draft.toIntOrNull()?.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES) ?: 0
                            onSetNowBarDelay(parsed)
                            showCustomDelayDialog = false
                        }
                    ) {
                        Text("Nastaviť")
                    }
                }
            },
            dismissButton = {
                if (isOneUi) {
                    OneUiPillButton(
                        text = "Zrušiť",
                        outlined = true,
                        compact = true,
                        onClick = { showCustomDelayDialog = false }
                    )
                } else {
                    TextButton(onClick = { showCustomDelayDialog = false }) {
                        Text("Zrušiť")
                    }
                }
            }
        )
    }
}

@Composable
private fun SearchResultsHeaderRow(res: SearchResult, largeFont: Boolean) {
    val telemetry = String.format(
        Locale.forLanguageTag("sk-SK"),
        "%.2f ms • %,d úsekov • offline",
        res.searchTimeMs,
        res.scannedConnections
    )
    val telemetryChip: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = telemetry,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
    if (largeFont) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Nájdené spoje (${res.journeys.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            telemetryChip()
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
            telemetryChip()
        }
    }
}

@Composable
private fun EmptySearchResultsCard(feedInfoText: String) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    if (isOneUi) {
        OneUiFocusBlock {
            Text(
                "Pre zvolený čas a dátum sa nenašlo žiadne spojenie.",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                "Skús posunúť čas na skoršiu hodinu (-1h), zrušiť filter VIA alebo skontroluj platnosť GVD ($feedInfoText).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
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
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isSlovakStop = remember(stop.id) { ZsrStationInfoParser.computeZsrStationId(stop.id) != null }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (isOneUi) MaterialTheme.colorScheme.surfaceContainer else BottomSheetDefaults.ContainerColor,
        shape = if (isOneUi) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else BottomSheetDefaults.ExpandedShape
    ) {
        OneUiDialogWindowBlur(enabled = isOneUi)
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
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Živá tabuľa ŽSR",
                                icon = Icons.Default.Tv,
                                compact = true,
                                onClick = { ZsrLiveBoardLauncher.openLiveBoard(context) }
                            )
                        } else {
                            FilledTonalButton(
                                onClick = { ZsrLiveBoardLauncher.openLiveBoard(context) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Živá tabuľa ŽSR (nástupištia)")
                            }
                        }
                    }
                    item {
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Mapa vlakov",
                                icon = Icons.Default.Map,
                                outlined = true,
                                compact = true,
                                onClick = { ZsrLiveBoardLauncher.openLiveTrainMap(context) }
                            )
                        } else {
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
            }
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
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
                            colors = ListItemDefaults.colors(
                                containerColor = if (isOneUi) Color.Transparent else ListItemDefaults.colors().containerColor
                            ),
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {
                                    contentDescription = rowA11y
                                }
                                .clickable(role = Role.Button) { onSelectDeparture(dep) }
                        )
                        if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
                    }
                }
            }
        }
    }
}

internal data class CmeliakLoadingPalette(
    val hoodMain: Color,
    val cabMain: Color,
    val hoodHighlight: Color,
    val hoodShadow: Color,
    val hoodDeep: Color,
    val grilleSlat: Color,
    val stripe: Color,
    val frameMain: Color,
    val handrail: Color,
    val frameHighlight: Color,
    val numberPlate: Color,
    val batteryBox: Color,
    val bogieFrame: Color,
    val wheelRim: Color,
    val wheelHub: Color,
    val bufferSteel: Color,
    val airHorn: Color,
    val windowGlass: Color,
    val windowGlare: Color,
    val headlight: Color,
    val railSteel: Color
)

internal fun resolveCmeliakLoadingPalette(scheme: ColorScheme): CmeliakLoadingPalette {
    val isDark = scheme.background.luminance() < 0.5f
    val hoodMain = if (isDark) lerp(scheme.primary, scheme.primaryContainer, 0.35f) else scheme.primary
    val cabMain = lerp(hoodMain, Color.White, 0.12f)
    val hoodHighlight = lerp(hoodMain, Color.White, 0.22f)
    val hoodShadow = lerp(hoodMain, Color.Black, 0.24f)
    val hoodDeep = lerp(hoodMain, Color.Black, 0.38f)
    val grilleSlat = lerp(hoodDeep, Color.White, 0.22f)

    val stripe = if (isDark) {
        lerp(scheme.onPrimaryContainer, Color(0xFFFFFDF7), 0.35f)
    } else {
        lerp(scheme.primaryContainer, Color(0xFFFFFDF7), 0.55f)
    }

    val frameMain = if (isDark) lerp(scheme.tertiary, scheme.tertiaryContainer, 0.22f) else scheme.tertiary
    val handrail = lerp(frameMain, Color.White, if (isDark) 0.14f else 0.08f)
    val frameHighlight = lerp(frameMain, Color.White, 0.24f)

    return CmeliakLoadingPalette(
        hoodMain = hoodMain,
        cabMain = cabMain,
        hoodHighlight = hoodHighlight,
        hoodShadow = hoodShadow,
        hoodDeep = hoodDeep,
        grilleSlat = grilleSlat,
        stripe = stripe,
        frameMain = frameMain,
        handrail = handrail,
        frameHighlight = frameHighlight,
        numberPlate = frameMain,
        batteryBox = Color(0xFF22292E),
        bogieFrame = Color(0xFF2E353B),
        wheelRim = Color(0xFFB0B9C2),
        wheelHub = Color(0xFF1C2226),
        bufferSteel = Color(0xFF8D99AE),
        airHorn = Color(0xFFCBD4DC),
        windowGlass = Color(0xFF122128),
        windowGlare = Color(0xFF5B8A9C),
        headlight = Color(0xFFFFF5C0),
        railSteel = Color(0xFF6B7680)
    )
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
            initialValue = -0.9f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 350, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "loco_bob"
        )
        trackPhase = animatedPhase
        bob = animatedBob
    }

    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { resolveCmeliakLoadingPalette(scheme) }
    val smokeColor = scheme.onSurfaceVariant

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // Reference vector spans x in [23.8..85.2] (w=61.4) and y in [34.0..68.6] (h=34.6)
        val u = min(w * 0.84f / 61.4f, h * 0.66f / 34.6f)
        val originX = (w - 61.4f * u) * 0.5f - 23.8f * u
        val railY = h * 0.84f
        val baseOriginY = railY - 68.6f * u
        val bodyDy = bob.dp.toPx()

        fun vx(x: Float): Float = originX + x * u
        fun vy(y: Float, dy: Float = 0f): Float = baseOriginY + y * u + dy

        // Steel rail line & right-to-left scrolling sleepers (locomotive drives forward right)
        drawRect(
            color = palette.railSteel,
            topLeft = Offset(w * 0.04f, railY),
            size = Size(w * 0.92f, 1.4f * u)
        )
        val sleeperSpacing = 18.dp.toPx()
        val sleeperShift = (1f - trackPhase) * sleeperSpacing
        var sx = w * 0.06f + sleeperShift
        while (sx < w * 0.94f) {
            drawLine(
                color = palette.railSteel.copy(alpha = 0.68f),
                start = Offset(sx, railY + 1.6f * u),
                end = Offset(sx - 3.5f.dp.toPx(), railY + 5.5f.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
            sx += sleeperSpacing
        }

        // Subtle rising exhaust puffs drifting backward from exhaust stack
        val stackTipX = vx(55.2f)
        val stackTipY = vy(36.0f, bodyDy)
        for (i in 0..2) {
            val p = (trackPhase + i / 3f) % 1f
            val puffX = stackTipX - p * 18f * u
            val puffY = stackTipY - p * 9f * u
            val puffR = (1.6f + p * 2.8f) * u
            val puffAlpha = ((1f - p) * 0.30f).coerceIn(0f, 1f)
            drawCircle(
                color = smokeColor.copy(alpha = puffAlpha),
                radius = puffR,
                center = Offset(puffX, puffY)
            )
        }

        // Sprung undercarriage (twin 3-axle Co'Co' bogies + central battery box)
        drawRect(
            color = palette.batteryBox,
            topLeft = Offset(vx(49.5f), vy(61.6f, bodyDy)),
            size = Size(9.0f * u, 4.0f * u)
        )
        drawRect(
            color = palette.bogieFrame,
            topLeft = Offset(vx(30.0f), vy(62.4f, bodyDy)),
            size = Size(15.2f * u, 3.3f * u)
        )
        drawRect(
            color = palette.bogieFrame,
            topLeft = Offset(vx(62.8f), vy(62.4f, bodyDy)),
            size = Size(15.2f * u, 3.3f * u)
        )

        // Short left hood with overhanging brow
        val shortHoodPath = Path().apply {
            moveTo(vx(28.5f), vy(41.5f, bodyDy))
            lineTo(vx(27.5f), vy(39.5f, bodyDy))
            lineTo(vx(39.5f), vy(39.5f, bodyDy))
            lineTo(vx(39.5f), vy(58.0f, bodyDy))
            lineTo(vx(28.5f), vy(58.0f, bodyDy))
            close()
        }
        drawPath(shortHoodPath, palette.hoodMain)
        drawRect(
            color = palette.hoodHighlight,
            topLeft = Offset(vx(27.5f), vy(39.5f, bodyDy)),
            size = Size(12.0f * u, 1.3f * u)
        )
        drawRect(
            color = palette.hoodShadow,
            topLeft = Offset(vx(31.0f), vy(42.5f, bodyDy)),
            size = Size(5.2f * u, 11.5f * u)
        )

        // Tall offset driver's cab
        drawRect(
            color = palette.cabMain,
            topLeft = Offset(vx(39.5f), vy(36.2f, bodyDy)),
            size = Size(12.0f * u, 21.8f * u)
        )
        drawRect(
            color = palette.hoodHighlight,
            topLeft = Offset(vx(39.2f), vy(35.4f, bodyDy)),
            size = Size(12.6f * u, 1.2f * u)
        )
        drawRect(
            color = palette.airHorn,
            topLeft = Offset(vx(49.0f), vy(34.0f, bodyDy)),
            size = Size(2.8f * u, 1.2f * u)
        )
        // Authentic 3 cab side windows + subtle diagonal glare
        val windowXs = floatArrayOf(40.8f, 44.3f, 47.8f)
        for (wx in windowXs) {
            drawRect(
                color = palette.windowGlass,
                topLeft = Offset(vx(wx), vy(38.6f, bodyDy)),
                size = Size(2.9f * u, 5.8f * u)
            )
            drawLine(
                color = palette.windowGlare.copy(alpha = 0.55f),
                start = Offset(vx(wx + 0.5f), vy(43.2f, bodyDy)),
                end = Offset(vx(wx + 2.3f), vy(39.6f, bodyDy)),
                strokeWidth = 0.65f * u
            )
        }
        // Dynamic number plate under cab windows
        drawRect(
            color = palette.numberPlate,
            topLeft = Offset(vx(43.0f), vy(46.4f, bodyDy)),
            size = Size(5.0f * u, 1.7f * u)
        )

        // Exhaust stack + long right engine hood with raised cooling fan housing
        drawRect(
            color = palette.batteryBox,
            topLeft = Offset(vx(54.0f), vy(36.2f, bodyDy)),
            size = Size(2.4f * u, 1.8f * u)
        )
        val longHoodPath = Path().apply {
            moveTo(vx(51.5f), vy(38.6f, bodyDy))
            lineTo(vx(80.6f), vy(38.6f, bodyDy))
            lineTo(vx(79.8f), vy(41.2f, bodyDy))
            lineTo(vx(80.0f), vy(41.2f, bodyDy))
            lineTo(vx(80.0f), vy(58.0f, bodyDy))
            lineTo(vx(51.5f), vy(58.0f, bodyDy))
            close()
        }
        drawPath(longHoodPath, palette.hoodMain)
        drawRect(
            color = palette.hoodShadow,
            topLeft = Offset(vx(68.2f), vy(36.4f, bodyDy)),
            size = Size(9.4f * u, 2.2f * u)
        )
        drawRect(
            color = palette.hoodShadow,
            topLeft = Offset(vx(52.5f), vy(37.8f, bodyDy)),
            size = Size(15.2f * u, 0.9f * u)
        )
        // Hood service door + radiator grille with horizontal slats
        drawRect(
            color = palette.hoodDeep,
            topLeft = Offset(vx(57.6f), vy(41.6f, bodyDy)),
            size = Size(4.2f * u, 4.6f * u)
        )
        drawRect(
            color = palette.hoodDeep,
            topLeft = Offset(vx(68.4f), vy(41.2f, bodyDy)),
            size = Size(8.6f * u, 8.2f * u)
        )
        val slatYs = floatArrayOf(42.3f, 44.0f, 45.7f, 47.4f)
        for (sy in slatYs) {
            drawRect(
                color = palette.grilleSlat,
                topLeft = Offset(vx(68.8f), vy(sy, bodyDy)),
                size = Size(7.8f * u, 0.8f * u)
            )
        }

        // Signature horizontal striping across body (dynamically themed)
        drawRect(
            color = palette.stripe,
            topLeft = Offset(vx(28.5f), vy(48.6f, bodyDy)),
            size = Size(11.0f * u, 1.2f * u)
        )
        drawRect(
            color = palette.stripe,
            topLeft = Offset(vx(51.5f), vy(48.6f, bodyDy)),
            size = Size(28.5f * u, 1.2f * u)
        )
        drawRect(
            color = palette.stripe,
            topLeft = Offset(vx(28.5f), vy(50.8f, bodyDy)),
            size = Size(51.5f * u, 2.6f * u)
        )
        drawRect(
            color = palette.stripe,
            topLeft = Offset(vx(28.5f), vy(54.3f, bodyDy)),
            size = Size(51.5f * u, 1.1f * u)
        )

        // Warm front right & rear left headlights
        drawRect(
            color = palette.headlight,
            topLeft = Offset(vx(79.6f), vy(39.5f, bodyDy)),
            size = Size(1.5f * u, 2.2f * u)
        )
        drawRect(
            color = palette.headlight,
            topLeft = Offset(vx(27.3f), vy(40.0f, bodyDy)),
            size = Size(1.4f * u, 2.2f * u)
        )

        // Walkway handrails (dynamically themed)
        val railStroke = Stroke(
            width = 1.0f * u,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val handrailPath = Path().apply {
            moveTo(vx(27.0f), vy(58.0f, bodyDy))
            lineTo(vx(27.0f), vy(54.2f, bodyDy))
            lineTo(vx(39.2f), vy(54.2f, bodyDy))
            lineTo(vx(39.2f), vy(58.0f, bodyDy))
            moveTo(vx(33.0f), vy(54.2f, bodyDy))
            lineTo(vx(33.0f), vy(58.0f, bodyDy))

            moveTo(vx(51.8f), vy(58.0f, bodyDy))
            lineTo(vx(51.8f), vy(54.2f, bodyDy))
            lineTo(vx(81.6f), vy(54.2f, bodyDy))
            lineTo(vx(81.6f), vy(58.0f, bodyDy))
            moveTo(vx(58.0f), vy(54.2f, bodyDy))
            lineTo(vx(58.0f), vy(58.0f, bodyDy))
            moveTo(vx(66.0f), vy(54.2f, bodyDy))
            lineTo(vx(66.0f), vy(58.0f, bodyDy))
            moveTo(vx(74.0f), vy(54.2f, bodyDy))
            lineTo(vx(74.0f), vy(58.0f, bodyDy))
        }
        drawPath(handrailPath, palette.handrail, style = railStroke)

        // Full-length main frame + top bevel highlight + steel buffers
        drawRect(
            color = palette.frameMain,
            topLeft = Offset(vx(26.5f), vy(58.0f, bodyDy)),
            size = Size(56.0f * u, 3.6f * u)
        )
        drawRect(
            color = palette.frameHighlight,
            topLeft = Offset(vx(26.5f), vy(57.7f, bodyDy)),
            size = Size(56.0f * u, 0.7f * u)
        )
        drawRect(
            color = palette.bufferSteel,
            topLeft = Offset(vx(23.8f), vy(59.0f, bodyDy)),
            size = Size(2.7f * u, 2.2f * u)
        )
        drawRect(
            color = palette.bufferSteel,
            topLeft = Offset(vx(82.5f), vy(59.0f, bodyDy)),
            size = Size(2.7f * u, 2.2f * u)
        )

        // Unsprung Co'Co' 6 wheels (3+3 axles) planted directly on the rail with subtle rotation
        val wheelRadius = 2.2f * u
        val hubRadius = 0.9f * u
        val wheelY = vy(66.2f)
        val wheelXs = floatArrayOf(32.6f, 37.6f, 42.6f, 65.4f, 70.4f, 75.4f)
        val wheelAngle = trackPhase * 2f * PI.toFloat()
        val spokeDx = cos(wheelAngle) * (1.45f * u)
        val spokeDy = sin(wheelAngle) * (1.45f * u)
        for (wx in wheelXs) {
            val center = Offset(vx(wx), wheelY)
            drawCircle(color = palette.wheelRim, radius = wheelRadius, center = center)
            drawCircle(color = palette.wheelHub, radius = hubRadius, center = center)
            drawCircle(
                color = palette.wheelHub.copy(alpha = 0.72f),
                radius = 0.38f * u,
                center = center + Offset(spokeDx, spokeDy)
            )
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

fun journeyMatchKey(journey: Journey): String {
    val zone = ZoneId.of("Europe/Bratislava")
    val depMs = journey.date.atStartOfDay(zone).toInstant().toEpochMilli() + journey.depSec * 1000L
    val trainLabels = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>().map { it.trainLabel }
    return LiveTripTimeline.buildTripMatchKey(
        originName = journey.origin.name,
        destinationName = journey.destination.name,
        firstTrainStartEpochMs = depMs,
        trainLabels = trainLabels
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyCard(
    journey: Journey,
    discountProfile: ZsskDiscountProfile,
    disruptions: List<TrainDisruption>,
    isPinnedToNowBar: Boolean,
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = primaryAlert.severity.badgeIcon(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = primaryAlert.shortBadge(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Čakanie na prestup: $waitMin min v stanici ${leg.fromStop.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Peší presun ${leg.fromStop.name} → ${leg.toStop.name} (${leg.distanceMeters} m)",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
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
                        if (isOneUi) {
                            val haptic = LocalHapticFeedback.current
                            val pinInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .oneUiRecoilScale(pinInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clip(CircleShape)
                                    .background(
                                        if (isPinnedToNowBar) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .semantics { selected = isPinnedToNowBar }
                                    .clickable(
                                        interactionSource = pinInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPinToNowBar()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (isPinnedToNowBar) Icons.Default.NotificationsActive else Icons.Outlined.Notifications,
                                    contentDescription = if (isPinnedToNowBar) {
                                        "Živá notifikácia aktívna – ťuknutím zrušíš"
                                    } else {
                                        "Pripnúť spoj do Now Bar"
                                    },
                                    tint = if (isPinnedToNowBar) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            OneUiPillButton(
                                text = "Spiatočné",
                                icon = Icons.Default.SwapHoriz,
                                outlined = true,
                                compact = true,
                                onClick = onSearchReturn
                            )
                            OneUiPillButton(
                                text = "Rozpis",
                                icon = Icons.Default.Map,
                                outlined = true,
                                compact = true,
                                onClick = onOpenItinerary
                            )
                            if (hasZssk) {
                                OneUiPillButton(
                                    text = "Kúpiť",
                                    icon = Icons.Default.ShoppingCart,
                                    primary = true,
                                    compact = true,
                                    onClick = onBuyInWebShop
                                )
                            } else if (externalCarriers.isNotEmpty()) {
                                val primaryCarrier = externalCarriers.first()
                                OneUiPillButton(
                                    text = primaryCarrier.shortLabel,
                                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                                    primary = true,
                                    compact = true,
                                    onClick = { CarrierLauncher.openCarrier(context, primaryCarrier) }
                                )
                            }
                        } else {
                            if (isPinnedToNowBar) {
                                FilledIconButton(
                                    onClick = onPinToNowBar,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.semantics { selected = true }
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
                                    modifier = Modifier.semantics { selected = false }
                                ) {
                                    Icon(
                                        Icons.Outlined.Notifications,
                                        contentDescription = "Pripnúť spoj do Now Bar",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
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
                    }

                    if (hasZssk && externalCarriers.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            externalCarriers.forEach { ext ->
                                if (isOneUi) {
                                    OneUiPillButton(
                                        text = ext.shortLabel,
                                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                                        compact = true,
                                        onClick = { CarrierLauncher.openCarrier(context, ext) }
                                    )
                                } else {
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
    }

    if (isOneUi) {
        val cardInteraction = remember { MutableInteractionSource() }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .oneUiRecoilScale(cardInteraction, OneUiRecoilPreset.CARD)
                .clip(RoundedCornerShape(26.dp))
                .clickable(
                    interactionSource = cardInteraction,
                    indication = LocalIndication.current
                ) { expanded = !expanded },
            content = { Column(content = cardContent) }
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

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (isOneUi) MaterialTheme.colorScheme.surfaceContainer else BottomSheetDefaults.ContainerColor,
        shape = if (isOneUi) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else BottomSheetDefaults.ExpandedShape
    ) {
        OneUiDialogWindowBlur(enabled = isOneUi)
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
                shape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            if (isOneUi) {
                OneUiChipPill(
                    onClick = onPickNearestStop,
                    leadingIcon = Icons.Default.MyLocation,
                    label = "Použiť najbližšiu stanicu (GPS)"
                )
            } else {
                AssistChip(
                    onClick = onPickNearestStop,
                    leadingIcon = {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("Použiť najbližšiu stanicu (GPS)") }
                )
            }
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
                        colors = ListItemDefaults.colors(
                            containerColor = if (isOneUi) Color.Transparent else ListItemDefaults.colors().containerColor
                        ),
                        modifier = Modifier.clickable { onSelect(stop) }
                    )
                    if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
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
    if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) {
        OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
            OneUiOutlinedPillItem(
                selected = !viewingReturn,
                onClick = { onSelectReturn(false) },
                label = "Cesta tam ($outboundCount)",
                modifier = Modifier.weight(1f)
            )
            OneUiOutlinedPillItem(
                selected = viewingReturn,
                onClick = { onSelectReturn(true) },
                label = "Spiatočná ($returnCount)",
                modifier = Modifier.weight(1f)
            )
        }
    } else {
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
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (isOneUi) MaterialTheme.colorScheme.surfaceContainer else BottomSheetDefaults.ContainerColor,
        shape = if (isOneUi) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else BottomSheetDefaults.ExpandedShape
    ) {
        OneUiDialogWindowBlur(enabled = isOneUi)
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
                    if (isOneUi) {
                        OneUiChipPill(
                            selected = filters.effectiveMaxTransfers == count,
                            onClick = {
                                onUpdateFilters {
                                    it.copy(
                                        maxTransfers = count,
                                        directOnly = count == 0
                                    )
                                }
                            },
                            label = "$count"
                        )
                    } else {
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
                    if (isOneUi) {
                        OneUiChipPill(
                            selected = filters.minTransferMinutes == mins,
                            onClick = {
                                onUpdateFilters {
                                    it.copy(
                                        minTransferMinutes = mins,
                                        maxTransferMinutes = it.maxTransferMinutes.coerceAtLeast(mins)
                                    )
                                }
                            },
                            label = "$mins min"
                        )
                    } else {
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
            }
            Text("Maximálne čakanie", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SearchFilterOptions.MAX_TRANSFER_PRESETS.forEach { mins ->
                    val label = if (mins >= 60) "${mins / 60} hod" else "$mins min"
                    if (isOneUi) {
                        OneUiChipPill(
                            selected = filters.maxTransferMinutes == mins,
                            onClick = {
                                onUpdateFilters {
                                    it.copy(
                                        maxTransferMinutes = mins,
                                        minTransferMinutes = it.minTransferMinutes.coerceAtMost(mins)
                                    )
                                }
                            },
                            label = label
                        )
                    } else {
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
            }
            SwitchSettingRow(
                title = "Len z uvedených staníc",
                subtitle = "Nepoužiť peší prechod pri štarte ani v cieli",
                checked = filters.exactStopsOnly,
                onCheckedChange = { exact -> onUpdateFilters { it.copy(exactStopsOnly = exact) } }
            )

            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()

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
                if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) {
                    OneUiThickPillSlider(
                        value = filters.maxWalkMeters.coerceIn(200, 1400).toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / 200f).roundToInt() * 200).coerceIn(200, 1400)
                            onUpdateFilters { it.copy(maxWalkMeters = snapped) }
                        },
                        valueRange = 200f..1400f,
                        steps = 5
                    )
                } else {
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
            }

            if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) OneUiInsetDivider() else HorizontalDivider()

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

            if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) OneUiInsetDivider() else HorizontalDivider()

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
                    if (isOneUi) {
                        OneUiChipPill(
                            selected = checked,
                            onClick = {
                                onUpdateFilters {
                                    val next = if (checked) it.allowedCategories - cat else it.allowedCategories + cat
                                    it.copy(allowedCategories = next)
                                }
                            },
                            leadingIcon = if (checked) Icons.Default.Check else null,
                            label = "${cat.titleSk} (${cat.codeLabel})"
                        )
                    } else {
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
            }

            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isOneUi) {
                    OneUiPillButton(
                        text = "Obnoviť predvolené",
                        onClick = onResetDefaults,
                        modifier = Modifier.weight(1f)
                    )
                    OneUiPillButton(
                        text = "Hotovo",
                        primary = true,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                } else {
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
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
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
        if (isOneUi) {
            OneUiSwitch(checked = checked, onCheckedChange = null)
        } else {
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
