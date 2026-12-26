package sk.cmeliak.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import java.time.LocalDate
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.HistoricCarrierScope
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.system.AppIconManager
import sk.cmeliak.app.system.AppShortcutsManager
import sk.cmeliak.app.system.AppIconOption
import sk.cmeliak.app.system.CmeliakDepartureBoardWidget
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.FullscreenRailCardDialog
import sk.cmeliak.app.tickets.FullscreenVectorTicketDialog
import sk.cmeliak.app.tickets.RailCardBarcodeFormat
import sk.cmeliak.app.tickets.RailCardEditorSheet
import sk.cmeliak.app.tickets.RailCardType
import sk.cmeliak.app.tickets.RouteOverrideStore
import sk.cmeliak.app.tickets.StoredRailCard
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketVaultScreen
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.BatteryReliabilityHelper
import sk.cmeliak.app.trip.CalendarExporter
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.DisruptionSourceConfig
import sk.cmeliak.app.trip.DisruptionSourceSlot
import sk.cmeliak.app.trip.LiveTripTimeline
import sk.cmeliak.app.trip.NowBarAccentMode
import sk.cmeliak.app.trip.NowBarAccentPalette
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.TripAlarmReceiver
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.trip.formatDisruptionTimestamp
import sk.cmeliak.app.ui.ActiveAlarmsSheet
import sk.cmeliak.app.ui.DisruptionSettingsSheet
import sk.cmeliak.app.ui.DisruptionsFeedSheet
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryModel
import sk.cmeliak.app.ui.MainViewModel
import sk.cmeliak.app.ui.PendingRouteEditRequest
import sk.cmeliak.app.ui.CmeliakWrappedDialog
import sk.cmeliak.app.ui.PersonalStatsSheet
import sk.cmeliak.app.ui.RailStatsSheet
import sk.cmeliak.app.ui.WrappedPeriod
import sk.cmeliak.app.ui.RouteEditorSheet
import sk.cmeliak.app.ui.RouteItineraryDialog
import sk.cmeliak.app.ui.SearchScreen
import sk.cmeliak.app.ui.SettingsAndTestSheet
import sk.cmeliak.app.ui.SettingsCategory
import sk.cmeliak.app.ui.ZsskAgeCategoryPickerDialog
import sk.cmeliak.app.ui.ZsskDiscountPickerDialog
import sk.cmeliak.app.ui.journeyMatchKey
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.CmeliakTheme
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.LocalOneUiRootHazeState
import sk.cmeliak.app.ui.theme.OneUiBlurTier
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiColorTokens
import sk.cmeliak.app.ui.theme.OneUiDialogWindowBlur
import sk.cmeliak.app.ui.theme.OneUiGlassCapsuleButton
import sk.cmeliak.app.ui.theme.OneUiGlassIconButton
import sk.cmeliak.app.ui.theme.OneUiGlassTokens
import sk.cmeliak.app.ui.theme.OneUiProgressiveEdgeBlur
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.OneUiThickPillSlider
import sk.cmeliak.app.ui.theme.oneUiGlass
import sk.cmeliak.app.ui.theme.oneUiRecoilScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiSettingsGroup
import sk.cmeliak.app.ui.theme.OneUiSettingsRow
import sk.cmeliak.app.ui.theme.OneUiSwitch
import sk.cmeliak.app.ui.theme.OneUiSwitchRow
import sk.cmeliak.app.webview.ZsskAccountStatus
import sk.cmeliak.app.webview.ZsskAgeCategory
import sk.cmeliak.app.webview.ZsskCredentials
import sk.cmeliak.app.webview.ZsskDiscountPreference
import sk.cmeliak.app.webview.ZsskSeatReservationPreference
import sk.cmeliak.app.webview.ZsskTicketPreferences
import sk.cmeliak.app.webview.ZsskTravelClassPreference
import sk.cmeliak.app.webview.ZsskWebShopScreen

private enum class CmeliakTab(@StringRes val titleRes: Int) {
    SEARCH(R.string.tab_search),
    TICKETS(R.string.tab_tickets),
    WEBSHOP(R.string.tab_webshop)
}

private data class PendingTabRequest(
    val tab: CmeliakTab,
    val nonce: Long = System.nanoTime()
)

