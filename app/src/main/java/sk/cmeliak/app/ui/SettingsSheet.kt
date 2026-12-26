package sk.cmeliak.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import sk.cmeliak.app.gtfs.HistoricCarrierScope
import sk.cmeliak.app.gtfs.TimetableFeedKind
import java.util.Locale
import kotlin.math.roundToInt
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsAutoCheckPolicy
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.system.AppIconOption
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.BatteryReliabilityHelper
import sk.cmeliak.app.trip.CalendarExporter
import sk.cmeliak.app.trip.NowBarAccentMode
import sk.cmeliak.app.trip.NowBarAccentPalette
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.TripAlarmReceiver
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.OneUiSettingsGroup
import sk.cmeliak.app.ui.theme.OneUiSettingsRow
import sk.cmeliak.app.ui.theme.OneUiSwitch
import sk.cmeliak.app.ui.theme.OneUiSwitchRow
import sk.cmeliak.app.ui.theme.OneUiThickPillSlider
import sk.cmeliak.app.ui.theme.oneUiRecoilScale
import sk.cmeliak.app.webview.ZsskAccountStatus
import sk.cmeliak.app.webview.ZsskCredentials
import sk.cmeliak.app.webview.ZsskDiscountPreference
import sk.cmeliak.app.webview.ZsskSeatReservationPreference
import sk.cmeliak.app.webview.ZsskTicketPreferences
import sk.cmeliak.app.webview.ZsskTravelClassPreference

