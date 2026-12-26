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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.system.AppIconManager
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.DisruptionMatcher
import sk.cmeliak.app.trip.LiveTripTimeline
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.trip.formatDisruptionBodyForDisplay
import sk.cmeliak.app.trip.formatPlannedClosureWindow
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
    onClearOrigin: () -> Unit = {},
    onSelectViaStop: (Stop?) -> Unit,
    onSelectDestination: (Stop) -> Unit,
    onClearDestination: () -> Unit = {},
    onJumpToNearestHistoricDate: (LocalDate, Int) -> Unit = { _, _ -> },
    onSaveHistoricJourney: (Journey) -> Unit = {},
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
    onLoadEarlierConnections: (Boolean) -> Unit = {},
    onLoadLaterConnections: (Boolean) -> Unit = {},
    onClearRecentStops: () -> Unit = {},
    onOpenDisruptionsSheet: () -> Unit = {},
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
    val historicEventsById = remember(uiState.historicEvents) {
        uiState.historicEvents.associateBy { it.id }
    }
    val activeAdvancedCount = remember(filters, uiState.returnTripEnabled, uiState.canToggleHistoricFilter) {
        filters.countActiveAdvancedFilters(
            returnTripEnabled = uiState.returnTripEnabled,
            historicFilterVisible = uiState.canToggleHistoricFilter
        )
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
        if (uiState.isLoadingGtfs || !uiState.isStartupUiReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                contentAlignment = Alignment.Center
            ) {
                CmeliakLoadingVisual(
                    modifier = Modifier
                        .width(248.dp)
                        .height(116.dp)
                )
            }
            return@Column
        }

        val searchControlsBlock: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val searchCardContent: @Composable ColumnScope.() -> Unit = {
                    Column(modifier = Modifier.padding(if (isOneUi) 16.dp else 14.dp)) {
                        val selectStationLabel = if (uiState.effectiveHistoricOnlySearch) {
                            stringResource(R.string.search_historic_any_station)
                        } else {
                            stringResource(R.string.search_select_station)
                        }
                        val swapCd = stringResource(R.string.cd_swap_stations)
                        val gpsStopCd = stringResource(R.string.cd_nearest_station_gps)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                StopSelectorRow(
                                    label = stringResource(R.string.search_from_label),
                                    stopName = uiState.origin?.name ?: selectStationLabel,
                                    icon = Icons.Default.TripOrigin,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    onClick = { pickTarget = StopPickTarget.ORIGIN },
                                    onClear = if (uiState.effectiveHistoricOnlySearch && uiState.origin != null) onClearOrigin else null,
                                    onOpenInfo = uiState.origin?.let { st -> { inspectingStationInfo = st } }
                                )
                                if (uiState.viaStop != null) {
                                    if (isOneUi) {
                                        OneUiInsetDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    } else {
                                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    }
                                    StopSelectorRow(
                                        label = stringResource(R.string.search_via_label),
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
                                    label = stringResource(R.string.search_to_label),
                                    stopName = uiState.destination?.name ?: selectStationLabel,
                                    icon = Icons.Default.Place,
                                    iconTint = MaterialTheme.colorScheme.tertiary,
                                    onClick = { pickTarget = StopPickTarget.DESTINATION },
                                    onClear = if (uiState.effectiveHistoricOnlySearch && uiState.destination != null) onClearDestination else null,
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
                                            contentDescription = swapCd,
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
                                            contentDescription = gpsStopCd,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    FilledTonalIconButton(onClick = onSwapStops) {
                                        Icon(Icons.Default.SwapVert, contentDescription = swapCd)
                                    }
                                    IconButton(onClick = onFindNearestStop) {
                                        Icon(
                                            Icons.Default.MyLocation,
                                            contentDescription = gpsStopCd,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        // Single-row compact segmented Date & Time controls
                        val selectedDateStr = SlovakDateFormat.formatShortWeekdayDayMonth(uiState.selectedDate, Locale.getDefault())
                        val selectedTimeStr = formatGtfsTime(uiState.departureSec)
                        val selectedDateCd = stringResource(R.string.cd_selected_date_tap, selectedDateStr)
                        val shiftTimeEarlierCd = stringResource(R.string.cd_shift_time_minus_1h)
                        val selectedTimeCd = stringResource(R.string.cd_selected_time_tap, selectedTimeStr)
                        val shiftTimeLaterCd = stringResource(R.string.cd_shift_time_plus_1h)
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
                                            contentDescription = stringResource(R.string.cd_prev_day),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(role = Role.Button) { pickingDateForReturn = false }
                                            .semantics {
                                                contentDescription = selectedDateCd
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = selectedDateStr,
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
                                            contentDescription = stringResource(R.string.cd_next_day),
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
                                            .semantics { contentDescription = shiftTimeEarlierCd },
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
                                                contentDescription = selectedTimeCd
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = selectedTimeStr,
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
                                            .semantics { contentDescription = shiftTimeLaterCd },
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
                            val returnDateStr = SlovakDateFormat.formatShortWeekdayDayMonth(uiState.returnDate, Locale.getDefault())
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.search_return_prefix),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isOneUi) {
                                    OneUiChipPill(
                                        label = returnDateStr,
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
                                        label = { Text(returnDateStr) }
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
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_cancel_return_trip), modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        // Clean primary filter bar with Advanced options entry point
                        val timeDirectionLabel = if (uiState.searchByArrival) {
                            stringResource(R.string.search_arr_by)
                        } else {
                            stringResource(R.string.search_dep_at)
                        }
                        val discountShortLabel = stringResource(uiState.discountProfile.shortLabelRes)
                        val discountFullLabel = stringResource(uiState.discountProfile.fullLabelRes)
                        if (isOneUi) {
                            OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                                if (uiState.origin != null) {
                                    OneUiOutlinedPillItem(
                                        selected = false,
                                        onClick = { departureBoardStop = uiState.origin },
                                        icon = TrainDepartureBoardIcon,
                                        label = stringResource(R.string.search_board_short)
                                    )
                                }
                                OneUiOutlinedPillItem(
                                    selected = uiState.searchByArrival,
                                    onClick = onToggleSearchByArrival,
                                    label = timeDirectionLabel
                                )
                                OneUiOutlinedPillItem(
                                    selected = uiState.viaStop != null,
                                    onClick = {
                                        if (uiState.viaStop != null) onSelectViaStop(null) else pickTarget = StopPickTarget.VIA
                                    },
                                    icon = Icons.AutoMirrored.Filled.AltRoute,
                                    label = uiState.viaStop?.let { stringResource(R.string.search_via_chip_set, it.name) }
                                        ?: stringResource(R.string.search_via_chip_unset)
                                )
                                if (uiState.slovakRailEnabled) {
                                    OneUiOutlinedPillItem(
                                        selected = uiState.discountProfile != ZsskDiscountProfile.STANDARD,
                                        onClick = onCycleDiscountProfile,
                                        icon = Icons.Default.Euro,
                                        label = discountShortLabel
                                    )
                                }
                                OneUiOutlinedPillItem(
                                    selected = activeAdvancedCount > 0,
                                    onClick = { showAdvancedSheet = true },
                                    icon = Icons.Default.Tune,
                                    label = if (activeAdvancedCount > 0) {
                                        stringResource(R.string.search_advanced_count, activeAdvancedCount)
                                    } else {
                                        stringResource(R.string.search_advanced_short)
                                    }
                                )
                                if (uiState.canToggleHistoricFilter) {
                                    val histLabelRes = when (filters.historicFilterMode) {
                                        HistoricFilterMode.INCLUDE -> R.string.search_historic_mode_include
                                        HistoricFilterMode.ONLY -> R.string.search_historic_mode_only
                                        HistoricFilterMode.EXCLUDE -> R.string.search_historic_mode_exclude
                                    }
                                    OneUiOutlinedPillItem(
                                        selected = filters.historicFilterMode != HistoricFilterMode.INCLUDE,
                                        onClick = {
                                            val next = when (filters.historicFilterMode) {
                                                HistoricFilterMode.INCLUDE -> HistoricFilterMode.ONLY
                                                HistoricFilterMode.ONLY -> HistoricFilterMode.EXCLUDE
                                                HistoricFilterMode.EXCLUDE -> HistoricFilterMode.INCLUDE
                                            }
                                            onUpdateSearchFilters { it.copy(historicFilterMode = next) }
                                        },
                                        icon = Icons.Default.Train,
                                        label = stringResource(histLabelRes)
                                    )
                                }
                            }
                        } else {
                            val searchByStateDesc = if (uiState.searchByArrival) {
                                stringResource(R.string.search_by_arrival_state)
                            } else {
                                stringResource(R.string.search_by_departure_state)
                            }
                            val viaStateDesc = if (uiState.viaStop != null) {
                                stringResource(R.string.search_via_state_set, uiState.viaStop.name)
                            } else {
                                stringResource(R.string.search_via_state_unset)
                            }
                            val discountStateDesc = stringResource(R.string.search_discount_state, discountFullLabel)
                            val advancedStateDesc = if (activeAdvancedCount > 0) {
                                stringResource(R.string.search_advanced_state_count, activeAdvancedCount)
                            } else {
                                stringResource(R.string.search_advanced_state_default)
                            }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (uiState.origin != null) {
                                    item {
                                        AssistChip(
                                            onClick = { departureBoardStop = uiState.origin },
                                            leadingIcon = {
                                                Icon(
                                                    TrainDepartureBoardIcon,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            label = { Text(stringResource(R.string.search_board_long)) }
                                        )
                                    }
                                }
                                item {
                                    FilterChip(
                                        selected = uiState.searchByArrival,
                                        onClick = onToggleSearchByArrival,
                                        label = { Text(timeDirectionLabel) },
                                        modifier = Modifier.semantics {
                                            stateDescription = searchByStateDesc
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
                                            Text(
                                                uiState.viaStop?.let { stringResource(R.string.search_via_chip_set, it.name) }
                                                    ?: stringResource(R.string.search_via_label)
                                            )
                                        },
                                        modifier = Modifier.semantics {
                                            stateDescription = viaStateDesc
                                        }
                                    )
                                }
                                if (uiState.slovakRailEnabled) {
                                    item {
                                        FilterChip(
                                            selected = uiState.discountProfile != ZsskDiscountProfile.STANDARD,
                                            onClick = onCycleDiscountProfile,
                                            leadingIcon = {
                                                Icon(Icons.Default.Euro, contentDescription = null, modifier = Modifier.size(16.dp))
                                            },
                                            label = { Text(discountShortLabel) },
                                            modifier = Modifier.semantics {
                                                stateDescription = discountStateDesc
                                            }
                                        )
                                    }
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
                                                    stringResource(R.string.search_advanced_count, activeAdvancedCount)
                                                } else {
                                                    stringResource(R.string.search_advanced_long)
                                                }
                                            )
                                        },
                                        modifier = Modifier.semantics {
                                            stateDescription = advancedStateDesc
                                        }
                                    )
                                }
                                if (uiState.canToggleHistoricFilter) {
                                    item {
                                        val histLabelRes = when (filters.historicFilterMode) {
                                            HistoricFilterMode.INCLUDE -> R.string.search_historic_mode_include
                                            HistoricFilterMode.ONLY -> R.string.search_historic_mode_only
                                            HistoricFilterMode.EXCLUDE -> R.string.search_historic_mode_exclude
                                        }
                                        FilterChip(
                                            selected = filters.historicFilterMode != HistoricFilterMode.INCLUDE,
                                            onClick = {
                                                val next = when (filters.historicFilterMode) {
                                                    HistoricFilterMode.INCLUDE -> HistoricFilterMode.ONLY
                                                    HistoricFilterMode.ONLY -> HistoricFilterMode.EXCLUDE
                                                    HistoricFilterMode.EXCLUDE -> HistoricFilterMode.INCLUDE
                                                }
                                                onUpdateSearchFilters { it.copy(historicFilterMode = next) }
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.Train, contentDescription = null, modifier = Modifier.size(16.dp))
                                            },
                                            label = { Text(stringResource(histLabelRes)) }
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

                // Editable Favorite Routes (hidden until the user saves a route or picks a saveable pair)
                val canSaveCurrentRoute = uiState.origin != null && uiState.destination != null &&
                    uiState.quickRoutes.none { it.first.id == uiState.origin.id && it.second.id == uiState.destination.id }
                LaunchedEffect(uiState.quickRoutes.isEmpty()) {
                    if (uiState.quickRoutes.isEmpty()) editingFavorites = false
                }
                if (uiState.quickRoutes.isNotEmpty() || canSaveCurrentRoute) {
                    val removeFavShortCd = stringResource(R.string.cd_remove_fav_route)
                    val uniqueQuickRoutes = remember(uiState.quickRoutes) {
                        uiState.quickRoutes.distinctBy { it.first.id to it.second.id }
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(uniqueQuickRoutes, key = { "${it.first.id}_${it.second.id}" }) { pair ->
                            val isCurrent = uiState.origin?.id == pair.first.id && uiState.destination?.id == pair.second.id
                            val favItemCd = if (editingFavorites) {
                                stringResource(R.string.cd_remove_fav_route_named, pair.first.name, pair.second.name)
                            } else {
                                stringResource(R.string.cd_fav_route_named, pair.first.name, pair.second.name)
                            }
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
                                        contentDescription = favItemCd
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
                                        { Icon(Icons.Default.Close, contentDescription = removeFavShortCd, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.semantics {
                                        contentDescription = favItemCd
                                    }
                                )
                            }
                        }
                        if (canSaveCurrentRoute) {
                            item {
                                val saveRouteLabel = stringResource(R.string.search_save_route)
                                if (isOneUi) {
                                    OneUiChipPill(
                                        onClick = onAddCurrentToFavorites,
                                        leadingIcon = Icons.Default.StarBorder,
                                        label = saveRouteLabel
                                    )
                                } else {
                                    AssistChip(
                                        onClick = onAddCurrentToFavorites,
                                        leadingIcon = { Icon(Icons.Default.StarBorder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text(saveRouteLabel) }
                                    )
                                }
                            }
                        }
                        if (uiState.quickRoutes.isNotEmpty()) {
                            item {
                                val toggleFavLabel = if (editingFavorites) {
                                    stringResource(R.string.common_done)
                                } else {
                                    stringResource(R.string.common_edit)
                                }
                                if (isOneUi) {
                                    OneUiChipPill(
                                        selected = editingFavorites,
                                        onClick = { editingFavorites = !editingFavorites },
                                        leadingIcon = if (editingFavorites) Icons.Default.Check else Icons.Default.Edit,
                                        label = toggleFavLabel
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
                                        label = { Text(toggleFavLabel) }
                                    )
                                }
                            }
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
                                            stringResource(R.string.search_pinned_nowbar_delay, trainTag, uiState.nowBarDelayMinutes)
                                        } else {
                                            stringResource(R.string.search_pinned_nowbar, trainTag)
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
                                        text = stringResource(R.string.common_cancel),
                                        compact = true,
                                        outlined = true,
                                        onClick = onStopNowBar
                                    )
                                } else {
                                    TextButton(onClick = onStopNowBar) {
                                        Text(stringResource(R.string.common_cancel))
                                    }
                                }
                            }
                            if (uiState.canAdjustNowBarDelay) {
                                val manualDelayCd = pluralStringResource(
                                    R.plurals.cd_delay_manual_input,
                                    uiState.nowBarDelayMinutes,
                                    uiState.nowBarDelayMinutes
                                )
                                val dec10Cd = stringResource(R.string.cd_delay_dec_10)
                                val dec5Cd = stringResource(R.string.cd_delay_dec_5)
                                val dec1Cd = stringResource(R.string.cd_delay_dec_1)
                                val inc1Cd = stringResource(R.string.cd_delay_inc_1)
                                val inc5Cd = stringResource(R.string.cd_delay_inc_5)
                                val inc10Cd = stringResource(R.string.cd_delay_inc_10)
                                val resetDelayCd = stringResource(R.string.cd_delay_reset)
                                val delayLabelText = if (uiState.nowBarDelayMinutes > 0) {
                                    "+${uiState.nowBarDelayMinutes} min"
                                } else {
                                    stringResource(R.string.search_delay_enter_min)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = uiState.nowBarDelayTrainLabel?.let {
                                            stringResource(R.string.search_delay_train_prefix, it)
                                        } ?: stringResource(R.string.search_delay_generic_prefix),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    )
                                    if (isOneUi) {
                                        OneUiChipPill(
                                            selected = uiState.nowBarDelayMinutes > 0,
                                            onClick = { showCustomDelayDialog = true },
                                            leadingIcon = Icons.Default.Edit,
                                            label = delayLabelText,
                                            modifier = Modifier.semantics {
                                                contentDescription = manualDelayCd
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
                                                    text = delayLabelText,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            },
                                            modifier = Modifier.semantics {
                                                contentDescription = manualDelayCd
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
                                            modifier = Modifier.semantics { contentDescription = dec10Cd }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(-5) },
                                            enabled = canDec,
                                            label = "-5m",
                                            modifier = Modifier.semantics { contentDescription = dec5Cd }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(-1) },
                                            enabled = canDec,
                                            label = "-1m",
                                            modifier = Modifier.semantics { contentDescription = dec1Cd }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(1) },
                                            label = "+1m",
                                            modifier = Modifier.semantics { contentDescription = inc1Cd }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(5) },
                                            label = "+5m",
                                            modifier = Modifier.semantics { contentDescription = inc5Cd }
                                        )
                                        OneUiChipPill(
                                            onClick = { onShiftNowBarDelay(10) },
                                            label = "+10m",
                                            modifier = Modifier.semantics { contentDescription = inc10Cd }
                                        )
                                        if (canDec) {
                                            OneUiChipPill(
                                                onClick = onResetNowBarDelay,
                                                label = "0m",
                                                modifier = Modifier.semantics { contentDescription = resetDelayCd }
                                            )
                                        }
                                    } else {
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(-10) },
                                            enabled = canDec,
                                            label = { Text("-10m") },
                                            modifier = Modifier.semantics { contentDescription = dec10Cd }
                                        )
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(-5) },
                                            enabled = canDec,
                                            label = { Text("-5m") },
                                            modifier = Modifier.semantics { contentDescription = dec5Cd }
                                        )
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(-1) },
                                            enabled = canDec,
                                            label = { Text("-1m") },
                                            modifier = Modifier.semantics { contentDescription = dec1Cd }
                                        )
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(1) },
                                            label = { Text("+1m") },
                                            modifier = Modifier.semantics { contentDescription = inc1Cd }
                                        )
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(5) },
                                            label = { Text("+5m") },
                                            modifier = Modifier.semantics { contentDescription = inc5Cd }
                                        )
                                        AssistChip(
                                            onClick = { onShiftNowBarDelay(10) },
                                            label = { Text("+10m") },
                                            modifier = Modifier.semantics { contentDescription = inc10Cd }
                                        )
                                        if (canDec) {
                                            AssistChip(
                                                onClick = onResetNowBarDelay,
                                                label = { Text("0m") },
                                                modifier = Modifier.semantics { contentDescription = resetDelayCd }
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
                                            text = stringResource(R.string.search_missed_conn_title, alert.missedTrainLabel),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = stringResource(R.string.search_missed_conn_body, alert.hubStationName),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        if (isOneUi) {
                                            OneUiPillButton(
                                                text = stringResource(R.string.search_missed_conn_cta),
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
                                                Text(stringResource(R.string.search_missed_conn_cta))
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
                                    stringResource(R.string.search_empty_tablet_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    stringResource(R.string.search_empty_tablet_desc),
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
                                        stringResource(R.string.search_empty_tablet_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        stringResource(R.string.search_empty_tablet_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    item { SearchResultsHeaderRow(res = activeRes, largeFont = largeFont) }
                    if (uiState.commuterTrains.isNotEmpty() && uiState.disruptions.isNotEmpty()) {
                        val commuterAlerts = uiState.commuterTrains.mapNotNull { sub ->
                            CommuterTrainHelper.matchingDisruptions(sub, uiState.disruptions).firstOrNull()?.let { sub to it }
                        }
                        if (commuterAlerts.isNotEmpty()) {
                            item(key = "commuter_alert_wide") {
                                CommuterDisruptionAlertBanner(
                                    alerts = commuterAlerts,
                                    isOneUi = isOneUi,
                                    onClick = onOpenDisruptionsSheet
                                )
                            }
                        }
                    }
                    val isRetView = uiState.returnTripEnabled && viewingReturnResults
                    val activeRefDate = if (isRetView) uiState.returnDate else uiState.selectedDate
                    if (activeRes.journeys.isEmpty()) {
                        if (uiState.effectiveHistoricOnlySearch && activeRes.hasNearestHistoricDate) {
                            item(key = "historic_nearest_wide") {
                                HistoricNearestDateCard(
                                    nextDate = activeRes.nextHistoricDate!!,
                                    nextDepSec = activeRes.nextHistoricDepSec,
                                    isOneUi = isOneUi,
                                    onJump = { onJumpToNearestHistoricDate(activeRes.nextHistoricDate, activeRes.nextHistoricDepSec ?: 0) }
                                )
                            }
                        } else if (uiState.effectiveHistoricOnlySearch && activeRes.historicNotFoundAnywhere) {
                            item(key = "historic_not_found_wide") {
                                HistoricNotFoundAnywhereCard(
                                    isOneUi = isOneUi,
                                    hasStationFilter = uiState.origin != null || uiState.destination != null,
                                    onClearStations = {
                                        onClearOrigin()
                                        onClearDestination()
                                    }
                                )
                            }
                        } else if (activeRes.hasLaterConnectionsNextDay) {
                            item(key = "next_day_later_wide") {
                                NextDayLaterConnectionsCard(
                                    nextDate = activeRes.nextLaterDate!!,
                                    nextDepSec = activeRes.nextLaterDepSec!!,
                                    isOneUi = isOneUi,
                                    onLoadLater = { onLoadLaterConnections(isRetView) }
                                )
                            }
                        } else {
                            item { EmptySearchResultsCard(uiState.feedInfoText) }
                        }
                    } else {
                        if (!activeRes.isHistoricBrowseResult) {
                            item(key = "load_earlier_wide") {
                                PaginationEdgeButton(
                                    label = stringResource(R.string.search_load_earlier),
                                    isEarlier = true,
                                    isOneUi = isOneUi,
                                    onClick = { onLoadEarlierConnections(isRetView) }
                                )
                            }
                        }
                        items(activeRes.journeys) { journey ->
                            JourneyCard(
                                journey = journey,
                                referenceDate = activeRefDate,
                                discountProfile = uiState.discountProfile,
                                historicEventsById = historicEventsById,
                                disruptions = uiState.disruptions,
                                railNetworkReady = uiState.railNetworkReady,
                                isPinnedToNowBar = uiState.activeTripSnapshot?.matchesTripKey(journeyMatchKey(journey)) == true,
                                onPinToNowBar = { onPinJourneyToNowBar(journey) },
                                onOpenItinerary = { onOpenJourneyItinerary(journey) },
                                onBuyInWebShop = { onBuyJourneyInWebShop(journey) },
                                onSearchReturn = { onSearchReturnForJourney(journey) },
                                onSaveHistoricJourney = { onSaveHistoricJourney(journey) }
                            )
                        }
                        if (!activeRes.isHistoricBrowseResult) {
                            item(key = "load_later_wide") {
                                PaginationEdgeButton(
                                    label = stringResource(R.string.search_load_later),
                                    isEarlier = false,
                                    isOneUi = isOneUi,
                                    onClick = { onLoadLaterConnections(isRetView) }
                                )
                            }
                        }
                    }
                    if (uiState.effectiveHistoricOnlySearch && uiState.historicEvents.isNotEmpty()) {
                        item(key = "planned_historic_wide") {
                            PlannedHistoricEventsSection(
                                events = uiState.historicEvents,
                                fromDate = uiState.selectedDate,
                                originFilter = uiState.origin?.name,
                                destFilter = uiState.destination?.name,
                                isOneUi = isOneUi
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
                if (uiState.commuterTrains.isNotEmpty() && uiState.disruptions.isNotEmpty()) {
                    val commuterAlerts = uiState.commuterTrains.mapNotNull { sub ->
                        CommuterTrainHelper.matchingDisruptions(sub, uiState.disruptions).firstOrNull()?.let { sub to it }
                    }
                    if (commuterAlerts.isNotEmpty()) {
                        item(key = "commuter_alert_compact") {
                            CommuterDisruptionAlertBanner(
                                alerts = commuterAlerts,
                                isOneUi = isOneUi,
                                onClick = onOpenDisruptionsSheet
                            )
                        }
                    }
                }

                val isRetView = uiState.returnTripEnabled && viewingReturnResults
                val activeRefDate = if (isRetView) uiState.returnDate else uiState.selectedDate
                if (res.journeys.isEmpty()) {
                    if (uiState.effectiveHistoricOnlySearch && res.hasNearestHistoricDate) {
                        item(key = "historic_nearest_compact") {
                            HistoricNearestDateCard(
                                nextDate = res.nextHistoricDate!!,
                                nextDepSec = res.nextHistoricDepSec,
                                isOneUi = isOneUi,
                                onJump = { onJumpToNearestHistoricDate(res.nextHistoricDate, res.nextHistoricDepSec ?: 0) }
                            )
                        }
                    } else if (uiState.effectiveHistoricOnlySearch && res.historicNotFoundAnywhere) {
                        item(key = "historic_not_found_compact") {
                            HistoricNotFoundAnywhereCard(
                                isOneUi = isOneUi,
                                hasStationFilter = uiState.origin != null || uiState.destination != null,
                                onClearStations = {
                                    onClearOrigin()
                                    onClearDestination()
                                }
                            )
                        }
                    } else if (res.hasLaterConnectionsNextDay) {
                        item(key = "next_day_later_compact") {
                            NextDayLaterConnectionsCard(
                                nextDate = res.nextLaterDate!!,
                                nextDepSec = res.nextLaterDepSec!!,
                                isOneUi = isOneUi,
                                onLoadLater = { onLoadLaterConnections(isRetView) }
                            )
                        }
                    } else {
                        item { EmptySearchResultsCard(uiState.feedInfoText) }
                    }
                } else {
                    if (!res.isHistoricBrowseResult) {
                        item(key = "load_earlier_compact") {
                            PaginationEdgeButton(
                                label = stringResource(R.string.search_load_earlier),
                                isEarlier = true,
                                isOneUi = isOneUi,
                                onClick = { onLoadEarlierConnections(isRetView) }
                            )
                        }
                    }
                    items(res.journeys) { journey ->
                        JourneyCard(
                            journey = journey,
                            referenceDate = activeRefDate,
                            discountProfile = uiState.discountProfile,
                            historicEventsById = historicEventsById,
                            disruptions = uiState.disruptions,
                            railNetworkReady = uiState.railNetworkReady,
                            isPinnedToNowBar = uiState.activeTripSnapshot?.matchesTripKey(journeyMatchKey(journey)) == true,
                            onPinToNowBar = { onPinJourneyToNowBar(journey) },
                            onOpenItinerary = { onOpenJourneyItinerary(journey) },
                            onBuyInWebShop = { onBuyJourneyInWebShop(journey) },
                            onSearchReturn = { onSearchReturnForJourney(journey) },
                            onSaveHistoricJourney = { onSaveHistoricJourney(journey) }
                        )
                    }
                    if (!res.isHistoricBrowseResult) {
                        item(key = "load_later_compact") {
                            PaginationEdgeButton(
                                label = stringResource(R.string.search_load_later),
                                isEarlier = false,
                                isOneUi = isOneUi,
                                onClick = { onLoadLaterConnections(isRetView) }
                            )
                        }
                    }
                }
                if (uiState.effectiveHistoricOnlySearch && uiState.historicEvents.isNotEmpty()) {
                    item(key = "planned_historic_compact") {
                        PlannedHistoricEventsSection(
                            events = uiState.historicEvents,
                            fromDate = uiState.selectedDate,
                            originFilter = uiState.origin?.name,
                            destFilter = uiState.destination?.name,
                            isOneUi = isOneUi
                        )
                    }
                }
            }
        }
    }
}

pickTarget?.let { target ->
    val pickerTitle = when (target) {
        StopPickTarget.ORIGIN -> stringResource(R.string.search_pick_origin_title)
        StopPickTarget.VIA -> stringResource(R.string.search_pick_via_title)
        StopPickTarget.DESTINATION -> stringResource(R.string.search_pick_dest_title)
    }
    StopPickerSheet(
        title = pickerTitle,
        recentStops = uiState.recentStops,
        onClearRecentStops = onClearRecentStops,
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
                Text(stringResource(R.string.common_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = { pickingDateForReturn = null }) {
                Text(stringResource(R.string.common_cancel))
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
        title = {
            Text(
                if (isReturn) stringResource(R.string.search_time_picker_return)
                else stringResource(R.string.search_time_picker_outbound)
            )
        },
        text = { TimePicker(state = timeState) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isOneUi) {
                    if (!isReturn) {
                        OneUiPillButton(
                            text = stringResource(R.string.common_now),
                            compact = true,
                            onClick = {
                                onResetNow()
                                pickingTimeForReturn = null
                            }
                        )
                    }
                    OneUiPillButton(
                        text = stringResource(R.string.common_apply),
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
                            Text(stringResource(R.string.common_now))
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
                        Text(stringResource(R.string.common_apply))
                    }
                }
            }
        },
        dismissButton = {
            if (isOneUi) {
                OneUiPillButton(
                    text = stringResource(R.string.common_cancel),
                    outlined = true,
                    compact = true,
                    onClick = { pickingTimeForReturn = null }
                )
            } else {
                TextButton(onClick = { pickingTimeForReturn = null }) {
                    Text(stringResource(R.string.common_cancel))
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
            showHistoricFilter = uiState.canToggleHistoricFilter,
            onDismiss = { showAdvancedSheet = false }
        )
    }

    departureBoardStop?.let { stop ->
        val departures by produceState<List<StationDeparture>>(
            initialValue = emptyList(),
            stop,
            uiState.selectedDate,
            uiState.departureSec
        ) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                getStationDepartures(stop)
            }
        }
        StationDepartureBoardSheet(
            stop = stop,
            departures = departures,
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
            title = { Text(stringResource(R.string.search_custom_delay_title, trainSuffix)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.search_custom_delay_desc, LiveTripTimeline.MAX_DELAY_MINUTES),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { raw -> draft = raw.filter { it.isDigit() }.take(3) },
                        label = { Text(stringResource(R.string.search_custom_delay_label)) },
                        placeholder = { Text(stringResource(R.string.search_custom_delay_hint)) },
                        suffix = { Text(stringResource(R.string.unit_min)) },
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
                        text = stringResource(R.string.common_set),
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
                        Text(stringResource(R.string.common_set))
                    }
                }
            },
            dismissButton = {
                if (isOneUi) {
                    OneUiPillButton(
                        text = stringResource(R.string.common_cancel),
                        outlined = true,
                        compact = true,
                        onClick = { showCustomDelayDialog = false }
                    )
                } else {
                    TextButton(onClick = { showCustomDelayDialog = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }
        )
    }
}

@Composable
private fun SearchResultsHeaderRow(res: SearchResult, largeFont: Boolean) {
    val telemetry = String.format(
        Locale.getDefault(),
        stringResource(R.string.search_telemetry),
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
                text = stringResource(R.string.search_results_found, res.journeys.size),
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
                text = stringResource(R.string.search_results_found, res.journeys.size),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            telemetryChip()
        }
    }
}

@Composable
private fun NextDayLaterConnectionsCard(
    nextDate: LocalDate,
    nextDepSec: Int,
    isOneUi: Boolean,
    onLoadLater: () -> Unit
) {
    val nextDateLabel = SlovakDateFormat.formatShortWeekdayDayMonth(nextDate, Locale.getDefault())
    val infoText = stringResource(R.string.search_no_more_today, nextDateLabel, formatGtfsTime(nextDepSec))
    val loadLaterLabel = stringResource(R.string.search_load_later)
    if (isOneUi) {
        OneUiFocusBlock {
            Text(
                text = infoText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            PaginationEdgeButton(
                label = loadLaterLabel,
                isEarlier = false,
                isOneUi = true,
                onClick = onLoadLater
            )
        }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = infoText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                PaginationEdgeButton(
                    label = loadLaterLabel,
                    isEarlier = false,
                    isOneUi = false,
                    onClick = onLoadLater
                )
            }
        }
    }
}

@Composable
private fun EmptySearchResultsCard(feedInfoText: String) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    if (isOneUi) {
        OneUiFocusBlock {
            Text(
                stringResource(R.string.search_empty_results_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                stringResource(R.string.search_empty_results_hint, feedInfoText),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    stringResource(R.string.search_empty_results_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.search_empty_results_hint, feedInfoText),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HistoricNearestDateCard(
    nextDate: LocalDate,
    nextDepSec: Int?,
    isOneUi: Boolean,
    onJump: () -> Unit
) {
    val dateText = nextDate.format(SlovakDateFormat.DATE_FMT)
    val labelText = if (nextDepSec != null && nextDepSec > 0) {
        stringResource(R.string.search_historic_jump_btn_time, dateText, formatGtfsTime(nextDepSec))
    } else {
        stringResource(R.string.search_historic_jump_btn, dateText)
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Text(
            text = stringResource(R.string.search_historic_none_on_day_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.search_historic_none_on_day_sub, dateText),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (isOneUi) {
            OneUiPillButton(
                text = labelText,
                icon = Icons.Default.Event,
                primary = true,
                onClick = onJump
            )
        } else {
            Button(onClick = onJump) {
                Icon(Icons.Default.Event, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(labelText)
            }
        }
    }
    if (isOneUi) {
        OneUiFocusBlock { content() }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    }
}

@Composable
private fun HistoricNotFoundAnywhereCard(
    isOneUi: Boolean,
    hasStationFilter: Boolean,
    onClearStations: () -> Unit
) {
    val content: @Composable ColumnScope.() -> Unit = {
        Text(
            text = stringResource(R.string.search_historic_not_found_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.search_historic_not_found_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hasStationFilter) {
            if (isOneUi) {
                OneUiPillButton(
                    text = stringResource(R.string.search_historic_clear_stations),
                    icon = Icons.Default.Clear,
                    outlined = true,
                    onClick = onClearStations
                )
            } else {
                OutlinedButton(onClick = onClearStations) {
                    Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.search_historic_clear_stations))
                }
            }
        }
    }
    if (isOneUi) {
        OneUiFocusBlock { content() }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    }
}

@Composable
private fun PlannedHistoricEventsSection(
    events: List<HistoricCatalogEvent>,
    fromDate: LocalDate,
    originFilter: String?,
    destFilter: String?,
    isOneUi: Boolean
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val filtered = remember(events, fromDate, originFilter, destFilter) {
        val oNorm = originFilter?.let { normalizeSk(it) }.orEmpty()
        val dNorm = destFilter?.let { normalizeSk(it) }.orEmpty()
        events.filter { ev ->
            ev.status == "planned" &&
                ev.dates.any { !it.isBefore(fromDate) } &&
                (oNorm.isEmpty() || ev.routeStops.any { normalizeSk(it.name).contains(oNorm) || oNorm.contains(normalizeSk(it.name)) }) &&
                (dNorm.isEmpty() || ev.routeStops.any { normalizeSk(it.name).contains(dNorm) || dNorm.contains(normalizeSk(it.name)) })
        }
    }
    if (filtered.isEmpty()) return

    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.search_historic_planned_title, filtered.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.search_historic_planned_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                filtered.take(25).forEach { ev ->
                    val nextDate = ev.dates.firstOrNull { !it.isBefore(fromDate) } ?: ev.dates.firstOrNull()
                    val dateStr = nextDate?.format(SlovakDateFormat.DATE_FMT).orEmpty()
                    val routeStr = ev.routeStops.joinToString(" – ") { it.name }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = if (dateStr.isNotBlank()) "$dateStr • ${ev.title}" else ev.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        if (routeStr.isNotBlank()) {
                            Text(
                                text = routeStr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (ev.rollingStock.isNotBlank()) {
                            Text(
                                text = ev.rollingStock,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        ev.fare?.takeIf { it.hasDisplayableInfo }?.let { fare ->
                            val fareSummary = if (fare.isFree) {
                                stringResource(R.string.historic_fare_free)
                            } else if (fare.tiers.isNotEmpty()) {
                                fare.tiers.joinToString(" • ") { tier ->
                                    val lbl = HistoricFareResolver.tierDisplayLabel(context, tier)
                                    val pricePart = when {
                                        tier.category == HistoricFareCategory.FREE -> context.getString(R.string.historic_fare_free)
                                        tier.price != null -> HistoricFareResolver.formatAmount(tier.price, fare.currency)
                                        tier.roundTripPrice != null -> context.getString(
                                            R.string.historic_fare_return_suffix,
                                            HistoricFareResolver.formatAmount(tier.roundTripPrice, fare.currency)
                                        )
                                        else -> ""
                                    }
                                    if (pricePart.isNotBlank()) "$lbl $pricePart" else lbl
                                }
                            } else {
                                fare.note
                            }
                            if (fareSummary.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.historic_fare_planned_prefix, fareSummary),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.search_historic_times_pending),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            if (ev.url.isNotBlank()) {
                                TextButton(
                                    onClick = { CarrierLauncher.openUrlOrCarrier(context, ev.url, Carrier.HISTORIC) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text(ev.organizer.ifBlank { stringResource(R.string.search_historic_open_club) })
                                }
                            }
                        }
                    }
                    if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
                }
            }
        }
    }
    if (isOneUi) {
        OneUiFocusBlock { content() }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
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
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isSlovakStop = remember(stop.id) { ZsrStationInfoParser.computeZsrStationId(stop.id) != null }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                Icon(TrainDepartureBoardIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.search_board_title, stop.name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = pluralStringResource(R.plurals.search_board_subtitle, departures.size, departures.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onOpenStationInfo) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = stringResource(R.string.cd_station_info, stop.name),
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
                                text = stringResource(R.string.search_live_board_zsr_short),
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
                                Text(stringResource(R.string.search_live_board_zsr_long))
                            }
                        }
                    }
                    item {
                        val mapLabel = stringResource(R.string.search_live_train_map)
                        if (isOneUi) {
                            OneUiPillButton(
                                text = mapLabel,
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
                                Text(mapLabel)
                            }
                        }
                    }
                }
            }
            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
            if (departures.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.search_board_empty))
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
                        val rowA11y = stringResource(R.string.search_board_row_a11y, depTimeStr, trainText, carrier.shortLabel, dep.headsign) +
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
    val hoodMain = if (isDark) lerp(scheme.primaryContainer, scheme.primary, 0.28f) else scheme.primary
    val cabMain = lerp(hoodMain, Color.White, if (isDark) 0.14f else 0.12f)
    val hoodHighlight = lerp(hoodMain, Color.White, 0.22f)
    val hoodShadow = lerp(hoodMain, Color.Black, if (isDark) 0.28f else 0.24f)
    val hoodDeep = lerp(hoodMain, Color.Black, if (isDark) 0.44f else 0.38f)
    val grilleSlat = lerp(hoodDeep, Color.White, if (isDark) 0.26f else 0.22f)

    val stripe = if (isDark) {
        lerp(scheme.onPrimaryContainer, Color(0xFFFFFDF7), 0.40f)
    } else {
        lerp(scheme.primaryContainer, Color(0xFFFFFDF7), 0.55f)
    }

    val frameMain = if (isDark) lerp(scheme.tertiaryContainer, scheme.tertiary, 0.32f) else scheme.tertiary
    val handrail = lerp(frameMain, Color.White, if (isDark) 0.14f else 0.08f)
    val frameHighlight = lerp(frameMain, Color.White, if (isDark) 0.22f else 0.24f)
    val numberPlate = if (isDark) lerp(frameMain, Color.Black, 0.08f) else frameMain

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
        numberPlate = numberPlate,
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
private fun CmeliakLoadingVisual(
    modifier: Modifier = Modifier,
    isWinter: Boolean = AppIconManager.isWinterSeason()
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val trackPhase: Float
    val bob: Float
    val snowPhase: Float
    if (reducedMotion) {
        trackPhase = 0.25f
        bob = 0f
        snowPhase = 0.35f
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
        val animatedSnow by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "winter_snow_phase"
        )
        trackPhase = animatedPhase
        bob = animatedBob
        snowPhase = animatedSnow
    }

    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { resolveCmeliakLoadingPalette(scheme) }
    val isDark = scheme.background.luminance() < 0.5f
    val smokeColor = if (isDark) lerp(scheme.onSurfaceVariant, Color.White, 0.32f) else scheme.onSurfaceVariant
    val flakeColor = if (isDark) Color(0xFFF0F7FF) else Color(0xFF7CA7CE)
    val snowCapFill = if (isDark) Color(0xFFF4F9FF) else Color(0xFFFFFFFF)
    val snowCapBorder = if (isDark) Color.Transparent else Color(0xFF9BB9D6)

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

        if (isWinter) {
            // Subtle snow accumulation along the roofs and railbed
            val snowBorderStroke = if (snowCapBorder != Color.Transparent) Stroke(width = 0.65f * u) else null
            val cabSnow = Path().apply {
                moveTo(vx(39.0f), vy(35.4f, bodyDy))
                lineTo(vx(39.3f), vy(34.1f, bodyDy))
                lineTo(vx(51.6f), vy(34.1f, bodyDy))
                lineTo(vx(52.0f), vy(35.4f, bodyDy))
                close()
            }
            val shortHoodSnow = Path().apply {
                moveTo(vx(27.5f), vy(39.5f, bodyDy))
                lineTo(vx(28.0f), vy(38.4f, bodyDy))
                lineTo(vx(39.4f), vy(38.4f, bodyDy))
                lineTo(vx(39.4f), vy(39.5f, bodyDy))
                close()
            }
            val longHoodSnow = Path().apply {
                moveTo(vx(57.2f), vy(37.8f, bodyDy))
                lineTo(vx(57.5f), vy(36.9f, bodyDy))
                lineTo(vx(67.8f), vy(36.9f, bodyDy))
                lineTo(vx(68.0f), vy(37.8f, bodyDy))
                close()
            }
            val fanSnow = Path().apply {
                moveTo(vx(68.2f), vy(36.4f, bodyDy))
                lineTo(vx(68.6f), vy(35.4f, bodyDy))
                lineTo(vx(77.4f), vy(35.4f, bodyDy))
                lineTo(vx(77.8f), vy(36.4f, bodyDy))
                close()
            }
            listOf(cabSnow, shortHoodSnow, longHoodSnow, fanSnow).forEach { cap ->
                drawPath(cap, snowCapFill)
                if (snowBorderStroke != null) {
                    drawPath(cap, snowCapBorder, style = snowBorderStroke)
                }
            }

            // Soft snow patches resting near the track sleepers
            drawRoundRect(
                color = flakeColor.copy(alpha = if (isDark) 0.24f else 0.30f),
                topLeft = Offset(w * 0.05f, railY + 4.8f.dp.toPx()),
                size = Size(w * 0.90f, 2.2f.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )

            // Gentle diagonal snowfall (drifting backward as Čmeliak moves right)
            for (idx in 0 until 18) {
                val baseSeedX = ((idx * 73 + 17) % 100) / 100f
                val baseSeedY = ((idx * 41 + 9) % 100) / 100f
                val speed = 0.85f + (idx % 3) * 0.28f
                val pyFraction = (baseSeedY + snowPhase * speed) % 1f
                val pxFraction = ((baseSeedX - snowPhase * 0.34f * speed) % 1f + 1f) % 1f
                val fx = w * (0.04f + 0.92f * pxFraction) + kotlin.math.sin((snowPhase * 2f * PI + idx).toDouble()).toFloat() * 3.5f * u
                val fy = h * (0.06f + 0.84f * pyFraction)
                val radius = (1.0f + (idx % 4) * 0.35f) * u
                val fadeEdge = when {
                    pyFraction < 0.10f -> pyFraction / 0.10f
                    pyFraction > 0.88f -> ((1f - pyFraction) / 0.12f).coerceAtLeast(0f)
                    else -> 1f
                }
                val alpha = (0.45f + (idx % 3) * 0.16f) * fadeEdge
                drawCircle(
                    color = flakeColor.copy(alpha = alpha),
                    radius = radius,
                    center = Offset(fx, fy)
                )
            }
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
    val stopRowCd = stringResource(R.string.search_stop_row_a11y, label, stopName)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = stopRowCd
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
                    contentDescription = stringResource(R.string.cd_clear_stop, label),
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
                    contentDescription = stringResource(R.string.cd_stop_info, stopName),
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
    referenceDate: LocalDate? = null,
    discountProfile: ZsskDiscountProfile,
    historicEventsById: Map<String, HistoricCatalogEvent> = emptyMap(),
    disruptions: List<TrainDisruption>,
    railNetworkReady: Boolean,
    isPinnedToNowBar: Boolean,
    onPinToNowBar: () -> Unit,
    onOpenItinerary: () -> Unit,
    onBuyInWebShop: () -> Unit,
    onSearchReturn: () -> Unit,
    onSaveHistoricJourney: () -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }
    val largeFont = isLargeFontScale()
    val railTrackGraph: RailTrackGraph? = remember(railNetworkReady) {
        RailTrackNetwork.getCached()
    }
    val matchedDisruptions = remember(journey, disruptions) {
        DisruptionMatcher.matchForJourney(journey, disruptions)
    }
    val tariff = remember(journey, discountProfile, railTrackGraph) {
        ZsskTariffCalculator.estimateForJourney(journey, discountProfile, railTrackGraph)
    }
    val matchedHistoricFare = remember(journey, historicEventsById) {
        HistoricFareResolver.findMatchingEvent(journey, historicEventsById)
            ?.fare
            ?.takeIf { it.hasDisplayableInfo }
    }
    val resolvedHistoricFare = remember(matchedHistoricFare, discountProfile) {
        matchedHistoricFare?.let { HistoricFareResolver.resolve(it, discountProfile) }
    }
    val context = LocalContext.current
    val durH = journey.durationMinutes / 60
    val durM = journey.durationMinutes % 60
    val durStr = if (durH > 0) {
        stringResource(R.string.search_duration_hm, durH, durM)
    } else {
        stringResource(R.string.search_duration_m, durM)
    }
    val depStr = formatGtfsTime(journey.depSec)
    val arrStr = formatGtfsTime(journey.arrSec)
    val trainSummaryA11y = remember(journey) {
        journey.legs.filterIsInstance<JourneyLeg.TrainLeg>().joinToString(", ") { it.trainLabel }
    }
    val transfersA11y = if (journey.transfersCount == 0) {
        stringResource(R.string.search_direct_a11y)
    } else {
        pluralStringResource(R.plurals.search_transfers_a11y, journey.transfersCount, journey.transfersCount)
    }
    val tariffChipText = if (!tariff.hasZsskLegs && resolvedHistoricFare != null) {
        val pricePart = when {
            resolvedHistoricFare.isFree -> context.getString(R.string.historic_fare_free)
            resolvedHistoricFare.oneWayPrice != null ->
                HistoricFareResolver.formatAmount(resolvedHistoricFare.oneWayPrice, resolvedHistoricFare.currency)
            resolvedHistoricFare.roundTripPrice != null -> context.getString(
                R.string.historic_fare_return_suffix,
                HistoricFareResolver.formatAmount(resolvedHistoricFare.roundTripPrice, resolvedHistoricFare.currency)
            )
            else -> null
        }
        val tierLabel = resolvedHistoricFare.matchedTier?.let { HistoricFareResolver.tierDisplayLabel(context, it) }
        when {
            pricePart == null -> tariff.formatChipText(context)
            resolvedHistoricFare.fellBackFromProfile != null && tierLabel != null ->
                context.getString(R.string.historic_fare_chip_fallback_with_km, pricePart, tierLabel, tariff.estimatedKm)
            else ->
                context.getString(R.string.historic_fare_chip_with_km, pricePart, tariff.estimatedKm)
        }
    } else {
        tariff.formatChipText(context)
    }
    val tariffA11yText = if (!tariff.hasZsskLegs && resolvedHistoricFare != null) {
        tariffChipText
    } else {
        tariff.formatAccessibleDescription(context)
    }
    val cardA11ySummary = buildString {
        append(context.getString(R.string.search_card_a11y, depStr, journey.origin.name, arrStr, journey.destination.name, durStr, transfersA11y))
        append(", ")
        if (trainSummaryA11y.isNotBlank()) {
            append(context.getString(R.string.search_card_a11y_trains, trainSummaryA11y))
            append(", ")
        }
        append(tariffA11yText)
        if (journey.isWheelchairAccessible) {
            append(", ")
            append(context.getString(R.string.search_card_a11y_wheelchair))
        }
        if (matchedDisruptions.isNotEmpty()) {
            append(". ")
            append(context.getString(R.string.search_card_a11y_disruption))
        }
    }
    val cardStateDesc = if (expanded) stringResource(R.string.cd_state_expanded) else stringResource(R.string.cd_state_collapsed)
    val durationTransfersChip = if (journey.transfersCount == 0) {
        stringResource(R.string.search_duration_direct, durStr)
    } else {
        pluralStringResource(R.plurals.search_duration_transfers, journey.transfersCount, durStr, journey.transfersCount)
    }

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.padding(if (isOneUi) 16.dp else 14.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription = cardA11ySummary
                        stateDescription = cardStateDesc
                    }
            ) {
                val showNextDayDateBadge = referenceDate != null && journey.date != referenceDate
                val nextDayDateBadgeLabel = if (showNextDayDateBadge) {
                    SlovakDateFormat.formatShortWeekdayDayMonth(journey.date, Locale.getDefault())
                } else ""
                if (showNextDayDateBadge) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = nextDayDateBadgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (largeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "$depStr → $arrStr",
                            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = durationTransfersChip,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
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
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = durationTransfersChip,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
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
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                stringResource(R.string.search_walk_chip, leg.distanceMeters),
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
                            text = tariffChipText,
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
                                contentDescription = stringResource(R.string.cd_wheelchair_accessible),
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
                val visibleAlerts = if (expanded) matchedDisruptions else listOf(matchedDisruptions.first())
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        visibleAlerts.forEachIndexed { alertIdx, alert ->
                            if (alertIdx > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.2f)
                                )
                            }
                            val timestamp = formatPlannedClosureWindow(context, alert)
                            val badgeText = buildString {
                                append(alert.shortBadge(context))
                                if (!expanded && matchedDisruptions.size > 1) {
                                    append(" (+${matchedDisruptions.size - 1})")
                                }
                            }
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.weight(1f, fill = false)
                                    ) {
                                        Icon(
                                            imageVector = alert.severity.badgeIcon(),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                    if (!largeFont && timestamp.isNotBlank()) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = timestamp,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                                if (largeFont && timestamp.isNotBlank()) {
                                    Text(
                                        text = timestamp,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                    )
                                }
                                if (expanded) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = formatDisruptionBodyForDisplay(alert, includeSectionPrefix = true),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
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
                                        text = stringResource(R.string.search_transfer_wait, waitMin, leg.fromStop.name),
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
                                    val dirText = stringResource(
                                        R.string.search_train_direction,
                                        leg.trip.headsign.ifBlank { leg.toStop.name },
                                        leg.trip.route.agencyName
                                    )
                                    Text(
                                        text = buildString {
                                            if (leg.trip.route.longName.isNotBlank()) append("${leg.trip.route.longName} • ")
                                            append(dirText)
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
                                        text = stringResource(
                                            R.string.search_walk_leg_desc,
                                            leg.fromStop.name,
                                            leg.toStop.name,
                                            leg.distanceMeters
                                        ),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    val trainLegs = remember(journey) {
                        journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
                    }
                    val trainCarriers = remember(trainLegs) {
                        trainLegs.map { Carrier.detect(it.trip.route, it.trainLabel, it.trip.headsign) }.distinct()
                    }
                    val historicLegs = remember(trainLegs) {
                        trainLegs.filter { SearchFilterOptions.isHistoricTrip(it.trip) }
                    }
                    val isHistoricJourney = historicLegs.isNotEmpty()
                    val primaryHistoricUrl = historicLegs.firstOrNull()?.trip?.route?.agencyUrl.orEmpty()
                    val primaryHistoricCarrier = remember(historicLegs) {
                        historicLegs.firstOrNull()?.let { Carrier.detect(it.trip.route, it.trainLabel, it.trip.headsign) }
                            ?: Carrier.HISTORIC
                    }
                    val hasZssk = trainCarriers.contains(Carrier.ZSSK)
                    val externalCarriers = trainCarriers.filter { !it.usesBuiltInWebShop }
                    val saveRecordLabel = stringResource(R.string.search_action_save_historic_record)
                    val clubLinkLabel = primaryHistoricCarrier.shortLabel

                    if (matchedHistoricFare != null && resolvedHistoricFare != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.historic_fare_section_title),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (matchedHistoricFare.isFree) {
                                    Text(
                                        text = stringResource(R.string.historic_fare_free),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                } else {
                                    matchedHistoricFare.tiers.forEach { tier ->
                                        val isMatched = tier == resolvedHistoricFare.matchedTier
                                        val lbl = HistoricFareResolver.tierDisplayLabel(context, tier)
                                        val priceParts = buildList {
                                            if (tier.category == HistoricFareCategory.FREE) {
                                                add(context.getString(R.string.historic_fare_free))
                                            } else if (tier.price != null) {
                                                add(HistoricFareResolver.formatAmount(tier.price, matchedHistoricFare.currency))
                                            }
                                            if (tier.roundTripPrice != null) {
                                                add(
                                                    context.getString(
                                                        R.string.historic_fare_return_suffix,
                                                        HistoricFareResolver.formatAmount(tier.roundTripPrice, matchedHistoricFare.currency)
                                                    )
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = lbl,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = if (isMatched) FontWeight.Bold else FontWeight.Normal,
                                                color = if (isMatched) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = priceParts.joinToString(" • "),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = if (isMatched) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isMatched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    val fallbackProfile = resolvedHistoricFare.fellBackFromProfile
                                    val matchedTierLabel = resolvedHistoricFare.matchedTier?.let {
                                        HistoricFareResolver.tierDisplayLabel(context, it)
                                    }
                                    if (fallbackProfile != null && matchedTierLabel != null) {
                                        Text(
                                            text = stringResource(
                                                R.string.historic_fare_profile_not_offered,
                                                stringResource(fallbackProfile.shortLabelRes),
                                                matchedTierLabel
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                    } else if (!matchedHistoricFare.standardDiscountsApply) {
                                        Text(
                                            text = stringResource(R.string.historic_fare_no_standard_discounts),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (matchedHistoricFare.note.isNotBlank()) {
                                    Text(
                                        text = matchedHistoricFare.note,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    val pinNowBarCd = if (isPinnedToNowBar) {
                        stringResource(R.string.cd_nowbar_active_tap_cancel)
                    } else {
                        stringResource(R.string.cd_nowbar_pin_trip)
                    }
                    val returnBtnLabel = stringResource(R.string.search_action_return)
                    val itineraryBtnLabel = stringResource(R.string.search_action_itinerary)
                    val buyBtnLabel = stringResource(R.string.search_action_buy)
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
                                    contentDescription = pinNowBarCd,
                                    tint = if (isPinnedToNowBar) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            OneUiPillButton(
                                text = returnBtnLabel,
                                icon = Icons.Default.SwapHoriz,
                                outlined = true,
                                compact = true,
                                onClick = onSearchReturn
                            )
                            OneUiPillButton(
                                text = itineraryBtnLabel,
                                icon = Icons.Default.Map,
                                outlined = true,
                                compact = true,
                                onClick = onOpenItinerary
                            )
                            if (isHistoricJourney) {
                                OneUiPillButton(
                                    text = saveRecordLabel,
                                    icon = Icons.Default.BookmarkAdd,
                                    outlined = hasZssk,
                                    primary = !hasZssk,
                                    compact = true,
                                    onClick = onSaveHistoricJourney
                                )
                            }
                            if (hasZssk) {
                                OneUiPillButton(
                                    text = buyBtnLabel,
                                    icon = Icons.Default.ShoppingCart,
                                    primary = true,
                                    compact = true,
                                    onClick = onBuyInWebShop
                                )
                            } else if (isHistoricJourney) {
                                OneUiPillButton(
                                    text = clubLinkLabel,
                                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                                    outlined = true,
                                    compact = true,
                                    onClick = { CarrierLauncher.openUrlOrCarrier(context, primaryHistoricUrl, primaryHistoricCarrier) }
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
                                        contentDescription = pinNowBarCd,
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
                                        contentDescription = pinNowBarCd,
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
                                Text(returnBtnLabel, maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onOpenItinerary,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(itineraryBtnLabel, maxLines = 1, softWrap = false)
                            }
                            if (isHistoricJourney) {
                                OutlinedButton(
                                    onClick = onSaveHistoricJourney,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(saveRecordLabel, maxLines = 1, softWrap = false)
                                }
                            }
                            if (hasZssk) {
                                Button(
                                    onClick = onBuyInWebShop,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.ShoppingCart, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(buyBtnLabel, maxLines = 1, softWrap = false)
                                }
                            } else if (isHistoricJourney) {
                                FilledTonalButton(
                                    onClick = { CarrierLauncher.openUrlOrCarrier(context, primaryHistoricUrl, primaryHistoricCarrier) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(clubLinkLabel, maxLines = 1, softWrap = false)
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

@Composable
private fun PaginationEdgeButton(
    label: String,
    isEarlier: Boolean,
    isOneUi: Boolean,
    onClick: () -> Unit
) {
    val icon = if (isEarlier) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        if (isOneUi) {
            OneUiChipPill(
                label = label,
                leadingIcon = icon,
                onClick = onClick
            )
        } else {
            FilledTonalButton(
                onClick = onClick,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun CommuterDisruptionAlertBanner(
    alerts: List<Pair<sk.cmeliak.app.trip.CommuterTrainSubscription, TrainDisruption>>,
    isOneUi: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val first = alerts.first()
    val extra = if (alerts.size > 1) {
        pluralStringResource(R.plurals.search_commuter_extra, alerts.size - 1, alerts.size - 1)
    } else ""
    Surface(
        onClick = onClick,
        shape = if (isOneUi) RoundedCornerShape(22.dp) else MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        R.string.search_commuter_banner,
                        first.first.trainCode,
                        first.second.shortBadge(context),
                        extra
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = first.second.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopPickerSheet(
    title: String,
    recentStops: List<Stop>,
    onClearRecentStops: () -> Unit,
    searchStops: (String) -> List<Stop>,
    onPickNearestStop: () -> Unit = {},
    onSelect: (Stop) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val initialHubs = remember(searchStops) { searchStops("") }
    val results by produceState(initialValue = initialHubs, query) {
        if (query.isBlank()) {
            value = initialHubs
        } else {
            kotlinx.coroutines.delay(40)
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                searchStops(query)
            }
        }
    }
    val uniqueRecentStops = remember(recentStops) { recentStops.distinctBy { it.id } }
    val recentIds = remember(uniqueRecentStops) { uniqueRecentStops.map { it.id }.toSet() }
    val hubResults = remember(query, results, recentIds) {
        val base = if (query.isBlank() && recentIds.isNotEmpty()) {
            results.filterNot { it.id in recentIds }
        } else {
            results
        }
        base.distinctBy { it.id }
    }

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                placeholder = { Text(stringResource(R.string.search_stop_picker_hint)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            val nearestStopLabel = stringResource(R.string.search_use_nearest_gps)
            if (isOneUi) {
                OneUiChipPill(
                    onClick = onPickNearestStop,
                    leadingIcon = Icons.Default.MyLocation,
                    label = nearestStopLabel
                )
            } else {
                AssistChip(
                    onClick = onPickNearestStop,
                    leadingIcon = {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text(nearestStopLabel) }
                )
            }
            Spacer(Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (query.isBlank() && uniqueRecentStops.isNotEmpty()) {
                    item(key = "recent_stops_hdr") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.search_recent_stations),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(
                                onClick = onClearRecentStops,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Text(stringResource(R.string.common_delete), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    items(uniqueRecentStops, key = { "recent_${it.id}" }) { stop ->
                        ListItem(
                            headlineContent = { Text(stop.name, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text("UIC ${stop.id}") },
                            leadingContent = {
                                Icon(
                                    Icons.Default.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            colors = ListItemDefaults.colors(
                                containerColor = if (isOneUi) Color.Transparent else ListItemDefaults.colors().containerColor
                            ),
                            modifier = Modifier.clickable { onSelect(stop) }
                        )
                        if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
                    }
                    if (hubResults.isNotEmpty()) {
                        item(key = "hub_stops_hdr") {
                            Text(
                                text = stringResource(R.string.search_major_hubs),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                            )
                        }
                    }
                }
                items(hubResults, key = { it.id }) { stop ->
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
                label = stringResource(R.string.search_tab_outbound, outboundCount),
                modifier = Modifier.weight(1f)
            )
            OneUiOutlinedPillItem(
                selected = viewingReturn,
                onClick = { onSelectReturn(true) },
                label = stringResource(R.string.search_tab_return_short, returnCount),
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
                label = { Text(stringResource(R.string.search_tab_outbound, outboundCount)) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = viewingReturn,
                onClick = { onSelectReturn(true) },
                label = { Text(stringResource(R.string.search_tab_return_long, returnCount)) },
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
    showHistoricFilter: Boolean = false,
    onDismiss: () -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                stringResource(R.string.adv_search_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // Return trip & transfer section
            Text(
                stringResource(R.string.adv_section_transfers),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = stringResource(R.string.adv_return_trip_title),
                subtitle = stringResource(R.string.adv_return_trip_sub),
                checked = returnTripEnabled,
                onCheckedChange = onToggleReturnTrip
            )
            SwitchSettingRow(
                title = stringResource(R.string.adv_direct_only_title),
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
            Text(stringResource(R.string.adv_max_transfers_label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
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

            val minTransferLabel = stringResource(R.string.adv_time_minutes, filters.minTransferMinutes)
            val maxTransferLabel = if (filters.maxTransferMinutes >= 60) {
                stringResource(R.string.adv_time_hours, filters.maxTransferMinutes / 60)
            } else {
                stringResource(R.string.adv_time_minutes, filters.maxTransferMinutes)
            }
            Text(
                stringResource(R.string.adv_transfer_time_range, minTransferLabel, maxTransferLabel),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(stringResource(R.string.adv_min_wait_label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SearchFilterOptions.MIN_TRANSFER_PRESETS.forEach { mins ->
                    val presetLabel = stringResource(R.string.adv_time_minutes, mins)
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
                            label = presetLabel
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
                            label = { Text(presetLabel) }
                        )
                    }
                }
            }
            Text(stringResource(R.string.adv_max_wait_label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SearchFilterOptions.MAX_TRANSFER_PRESETS.forEach { mins ->
                    val label = if (mins >= 60) {
                        stringResource(R.string.adv_time_hours, mins / 60)
                    } else {
                        stringResource(R.string.adv_time_minutes, mins)
                    }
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
                title = stringResource(R.string.adv_exact_stops_title),
                subtitle = stringResource(R.string.adv_exact_stops_sub),
                checked = filters.exactStopsOnly,
                onCheckedChange = { exact -> onUpdateFilters { it.copy(exactStopsOnly = exact) } }
            )

            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()

            // Walking transfer section (200 m .. 1400 m in 200 m increments)
            Text(
                stringResource(R.string.adv_section_walking),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = stringResource(R.string.adv_allow_walk_title),
                subtitle = stringResource(R.string.adv_allow_walk_sub),
                checked = filters.allowWalkTransfers,
                onCheckedChange = { allow -> onUpdateFilters { it.copy(allowWalkTransfers = allow) } }
            )
            if (filters.allowWalkTransfers) {
                Text(
                    stringResource(R.string.adv_max_walk_distance, filters.maxWalkMeters),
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
                stringResource(R.string.adv_section_services),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = stringResource(R.string.adv_wheelchair_title),
                subtitle = stringResource(R.string.adv_wheelchair_sub),
                checked = filters.wheelchairOnly,
                onCheckedChange = { wc -> onUpdateFilters { it.copy(wheelchairOnly = wc) } }
            )

            if (showHistoricFilter) {
                if (isOneUi) OneUiInsetDivider() else HorizontalDivider()
                Text(
                    stringResource(R.string.adv_section_historic),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        HistoricFilterMode.INCLUDE to R.string.search_historic_mode_include,
                        HistoricFilterMode.ONLY to R.string.search_historic_mode_only,
                        HistoricFilterMode.EXCLUDE to R.string.search_historic_mode_exclude
                    ).forEach { (mode, labelRes) ->
                        val selected = filters.historicFilterMode == mode
                        if (isOneUi) {
                            OneUiChipPill(
                                selected = selected,
                                onClick = { onUpdateFilters { it.copy(historicFilterMode = mode) } },
                                label = stringResource(labelRes)
                            )
                        } else {
                            FilterChip(
                                selected = selected,
                                onClick = { onUpdateFilters { it.copy(historicFilterMode = mode) } },
                                label = { Text(stringResource(labelRes)) }
                            )
                        }
                    }
                }
            }

            if (LocalAppUiStyle.current == AppUiStyle.ONE_UI) OneUiInsetDivider() else HorizontalDivider()

            // Train types section
            val allSelected = filters.allowedCategories.size == TrainCategory.entries.size
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    stringResource(R.string.adv_section_train_types),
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
                    Text(if (allSelected) stringResource(R.string.common_deselect_all) else stringResource(R.string.common_select_all))
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrainCategory.entries.forEach { cat ->
                    val checked = cat in filters.allowedCategories
                    val catTitle = stringResource(cat.titleRes)
                    val catCode = cat.codeLabelRes?.let { stringResource(it) } ?: cat.codeLabel
                    val catChipLabel = "$catTitle ($catCode)"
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
                            label = catChipLabel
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
                            label = { Text(catChipLabel) }
                        )
                    }
                }
            }

            if (isOneUi) OneUiInsetDivider() else HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val resetLabel = stringResource(R.string.adv_reset_defaults)
                val doneLabel = stringResource(R.string.common_done)
                if (isOneUi) {
                    OneUiPillButton(
                        text = resetLabel,
                        onClick = onResetDefaults,
                        modifier = Modifier.weight(1f)
                    )
                    OneUiPillButton(
                        text = doneLabel,
                        primary = true,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    OutlinedButton(
                        onClick = onResetDefaults,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(resetLabel, maxLines = 1)
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(doneLabel)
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