private data class PendingDelayAdjustment(
    val suggestedMinutes: Int,
    val confidencePercent: Int,
    val reason: String,
    val segmentIndex: Int = -1
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var requestedTab by mutableStateOf<PendingTabRequest?>(null)
    private var requestedOpenTicketIds by mutableStateOf<List<String>?>(null)
    private var requestedOpenNextTicket by mutableStateOf(false)
    private var requestedDelayAdjustment by mutableStateOf<PendingDelayAdjustment?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppIconManager.enforceSeasonalIconAvailability(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.decorView.isForceDarkAllowed = false
        }
        if (savedInstanceState == null) {
            handleIncomingTicketIntent(intent)
        }

        setContent {
            var uiStyle by remember { mutableStateOf(AppUiStyle.load(this@MainActivity)) }
            CmeliakTheme(dynamicColor = true, uiStyle = uiStyle) {
                CmeliakRoot(
                    viewModel = viewModel,
                    uiStyle = uiStyle,
                    onChangeUiStyle = { newStyle ->
                        uiStyle = newStyle
                        AppUiStyle.save(this@MainActivity, newStyle)
                        CmeliakTicketWidget.refreshAll(this@MainActivity)
                    },
                    forcedTab = requestedTab,
                    onConsumeForcedTab = { requestedTab = null },
                    forcedOpenTicketIds = requestedOpenTicketIds,
                    onConsumeForcedOpenTicketIds = { requestedOpenTicketIds = null },
                    forcedOpenNextTicket = requestedOpenNextTicket,
                    onConsumeForcedOpenNextTicket = { requestedOpenNextTicket = false },
                    pendingDelayAdjustment = requestedDelayAdjustment,
                    onOpenManualDelayAdjustment = { requestedDelayAdjustment = it },
                    onConsumeDelayAdjustment = { requestedDelayAdjustment = null }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSmartDelayGpsPermissionState()
        viewModel.refreshTicketsOnResume()
        viewModel.syncActiveTripNotificationState()
        viewModel.refreshActiveAlarms()
        viewModel.refreshPersonalStats()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.syncActiveTripNotificationState()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingTicketIntent(intent)
    }

    private fun handleIncomingTicketIntent(intent: Intent?) {
        if (intent == null) return
        val isInternalMainComponent = intent.component?.className == MainActivity::class.java.name
        if (isInternalMainComponent && intent.action == ActiveTripService.ACTION_SEARCH_ALTERNATIVE_CONNECTION) {
            val orig = intent.getStringExtra(ActiveTripService.EXTRA_ALT_ORIGIN_NAME).orEmpty()
            val dest = intent.getStringExtra(ActiveTripService.EXTRA_ALT_DEST_NAME).orEmpty()
            val depMs = intent.getLongExtra(ActiveTripService.EXTRA_ALT_DEP_EPOCH_MS, System.currentTimeMillis())
            if (orig.isNotBlank() && dest.isNotBlank()) {
                viewModel.prefillAlternativeConnection(orig, dest, depMs)
                requestedTab = PendingTabRequest(CmeliakTab.SEARCH)
            }
            return
        }
        if (isInternalMainComponent && intent.action == CmeliakTicketWidget.ACTION_OPEN_NEXT_TICKET) {
            requestedTab = PendingTabRequest(CmeliakTab.TICKETS)
            requestedOpenNextTicket = true
            return
        }
        if (isInternalMainComponent && intent.action == CmeliakTicketWidget.ACTION_OPEN_SEARCH) {
            requestedTab = PendingTabRequest(CmeliakTab.SEARCH)
            return
        }
        if (isInternalMainComponent && intent.action == AppShortcutsManager.ACTION_OPEN_FAVORITE_ROUTE) {
            val origId = intent.getStringExtra(AppShortcutsManager.EXTRA_ORIGIN_ID).orEmpty()
            val destId = intent.getStringExtra(AppShortcutsManager.EXTRA_DEST_ID).orEmpty()
            val origName = intent.getStringExtra(AppShortcutsManager.EXTRA_ORIGIN_NAME).orEmpty()
            val destName = intent.getStringExtra(AppShortcutsManager.EXTRA_DEST_NAME).orEmpty()
            if ((origId.isNotBlank() && destId.isNotBlank()) || (origName.isNotBlank() && destName.isNotBlank())) {
                viewModel.openFavoriteRouteByIds(origId, destId, origName, destName)
            }
            requestedTab = PendingTabRequest(CmeliakTab.SEARCH)
            return
        }
        if (isInternalMainComponent && intent.action == CmeliakDepartureBoardWidget.ACTION_OPEN_DEPARTURE_STATION) {
            val stationId = intent.getStringExtra(CmeliakDepartureBoardWidget.EXTRA_STATION_ID).orEmpty()
            val stationName = intent.getStringExtra(CmeliakDepartureBoardWidget.EXTRA_STATION_NAME).orEmpty()
            if (stationId.isNotBlank() || stationName.isNotBlank()) {
                viewModel.openDepartureBoardStation(stationId, stationName)
            }
            requestedTab = PendingTabRequest(CmeliakTab.SEARCH)
            return
        }
        if (isInternalMainComponent && intent.action == ActiveTripService.ACTION_OPEN_ADJUST_DELAY) {
            val mins = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_MINUTES, 0)
            val conf = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_CONFIDENCE, 0)
            val reason = intent.getStringExtra(ActiveTripService.EXTRA_DELAY_REASON).orEmpty()
            val segIdx = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_SEGMENT_INDEX, -1)
            if (mins > 0) {
                requestedDelayAdjustment = PendingDelayAdjustment(mins, conf, reason, segIdx)
            }
            return
        }
        if (isInternalMainComponent && intent.action == ActiveTripService.ACTION_OPEN_TICKETS_FROM_NOW_BAR) {
            val ids = intent.getStringArrayListExtra(ActiveTripService.EXTRA_TICKET_IDS)
            if (!ids.isNullOrEmpty()) {
                requestedTab = PendingTabRequest(CmeliakTab.TICKETS)
                requestedOpenTicketIds = ids
            }
            return
        }
        val incomingUris = extractIncomingTicketUris(intent, packageName)
        if (incomingUris.isNotEmpty()) {
            viewModel.importTicketsFromUris(incomingUris)
            requestedTab = PendingTabRequest(CmeliakTab.TICKETS)
            return
        }
        val sharedJson = extractIncomingHistoricJsonText(intent)
        if (sharedJson != null) {
            viewModel.importHistoricJsonText(sharedJson)
            requestedTab = PendingTabRequest(CmeliakTab.TICKETS)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CmeliakRoot(
    viewModel: MainViewModel,
    uiStyle: AppUiStyle,
    onChangeUiStyle: (AppUiStyle) -> Unit,
    forcedTab: PendingTabRequest?,
    onConsumeForcedTab: () -> Unit,
    forcedOpenTicketIds: List<String>?,
    onConsumeForcedOpenTicketIds: () -> Unit,
    forcedOpenNextTicket: Boolean,
    onConsumeForcedOpenNextTicket: () -> Unit,
    pendingDelayAdjustment: PendingDelayAdjustment?,
    onOpenManualDelayAdjustment: (PendingDelayAdjustment) -> Unit,
    onConsumeDelayAdjustment: () -> Unit
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
    var currentTab by rememberSaveable { mutableStateOf(CmeliakTab.SEARCH) }
    LaunchedEffect(uiState.effectiveShowWebShopTab) {
        if (!uiState.effectiveShowWebShopTab && currentTab == CmeliakTab.WEBSHOP) {
            currentTab = CmeliakTab.SEARCH
        }
    }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var initialSettingsCategory by rememberSaveable { mutableStateOf<SettingsCategory?>(null) }
    var selectedAppIcon by remember { mutableStateOf(AppIconManager.getActiveIcon(context)) }
    LaunchedEffect(showSettingsSheet) {
        if (showSettingsSheet) {
            selectedAppIcon = AppIconManager.getActiveIcon(context)
        }
    }
    var showStatsSheet by rememberSaveable { mutableStateOf(false) }
    var showWrappedDialog by rememberSaveable { mutableStateOf(false) }
    var showPersonalStatsSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showPersonalStatsSheet, showWrappedDialog) {
        if (showPersonalStatsSheet || showWrappedDialog) {
            viewModel.refreshPersonalStats()
        }
    }
    val activeWrappedPeriod = remember { WrappedPeriod.activeWrappedPeriod() }
    var showAlarmsSheet by rememberSaveable { mutableStateOf(false) }
    var showDisruptionsSheet by rememberSaveable { mutableStateOf(false) }
    var showDisruptionSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showGpsPermissionDialog by remember { mutableStateOf(false) }
    var showExactAlarmPermissionDialog by remember { mutableStateOf(false) }
    var pendingNearestTarget by remember { mutableStateOf<Pair<Boolean, Boolean>>(true to false) }
    var activeItinerary by remember { mutableStateOf<Pair<ItineraryModel, List<StoredTicket>>?>(null) }
    var manualRouteEditRequest by remember { mutableStateOf<PendingRouteEditRequest?>(null) }
    var quickTicketDialogTickets by remember { mutableStateOf<List<StoredTicket>?>(null) }
    var inspectedRailCard by remember { mutableStateOf<StoredRailCard?>(null) }
    var editingRailCard by remember { mutableStateOf<StoredRailCard?>(null) }
    var showNewRailCardEditor by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(forcedTab) {
        if (forcedTab != null) {
            currentTab = forcedTab.tab
            if (forcedTab.tab == CmeliakTab.SEARCH) {
                quickTicketDialogTickets = null
                activeItinerary = null
                inspectedRailCard = null
                editingRailCard = null
                showNewRailCardEditor = false
                showSettingsSheet = false
                showStatsSheet = false
                showWrappedDialog = false
                showPersonalStatsSheet = false
                showAlarmsSheet = false
                showDisruptionsSheet = false
                showDisruptionSettingsSheet = false
            }
            onConsumeForcedTab()
        }
    }

    LaunchedEffect(forcedOpenTicketIds, uiState.tickets) {
        if (!forcedOpenTicketIds.isNullOrEmpty() && uiState.tickets.isNotEmpty()) {
            val matched = forcedOpenTicketIds.mapNotNull { id -> uiState.tickets.firstOrNull { it.id == id } }
            if (matched.isNotEmpty()) {
                quickTicketDialogTickets = matched
                onConsumeForcedOpenTicketIds()
            }
        }
    }

    LaunchedEffect(forcedOpenNextTicket, uiState.tickets, uiState.tripGroups) {
        if (forcedOpenNextTicket && uiState.tickets.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val activeGroup = uiState.tripGroups.filterNot { it.isExpired(now) }
                .minByOrNull { it.tickets.firstOrNull()?.departureEpochMillis ?: Long.MAX_VALUE }
            val activeSingle = uiState.tickets.filterNot { it.isExpired(now) }
                .minByOrNull { if (it.departureEpochMillis > 0L) it.departureEpochMillis else Long.MAX_VALUE }
            quickTicketDialogTickets = when {
                activeGroup != null -> activeGroup.tickets
                activeSingle != null -> listOf(activeSingle)
                else -> listOf(uiState.tickets.first())
            }
            onConsumeForcedOpenNextTicket()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            viewModel.selectNearestStop(
                context = context,
                isOrigin = pendingNearestTarget.first,
                isVia = pendingNearestTarget.second
            )
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    val ticketImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importTicketFromUri(uri)
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val isOneUi = uiStyle == AppUiStyle.ONE_UI
    val hazeState = remember { HazeState() }
    val rootHazeState = remember { HazeState() }
    val searchListState = rememberLazyListState()
    val ticketsListState = rememberLazyListState()
    val headerDensity = LocalDensity.current
    val activeListState = when (currentTab) {
        CmeliakTab.SEARCH -> searchListState
        CmeliakTab.TICKETS -> ticketsListState
        CmeliakTab.WEBSHOP -> null
    }
    val headerTitleAlpha by remember(activeListState, headerDensity) {
        derivedStateOf {
            if (activeListState == null) 1f
            else if (activeListState.firstVisibleItemIndex > 0) 0f
            else {
                val fadePx = with(headerDensity) { 36.dp.toPx() }
                (1f - activeListState.firstVisibleItemScrollOffset / fadePx).coerceIn(0f, 1f)
            }
        }
    }
    var ticketMergeMode by remember { mutableStateOf(false) }
    LaunchedEffect(currentTab, uiState.tickets.size) {
        if (currentTab != CmeliakTab.TICKETS || uiState.tickets.size < 2) {
            ticketMergeMode = false
        }
    }

    val isStartupLoading = currentTab == CmeliakTab.SEARCH &&
        (uiState.isLoadingGtfs || !uiState.isStartupUiReady)
    val enableRootHaze = isOneUi && activeItinerary == null && !isStartupLoading
    CompositionLocalProvider(LocalOneUiRootHazeState provides if (enableRootHaze) rootHazeState else null) {
    Box(modifier = Modifier.fillMaxSize()) {
    CompositionLocalProvider(LocalOneUiRootHazeState provides null) {
    Scaffold(
        modifier = if (enableRootHaze) {
            Modifier
                .fillMaxSize()
                .hazeSource(state = rootHazeState)
        } else {
            Modifier.fillMaxSize()
        },
        topBar = {
            // Hide top bar during startup loading and in WebView E-shop
            if (currentTab != CmeliakTab.WEBSHOP && !isStartupLoading) {
                val disruptionCount = uiState.disruptions.size
                val badgeText = if (disruptionCount > 99) "99+" else "$disruptionCount"
                val activeAlarmsCount = uiState.activeAlarms.size
                val alarmsBadgeText = if (activeAlarmsCount > 99) "99+" else "$activeAlarmsCount"
                if (isOneUi) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OneUiProgressiveEdgeBlur(
                            hazeState = hazeState,
                            isTop = true,
                            modifier = Modifier.matchParentSize()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(start = 18.dp, end = 14.dp, top = 8.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(currentTab.titleRes),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .graphicsLayer {
                                        alpha = headerTitleAlpha
                                        translationY = -(1f - headerTitleAlpha) * with(headerDensity) { 8.dp.toPx() }
                                    }
                            )
                            val isDarkHeader = MaterialTheme.colorScheme.background.luminance() < 0.5f
                            val headerPillTint = OneUiColorTokens.floatingChrome(isDarkHeader)
                            val headerSepColor = MaterialTheme.colorScheme.onSurface.copy(
                                alpha = OneUiGlassTokens.DIVIDER_BUTTON_ALPHA
                            )
                            val headerHaptic = LocalHapticFeedback.current
                            val disruptionsInteraction = remember { MutableInteractionSource() }
                            val alarmsInteraction = remember { MutableInteractionSource() }
                            val statsInteraction = remember { MutableInteractionSource() }
                            val settingsInteraction = remember { MutableInteractionSource() }

                            Row(
                                modifier = Modifier
                                    .height(44.dp)
                                    .oneUiGlass(
                                        hazeState = hazeState,
                                        shape = CircleShape,
                                        blurTier = OneUiBlurTier.MD,
                                        shadowElevation = 6.dp,
                                        tintColorOverride = headerPillTint
                                    )
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .oneUiRecoilScale(disruptionsInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = disruptionsInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            headerHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.refreshDisruptions(force = false)
                                            showDisruptionsSheet = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (disruptionCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = OneUiColorTokens.BADGE_ORANGE,
                                                    contentColor = Color.White
                                                ) { Text(badgeText) }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Campaign,
                                                contentDescription = stringResource(R.string.cd_disruptions),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    } else {
                                        Icon(
                                            Icons.Default.Campaign,
                                            contentDescription = stringResource(R.string.cd_disruptions),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(headerSepColor)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .oneUiRecoilScale(alarmsInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = alarmsInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            headerHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.refreshActiveAlarms()
                                            showAlarmsSheet = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    val alarmIcon = if (activeAlarmsCount > 0) Icons.Default.AlarmOn else Icons.Default.Alarm
                                    if (activeAlarmsCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ) { Text(alarmsBadgeText) }
                                            }
                                        ) {
                                            Icon(
                                                alarmIcon,
                                                contentDescription = stringResource(R.string.cd_active_alarms),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    } else {
                                        Icon(
                                            alarmIcon,
                                            contentDescription = stringResource(R.string.cd_active_alarms),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(headerSepColor)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .oneUiRecoilScale(statsInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = statsInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            headerHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            showStatsSheet = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.BarChart,
                                        contentDescription = stringResource(R.string.cd_rail_journal),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(headerSepColor)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .oneUiRecoilScale(settingsInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = settingsInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            headerHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            initialSettingsCategory = null
                                            showSettingsSheet = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Tune,
                                        contentDescription = stringResource(R.string.cd_settings),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                }
                            }
                            if (uiState.showHeaderZsskButton) {
                                val headerCarrier = when {
                                    uiState.isCzechOnlyMode -> Carrier.CD
                                    uiState.isHistoricOnlyMode && uiState.historicCarrierScope == HistoricCarrierScope.CZ_ONLY -> Carrier.CD
                                    uiState.isHistoricOnlyMode -> Carrier.HISTORIC
                                    else -> null
                                }
                                val headerLabelRes = when {
                                    uiState.isCzechOnlyMode -> R.string.header_cd_button
                                    uiState.isHistoricOnlyMode && uiState.historicCarrierScope == HistoricCarrierScope.CZ_ONLY -> R.string.header_cd_button
                                    uiState.isHistoricOnlyMode -> R.string.header_historic_button
                                    else -> R.string.header_zssk_button
                                }
                                OneUiGlassCapsuleButton(
                                    hazeState = hazeState,
                                    blurRadius = OneUiGlassTokens.BLUR_MD_DP.dp,
                                    shadowElevation = 6.dp,
                                    tintColorOverride = headerPillTint,
                                    onClick = {
                                        if (headerCarrier != null) {
                                            CarrierLauncher.openCarrier(context, headerCarrier)
                                        } else {
                                            ZsskLauncher.openZsskApp(context)
                                        }
                                    }
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(headerLabelRes),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        IconButton(onClick = {
                            viewModel.refreshDisruptions(force = false)
                            showDisruptionsSheet = true
                        }) {
                            if (disruptionCount > 0) {
                                BadgedBox(badge = { Badge { Text(badgeText) } }) {
                                    Icon(
                                        Icons.Default.Campaign,
                                        contentDescription = stringResource(R.string.cd_disruptions)
                                    )
                                }
                            } else {
                                Icon(
                                    Icons.Default.Campaign,
                                    contentDescription = stringResource(R.string.cd_disruptions)
                                )
                            }
                        }
                        IconButton(onClick = {
                            viewModel.refreshActiveAlarms()
                            showAlarmsSheet = true
                        }) {
                            val alarmIcon = if (activeAlarmsCount > 0) Icons.Default.AlarmOn else Icons.Default.Alarm
                            if (activeAlarmsCount > 0) {
                                BadgedBox(badge = { Badge { Text(alarmsBadgeText) } }) {
                                    Icon(
                                        alarmIcon,
                                        contentDescription = stringResource(R.string.cd_active_alarms)
                                    )
                                }
                            } else {
                                Icon(
                                    alarmIcon,
                                    contentDescription = stringResource(R.string.cd_active_alarms)
                                )
                            }
                        }
                        IconButton(onClick = { showStatsSheet = true }) {
                            Icon(
                                Icons.Default.BarChart,
                                contentDescription = stringResource(R.string.cd_rail_journal)
                            )
                        }
                        IconButton(onClick = {
                            initialSettingsCategory = null
                            showSettingsSheet = true
                        }) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = stringResource(R.string.cd_settings)
                            )
                        }
                        if (uiState.showHeaderZsskButton) {
                            Spacer(Modifier.width(4.dp))
                            val headerCarrier = when {
                                uiState.isCzechOnlyMode -> Carrier.CD
                                uiState.isHistoricOnlyMode && uiState.historicCarrierScope == HistoricCarrierScope.CZ_ONLY -> Carrier.CD
                                uiState.isHistoricOnlyMode -> Carrier.HISTORIC
                                else -> null
                            }
                            val headerLabelRes = when {
                                uiState.isCzechOnlyMode -> R.string.header_cd_button
                                uiState.isHistoricOnlyMode && uiState.historicCarrierScope == HistoricCarrierScope.CZ_ONLY -> R.string.header_cd_button
                                uiState.isHistoricOnlyMode -> R.string.header_historic_button
                                else -> R.string.header_zssk_button
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (headerCarrier != null) {
                                        CarrierLauncher.openCarrier(context, headerCarrier)
                                    } else {
                                        ZsskLauncher.openZsskApp(context)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(headerLabelRes))
                            }
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (!isStartupLoading) {
                val activeTripsCount = remember(uiState.tickets, uiState.tripGroups) {
                    val now = System.currentTimeMillis()
                    val groupedIds = uiState.tripGroups.flatMap { it.tickets.map { t -> t.id } }.toSet()
                    val activeGroupsCount = uiState.tripGroups.count { !it.isExpired(now) }
                    val activeSinglesCount = uiState.tickets.count { it.id !in groupedIds && !it.isExpired(now) }
                    activeGroupsCount + activeSinglesCount
                }
                val visibleTabs = remember(uiState.effectiveShowWebShopTab) {
                    if (uiState.effectiveShowWebShopTab) CmeliakTab.entries
                    else listOf(CmeliakTab.SEARCH, CmeliakTab.TICKETS)
                }
                if (isOneUi) {
                    OneUiFloatingPillNavBar(
                        currentTab = currentTab,
                        visibleTabs = visibleTabs,
                        ticketCount = activeTripsCount,
                        hazeState = hazeState,
                        canMergeTickets = currentTab == CmeliakTab.TICKETS && uiState.tickets.size >= 2,
                        isMergeMode = ticketMergeMode,
                        onToggleMergeMode = { ticketMergeMode = !ticketMergeMode },
                        onAddTicket = if (currentTab == CmeliakTab.TICKETS) {
                            {
                                ticketImportLauncher.launch(
                                    arrayOf(
                                        "application/pdf",
                                        "image/*",
                                        "application/json",
                                        "text/plain",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            }
                        } else null,
                        onSelectTab = { currentTab = it }
                    )
                } else {
                    NavigationBar {
                        NavigationBarItem(
                            selected = currentTab == CmeliakTab.SEARCH,
                            onClick = { currentTab = CmeliakTab.SEARCH },
                            icon = { Icon(Icons.Default.Train, contentDescription = null) },
                            label = { Text(stringResource(CmeliakTab.SEARCH.titleRes)) }
                        )
                        NavigationBarItem(
                            selected = currentTab == CmeliakTab.TICKETS,
                            onClick = { currentTab = CmeliakTab.TICKETS },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (activeTripsCount > 0) {
                                            Badge { Text("$activeTripsCount") }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.ConfirmationNumber, contentDescription = null)
                                }
                            },
                            label = { Text(stringResource(CmeliakTab.TICKETS.titleRes)) }
                        )
                        if (uiState.effectiveShowWebShopTab) {
                            NavigationBarItem(
                                selected = currentTab == CmeliakTab.WEBSHOP,
                                onClick = { currentTab = CmeliakTab.WEBSHOP },
                                icon = { Icon(Icons.Default.ShoppingCart, contentDescription = null) },
                                label = { Text(stringResource(CmeliakTab.WEBSHOP.titleRes)) }
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val contentBoxModifier = when {
            isOneUi -> Modifier
                .fillMaxSize()
                .hazeSource(state = hazeState)
                .background(MaterialTheme.colorScheme.background)
            else -> Modifier
                .fillMaxSize()
                .padding(innerPadding)
        }
        val screenContentPadding = if (isOneUi) {
            innerPadding
        } else {
            PaddingValues(0.dp)
        }

        Box(modifier = contentBoxModifier) {
            when (currentTab) {
                CmeliakTab.SEARCH -> SearchScreen(
                    uiState = uiState,
                    onSelectOrigin = viewModel::selectOrigin,
                    onClearOrigin = viewModel::clearOrigin,
                    onSelectViaStop = viewModel::selectViaStop,
                    onSelectDestination = viewModel::selectDestination,
                    onClearDestination = viewModel::clearDestination,
                    onJumpToNearestHistoricDate = viewModel::jumpToNearestHistoricDate,
                    onSaveHistoricJourney = viewModel::saveHistoricJourneyRecord,
                    onSwapStops = viewModel::swapStops,
                    onShiftDateDays = viewModel::shiftDateDays,
                    onSelectDate = viewModel::setDate,
                    onResetNow = viewModel::resetToNow,
                    onShiftTimeMinutes = viewModel::shiftTimeMinutes,
                    onSelectTimeMinutes = viewModel::setTimeMinutes,
                    onToggleDirectOnly = viewModel::toggleDirectOnly,
                    onToggleSearchByArrival = viewModel::toggleSearchByArrival,
                    onCycleMaxWalkMeters = viewModel::cycleMaxWalkMeters,
                    onToggleExactStopsOnly = viewModel::toggleExactStopsOnly,
                    onUpdateSearchFilters = viewModel::updateSearchFilters,
                    onResetSearchFilters = viewModel::resetSearchFilters,
                    onSetReturnTripEnabled = viewModel::setReturnTripEnabled,
                    onSelectReturnDate = viewModel::setReturnDate,
                    onSelectReturnTimeMinutes = viewModel::setReturnTimeMinutes,
                    onCycleDiscountProfile = viewModel::cycleDiscountProfile,
                    onSearchReturnForJourney = viewModel::searchReturnForJourney,
                    onFindNearestStop = {
                        pendingNearestTarget = true to false
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            viewModel.selectNearestStop(context, isOrigin = true, isVia = false)
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                )
                            )
                        }
                    },
                    onFindNearestStopForTarget = { isOrigin, isVia ->
                        pendingNearestTarget = isOrigin to isVia
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            viewModel.selectNearestStop(context, isOrigin = isOrigin, isVia = isVia)
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                )
                            )
                        }
                    },
                    onPinJourneyToNowBar = { journey ->
                        val isCurrentlyPinned = uiState.activeTripSnapshot
                            ?.matchesTripKey(journeyMatchKey(journey)) == true
                        if (isCurrentlyPinned) {
                            viewModel.stopPinnedJourney(context)
                        } else {
                            ensureNotificationPermission()
                            viewModel.pinJourney(context, journey)
                        }
                    },
                    onStopNowBar = { viewModel.stopPinnedJourney(context) },
                    onShiftNowBarDelay = { delta -> viewModel.shiftNowBarDelay(context, delta) },
                    onSetNowBarDelay = { mins -> viewModel.setNowBarDelay(context, mins) },
                    onResetNowBarDelay = { viewModel.resetNowBarDelay(context) },
                    onSearchAlternativeConnection = { alert ->
                        viewModel.prefillAlternativeConnection(
                            originName = alert.hubStationName,
                            destName = alert.destinationName,
                            earliestDepEpochMs = alert.delayedArrivalEpochMs + 3 * 60_000L
                        )
                    },
                    onBuyJourneyInWebShop = { journey ->
                        if (uiState.effectiveShowWebShopTab) {
                            viewModel.setWebShopPrefill(journey)
                            currentTab = CmeliakTab.WEBSHOP
                        } else if (uiState.isCzechOnlyMode) {
                            CarrierLauncher.openCarrier(context, Carrier.CD)
                        } else {
                            ZsskLauncher.openZsskApp(context)
                        }
                    },
                    onOpenJourneyItinerary = { journey ->
                        val model = ItineraryBuilder.fromJourney(journey, viewModel.getLoadedGraph(), context)
                        activeItinerary = model to emptyList()
                    },
                    onOpenDepartureItinerary = { dep ->
                        val g = viewModel.getLoadedGraph()
                        val fullStops = g?.getFullStopsForTrip(dep.trip.index).orEmpty()
                        val depIdx = fullStops.indexOfFirst { it.stop.id == dep.originStop.id }.coerceAtLeast(0)
                        val arrSec = fullStops.lastOrNull()?.arrivalSec ?: (dep.departureSec + 1800)
                        val leg = JourneyLeg.TrainLeg(
                            trip = dep.trip,
                            fromStop = dep.originStop,
                            toStop = dep.terminalStop,
                            depSec = dep.departureSec,
                            arrSec = arrSec,
                            intermediateStops = fullStops.drop(depIdx + 1)
                        )
                        val synthJourney = Journey(date = uiState.selectedDate, legs = listOf(leg))
                        activeItinerary = ItineraryBuilder.fromJourney(synthJourney, g, context) to emptyList()
                    },
                    onAddCurrentToFavorites = viewModel::addCurrentRouteToFavorites,
                    onRemoveFavorite = viewModel::removeFavoriteRoute,
                    onLoadEarlierConnections = viewModel::loadEarlierConnections,
                    onLoadLaterConnections = viewModel::loadLaterConnections,
                    onClearRecentStops = viewModel::clearRecentStops,
                    onOpenDisruptionsSheet = { showDisruptionsSheet = true },
                    getStationDepartures = viewModel::getStationDepartures,
                    searchStops = viewModel::searchStops,
                    contentPadding = screenContentPadding,
                    listState = searchListState
                )

                CmeliakTab.TICKETS -> TicketVaultScreen(
                    tickets = uiState.tickets,
                    railCards = uiState.railCards,
                    pendingImports = uiState.pendingImports,
                    tripGroups = uiState.tripGroups,
                    ticketRouteOverrides = uiState.ticketRouteOverrides,
                    mergeSuggestion = uiState.mergeSuggestion,
                    disruptions = uiState.disruptions,
                    activeTripSnapshot = uiState.activeTripSnapshot,
                    onImportTicketUri = viewModel::importTicketFromUri,
                    onOpenRailCard = { inspectedRailCard = it },
                    onAddRailCard = {
                        editingRailCard = null
                        showNewRailCardEditor = true
                    },
                    onRetryPendingImport = viewModel::retryPendingImport,
                    onOpenPendingImport = { pendingId -> viewModel.openPendingImportExternally(context, pendingId) },
                    onDiscardPendingImport = viewModel::discardPendingImport,
                    onDeleteTicket = viewModel::deleteTicket,
                    onCreateTripGroup = viewModel::createTripGroup,
                    onDissolveTripGroup = viewModel::dissolveTripGroup,
                    onPinTicketToNowBar = { ticket ->
                        val isCurrentlyPinned = uiState.activeTripSnapshot
                            ?.matchesTickets(listOf(ticket.id)) == true
                        if (isCurrentlyPinned) {
                            viewModel.stopPinnedJourney(context)
                        } else {
                            ensureNotificationPermission()
                            viewModel.pinTicket(context, ticket)
                        }
                    },
                    onPinTripGroupToNowBar = { group ->
                        val groupIds = group.tickets.map { it.id }
                        val isCurrentlyPinned = uiState.activeTripSnapshot
                            ?.matchesTickets(groupIds) == true
                        if (isCurrentlyPinned) {
                            viewModel.stopPinnedJourney(context)
                        } else {
                            ensureNotificationPermission()
                            viewModel.pinTripGroup(context, group)
                        }
                    },
                    onOpenItineraryForTickets = { tickets ->
                        uiScope.launch {
                            val (_, applied) = withContext(Dispatchers.Default) {
                                viewModel.buildItineraryForTickets(tickets)
                            }
                            activeItinerary = applied to tickets
                        }
                    },
                    onOpenCodeForTickets = { tickets ->
                        quickTicketDialogTickets = tickets
                    },
                    contentPadding = screenContentPadding,
                    showAddFab = !isOneUi,
                    mergeMode = ticketMergeMode,
                    onMergeModeChange = { ticketMergeMode = it },
                    listState = ticketsListState
                )

                CmeliakTab.WEBSHOP -> ZsskWebShopScreen(
                    accountStatus = uiState.zsskAccountStatus,
                    onLoadCredentials = viewModel::loadZsskCredentialsOnDemand,
                    prefillPayload = uiState.webShopPrefill,
                    ticketPreferences = uiState.zsskTicketPrefs,
                    railCards = uiState.railCards,
                    contentPadding = screenContentPadding,
                    onOpenAccountSettings = {
                        initialSettingsCategory = SettingsCategory.ZSSK_ESHOP
                        showSettingsSheet = true
                    },
                    onTicketBytesDownloaded = { bytes ->
                        val ok = viewModel.importDownloadedTicketBytes(bytes)
                        if (ok) {
                            withContext(Dispatchers.Main) {
                                currentTab = CmeliakTab.TICKETS
                            }
                        }
                    }
                )
            }
        }
    }
    }

    LaunchedEffect(
        uiState.isLoadingGtfs,
        uiState.isUpdatingGtfs,
        uiState.isUpdatingCzechGtfs,
        uiState.feedInfoText,
        uiState.czechFeedInfoText
    ) {
        val current = activeItinerary ?: return@LaunchedEffect
        val attached = current.second
        if (attached.isEmpty()) return@LaunchedEffect
        val (_, refreshed) = withContext(Dispatchers.Default) {
            viewModel.buildItineraryForTickets(attached)
        }
        if (activeItinerary?.second == attached) {
            activeItinerary = refreshed to attached
        }
    }

    activeItinerary?.let { (model, attachedTickets) ->
        val attachedIds = attachedTickets.map { it.id }
        val isItineraryPinned = attachedIds.isNotEmpty() &&
            uiState.activeTripSnapshot?.matchesTickets(attachedIds) == true
        val isItineraryArchived = attachedTickets.isNotEmpty() &&
            attachedTickets.last().isExpired(System.currentTimeMillis())
        RouteItineraryDialog(
            model = model,
            showTicketButton = attachedTickets.isNotEmpty(),
            isPinnedToNowBar = isItineraryPinned,
            isArchived = isItineraryArchived,
            showPerLegAlarmButtons = uiState.showPerLegAlarmButtons,
            showStationNavigationButtons = uiState.showStationNavigationButtons,
            showAlightingConnections = uiState.showAlightingConnections,
            graph = viewModel.getLoadedGraphForDate(model.tripDate),
            activeDelayMinutes = if (isItineraryPinned) uiState.nowBarDelayMinutes else 0,
            disruptions = uiState.disruptions,
            mapFocusMode = uiState.mapFocusMode,
            onOpenTicket = if (attachedTickets.isNotEmpty()) {
                {
                    activeItinerary = null
                    quickTicketDialogTickets = attachedTickets
                }
            } else null,
            onPinToNowBar = if (attachedTickets.isNotEmpty()) {
                {
                    if (isItineraryPinned) {
                        viewModel.stopPinnedJourney(context)
                    } else {
                        ensureNotificationPermission()
                        viewModel.pinTickets(context, attachedTickets)
                    }
                }
            } else null,
            onEditRoute = if (attachedTickets.isNotEmpty()) {
                {
                    uiScope.launch {
                        val (baseModel, _) = withContext(Dispatchers.Default) {
                            viewModel.buildItineraryForTickets(attachedTickets)
                        }
                        val routeKey = RouteOverrideStore.routeKeyForTickets(attachedTickets)
                        manualRouteEditRequest = PendingRouteEditRequest(
                            routeKey = routeKey,
                            tickets = attachedTickets,
                            baseModel = baseModel,
                            overlapWarning = null
                        )
                    }
                }
            } else null,
            onBeforeScheduleAlarm = { ensureNotificationPermission() },
            onOpenAlarmsOverview = {
                activeItinerary = null
                viewModel.refreshActiveAlarms()
                showAlarmsSheet = true
            },
            onDismiss = { activeItinerary = null }
        )
    }

    val activeRouteEdit = manualRouteEditRequest ?: uiState.pendingOverlapPrompt
    activeRouteEdit?.let { req ->
        val isFromOverlapPrompt = manualRouteEditRequest == null
        RouteEditorSheet(
            routeKey = req.routeKey,
            baseModel = req.baseModel,
            initialOverride = viewModel.routeOverrideStore.load(req.routeKey),
            overlapWarning = req.overlapWarning,
            graph = viewModel.getLoadedGraph(),
            onSave = { override ->
                viewModel.saveRouteOverride(override)
                if (activeItinerary != null) {
                    uiScope.launch {
                        val (_, refreshed) = withContext(Dispatchers.Default) {
                            viewModel.buildItineraryForTickets(req.tickets)
                        }
                        activeItinerary = refreshed to req.tickets
                    }
                }
            },
            onReset = {
                viewModel.clearRouteOverride(req.routeKey)
                if (activeItinerary != null) {
                    uiScope.launch {
                        val (_, refreshed) = withContext(Dispatchers.Default) {
                            viewModel.buildItineraryForTickets(req.tickets)
                        }
                        activeItinerary = refreshed to req.tickets
                    }
                }
            },
            onDismiss = {
                if (isFromOverlapPrompt) {
                    viewModel.consumeOverlapPrompt()
                } else {
                    manualRouteEditRequest = null
                }
            }
        )
    }

    quickTicketDialogTickets?.let { tickets ->
        val latestTickets = tickets.map { t -> uiState.tickets.firstOrNull { it.id == t.id } ?: t }
        val header = if (latestTickets.size > 1) {
            "${latestTickets.first().origin} → ${latestTickets.last().destination}"
        } else {
            latestTickets.first().title
        }
        val ticketIds = latestTickets.map { it.id }
        val isDialogPinned = uiState.activeTripSnapshot?.matchesTickets(ticketIds) == true
        FullscreenVectorTicketDialog(
            tickets = latestTickets,
            headerTitle = header,
            allTickets = uiState.tickets,
            tripGroups = uiState.tripGroups.map { it.group },
            railCards = uiState.railCards,
            onOpenRailCard = { card -> inspectedRailCard = card },
            isPinnedToNowBar = isDialogPinned,
            onPinCurrentToNowBar = {
                if (isDialogPinned) {
                    viewModel.stopPinnedJourney(context)
                } else {
                    ensureNotificationPermission()
                    viewModel.pinTickets(context, latestTickets)
                }
            },
            onOpenRouteItinerary = {
                quickTicketDialogTickets = null
                uiScope.launch {
                    val (_, applied) = withContext(Dispatchers.Default) {
                        viewModel.buildItineraryForTickets(latestTickets)
                    }
                    activeItinerary = applied to latestTickets
                }
            },
            onUpdateSeatNote = { ticketId, note ->
                viewModel.updateTicketSeatNote(ticketId, note)
            },
            onDismiss = { quickTicketDialogTickets = null }
        )
    }

    inspectedRailCard?.let { activeCard ->
        val latest = uiState.railCards.firstOrNull { it.id == activeCard.id } ?: activeCard
        FullscreenRailCardDialog(
            card = latest,
            onEdit = {
                inspectedRailCard = null
                editingRailCard = latest
            },
            onDelete = {
                inspectedRailCard = null
                viewModel.deleteRailCard(latest.id)
            },
            onDismiss = { inspectedRailCard = null }
        )
    }

    if (showNewRailCardEditor || editingRailCard != null) {
        val suggestedCardIds = remember(uiState.tickets) {
            uiState.tickets.mapNotNull { it.customerCardId.trim().takeIf { id -> id.isNotBlank() } }.distinct()
        }
        RailCardEditorSheet(
            initial = editingRailCard,
            suggestedCardIds = suggestedCardIds,
            existingAccountNumbers = uiState.railCards
                .filter { it.type == RailCardType.ZSSK_ACCOUNT }
                .map { it.cardNumber.trim() }
                .toSet(),
            onImportAztecUri = viewModel::extractRailCardAztecFromUri,
            onApplyDiscountToDefaults = viewModel::applyRailCardDiscountToDefaults,
            onQuickAddZsskAccount = { accountNum, holder ->
                viewModel.saveRailCard(
                    StoredRailCard(
                        id = "",
                        type = RailCardType.ZSSK_ACCOUNT,
                        label = "",
                        cardNumber = accountNum,
                        holderName = holder,
                        barcodeFormat = RailCardBarcodeFormat.CODE_128
                    )
                )
            },
            onSave = { saved ->
                viewModel.saveRailCard(saved)
                showNewRailCardEditor = false
                editingRailCard = null
            },
            onDismiss = {
                showNewRailCardEditor = false
                editingRailCard = null
            }
        )
    }

    if (showStatsSheet) {
        RailStatsSheet(
            tickets = uiState.tickets,
            graph = viewModel.getLoadedGraph(),
            mapFocusMode = uiState.mapFocusMode,
            onOpenWrapped = {
                showStatsSheet = false
                showWrappedDialog = true
            },
            onDismiss = { showStatsSheet = false }
        )
    }

    if (showPersonalStatsSheet) {
        PersonalStatsSheet(
            enabled = uiState.personalStatsEnabled,
            events = uiState.personalStatsEvents,
            onToggle = viewModel::setPersonalStatsEnabled,
            onClear = viewModel::clearPersonalStats,
            onDismiss = { showPersonalStatsSheet = false }
        )
    }

    if (showWrappedDialog && activeWrappedPeriod != null) {
        CmeliakWrappedDialog(
            tickets = uiState.tickets,
            tripGroups = uiState.tripGroups,
            graph = viewModel.getLoadedGraph(),
            mapFocusMode = uiState.mapFocusMode,
            personalStatsEnabled = uiState.personalStatsEnabled,
            personalStatsEvents = uiState.personalStatsEvents,
            onTogglePersonalStats = viewModel::setPersonalStatsEnabled,
            onClearPersonalStats = viewModel::clearPersonalStats,
            period = activeWrappedPeriod,
            onDismiss = { showWrappedDialog = false }
        )
    }

    if (showAlarmsSheet) {
        val alarmsLifecycleOwner = LocalLifecycleOwner.current
        var reliabilityStatus by remember { mutableStateOf(BatteryReliabilityHelper.inspect(context)) }
        DisposableEffect(alarmsLifecycleOwner) {
            val obs = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    reliabilityStatus = BatteryReliabilityHelper.inspect(context)
                }
            }
            alarmsLifecycleOwner.lifecycle.addObserver(obs)
            onDispose { alarmsLifecycleOwner.lifecycle.removeObserver(obs) }
        }
        ActiveAlarmsSheet(
            alarms = uiState.activeAlarms,
            hasExactAlarmPermission = reliabilityStatus.canScheduleExactAlarms,
            isIgnoringBatteryOptimizations = reliabilityStatus.ignoringBatteryOptimizations,
            isXiaomiFamily = reliabilityStatus.isXiaomiFamily,
            commuterTrains = uiState.commuterTrains,
            graph = viewModel.getLoadedGraphForDate(LocalDate.now()),
            onAddCommuterTrain = { trainCode, fromStop, toStop, daysMask, depTimeHint, leadMinutes ->
                if (leadMinutes != null) ensureNotificationPermission()
                viewModel.addCommuterTrain(
                    trainCode = trainCode,
                    fromStopName = fromStop,
                    toStopName = toStop,
                    daysMask = daysMask,
                    depTimeHint = depTimeHint,
                    reminderLeadMinutes = leadMinutes
                )
            },
            onUpdateCommuterSchedule = { subId, daysMask, leadMinutes ->
                if (leadMinutes != null) ensureNotificationPermission()
                viewModel.updateCommuterTrainSchedule(subId, daysMask, leadMinutes)
            },
            onPinCommuterTrain = { sub ->
                ensureNotificationPermission()
                viewModel.pinCommuterTrainToNowBar(context, sub)
            },
            onRemoveCommuterTrain = viewModel::removeCommuterTrain,
            onRequestExactAlarmPermission = { showExactAlarmPermissionDialog = true },
            onOpenBatteryOptimization = { BatteryReliabilityHelper.openBatteryOptimizationSettings(context) },
            onOpenXiaomiAutostart = { BatteryReliabilityHelper.openXiaomiAutostartSettings(context) },
            onCancelAlarm = viewModel::cancelTripAlarm,
            onCancelAll = viewModel::cancelAllTripAlarms,
            onDismiss = { showAlarmsSheet = false }
        )
    }

    if (showDisruptionsSheet) {
        DisruptionsFeedSheet(
            disruptions = uiState.disruptions,
            settings = uiState.disruptionSettings,
            commuterTrains = uiState.commuterTrains,
            onRefresh = { viewModel.refreshDisruptions(force = true) },
            onOpenSettings = { showDisruptionSettingsSheet = true },
            onDismiss = { showDisruptionsSheet = false }
        )
    }

    if (showDisruptionSettingsSheet) {
        DisruptionSettingsSheet(
            disruptionSettings = uiState.disruptionSettings,
            disruptionsCount = uiState.disruptions.size,
            mapFocusMode = uiState.mapFocusMode,
            onSave = viewModel::saveDisruptionSettings,
            onDismiss = { showDisruptionSettingsSheet = false }
        )
    }

    if (showSettingsSheet) {
        SettingsAndTestSheet(
            uiStyle = uiStyle,
            onChangeUiStyle = onChangeUiStyle,
            selectedAppIcon = selectedAppIcon,
            onSelectAppIcon = { option ->
                if (option != selectedAppIcon && AppIconManager.selectIcon(context, option)) {
                    selectedAppIcon = option
                    ActiveTripService.refreshNotification(context)
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_icon_changed_toast, context.getString(option.titleRes)),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            autoPinNowBar = uiState.autoPinNowBar,
            onToggleAutoPinNowBar = { enabled ->
                if (enabled) ensureNotificationPermission()
                viewModel.setAutoPinNowBar(enabled)
            },
            smartDelayGpsEnabled = uiState.smartDelayGpsEnabled,
            onToggleSmartDelayGps = { enabled ->
                if (enabled) {
                    if (!SmartDelayPrefs.hasAllRequiredPermissions(context)) {
                        showGpsPermissionDialog = true
                    } else {
                        ensureNotificationPermission()
                        viewModel.setSmartDelayGpsEnabled(true)
                    }
                } else {
                    viewModel.setSmartDelayGpsEnabled(false)
                }
            },
            smartDelayExactAlarmsEnabled = uiState.smartDelayExactAlarmsEnabled,
            onToggleSmartDelayExactAlarms = { enabled ->
                if (enabled) {
                    if (!SmartDelayPrefs.hasExactAlarmPermission(context)) {
                        showExactAlarmPermissionDialog = true
                    } else {
                        viewModel.setSmartDelayExactAlarmsEnabled(true)
                    }
                } else {
                    viewModel.setSmartDelayExactAlarmsEnabled(false)
                }
            },
            smartDelayAllowInPowerSave = uiState.smartDelayAllowInPowerSave,
            onToggleSmartDelayAllowInPowerSave = viewModel::setSmartDelayAllowInPowerSave,
            smartDelayExactInPowerSave = uiState.smartDelayExactInPowerSave,
            onToggleSmartDelayExactInPowerSave = viewModel::setSmartDelayExactInPowerSave,
            smartDelayMinConfidencePercent = uiState.smartDelayMinConfidencePercent,
            onChangeSmartDelayMinConfidence = viewModel::setSmartDelayMinConfidence,
            smartDelayMinDelayMinutes = uiState.smartDelayMinDelayMinutes,
            onChangeSmartDelayMinDelayMinutes = viewModel::setSmartDelayMinDelayMinutes,
            lockscreenPublicNowBar = uiState.lockscreenPublicNowBar,
            onToggleLockscreenPublicNowBar = viewModel::setLockscreenPublicNowBar,
            showCarrierLinkInNowBar = uiState.showCarrierLinkInNowBar,
            onToggleShowCarrierLinkInNowBar = viewModel::setShowCarrierLinkInNowBar,
            nowBarAccentMode = uiState.nowBarAccentMode,
            onChangeNowBarAccentMode = viewModel::setNowBarAccentMode,
            nowBarCmeliakSwatchIndex = uiState.nowBarCmeliakSwatchIndex,
            onChangeNowBarCmeliakSwatchIndex = viewModel::setNowBarCmeliakSwatchIndex,
            showHeaderZsskButton = uiState.showHeaderZsskButton,
            onToggleShowHeaderZsskButton = viewModel::setShowHeaderZsskButton,
            showWebShopTab = uiState.showWebShopTab,
            onToggleShowWebShopTab = viewModel::setShowWebShopTab,
            showPerLegAlarmButtons = uiState.showPerLegAlarmButtons,
            onToggleShowPerLegAlarmButtons = viewModel::setShowPerLegAlarmButtons,
            showStationNavigationButtons = uiState.showStationNavigationButtons,
            onToggleShowStationNavigationButtons = viewModel::setShowStationNavigationButtons,
            showAlightingConnections = uiState.showAlightingConnections,
            onToggleShowAlightingConnections = viewModel::setShowAlightingConnections,
            personalStatsEnabled = uiState.personalStatsEnabled,
            onTogglePersonalStats = viewModel::setPersonalStatsEnabled,
            onOpenPersonalStats = {
                showSettingsSheet = false
                showPersonalStatsSheet = true
            },
            activeWrappedPeriod = activeWrappedPeriod,
            onOpenWrapped = {
                showSettingsSheet = false
                if (activeWrappedPeriod != null) showWrappedDialog = true
            },
            onExportBackup = {
                backupExportLauncher.launch("cmeliak_backup_${LocalDate.now()}.json")
            },
            onImportBackup = {
                backupImportLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
            },
            activeDisruptionSourcesCount = uiState.disruptionSettings.activeSources().size,
            onOpenDisruptionSettings = {
                showSettingsSheet = false
                showDisruptionSettingsSheet = true
            },
            accountStatus = uiState.zsskAccountStatus,
            onLoadCredentials = viewModel::loadZsskCredentialsOnDemand,
            zsskTicketPrefs = uiState.zsskTicketPrefs,
            onUpdateZsskTicketPrefs = viewModel::updateZsskTicketPrefs,
            isNowBarActive = uiState.pinnedTripLabel != null,
            feedInfoText = uiState.feedInfoText,
            isUpdatingGtfs = uiState.isUpdatingGtfs,
            slovakRailEnabled = uiState.slovakRailEnabled,
            hasDownloadedSlovakRail = uiState.hasDownloadedSlovakRail,
            slovakCachedSizeBytes = uiState.slovakCachedSizeBytes,
            hasDownloadedCzechRail = uiState.hasDownloadedCzechRail,
            czechCachedSizeBytes = uiState.czechCachedSizeBytes,
            czechRailEnabled = uiState.czechRailEnabled,
            isUpdatingCzechGtfs = uiState.isUpdatingCzechGtfs,
            czechFeedInfoText = uiState.czechFeedInfoText,
            historicRailEnabled = uiState.historicRailEnabled,
            hasDownloadedHistoricRail = uiState.hasDownloadedHistoricRail,
            historicCachedSizeBytes = uiState.historicCachedSizeBytes,
            isUpdatingHistoricGtfs = uiState.isUpdatingHistoricGtfs,
            historicFeedInfoText = uiState.historicFeedInfoText,
            historicGtfsUpdateAvailable = uiState.historicGtfsUpdateAvailable,
            historicCarrierScope = uiState.historicCarrierScope,
            gtfsAutoCheckPolicy = uiState.gtfsAutoCheckPolicy,
            onChangeGtfsAutoCheckPolicy = viewModel::setGtfsAutoCheckPolicy,
            skGtfsUpdateAvailable = uiState.skGtfsUpdateAvailable,
            czGtfsUpdateAvailable = uiState.czGtfsUpdateAvailable,
            onSaveCredentials = { email, pass, autoLogin ->
                viewModel.saveZsskCredentials(email, pass, autoLogin)
            },
            onClearCredentials = viewModel::clearZsskCredentials,
            onClearWebShopCache = viewModel::clearWebShopCache,
            onUpdateGtfs = viewModel::updateGtfsFromZsr,
            onToggleSlovakRail = viewModel::setSlovakRailEnabled,
            onToggleCzechRail = viewModel::setCzechRailEnabled,
            onUpdateCzechGtfs = viewModel::updateCzechRailGtfs,
            onToggleHistoricRail = viewModel::setHistoricRailEnabled,
            onUpdateHistoricGtfs = viewModel::updateHistoricGtfs,
            onSelectHistoricCarrierScope = viewModel::setHistoricCarrierScope,
            onDeleteSlovakGtfs = viewModel::deleteDownloadedSlovakGtfs,
            onDeleteCzechGtfs = viewModel::deleteCachedCzechGtfs,
            onDeleteHistoricGtfs = viewModel::deleteCachedHistoricGtfs,
            onRefreshAutoNowBar = viewModel::refreshAutoNowBarSchedule,
            onTestNowBar = {
                ensureNotificationPermission()
                viewModel.startDemoNowBar(context)
            },
            onStopNowBar = { viewModel.stopPinnedJourney(context) },
            initialCategory = initialSettingsCategory,
            onDismiss = {
                showSettingsSheet = false
                initialSettingsCategory = null
            }
        )
    }

    pendingDelayAdjustment?.let { pending ->
        AdjustDelaySheet(
            pending = pending,
            onApply = { minutes ->
                viewModel.setNowBarDelay(context, minutes, pending.segmentIndex)
                onConsumeDelayAdjustment()
            },
            onDismiss = onConsumeDelayAdjustment
        )
    }

    uiState.preAnnouncedDelayPrompt?.let { prompt ->
        if (pendingDelayAdjustment == null) {
            val timestamp = formatDisruptionTimestamp(context, prompt.disruption.publishedEpochMs)
            AlertDialog(
                onDismissRequest = { viewModel.dismissPreAnnouncedDelayPrompt(context) },
                icon = { Icon(Icons.Default.WarningAmber, contentDescription = null) },
                title = { Text(stringResource(R.string.delay_prompt_title, prompt.trainLabel)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OneUiDialogWindowBlur(enabled = isOneUi)
                        Text(
                            text = stringResource(R.string.delay_prompt_body, prompt.delayMinutes),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = prompt.disruption.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (timestamp.isNotBlank()) {
                            Text(
                                text = timestamp,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = stringResource(R.string.delay_prompt_question),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.setNowBarDelay(context, prompt.delayMinutes, prompt.segmentIndex)
                        }
                    ) {
                        Text(stringResource(R.string.delay_prompt_confirm, prompt.delayMinutes))
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { viewModel.dismissPreAnnouncedDelayPrompt(context) }
                        ) {
                            Text(stringResource(R.string.common_no))
                        }
                        TextButton(
                            onClick = {
                                val reasonWithTime = buildString {
                                    append(prompt.disruption.text)
                                    if (timestamp.isNotBlank()) append(" ($timestamp)")
                                }
                                viewModel.dismissPreAnnouncedDelayPrompt(context)
                                onOpenManualDelayAdjustment(
                                    PendingDelayAdjustment(
                                        suggestedMinutes = prompt.delayMinutes,
                                        confidencePercent = -1,
                                        reason = reasonWithTime,
                                        segmentIndex = prompt.segmentIndex
                                    )
                                )
                            }
                        ) {
                            Text(stringResource(R.string.common_edit))
                        }
                    }
                }
            )
        }
    }

    if (showGpsPermissionDialog) {
        GpsPermissionRequiredDialog(
            onAllPermissionsGranted = {
                ensureNotificationPermission()
                viewModel.setSmartDelayGpsEnabled(true)
                showGpsPermissionDialog = false
            },
            onDismiss = { showGpsPermissionDialog = false }
        )
    }

    if (showExactAlarmPermissionDialog) {
        ExactAlarmPermissionDialog(
            onPermissionGranted = {
                viewModel.setSmartDelayExactAlarmsEnabled(true)
                viewModel.refreshActiveAlarms()
                viewModel.refreshAutoNowBarSchedule()
                showExactAlarmPermissionDialog = false
            },
            onDismiss = { showExactAlarmPermissionDialog = false }
        )
    }
    }
    }
}

@Composable
private fun GpsPermissionRequiredDialog(
    onAllPermissionsGranted: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasFine by remember { mutableStateOf(SmartDelayPrefs.hasFineLocation(context)) }

    fun refreshPerms() {
        hasFine = SmartDelayPrefs.hasFineLocation(context)
        if (hasFine) {
            onAllPermissionsGranted()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPerms()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val fineLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        refreshPerms()
    }

    fun openAppLocationSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.MyLocation, contentDescription = null) },
        title = { Text(stringResource(R.string.gps_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.gps_dialog_intro),
                    style = MaterialTheme.typography.bodySmall
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (hasFine) Icons.Default.CheckCircle else Icons.Default.Cancel,
                            contentDescription = null,
                            tint = if (hasFine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.gps_dialog_precise_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = stringResource(R.string.gps_dialog_precise_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            if (!hasFine) {
                Button(
                    onClick = {
                        fineLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                ) {
                    Text(stringResource(R.string.gps_dialog_allow))
                }
            } else {
                Button(onClick = onAllPermissionsGranted) {
                    Text(stringResource(R.string.gps_dialog_enable_check))
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!hasFine) {
                    TextButton(onClick = { openAppLocationSettings() }) {
                        Text(stringResource(R.string.gps_dialog_app_settings))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    )
}

@Composable
private fun ExactAlarmPermissionDialog(
    onPermissionGranted: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasExactAlarm by remember { mutableStateOf(SmartDelayPrefs.hasExactAlarmPermission(context)) }

    fun refreshExactAlarmPerm() {
        hasExactAlarm = SmartDelayPrefs.hasExactAlarmPermission(context)
        if (hasExactAlarm) {
            onPermissionGranted()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshExactAlarmPerm()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openExactAlarmSettings() {
        val exactIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatching { context.startActivity(exactIntent) }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Alarm, contentDescription = null) },
        title = { Text(stringResource(R.string.exact_alarm_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.exact_alarm_dialog_body_1),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = stringResource(R.string.exact_alarm_dialog_body_2),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.exact_alarm_dialog_steps),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        confirmButton = {
            if (hasExactAlarm) {
                Button(onClick = onPermissionGranted) {
                    Text(stringResource(R.string.exact_alarm_dialog_enable))
                }
            } else {
                Button(onClick = { openExactAlarmSettings() }) {
                    Text(stringResource(R.string.exact_alarm_dialog_open_settings))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AdjustDelaySheet(
    pending: PendingDelayAdjustment,
    onApply: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var minutes by remember(pending) { mutableIntStateOf(pending.suggestedMinutes) }
    var textInput by remember(pending) { mutableStateOf(pending.suggestedMinutes.toString()) }

    fun updateMinutes(newVal: Int) {
        val clamped = newVal.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
        minutes = clamped
        textInput = clamped.toString()
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        val isOneUiSheet = LocalAppUiStyle.current == AppUiStyle.ONE_UI
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .then(if (isOneUiSheet) Modifier else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (pending.confidencePercent > 0) {
                    stringResource(R.string.adjust_delay_verified_title, pending.confidencePercent)
                } else {
                    stringResource(R.string.adjust_delay_disruption_title)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (pending.reason.isNotBlank()) {
                Text(
                    text = pending.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedTextField(
                value = textInput,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(3)
                    textInput = digits
                    minutes = digits.toIntOrNull()?.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES) ?: 0
                },
                label = { Text(stringResource(R.string.adjust_delay_input_label, LiveTripTimeline.MAX_DELAY_MINUTES)) },
                suffix = { Text(stringResource(R.string.unit_min)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(onClick = { updateMinutes(minutes - 10) }, enabled = minutes > 0) { Text("-10m") }
                FilledTonalButton(onClick = { updateMinutes(minutes - 5) }, enabled = minutes > 0) { Text("-5m") }
                FilledTonalButton(onClick = { updateMinutes(minutes - 1) }, enabled = minutes > 0) { Text("-1m") }
                FilledTonalButton(onClick = { updateMinutes(minutes + 1) }) { Text("+1m") }
                FilledTonalButton(onClick = { updateMinutes(minutes + 5) }) { Text("+5m") }
                FilledTonalButton(onClick = { updateMinutes(minutes + 10) }) { Text("+10m") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.adjust_delay_ignore))
                }
                Button(
                    onClick = { onApply(minutes) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (minutes == 0) stringResource(R.string.adjust_delay_save_zero)
                        else stringResource(R.string.adjust_delay_save_plus, minutes)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun OneUiFloatingPillNavBar(
    currentTab: CmeliakTab,
    visibleTabs: List<CmeliakTab> = CmeliakTab.entries,
    ticketCount: Int,
    hazeState: HazeState?,
    canMergeTickets: Boolean = false,
    isMergeMode: Boolean = false,
    onToggleMergeMode: (() -> Unit)? = null,
    onAddTicket: (() -> Unit)? = null,
    onSelectTab: (CmeliakTab) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillTint = OneUiColorTokens.floatingChrome(isDark)
    val targetTabWidth = when {
        onAddTicket != null && canMergeTickets -> if (LocalDensity.current.fontScale > 1.15f) 72.dp else 68.dp
        LocalDensity.current.fontScale > 1.15f -> 88.dp
        else -> 84.dp
    }
    val tabWidth by animateDpAsState(
        targetValue = targetTabWidth,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "oneui_tab_width"
    )
    val pillHeight = 58.dp
    val innerPadding = 4.dp
    val indicatorHeight = 50.dp

    val selectedIndex = visibleTabs.indexOf(currentTab).coerceAtLeast(0)
    val indicatorOffset by animateDpAsState(
        targetValue = tabWidth * selectedIndex,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f),
        label = "oneui_pill_slide"
    )

    val bubbleFill = if (isDark) {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.17f), Color.White.copy(alpha = 0.09f))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.11f))
        )
    }
    val bubbleRim = if (isDark) {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.06f))
        )
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        OneUiProgressiveEdgeBlur(
            hazeState = hazeState,
            isTop = false,
            modifier = Modifier.matchParentSize()
        )
        Row(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 430.dp)
                    .height(pillHeight)
                    .oneUiGlass(
                        hazeState = hazeState,
                        shape = CircleShape,
                        blurTier = OneUiBlurTier.MD,
                        shadowElevation = 6.dp,
                        tintColorOverride = pillTint
                    )
                    .padding(innerPadding)
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(tabWidth)
                        .height(indicatorHeight)
                        .clip(CircleShape)
                        .background(bubbleFill)
                        .border(0.75.dp, bubbleRim, CircleShape)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    visibleTabs.forEach { tab ->
                        val isTabSelected = tab == currentTab
                        val tabInteraction = remember { MutableInteractionSource() }
                        val contentColor by animateColorAsState(
                            targetValue = if (isTabSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f)
                            },
                            label = "oneui_nav_fg"
                        )
                        val icon = when (tab) {
                            CmeliakTab.SEARCH -> if (isTabSelected) Icons.Filled.Train else Icons.Outlined.Train
                            CmeliakTab.TICKETS -> if (isTabSelected) Icons.Filled.ConfirmationNumber else Icons.Outlined.ConfirmationNumber
                            CmeliakTab.WEBSHOP -> if (isTabSelected) Icons.Filled.ShoppingCart else Icons.Outlined.ShoppingCart
                        }
                        Column(
                            modifier = Modifier
                                .width(tabWidth)
                                .height(indicatorHeight)
                                .oneUiRecoilScale(tabInteraction, OneUiRecoilPreset.BUTTON)
                                .clip(CircleShape)
                                .semantics { selected = isTabSelected }
                                .clickable(
                                    interactionSource = tabInteraction,
                                    indication = LocalIndication.current,
                                    role = Role.Tab
                                ) {
                                    if (!isTabSelected) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectTab(tab)
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (tab == CmeliakTab.TICKETS && ticketCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = OneUiColorTokens.BADGE_ORANGE,
                                            contentColor = Color.White
                                        ) { Text("$ticketCount") }
                                    }
                                ) {
                                    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(22.dp))
                                }
                            } else {
                                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(tab.titleRes),
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = if (isTabSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = contentColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = onAddTicket != null,
                enter = fadeIn() + scaleIn(initialScale = 0.8f) + expandHorizontally(),
                exit = fadeOut() + scaleOut(targetScale = 0.8f) + shrinkHorizontally()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val showMergedActionCapsule = canMergeTickets && onToggleMergeMode != null
                    Spacer(Modifier.width(if (showMergedActionCapsule) 8.dp else 10.dp))
                    Box(
                        modifier = Modifier
                            .then(
                                if (showMergedActionCapsule) Modifier.height(pillHeight)
                                else Modifier.size(pillHeight)
                            )
                            .oneUiGlass(
                                hazeState = hazeState,
                                shape = CircleShape,
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 6.dp,
                                tintColorOverride = pillTint
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showMergedActionCapsule) {
                            val mergeInteraction = remember { MutableInteractionSource() }
                            val addInteraction = remember { MutableInteractionSource() }
                            val mergePressed by mergeInteraction.collectIsPressedAsState()
                            val addPressed by addInteraction.collectIsPressedAsState()
                            val mergeBubbleAlpha by animateFloatAsState(
                                targetValue = if (isMergeMode || mergePressed) 1f else 0f,
                                label = "oneui_merge_bubble"
                            )
                            val addBubbleAlpha by animateFloatAsState(
                                targetValue = if (addPressed) 1f else 0f,
                                label = "oneui_add_bubble"
                            )
                            Row(
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .oneUiRecoilScale(mergeInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = mergeInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onToggleMergeMode?.invoke()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .graphicsLayer { alpha = mergeBubbleAlpha }
                                            .clip(CircleShape)
                                            .background(bubbleFill)
                                            .border(0.75.dp, bubbleRim, CircleShape)
                                    )
                                    Icon(
                                        if (isMergeMode) Icons.Default.Close else Icons.AutoMirrored.Filled.MergeType,
                                        contentDescription = if (isMergeMode) {
                                            stringResource(R.string.cd_merge_cancel)
                                        } else {
                                            stringResource(R.string.cd_merge_tickets)
                                        },
                                        tint = if (isMergeMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(
                                            MaterialTheme.colorScheme.onSurface.copy(
                                                alpha = OneUiGlassTokens.DIVIDER_BUTTON_ALPHA
                                            )
                                        )
                                )
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .oneUiRecoilScale(addInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = addInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onAddTicket?.invoke()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .graphicsLayer { alpha = addBubbleAlpha }
                                            .clip(CircleShape)
                                            .background(bubbleFill)
                                            .border(0.75.dp, bubbleRim, CircleShape)
                                    )
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = stringResource(R.string.cd_add_ticket),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        } else {
                            val addSingleInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .oneUiRecoilScale(addSingleInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clickable(
                                        interactionSource = addSingleInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onAddTicket?.invoke()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_add_ticket),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(25.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