enum class SettingsCategory(@StringRes val titleRes: Int) {
    APPEARANCE(R.string.settings_cat_appearance_title),
    LIVE_TRIP(R.string.settings_cat_live_title),
    DATA_TIMETABLES(R.string.settings_cat_data_title),
    ZSSK_ESHOP(R.string.settings_cat_zssk_title),
    STATS_WRAPPED(R.string.settings_cat_stats_title),
    ABOUT_LICENSES(R.string.settings_cat_about_title)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAndTestSheet(
    uiStyle: AppUiStyle,
    onChangeUiStyle: (AppUiStyle) -> Unit,
    selectedAppIcon: AppIconOption,
    onSelectAppIcon: (AppIconOption) -> Unit,
    autoPinNowBar: Boolean,
    onToggleAutoPinNowBar: (Boolean) -> Unit,
    smartDelayGpsEnabled: Boolean,
    onToggleSmartDelayGps: (Boolean) -> Unit,
    smartDelayAllowInPowerSave: Boolean,
    onToggleSmartDelayAllowInPowerSave: (Boolean) -> Unit,
    smartDelayExactAlarmsEnabled: Boolean,
    onToggleSmartDelayExactAlarms: (Boolean) -> Unit,
    smartDelayExactInPowerSave: Boolean,
    onToggleSmartDelayExactInPowerSave: (Boolean) -> Unit,
    smartDelayMinConfidencePercent: Int,
    onChangeSmartDelayMinConfidence: (Int) -> Unit,
    smartDelayMinDelayMinutes: Int,
    onChangeSmartDelayMinDelayMinutes: (Int) -> Unit,
    lockscreenPublicNowBar: Boolean,
    onToggleLockscreenPublicNowBar: (Boolean) -> Unit,
    showCarrierLinkInNowBar: Boolean,
    onToggleShowCarrierLinkInNowBar: (Boolean) -> Unit,
    nowBarAccentMode: NowBarAccentMode,
    onChangeNowBarAccentMode: (NowBarAccentMode) -> Unit,
    nowBarCmeliakSwatchIndex: Int,
    onChangeNowBarCmeliakSwatchIndex: (Int) -> Unit,
    showHeaderZsskButton: Boolean,
    onToggleShowHeaderZsskButton: (Boolean) -> Unit,
    showWebShopTab: Boolean,
    onToggleShowWebShopTab: (Boolean) -> Unit,
    showPerLegAlarmButtons: Boolean,
    onToggleShowPerLegAlarmButtons: (Boolean) -> Unit,
    showStationNavigationButtons: Boolean,
    onToggleShowStationNavigationButtons: (Boolean) -> Unit,
    showAlightingConnections: Boolean,
    onToggleShowAlightingConnections: (Boolean) -> Unit,
    personalStatsEnabled: Boolean,
    onTogglePersonalStats: (Boolean) -> Unit,
    onOpenPersonalStats: () -> Unit,
    activeWrappedPeriod: WrappedPeriod?,
    onOpenWrapped: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    activeDisruptionSourcesCount: Int,
    onOpenDisruptionSettings: () -> Unit,
    accountStatus: ZsskAccountStatus,
    onLoadCredentials: suspend () -> ZsskCredentials,
    zsskTicketPrefs: ZsskTicketPreferences,
    onUpdateZsskTicketPrefs: (ZsskTicketPreferences) -> Unit,
    isNowBarActive: Boolean,
    feedInfoText: String,
    isUpdatingGtfs: Boolean,
    slovakRailEnabled: Boolean = true,
    hasDownloadedSlovakRail: Boolean = false,
    slovakCachedSizeBytes: Long = 0L,
    hasDownloadedCzechRail: Boolean = false,
    czechCachedSizeBytes: Long = 0L,
    czechRailEnabled: Boolean,
    isUpdatingCzechGtfs: Boolean,
    czechFeedInfoText: String,
    historicRailEnabled: Boolean = false,
    hasDownloadedHistoricRail: Boolean = false,
    historicCachedSizeBytes: Long = 0L,
    isUpdatingHistoricGtfs: Boolean = false,
    historicFeedInfoText: String = "",
    historicGtfsUpdateAvailable: Boolean = false,
    historicCarrierScope: HistoricCarrierScope = HistoricCarrierScope.BOTH,
    gtfsAutoCheckPolicy: GtfsAutoCheckPolicy,
    onChangeGtfsAutoCheckPolicy: (GtfsAutoCheckPolicy) -> Unit,
    skGtfsUpdateAvailable: Boolean = false,
    czGtfsUpdateAvailable: Boolean = false,
    onSaveCredentials: (String, String, Boolean) -> Unit,
    onClearCredentials: () -> Unit,
    onClearWebShopCache: () -> Unit,
    onUpdateGtfs: () -> Unit,
    onToggleSlovakRail: (Boolean) -> Unit = {},
    onToggleCzechRail: (Boolean) -> Unit,
    onUpdateCzechGtfs: () -> Unit,
    onToggleHistoricRail: (Boolean) -> Unit = {},
    onUpdateHistoricGtfs: () -> Unit = {},
    onSelectHistoricCarrierScope: (HistoricCarrierScope) -> Unit = {},
    onDeleteSlovakGtfs: () -> Unit = {},
    onDeleteCzechGtfs: () -> Unit = {},
    onDeleteHistoricGtfs: () -> Unit = {},
    onRefreshAutoNowBar: () -> Unit = {},
    onTestNowBar: () -> Unit,
    onStopNowBar: () -> Unit,
    initialCategory: SettingsCategory? = null,
    onDismiss: () -> Unit
) {
    var activeCategory by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    var gpsAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteFeed by remember { mutableStateOf<TimetableFeedKind?>(null) }

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var autoLogin by remember(accountStatus.autoLogin) { mutableStateOf(accountStatus.autoLogin) }
    var showPassword by remember { mutableStateOf(false) }

    LaunchedEffect(slovakRailEnabled) {
        if (!slovakRailEnabled && activeCategory == SettingsCategory.ZSSK_ESHOP) {
            activeCategory = null
        }
    }

    LaunchedEffect(accountStatus.isConfigured) {
        if (accountStatus.isConfigured) {
            val loaded = onLoadCredentials()
            email = loaded.email
            password = loaded.password
            autoLogin = loaded.autoLogin
        } else {
            email = ""
            password = ""
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            password = ""
        }
    }

    val sheetContext = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lastPromotable by ActiveTripService.lastNotificationPromotable.collectAsState()
    var promotedStatus by remember { mutableStateOf(ActiveTripService.inspectPromotedStatus(sheetContext)) }
    var reliabilityStatus by remember { mutableStateOf(BatteryReliabilityHelper.inspect(sheetContext)) }
    var alarmClockModeEnabled by remember { mutableStateOf(reliabilityStatus.alarmClockModeEnabled) }
    LaunchedEffect(lastPromotable) {
        promotedStatus = ActiveTripService.inspectPromotedStatus(sheetContext)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                promotedStatus = ActiveTripService.inspectPromotedStatus(sheetContext)
                reliabilityStatus = BatteryReliabilityHelper.inspect(sheetContext)
                alarmClockModeEnabled = reliabilityStatus.alarmClockModeEnabled
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val promotedStatusSubtitle = when {
        !promotedStatus.apiSupported ->
            stringResource(R.string.settings_promoted_unsupported)
        promotedStatus.canPostPromoted && promotedStatus.hasPromotableStructure != false ->
            stringResource(R.string.settings_promoted_ok)
        promotedStatus.canPostPromoted ->
            stringResource(R.string.settings_promoted_tap)
        promotedStatus.hasPromotableStructure == true ->
            stringResource(R.string.settings_promoted_blocked_struct_ok)
        else ->
            stringResource(R.string.settings_promoted_blocked)
    }
    val promotedOk = promotedStatus.canPostPromoted && promotedStatus.hasPromotableStructure != false
    val needsLiveAttention = (promotedStatus.apiSupported && !promotedOk) ||
        !reliabilityStatus.ignoringBatteryOptimizations

    val haptic = LocalHapticFeedback.current
    val isOneUi = uiStyle == AppUiStyle.ONE_UI
    val openExternalUrl: (String) -> Unit = { url ->
        runCatching {
            sheetContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    val availableCalendarApps = remember { CalendarExporter.resolveCalendarApps(sheetContext) }
    var preferredCalendarPkg by remember { mutableStateOf(CalendarExporter.getPreferredCalendarPackage(sheetContext)) }
    var calendarMenuExpanded by remember { mutableStateOf(false) }
    val calendarLabelCounts = remember(availableCalendarApps) {
        availableCalendarApps.groupingBy { it.label.lowercase() }.eachCount()
    }
    val selectedCalendarApp = CalendarExporter.selectPreferredCalendarApp(availableCalendarApps, preferredCalendarPkg)
    val preferredCalendarSubtitle = when {
        availableCalendarApps.isEmpty() -> stringResource(R.string.settings_calendar_none)
        selectedCalendarApp == null -> stringResource(R.string.settings_calendar_always_ask)
        else -> CalendarExporter.formatCalendarOptionLabel(
            selectedCalendarApp,
            (calendarLabelCounts[selectedCalendarApp.label.lowercase()] ?: 0) > 1,
            sheetContext
        )
    }

    val calendarDropdownMenu: @Composable () -> Unit = {
        DropdownMenu(
            expanded = calendarMenuExpanded,
            onDismissRequest = { calendarMenuExpanded = false },
            modifier = Modifier.heightIn(max = 360.dp)
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.settings_calendar_always_ask)) },
                trailingIcon = {
                    if (selectedCalendarApp == null) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                onClick = {
                    preferredCalendarPkg = null
                    CalendarExporter.setPreferredCalendarPackage(sheetContext, null)
                    calendarMenuExpanded = false
                }
            )
            availableCalendarApps.forEach { app ->
                val isSelected = selectedCalendarApp?.packageName == app.packageName
                val optionLabel = CalendarExporter.formatCalendarOptionLabel(
                    app,
                    (calendarLabelCounts[app.label.lowercase()] ?: 0) > 1,
                    sheetContext
                )
                DropdownMenuItem(
                    text = { Text(optionLabel) },
                    trailingIcon = {
                        if (isSelected) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    },
                    onClick = {
                        preferredCalendarPkg = app.packageName
                        CalendarExporter.setPreferredCalendarPackage(sheetContext, app.packageName)
                        calendarMenuExpanded = false
                    }
                )
            }
        }
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        BackHandler(enabled = activeCategory != null) {
            activeCategory = null
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            // Fixed top navigation bar outside scroll container
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (activeCategory != null) 8.dp else 22.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 8.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeCategory != null) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            activeCategory = null
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_settings_back)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = if (activeCategory == null) {
                        stringResource(R.string.settings_hub_title)
                    } else {
                        stringResource(activeCategory!!.titleRes)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            AnimatedContent(
                targetState = activeCategory,
                transitionSpec = {
                    val forward = targetState != null
                    val enterOffset = if (forward) 1 else -1
                    (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 8 * enterOffset }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -it / 10 * enterOffset })
                },
                label = "settings_category_nav"
            ) { category ->
                val pageScrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(pageScrollState)
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (category) {
                        null -> {
                            val iconName = stringResource(selectedAppIcon.titleRes)
                            val feedParts = buildList {
                                if (slovakRailEnabled) add("SK")
                                if (czechRailEnabled) add("ČR")
                                if (historicRailEnabled) add(stringResource(R.string.settings_gtfs_historic_short))
                            }
                            val feedLabel = if (feedParts.isEmpty()) {
                                stringResource(R.string.settings_cat_data_feeds_sk)
                            } else {
                                feedParts.joinToString(" + ")
                            }
                            val disruptionsLabel = pluralStringResource(
                                R.plurals.settings_disruptions_sub,
                                activeDisruptionSourcesCount,
                                activeDisruptionSourcesCount
                            )
                            val travelClassLabel = stringResource(zsskTicketPrefs.travelClass.labelRes)

                            AdaptiveSettingsGroup(isOneUi = isOneUi) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_cat_appearance_title),
                                    subtitle = "${uiStyle.label} • $iconName",
                                    leadingIcon = Icons.Default.Palette,
                                    trailingContent = { SettingsChevron() },
                                    onClick = { activeCategory = SettingsCategory.APPEARANCE }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_cat_live_title),
                                    subtitle = when {
                                        needsLiveAttention -> stringResource(R.string.settings_cat_live_sub_attention)
                                        isNowBarActive -> stringResource(R.string.settings_cat_live_sub_active)
                                        else -> stringResource(R.string.settings_cat_live_sub_ok)
                                    },
                                    leadingIcon = Icons.Default.NotificationsActive,
                                    leadingTint = if (needsLiveAttention) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    trailingContent = { SettingsChevron() },
                                    onClick = { activeCategory = SettingsCategory.LIVE_TRIP }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_cat_data_title),
                                    subtitle = "$feedLabel • $disruptionsLabel",
                                    leadingIcon = Icons.Default.CloudDownload,
                                    trailingContent = { SettingsChevron() },
                                    onClick = { activeCategory = SettingsCategory.DATA_TIMETABLES }
                                )
                                if (slovakRailEnabled) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_cat_zssk_title),
                                        subtitle = if (accountStatus.isConfigured) {
                                            stringResource(R.string.settings_cat_zssk_sub_signed_in, travelClassLabel)
                                        } else {
                                            stringResource(R.string.settings_cat_zssk_sub_guest, travelClassLabel)
                                        },
                                        leadingIcon = Icons.Default.ConfirmationNumber,
                                        trailingContent = { SettingsChevron() },
                                        onClick = { activeCategory = SettingsCategory.ZSSK_ESHOP }
                                    )
                                }
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_cat_stats_title),
                                    subtitle = if (personalStatsEnabled) {
                                        stringResource(R.string.settings_cat_stats_sub_on)
                                    } else {
                                        stringResource(R.string.settings_cat_stats_sub_off)
                                    },
                                    leadingIcon = Icons.Default.BarChart,
                                    trailingContent = { SettingsChevron() },
                                    onClick = { activeCategory = SettingsCategory.STATS_WRAPPED }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_cat_about_title),
                                    subtitle = stringResource(R.string.settings_cat_about_sub),
                                    leadingIcon = Icons.Default.Info,
                                    trailingContent = { SettingsChevron() },
                                    onClick = { activeCategory = SettingsCategory.ABOUT_LICENSES }
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        SettingsCategory.APPEARANCE -> {
                            AdaptiveSettingsCard(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_appearance_heading)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (isOneUi) {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        AppUiStyle.entries.forEach { option ->
                                            val selected = option == uiStyle
                                            val pillInteraction = remember { MutableInteractionSource() }
                                            val pillBg by animateColorAsState(
                                                targetValue = when {
                                                    !selected -> Color.Transparent
                                                    isOneUi -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                                    else -> MaterialTheme.colorScheme.primaryContainer
                                                },
                                                label = "theme_pill_bg"
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .then(
                                                        if (isOneUi) {
                                                            Modifier.oneUiRecoilScale(pillInteraction, OneUiRecoilPreset.BUTTON)
                                                        } else {
                                                            Modifier
                                                        }
                                                    )
                                                    .clip(CircleShape)
                                                    .background(pillBg)
                                                    .clickable(
                                                        interactionSource = pillInteraction,
                                                        indication = LocalIndication.current
                                                    ) {
                                                        if (!selected) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onChangeUiStyle(option)
                                                        }
                                                    }
                                                    .padding(vertical = 10.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = option.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (selected) {
                                                        if (isOneUi) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        }
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AdaptiveSettingsCard(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_app_icon_heading)
                            ) {
                                AppIconPickerSection(
                                    selectedIcon = selectedAppIcon,
                                    onSelectIcon = { option ->
                                        if (option != selectedAppIcon) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectAppIcon(option)
                                        }
                                    }
                                )
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_interface_heading)
                            ) {
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(
                                        if (slovakRailEnabled) R.string.settings_header_zssk_title else R.string.settings_header_cd_title
                                    ),
                                    subtitle = stringResource(
                                        if (slovakRailEnabled) R.string.settings_header_zssk_sub else R.string.settings_header_cd_sub
                                    ),
                                    checked = showHeaderZsskButton,
                                    onCheckedChange = onToggleShowHeaderZsskButton
                                )
                                if (slovakRailEnabled) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSwitchRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_eshop_tab_title),
                                        subtitle = stringResource(R.string.settings_eshop_tab_sub),
                                        checked = showWebShopTab,
                                        onCheckedChange = onToggleShowWebShopTab
                                    )
                                }
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_leg_alarms_title),
                                    subtitle = stringResource(R.string.settings_leg_alarms_sub),
                                    checked = showPerLegAlarmButtons,
                                    onCheckedChange = onToggleShowPerLegAlarmButtons
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_station_nav_title),
                                    subtitle = stringResource(R.string.settings_station_nav_sub),
                                    checked = showStationNavigationButtons,
                                    onCheckedChange = onToggleShowStationNavigationButtons
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_alighting_connections_title),
                                    subtitle = stringResource(R.string.settings_alighting_connections_sub),
                                    checked = showAlightingConnections,
                                    onCheckedChange = onToggleShowAlightingConnections
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        SettingsCategory.LIVE_TRIP -> {
                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_live_basic_header)
                            ) {
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_autopin_title),
                                    checked = autoPinNowBar,
                                    onCheckedChange = onToggleAutoPinNowBar
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_lockscreen_route_title),
                                    subtitle = stringResource(R.string.settings_lockscreen_route_sub),
                                    checked = lockscreenPublicNowBar,
                                    onCheckedChange = onToggleLockscreenPublicNowBar
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_carrier_link_title),
                                    subtitle = stringResource(
                                        if (isOneUi) {
                                            R.string.settings_carrier_link_sub_short
                                        } else {
                                            R.string.settings_carrier_link_sub_long
                                        }
                                    ),
                                    checked = showCarrierLinkInNowBar,
                                    onCheckedChange = onToggleShowCarrierLinkInNowBar
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                NowBarAccentSelector(
                                    accentMode = nowBarAccentMode,
                                    swatchIndex = nowBarCmeliakSwatchIndex,
                                    activeIcon = selectedAppIcon,
                                    isOneUi = isOneUi,
                                    onChangeMode = onChangeNowBarAccentMode,
                                    onChangeSwatch = onChangeNowBarCmeliakSwatchIndex,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_demo_nowbar_title),
                                    subtitle = stringResource(
                                        if (isOneUi) {
                                            R.string.settings_demo_nowbar_sub_short
                                        } else {
                                            R.string.settings_demo_nowbar_sub_long
                                        }
                                    ),
                                    leadingIcon = Icons.Default.NotificationsActive,
                                    onClick = onTestNowBar
                                )
                                if (isNowBarActive) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_stop_nowbar_title),
                                        titleColor = MaterialTheme.colorScheme.error,
                                        leadingIcon = Icons.Default.Close,
                                        leadingTint = MaterialTheme.colorScheme.error,
                                        onClick = onStopNowBar
                                    )
                                }
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_live_reliability_header)
                            ) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_promoted_status_title),
                                    subtitle = promotedStatusSubtitle,
                                    leadingIcon = if (promotedOk) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                    leadingTint = if (promotedOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { ActiveTripService.openPromotedNotificationSettings(sheetContext) }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_battery_opt_title),
                                    subtitle = if (reliabilityStatus.ignoringBatteryOptimizations) {
                                        stringResource(R.string.settings_battery_opt_unrestricted)
                                    } else {
                                        stringResource(R.string.settings_battery_opt_restricted)
                                    },
                                    leadingIcon = if (reliabilityStatus.ignoringBatteryOptimizations) {
                                        Icons.Default.CheckCircle
                                    } else {
                                        Icons.Default.BatteryAlert
                                    },
                                    leadingTint = if (reliabilityStatus.ignoringBatteryOptimizations) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { BatteryReliabilityHelper.openBatteryOptimizationSettings(sheetContext) }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_alarm_clock_mode_title),
                                    subtitle = stringResource(R.string.settings_alarm_clock_mode_sub),
                                    checked = alarmClockModeEnabled,
                                    onCheckedChange = { enabled ->
                                        alarmClockModeEnabled = enabled
                                        BatteryReliabilityHelper.setAlarmClockModeEnabled(sheetContext, enabled)
                                        TripAlarmReceiver.rescheduleAllPendingAlarms(sheetContext)
                                        onRefreshAutoNowBar()
                                    }
                                )
                                if (reliabilityStatus.isXiaomiFamily) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_xiaomi_autostart_title),
                                        subtitle = stringResource(R.string.settings_xiaomi_autostart_sub),
                                        leadingIcon = Icons.Default.Autorenew,
                                        trailingContent = { SettingsExternalIcon() },
                                        onClick = { BatteryReliabilityHelper.openXiaomiAutostartSettings(sheetContext) }
                                    )
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_xiaomi_battery_title),
                                        subtitle = stringResource(R.string.settings_xiaomi_battery_sub),
                                        leadingIcon = Icons.Default.BatterySaver,
                                        trailingContent = { SettingsExternalIcon() },
                                        onClick = { BatteryReliabilityHelper.openXiaomiBatterySaverSettings(sheetContext) }
                                    )
                                }
                            }

                            AdaptiveSettingsGroup(isOneUi = isOneUi) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_live_gps_advanced_title),
                                    subtitle = if (smartDelayGpsEnabled) {
                                        stringResource(
                                            R.string.settings_live_gps_advanced_sub_on,
                                            smartDelayMinConfidencePercent,
                                            smartDelayMinDelayMinutes
                                        )
                                    } else {
                                        stringResource(R.string.settings_live_gps_advanced_sub_off)
                                    },
                                    leadingIcon = Icons.Default.Tune,
                                    trailingContent = {
                                        Icon(
                                            imageVector = if (gpsAdvancedExpanded) {
                                                Icons.Default.ExpandLess
                                            } else {
                                                Icons.Default.ExpandMore
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    onClick = { gpsAdvancedExpanded = !gpsAdvancedExpanded }
                                )
                                AnimatedVisibility(visible = gpsAdvancedExpanded) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        AdaptiveSettingsDivider(isOneUi)
                                        AdaptiveSwitchRow(
                                            isOneUi = isOneUi,
                                            title = stringResource(R.string.settings_gps_delay_title),
                                            subtitle = if (smartDelayAllowInPowerSave) {
                                                stringResource(R.string.settings_gps_delay_sub_powersave)
                                            } else {
                                                stringResource(R.string.settings_gps_delay_sub_normal)
                                            },
                                            checked = smartDelayGpsEnabled,
                                            onCheckedChange = onToggleSmartDelayGps
                                        )
                                        AdaptiveSettingsDivider(isOneUi)
                                        AdaptiveSwitchRow(
                                            isOneUi = isOneUi,
                                            title = stringResource(R.string.settings_gps_powersave_title),
                                            subtitle = stringResource(R.string.settings_gps_powersave_sub),
                                            checked = smartDelayAllowInPowerSave,
                                            enabled = smartDelayGpsEnabled,
                                            onCheckedChange = onToggleSmartDelayAllowInPowerSave
                                        )
                                        AdaptiveSettingsDivider(isOneUi)
                                        AdaptiveSwitchRow(
                                            isOneUi = isOneUi,
                                            title = stringResource(R.string.settings_exact_timing_title),
                                            subtitle = stringResource(
                                                if (isOneUi) {
                                                    R.string.settings_exact_timing_sub_short
                                                } else {
                                                    R.string.settings_exact_timing_sub_long
                                                }
                                            ),
                                            checked = smartDelayExactAlarmsEnabled,
                                            onCheckedChange = onToggleSmartDelayExactAlarms
                                        )
                                        AdaptiveSettingsDivider(isOneUi)
                                        AdaptiveSwitchRow(
                                            isOneUi = isOneUi,
                                            title = stringResource(R.string.settings_exact_powersave_title),
                                            subtitle = stringResource(R.string.settings_exact_powersave_sub),
                                            checked = smartDelayExactInPowerSave,
                                            enabled = smartDelayExactAlarmsEnabled,
                                            onCheckedChange = onToggleSmartDelayExactInPowerSave
                                        )
                                        AdaptiveSettingsDivider(isOneUi)
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 18.dp, vertical = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_gps_thresholds_header),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = stringResource(R.string.settings_gps_min_confidence, smartDelayMinConfidencePercent),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            if (isOneUi) {
                                                OneUiThickPillSlider(
                                                    value = smartDelayMinConfidencePercent.toFloat(),
                                                    onValueChange = { raw ->
                                                        val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(
                                                            SmartDelayPrefs.MIN_CONFIDENCE_LOWER,
                                                            SmartDelayPrefs.MIN_CONFIDENCE_UPPER
                                                        )
                                                        onChangeSmartDelayMinConfidence(snapped)
                                                    },
                                                    valueRange = SmartDelayPrefs.MIN_CONFIDENCE_LOWER.toFloat()..SmartDelayPrefs.MIN_CONFIDENCE_UPPER.toFloat(),
                                                    steps = 14
                                                )
                                            } else {
                                                Slider(
                                                    value = smartDelayMinConfidencePercent.toFloat(),
                                                    onValueChange = { raw ->
                                                        val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(
                                                            SmartDelayPrefs.MIN_CONFIDENCE_LOWER,
                                                            SmartDelayPrefs.MIN_CONFIDENCE_UPPER
                                                        )
                                                        onChangeSmartDelayMinConfidence(snapped)
                                                    },
                                                    valueRange = SmartDelayPrefs.MIN_CONFIDENCE_LOWER.toFloat()..SmartDelayPrefs.MIN_CONFIDENCE_UPPER.toFloat(),
                                                    steps = 14
                                                )
                                            }
                                            Text(
                                                text = stringResource(R.string.settings_gps_min_delay, smartDelayMinDelayMinutes),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            if (isOneUi) {
                                                OneUiThickPillSlider(
                                                    value = smartDelayMinDelayMinutes.toFloat(),
                                                    onValueChange = { raw ->
                                                        onChangeSmartDelayMinDelayMinutes(
                                                            raw.roundToInt().coerceIn(
                                                                SmartDelayPrefs.MIN_DELAY_LOWER,
                                                                SmartDelayPrefs.MIN_DELAY_UPPER
                                                            )
                                                        )
                                                    },
                                                    valueRange = SmartDelayPrefs.MIN_DELAY_LOWER.toFloat()..SmartDelayPrefs.MIN_DELAY_UPPER.toFloat(),
                                                    steps = 28
                                                )
                                            } else {
                                                Slider(
                                                    value = smartDelayMinDelayMinutes.toFloat(),
                                                    onValueChange = { raw ->
                                                        onChangeSmartDelayMinDelayMinutes(
                                                            raw.roundToInt().coerceIn(
                                                                SmartDelayPrefs.MIN_DELAY_LOWER,
                                                                SmartDelayPrefs.MIN_DELAY_UPPER
                                                            )
                                                        )
                                                    },
                                                    valueRange = SmartDelayPrefs.MIN_DELAY_LOWER.toFloat()..SmartDelayPrefs.MIN_DELAY_UPPER.toFloat(),
                                                    steps = 28
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        SettingsCategory.DATA_TIMETABLES -> {
                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_timetables_header)
                            ) {
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_gtfs_sk_title),
                                    subtitle = if (slovakRailEnabled) {
                                        feedInfoText.ifBlank { stringResource(R.string.settings_gtfs_sk_fallback) }
                                    } else if (hasDownloadedSlovakRail) {
                                        stringResource(R.string.gtfs_sk_disabled_cached, formatCacheBytes(slovakCachedSizeBytes))
                                    } else {
                                        stringResource(R.string.gtfs_sk_disabled)
                                    },
                                    checked = slovakRailEnabled,
                                    enabled = !isUpdatingGtfs && (!slovakRailEnabled || (czechRailEnabled && hasDownloadedCzechRail) || (historicRailEnabled && hasDownloadedHistoricRail)),
                                    onCheckedChange = onToggleSlovakRail
                                )
                                if (slovakRailEnabled) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_sk_update_title),
                                        subtitle = stringResource(R.string.settings_gtfs_sk_update_sub),
                                        leadingIcon = Icons.Default.CloudDownload,
                                        enabled = !isUpdatingGtfs,
                                        trailingContent = {
                                            if (isUpdatingGtfs) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                Text(
                                                    text = stringResource(
                                                        if (skGtfsUpdateAvailable) R.string.settings_gtfs_update_available_badge else R.string.common_update
                                                    ),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (skGtfsUpdateAvailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        onClick = onUpdateGtfs
                                    )
                                }
                                if (!slovakRailEnabled && hasDownloadedSlovakRail) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_sk_delete_title),
                                        subtitle = stringResource(R.string.settings_gtfs_sk_delete_sub, formatCacheBytes(slovakCachedSizeBytes)),
                                        leadingIcon = Icons.Default.DeleteOutline,
                                        leadingTint = MaterialTheme.colorScheme.error,
                                        enabled = !isUpdatingGtfs,
                                        onClick = { pendingDeleteFeed = TimetableFeedKind.SLOVAK }
                                    )
                                }
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_gtfs_cz_title),
                                    subtitle = if (isUpdatingCzechGtfs) {
                                        stringResource(R.string.settings_gtfs_cz_downloading)
                                    } else if (!czechRailEnabled && hasDownloadedCzechRail) {
                                        stringResource(R.string.gtfs_cz_disabled_cached, formatCacheBytes(czechCachedSizeBytes))
                                    } else {
                                        czechFeedInfoText.ifBlank { stringResource(R.string.settings_gtfs_cz_off_fallback) }
                                    },
                                    checked = czechRailEnabled,
                                    enabled = !isUpdatingCzechGtfs,
                                    onCheckedChange = onToggleCzechRail
                                )
                                if (czechRailEnabled) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_cz_update_title),
                                        subtitle = if (isUpdatingCzechGtfs) {
                                            stringResource(R.string.settings_gtfs_downloading_short)
                                        } else {
                                            stringResource(R.string.settings_gtfs_cz_update_sub)
                                        },
                                        leadingIcon = Icons.Default.CloudDownload,
                                        enabled = !isUpdatingCzechGtfs,
                                        trailingContent = {
                                            if (isUpdatingCzechGtfs) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                Text(
                                                    text = stringResource(
                                                        if (czGtfsUpdateAvailable) R.string.settings_gtfs_update_available_badge else R.string.common_update
                                                    ),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (czGtfsUpdateAvailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        onClick = onUpdateCzechGtfs
                                    )
                                }
                                if (!czechRailEnabled && hasDownloadedCzechRail) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_cz_delete_title),
                                        subtitle = stringResource(R.string.settings_gtfs_delete_cached_sub, formatCacheBytes(czechCachedSizeBytes)),
                                        leadingIcon = Icons.Default.DeleteOutline,
                                        leadingTint = MaterialTheme.colorScheme.error,
                                        enabled = !isUpdatingCzechGtfs,
                                        onClick = { pendingDeleteFeed = TimetableFeedKind.CZECH }
                                    )
                                }
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_gtfs_historic_title),
                                    subtitle = if (isUpdatingHistoricGtfs) {
                                        stringResource(R.string.settings_gtfs_historic_downloading)
                                    } else if (!historicRailEnabled && hasDownloadedHistoricRail) {
                                        stringResource(R.string.gtfs_historic_disabled_cached, formatCacheBytes(historicCachedSizeBytes))
                                    } else {
                                        historicFeedInfoText.ifBlank { stringResource(R.string.gtfs_historic_disabled) }
                                    },
                                    checked = historicRailEnabled,
                                    enabled = !isUpdatingHistoricGtfs && (!historicRailEnabled || slovakRailEnabled || (czechRailEnabled && hasDownloadedCzechRail)),
                                    onCheckedChange = onToggleHistoricRail
                                )
                                if (historicRailEnabled) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_historic_update_title),
                                        subtitle = if (isUpdatingHistoricGtfs) {
                                            stringResource(R.string.settings_gtfs_downloading_short)
                                        } else {
                                            stringResource(R.string.settings_gtfs_historic_update_sub)
                                        },
                                        leadingIcon = Icons.Default.CloudDownload,
                                        enabled = !isUpdatingHistoricGtfs,
                                        trailingContent = {
                                            if (isUpdatingHistoricGtfs) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                Text(
                                                    text = stringResource(
                                                        if (historicGtfsUpdateAvailable) R.string.settings_gtfs_update_available_badge else R.string.common_update
                                                    ),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (historicGtfsUpdateAvailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        onClick = onUpdateHistoricGtfs
                                    )
                                    AdaptiveSettingsDivider(isOneUi)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_gtfs_historic_scope_title),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            listOf(
                                                HistoricCarrierScope.BOTH to R.string.gtfs_historic_scope_both,
                                                HistoricCarrierScope.SK_ONLY to R.string.settings_gtfs_historic_scope_sk,
                                                HistoricCarrierScope.CZ_ONLY to R.string.settings_gtfs_historic_scope_cz
                                            ).forEach { (scope, labelRes) ->
                                                val selected = historicCarrierScope == scope
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { onSelectHistoricCarrierScope(scope) },
                                                    label = { Text(stringResource(labelRes)) }
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!historicRailEnabled && hasDownloadedHistoricRail) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_gtfs_historic_delete_title),
                                        subtitle = stringResource(R.string.settings_gtfs_delete_cached_sub, formatCacheBytes(historicCachedSizeBytes)),
                                        leadingIcon = Icons.Default.DeleteOutline,
                                        leadingTint = MaterialTheme.colorScheme.error,
                                        enabled = !isUpdatingHistoricGtfs,
                                        onClick = { pendingDeleteFeed = TimetableFeedKind.HISTORIC }
                                    )
                                }
                                AdaptiveSettingsDivider(isOneUi)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_gtfs_policy_title),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val policyLabelRes = when (gtfsAutoCheckPolicy) {
                                        GtfsAutoCheckPolicy.OFF -> R.string.settings_gtfs_policy_off
                                        GtfsAutoCheckPolicy.CHECK_WIFI_ONLY -> R.string.settings_gtfs_policy_check_wifi
                                        GtfsAutoCheckPolicy.CHECK_ANY_NETWORK -> R.string.settings_gtfs_policy_check_any
                                        GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY -> R.string.settings_gtfs_policy_auto_wifi
                                        GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK -> R.string.settings_gtfs_policy_auto_any
                                    }
                                    val policyDescRes = when (gtfsAutoCheckPolicy) {
                                        GtfsAutoCheckPolicy.OFF -> R.string.settings_gtfs_policy_off_desc
                                        GtfsAutoCheckPolicy.CHECK_WIFI_ONLY -> R.string.settings_gtfs_policy_check_wifi_desc
                                        GtfsAutoCheckPolicy.CHECK_ANY_NETWORK -> R.string.settings_gtfs_policy_check_any_desc
                                        GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY -> R.string.settings_gtfs_policy_auto_wifi_desc
                                        GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK -> R.string.settings_gtfs_policy_auto_any_desc
                                    }
                                    Text(
                                        text = stringResource(policyLabelRes),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(policyDescRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (isOneUi) {
                                        OneUiThickPillSlider(
                                            value = gtfsAutoCheckPolicy.level.toFloat(),
                                            onValueChange = { raw ->
                                                val snapped = GtfsAutoCheckPolicy.fromLevel(raw.roundToInt())
                                                if (snapped != gtfsAutoCheckPolicy) {
                                                    onChangeGtfsAutoCheckPolicy(snapped)
                                                }
                                            },
                                            valueRange = 0f..4f,
                                            steps = 3
                                        )
                                    } else {
                                        Slider(
                                            value = gtfsAutoCheckPolicy.level.toFloat(),
                                            onValueChange = { raw ->
                                                val snapped = GtfsAutoCheckPolicy.fromLevel(raw.roundToInt())
                                                if (snapped != gtfsAutoCheckPolicy) {
                                                    onChangeGtfsAutoCheckPolicy(snapped)
                                                }
                                            },
                                            valueRange = 0f..4f,
                                            steps = 3
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_gtfs_policy_scale_left),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_gtfs_policy_scale_right),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.settings_gtfs_policy_manual_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_disruptions_calendar_header)
                            ) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_disruptions_title),
                                    subtitle = pluralStringResource(
                                        R.plurals.settings_disruptions_sub,
                                        activeDisruptionSourcesCount,
                                        activeDisruptionSourcesCount
                                    ),
                                    leadingIcon = Icons.Default.Campaign,
                                    trailingContent = { SettingsChevron() },
                                    onClick = onOpenDisruptionSettings
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_default_calendar_title),
                                        subtitle = preferredCalendarSubtitle,
                                        leadingIcon = Icons.Default.CalendarMonth,
                                        enabled = availableCalendarApps.isNotEmpty(),
                                        trailingContent = {
                                            Icon(
                                                Icons.Default.ArrowDropDown,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        },
                                        onClick = { calendarMenuExpanded = true }
                                    )
                                    calendarDropdownMenu()
                                }
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_backup_header)
                            ) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_backup_export_title),
                                    subtitle = stringResource(R.string.settings_backup_export_sub),
                                    leadingIcon = Icons.Default.FileUpload,
                                    onClick = onExportBackup
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_backup_import_title),
                                    leadingIcon = Icons.Default.FileDownload,
                                    onClick = onImportBackup
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        SettingsCategory.ZSSK_ESHOP -> {
                            val fieldShape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape
                            AdaptiveSettingsCard(
                                isOneUi = isOneUi,
                                header = stringResource(
                                    if (isOneUi) {
                                        R.string.settings_zssk_account_header_short
                                    } else {
                                        R.string.settings_zssk_account_header_full
                                    }
                                )
                            ) {
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text(stringResource(R.string.settings_zssk_email_label)) },
                                    singleLine = true,
                                    shape = fieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = { Text(stringResource(R.string.settings_zssk_password_label)) },
                                    singleLine = true,
                                    shape = fieldShape,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = stringResource(R.string.cd_show_password)
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .toggleable(
                                            value = autoLogin,
                                            role = Role.Switch,
                                            onValueChange = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                autoLogin = it
                                            }
                                        )
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (isOneUi) {
                                                R.string.settings_zssk_autologin_full
                                            } else {
                                                R.string.settings_zssk_autologin_short
                                            }
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isOneUi) FontWeight.Medium else FontWeight.Normal,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    if (isOneUi) {
                                        OneUiSwitch(checked = autoLogin, onCheckedChange = null)
                                    } else {
                                        Switch(checked = autoLogin, onCheckedChange = null)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                ) {
                                    if (accountStatus.isConfigured) {
                                        if (isOneUi) {
                                            OneUiPillButton(
                                                text = stringResource(R.string.common_delete),
                                                onClick = {
                                                    email = ""
                                                    password = ""
                                                    onClearCredentials()
                                                },
                                                destructive = true
                                            )
                                        } else {
                                            TextButton(
                                                onClick = {
                                                    email = ""
                                                    password = ""
                                                    onClearCredentials()
                                                }
                                            ) {
                                                Text(
                                                    stringResource(R.string.common_delete),
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                    if (isOneUi) {
                                        OneUiPillButton(
                                            text = stringResource(R.string.settings_zssk_save_account),
                                            onClick = {
                                                onSaveCredentials(email, password, autoLogin)
                                                onDismiss()
                                            },
                                            primary = true,
                                            enabled = email.isNotBlank() && password.isNotBlank()
                                        )
                                    } else {
                                        Button(
                                            onClick = {
                                                onSaveCredentials(email, password, autoLogin)
                                                onDismiss()
                                            },
                                            enabled = email.isNotBlank() && password.isNotBlank()
                                        ) {
                                            Text(stringResource(R.string.settings_zssk_save_account))
                                        }
                                    }
                                }

                                AdaptiveSettingsDivider(isOneUi)

                                Text(
                                    text = stringResource(R.string.settings_zssk_ticket_prefs_heading),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .toggleable(
                                            value = zsskTicketPrefs.autoPrefillPassengerAndOffer,
                                            role = Role.Switch,
                                            onValueChange = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onUpdateZsskTicketPrefs(zsskTicketPrefs.copy(autoPrefillPassengerAndOffer = it))
                                            }
                                        )
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_zssk_autoprefill_label),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    if (isOneUi) {
                                        OneUiSwitch(
                                            checked = zsskTicketPrefs.autoPrefillPassengerAndOffer,
                                            onCheckedChange = null
                                        )
                                    } else {
                                        Switch(
                                            checked = zsskTicketPrefs.autoPrefillPassengerAndOffer,
                                            onCheckedChange = null
                                        )
                                    }
                                }

                                var ageMenuOpen by remember { mutableStateOf(false) }
                                OutlinedButton(
                                    onClick = { ageMenuOpen = true },
                                    shape = fieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_zssk_age_button,
                                            stringResource(zsskTicketPrefs.ageCategory.labelRes)
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                if (ageMenuOpen) {
                                    ZsskAgeCategoryPickerDialog(
                                        selected = zsskTicketPrefs.ageCategory,
                                        onSelect = { cat ->
                                            val nextDisc = if (!cat.isYouthOrChild && zsskTicketPrefs.discountPreference.studentOnly) {
                                                ZsskDiscountPreference.NONE
                                            } else {
                                                zsskTicketPrefs.discountPreference
                                            }
                                            onUpdateZsskTicketPrefs(
                                                zsskTicketPrefs.copy(
                                                    ageCategory = cat,
                                                    discountPreference = nextDisc
                                                )
                                            )
                                            ageMenuOpen = false
                                        },
                                        onDismiss = { ageMenuOpen = false }
                                    )
                                }

                                var discMenuOpen by remember { mutableStateOf(false) }
                                OutlinedButton(
                                    onClick = { discMenuOpen = true },
                                    shape = fieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_zssk_discount_button,
                                            stringResource(zsskTicketPrefs.discountPreference.labelRes)
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                if (discMenuOpen) {
                                    ZsskDiscountPickerDialog(
                                        options = ZsskDiscountPreference.availableFor(zsskTicketPrefs.ageCategory),
                                        selected = zsskTicketPrefs.discountPreference,
                                        unsetLabel = null,
                                        onSelect = { chosen ->
                                            if (chosen != null) {
                                                onUpdateZsskTicketPrefs(zsskTicketPrefs.copy(discountPreference = chosen))
                                            }
                                            discMenuOpen = false
                                        },
                                        onDismiss = { discMenuOpen = false }
                                    )
                                }

                                zsskTicketPrefs.discountPreference.noteRes?.let { noteRes ->
                                    Text(
                                        text = stringResource(noteRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ZsskTravelClassPreference.entries.forEach { cls ->
                                        FilterChip(
                                            selected = zsskTicketPrefs.travelClass == cls,
                                            onClick = {
                                                onUpdateZsskTicketPrefs(zsskTicketPrefs.copy(travelClass = cls))
                                            },
                                            label = { Text(stringResource(cls.labelRes)) }
                                        )
                                    }
                                    ZsskSeatReservationPreference.entries.forEach { seat ->
                                        FilterChip(
                                            selected = zsskTicketPrefs.seatReservation == seat,
                                            onClick = {
                                                onUpdateZsskTicketPrefs(zsskTicketPrefs.copy(seatReservation = seat))
                                            },
                                            label = { Text(stringResource(seat.labelRes)) }
                                        )
                                    }
                                }
                            }

                            AdaptiveSettingsGroup(isOneUi = isOneUi) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_clear_eshop_cache_title),
                                    subtitle = stringResource(
                                        if (isOneUi) {
                                            R.string.settings_clear_eshop_cache_sub
                                        } else {
                                            R.string.settings_clear_eshop_cache_sub_material
                                        }
                                    ),
                                    leadingIcon = Icons.Default.DeleteSweep,
                                    onClick = onClearWebShopCache
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        SettingsCategory.STATS_WRAPPED -> {
                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_wrapped_header)
                            ) {
                                AdaptiveSwitchRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_personal_stats_title),
                                    subtitle = stringResource(R.string.settings_personal_stats_sub),
                                    checked = personalStatsEnabled,
                                    onCheckedChange = onTogglePersonalStats
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_personal_stats_view_title),
                                    subtitle = stringResource(R.string.settings_personal_stats_view_sub),
                                    leadingIcon = Icons.Default.BarChart,
                                    trailingContent = { SettingsChevron() },
                                    onClick = onOpenPersonalStats
                                )
                                if (activeWrappedPeriod != null) {
                                    AdaptiveSettingsDivider(isOneUi)
                                    AdaptiveSettingsRow(
                                        isOneUi = isOneUi,
                                        title = stringResource(R.string.settings_open_wrapped_title),
                                        subtitle = stringResource(
                                            R.string.settings_open_wrapped_sub,
                                            SlovakDateFormat.formatDate(activeWrappedPeriod.startDate),
                                            SlovakDateFormat.formatDate(activeWrappedPeriod.endDate)
                                        ),
                                        leadingIcon = Icons.Default.AutoAwesome,
                                        trailingContent = { SettingsChevron() },
                                        onClick = onOpenWrapped
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        SettingsCategory.ABOUT_LICENSES -> {
                            val appVersionName = remember(sheetContext) {
                                runCatching {
                                    sheetContext.packageManager
                                        .getPackageInfo(sheetContext.packageName, 0)
                                        .versionName
                                }.getOrNull().orEmpty().ifBlank { "-" }
                            }
                            AdaptiveSettingsGroup(isOneUi = isOneUi) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.app_name),
                                    subtitle = stringResource(R.string.settings_about_version_sub, appVersionName),
                                    leadingIcon = Icons.Default.Info,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://github.com/cMonedula/cmeliak/releases") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_app_title),
                                    subtitle = stringResource(R.string.settings_license_app_sub),
                                    leadingIcon = Icons.Default.Code,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://github.com/cMonedula/cmeliak/blob/main/LICENSE") }
                                )
                            }

                            AdaptiveSettingsCard(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_dedication_header)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_dedication_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_licenses_header)
                            ) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_gtfs_sk_title),
                                    subtitle = stringResource(R.string.settings_license_gtfs_sk_sub),
                                    leadingIcon = Icons.Default.Train,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://data.gov.sk/set/ebeeedf1-aca2-451a-bdc0-35d536714888") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_map_title),
                                    subtitle = stringResource(R.string.settings_license_map_sub),
                                    leadingIcon = Icons.Default.Map,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://www.openstreetmap.org/copyright") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_gtfs_cz_title),
                                    subtitle = stringResource(R.string.settings_license_gtfs_cz_sub),
                                    leadingIcon = Icons.Default.Public,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://portal.cisjr.cz/pub/draha/celostatni/szdc/") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_gtfs_historic_title),
                                    subtitle = stringResource(R.string.settings_license_gtfs_historic_sub),
                                    leadingIcon = Icons.Default.History,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://www.zeleznicnemuzeum.sk") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_weather_title),
                                    subtitle = stringResource(R.string.settings_license_weather_sub),
                                    leadingIcon = Icons.Default.WbSunny,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://open-meteo.com/en/terms") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_license_closures_title),
                                    subtitle = stringResource(R.string.settings_license_closures_sub),
                                    leadingIcon = Icons.Default.Campaign,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://www.zsr.sk/sluzby-verejnosti/pre-cestujucich/plan-vyluk/") }
                                )
                            }

                            AdaptiveSettingsGroup(
                                isOneUi = isOneUi,
                                header = stringResource(R.string.settings_oss_header)
                            ) {
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_oss_haze_title),
                                    subtitle = stringResource(R.string.settings_oss_haze_sub),
                                    leadingIcon = Icons.Default.BlurOn,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://github.com/chrisbanes/haze") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_oss_zxing_title),
                                    subtitle = stringResource(R.string.settings_oss_zxing_sub),
                                    leadingIcon = Icons.Default.QrCode2,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://github.com/zxing/zxing") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_oss_compose_title),
                                    subtitle = stringResource(R.string.settings_oss_compose_sub),
                                    leadingIcon = Icons.Default.Layers,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://developer.android.com/jetpack/compose") }
                                )
                                AdaptiveSettingsDivider(isOneUi)
                                AdaptiveSettingsRow(
                                    isOneUi = isOneUi,
                                    title = stringResource(R.string.settings_oss_kotlin_title),
                                    subtitle = stringResource(R.string.settings_oss_kotlin_sub),
                                    leadingIcon = Icons.Default.Code,
                                    trailingContent = { SettingsExternalIcon() },
                                    onClick = { openExternalUrl("https://github.com/Kotlin/kotlinx.coroutines") }
                                )
                            }

                            Text(
                                text = stringResource(R.string.settings_disclaimer),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
            }
        }
    }

    pendingDeleteFeed?.let { feed ->
        val sizeBytes = when (feed) {
            TimetableFeedKind.SLOVAK -> slovakCachedSizeBytes
            TimetableFeedKind.CZECH -> czechCachedSizeBytes
            TimetableFeedKind.HISTORIC -> historicCachedSizeBytes
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteFeed = null },
            title = { Text(stringResource(R.string.settings_gtfs_delete_dialog_title)) },
            text = { Text(stringResource(R.string.settings_gtfs_delete_dialog_body, formatCacheBytes(sizeBytes))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (feed) {
                            TimetableFeedKind.SLOVAK -> onDeleteSlovakGtfs()
                            TimetableFeedKind.CZECH -> onDeleteCzechGtfs()
                            TimetableFeedKind.HISTORIC -> onDeleteHistoricGtfs()
                        }
                        pendingDeleteFeed = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFeed = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

private fun formatCacheBytes(bytes: Long): String {
    return if (bytes < 1024L * 1024L) {
        "${(bytes / 1024L).coerceAtLeast(1L)} kB"
    } else {
        String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

@Composable
private fun SettingsChevron() {
    Icon(
        imageVector = Icons.Default.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SettingsExternalIcon() {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun AdaptiveSettingsGroup(
    isOneUi: Boolean,
    header: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    if (isOneUi) {
        OneUiSettingsGroup(header = header, content = content)
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
            )
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content
            )
        }
    }
}

@Composable
private fun AdaptiveSettingsCard(
    isOneUi: Boolean,
    header: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    if (isOneUi) {
        OneUiFocusBlock(header = header, content = content)
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
            )
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
private fun AdaptiveSettingsDivider(isOneUi: Boolean) {
    if (isOneUi) {
        OneUiInsetDivider()
    } else {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun AdaptiveSettingsRow(
    isOneUi: Boolean,
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    leadingTint: Color = MaterialTheme.colorScheme.primary,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    if (isOneUi) {
        OneUiSettingsRow(
            title = title,
            onClick = onClick,
            subtitle = subtitle,
            leadingIcon = leadingIcon,
            leadingTint = leadingTint,
            titleColor = titleColor,
            enabled = enabled,
            trailingContent = trailingContent
        )
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (enabled) leadingTint else leadingTint.copy(alpha = 0.45f),
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) titleColor else titleColor.copy(alpha = 0.45f)
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailingContent != null) {
            Spacer(Modifier.width(12.dp))
            trailingContent()
        }
    }
}

@Composable
private fun AdaptiveSwitchRow(
    isOneUi: Boolean,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    if (isOneUi) {
        OneUiSwitchRow(
            title = title,
            checked = checked,
            onCheckedChange = onCheckedChange,
            subtitle = subtitle,
            enabled = enabled
        )
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                }
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
    }
}

@Composable
private fun AppIconPickerSection(
    selectedIcon: AppIconOption,
    onSelectIcon: (AppIconOption) -> Unit
) {
    val availableIcons = remember { AppIconOption.availableOptions() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(availableIcons, key = { it.id }) { option ->
                val isSelected = option == selectedIcon
                val cardShape = RoundedCornerShape(16.dp)
                val cardBg = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                }
                val borderColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                }

                Column(
                    modifier = Modifier
                        .width(106.dp)
                        .clip(cardShape)
                        .background(cardBg)
                        .border(if (isSelected) 2.dp else 1.dp, borderColor, cardShape)
                        .semantics { selected = isSelected }
                        .clickable(role = Role.RadioButton) { onSelectIcon(option) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.size(58.dp)) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(16.dp))
                        ) {
                            val iconTitle = stringResource(option.titleRes)
                            Image(
                                painter = painterResource(option.previewBgRes),
                                contentDescription = null,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scale(1.38f),
                                contentScale = ContentScale.Crop
                            )
                            Image(
                                painter = painterResource(option.previewFgRes),
                                contentDescription = iconTitle,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scale(1.38f),
                                contentScale = ContentScale.Crop
                            )
                        }
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = stringResource(R.string.cd_selected_icon),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(option.titleRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(option.subtitleRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.settings_icon_change_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun NowBarAccentSelector(
    accentMode: NowBarAccentMode,
    swatchIndex: Int,
    activeIcon: AppIconOption,
    isOneUi: Boolean,
    onChangeMode: (NowBarAccentMode) -> Unit,
    onChangeSwatch: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.settings_nowbar_accent_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isOneUi) FontWeight.Medium else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.settings_nowbar_accent_sub),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(NowBarAccentMode.entries) { mode ->
                val label = stringResource(mode.labelRes)
                val isSelected = accentMode == mode
                if (isOneUi) {
                    OneUiChipPill(
                        label = label,
                        selected = isSelected,
                        onClick = { onChangeMode(mode) }
                    )
                } else {
                    FilterChip(
                        selected = isSelected,
                        onClick = { onChangeMode(mode) },
                        label = { Text(label, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }
        AnimatedVisibility(visible = accentMode == NowBarAccentMode.CMELIAK_ICON) {
            val swatches = remember(activeIcon) { NowBarAccentPalette.swatchesForIcon(activeIcon) }
            val safeIdx = swatchIndex.coerceIn(0, swatches.lastIndex)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                swatches.forEachIndexed { idx, swatch ->
                    val swatchColor = Color(swatch.colorInt)
                    val isSelected = idx == safeIdx
                    val checkTint = if (swatchColor.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) swatchColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onChangeSwatch(idx) }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = checkTint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(swatch.labelRes),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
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
