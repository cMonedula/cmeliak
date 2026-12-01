package sk.cmeliak.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import java.time.LocalDate
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.FullscreenVectorTicketDialog
import sk.cmeliak.app.tickets.RouteOverrideStore
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketVaultScreen
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.DisruptionSourceConfig
import sk.cmeliak.app.trip.DisruptionSourceSlot
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.ui.DisruptionSettingsSheet
import sk.cmeliak.app.ui.DisruptionsFeedSheet
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryModel
import sk.cmeliak.app.ui.MainViewModel
import sk.cmeliak.app.ui.PendingRouteEditRequest
import sk.cmeliak.app.ui.RailStatsSheet
import sk.cmeliak.app.ui.RouteEditorSheet
import sk.cmeliak.app.ui.RouteItineraryDialog
import sk.cmeliak.app.ui.SearchScreen
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.CmeliakTheme
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiMasterSwitchBar
import sk.cmeliak.app.webview.ZsskCredentials
import sk.cmeliak.app.webview.ZsskWebShopScreen

private enum class CmeliakTab(val title: String) {
    SEARCH("Spoje"),
    TICKETS("Lístky"),
    WEBSHOP("E-shop")
}

private data class PendingDelayAdjustment(
    val suggestedMinutes: Int,
    val confidencePercent: Int,
    val reason: String,
    val segmentIndex: Int = -1
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var requestedTab by mutableStateOf<CmeliakTab?>(null)
    private var requestedOpenTicketIds by mutableStateOf<List<String>?>(null)
    private var requestedOpenNextTicket by mutableStateOf(false)
    private var requestedDelayAdjustment by mutableStateOf<PendingDelayAdjustment?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.decorView.isForceDarkAllowed = false
        }
        handleIncomingTicketIntent(intent)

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
                    onConsumeDelayAdjustment = { requestedDelayAdjustment = null }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSmartDelayGpsPermissionState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingTicketIntent(intent)
    }

    private fun handleIncomingTicketIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == ActiveTripService.ACTION_SEARCH_ALTERNATIVE_CONNECTION) {
            val orig = intent.getStringExtra(ActiveTripService.EXTRA_ALT_ORIGIN_NAME).orEmpty()
            val dest = intent.getStringExtra(ActiveTripService.EXTRA_ALT_DEST_NAME).orEmpty()
            val depMs = intent.getLongExtra(ActiveTripService.EXTRA_ALT_DEP_EPOCH_MS, System.currentTimeMillis())
            if (orig.isNotBlank() && dest.isNotBlank()) {
                viewModel.prefillAlternativeConnection(orig, dest, depMs)
                requestedTab = CmeliakTab.SEARCH
            }
            return
        }
        if (intent.action == CmeliakTicketWidget.ACTION_OPEN_NEXT_TICKET) {
            requestedTab = CmeliakTab.TICKETS
            requestedOpenNextTicket = true
            return
        }
        if (intent.action == ActiveTripService.ACTION_OPEN_ADJUST_DELAY) {
            val mins = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_MINUTES, 0)
            val conf = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_CONFIDENCE, 0)
            val reason = intent.getStringExtra(ActiveTripService.EXTRA_DELAY_REASON).orEmpty()
            val segIdx = intent.getIntExtra(ActiveTripService.EXTRA_DELAY_SEGMENT_INDEX, -1)
            if (mins > 0) {
                requestedDelayAdjustment = PendingDelayAdjustment(mins, conf, reason, segIdx)
            }
            return
        }
        if (intent.action == ActiveTripService.ACTION_OPEN_TICKETS_FROM_NOW_BAR) {
            val ids = intent.getStringArrayListExtra(ActiveTripService.EXTRA_TICKET_IDS)
            if (!ids.isNullOrEmpty()) {
                requestedTab = CmeliakTab.TICKETS
                requestedOpenTicketIds = ids
            }
            return
        }
        val incomingUris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { incomingUris.add(it) }
            }
            Intent.ACTION_SEND -> {
                val extraStream: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                extraStream?.let { incomingUris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streams: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                streams?.forEach { incomingUris.add(it) }
            }
        }
        // Fallback for Xiaomi / MIUI File Manager & Gallery which sometimes pass URIs only via ClipData
        if (incomingUris.isEmpty() && (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE || intent.action == Intent.ACTION_VIEW)) {
            val clip = intent.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { incomingUris.add(it) }
                }
            }
        }
        if (incomingUris.isNotEmpty()) {
            viewModel.importTicketsFromUris(incomingUris.toList())
            requestedTab = CmeliakTab.TICKETS
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CmeliakRoot(
    viewModel: MainViewModel,
    uiStyle: AppUiStyle,
    onChangeUiStyle: (AppUiStyle) -> Unit,
    forcedTab: CmeliakTab?,
    onConsumeForcedTab: () -> Unit,
    forcedOpenTicketIds: List<String>?,
    onConsumeForcedOpenTicketIds: () -> Unit,
    forcedOpenNextTicket: Boolean,
    onConsumeForcedOpenNextTicket: () -> Unit,
    pendingDelayAdjustment: PendingDelayAdjustment?,
    onConsumeDelayAdjustment: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    var currentTab by remember { mutableStateOf(CmeliakTab.SEARCH) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var showDisruptionsSheet by remember { mutableStateOf(false) }
    var showDisruptionSettingsSheet by remember { mutableStateOf(false) }
    var showGpsPermissionDialog by remember { mutableStateOf(false) }
    var pendingNearestTarget by remember { mutableStateOf<Pair<Boolean, Boolean>>(true to false) }
    var activeItinerary by remember { mutableStateOf<Pair<ItineraryModel, List<StoredTicket>>?>(null) }
    var manualRouteEditRequest by remember { mutableStateOf<PendingRouteEditRequest?>(null) }
    var quickTicketDialogTickets by remember { mutableStateOf<List<StoredTicket>?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(forcedTab) {
        if (forcedTab != null) {
            currentTab = forcedTab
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

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            // Hide top bar completely in WebView E-shop to maximize screen space
            if (currentTab != CmeliakTab.WEBSHOP) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    if (uiStyle == AppUiStyle.ONE_UI) {
                        Text(
                            text = currentTab.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    IconButton(onClick = {
                        viewModel.refreshDisruptions(force = false)
                        showDisruptionsSheet = true
                    }) {
                        val recentCount = uiState.disruptions.count {
                            System.currentTimeMillis() - it.publishedEpochMs < 6 * 60 * 60_000L
                        }
                        if (recentCount > 0) {
                            BadgedBox(badge = { Badge { Text("$recentCount") } }) {
                                Icon(
                                    Icons.Default.Campaign,
                                    contentDescription = "Mimoriadnosti na trati"
                                )
                            }
                        } else {
                            Icon(
                                Icons.Default.Campaign,
                                contentDescription = "Mimoriadnosti na trati"
                            )
                        }
                    }
                    IconButton(onClick = { showStatsSheet = true }) {
                        Icon(
                            Icons.Default.BarChart,
                            contentDescription = "Železničný denník a štatistiky"
                        )
                    }
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = "Nastavenia, vzhľad a ZSSK konto"
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    FilledTonalButton(
                        onClick = { ZsskLauncher.openZsskApp(context) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("ZSSK")
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            val activeTripsCount = remember(uiState.tickets, uiState.tripGroups) {
                val now = System.currentTimeMillis()
                val groupedIds = uiState.tripGroups.flatMap { it.tickets.map { t -> t.id } }.toSet()
                val activeGroupsCount = uiState.tripGroups.count { !it.isExpired(now) }
                val activeSinglesCount = uiState.tickets.count { it.id !in groupedIds && !it.isExpired(now) }
                activeGroupsCount + activeSinglesCount
            }
            if (uiStyle == AppUiStyle.ONE_UI) {
                OneUiFloatingPillNavBar(
                    currentTab = currentTab,
                    ticketCount = activeTripsCount,
                    onSelectTab = { currentTab = it }
                )
            } else {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == CmeliakTab.SEARCH,
                        onClick = { currentTab = CmeliakTab.SEARCH },
                        icon = { Icon(Icons.Default.Train, contentDescription = null) },
                        label = { Text(CmeliakTab.SEARCH.title) }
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
                        label = { Text(CmeliakTab.TICKETS.title) }
                    )
                    NavigationBarItem(
                        selected = currentTab == CmeliakTab.WEBSHOP,
                        onClick = { currentTab = CmeliakTab.WEBSHOP },
                        icon = { Icon(Icons.Default.ShoppingCart, contentDescription = null) },
                        label = { Text(CmeliakTab.WEBSHOP.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                CmeliakTab.SEARCH -> SearchScreen(
                    uiState = uiState,
                    onSelectOrigin = viewModel::selectOrigin,
                    onSelectViaStop = viewModel::selectViaStop,
                    onSelectDestination = viewModel::selectDestination,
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
                        ensureNotificationPermission()
                        viewModel.pinJourney(context, journey)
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
                        viewModel.setWebShopPrefill(journey)
                        currentTab = CmeliakTab.WEBSHOP
                    },
                    onOpenJourneyItinerary = { journey ->
                        val model = ItineraryBuilder.fromJourney(journey, viewModel.getLoadedGraph())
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
                        activeItinerary = ItineraryBuilder.fromJourney(synthJourney, g) to emptyList()
                    },
                    onAddCurrentToFavorites = viewModel::addCurrentRouteToFavorites,
                    onRemoveFavorite = viewModel::removeFavoriteRoute,
                    getStationDepartures = viewModel::getStationDepartures,
                    searchStops = viewModel::searchStops
                )

                CmeliakTab.TICKETS -> TicketVaultScreen(
                    tickets = uiState.tickets,
                    pendingImports = uiState.pendingImports,
                    tripGroups = uiState.tripGroups,
                    mergeSuggestion = uiState.mergeSuggestion,
                    disruptions = uiState.disruptions,
                    onImportTicketUri = viewModel::importTicketFromUri,
                    onRetryPendingImport = viewModel::retryPendingImport,
                    onOpenPendingImport = { pendingId -> viewModel.openPendingImportExternally(context, pendingId) },
                    onDiscardPendingImport = viewModel::discardPendingImport,
                    onDeleteTicket = viewModel::deleteTicket,
                    onCreateTripGroup = viewModel::createTripGroup,
                    onDissolveTripGroup = viewModel::dissolveTripGroup,
                    onPinTicketToNowBar = { ticket ->
                        ensureNotificationPermission()
                        viewModel.pinTicket(context, ticket)
                    },
                    onPinTripGroupToNowBar = { group ->
                        ensureNotificationPermission()
                        viewModel.pinTripGroup(context, group)
                    },
                    onOpenItineraryForTickets = { tickets ->
                        val (_, applied) = viewModel.buildItineraryForTickets(tickets)
                        activeItinerary = applied to tickets
                    },
                    onOpenCodeForTickets = { tickets ->
                        quickTicketDialogTickets = tickets
                    }
                )

                CmeliakTab.WEBSHOP -> ZsskWebShopScreen(
                    credentials = uiState.zsskCredentials,
                    prefillJourney = uiState.webShopPrefillJourney,
                    onOpenAccountSettings = { showSettingsSheet = true },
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

    activeItinerary?.let { (model, attachedTickets) ->
        RouteItineraryDialog(
            model = model,
            showTicketButton = attachedTickets.isNotEmpty(),
            onOpenTicket = if (attachedTickets.isNotEmpty()) {
                {
                    activeItinerary = null
                    quickTicketDialogTickets = attachedTickets
                }
            } else null,
            onPinToNowBar = if (attachedTickets.isNotEmpty()) {
                {
                    ensureNotificationPermission()
                    if (attachedTickets.size == 1) {
                        viewModel.pinTicket(context, attachedTickets.first())
                    } else {
                        ActiveTripService.startForParsedTickets(context, attachedTickets, viewModel.getLoadedGraph())
                    }
                }
            } else null,
            onEditRoute = if (attachedTickets.isNotEmpty()) {
                {
                    val (baseModel, _) = viewModel.buildItineraryForTickets(attachedTickets)
                    val routeKey = RouteOverrideStore.routeKeyForTickets(attachedTickets)
                    manualRouteEditRequest = PendingRouteEditRequest(
                        routeKey = routeKey,
                        tickets = attachedTickets,
                        baseModel = baseModel,
                        overlapWarning = null
                    )
                }
            } else null,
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
                    val (_, refreshed) = viewModel.buildItineraryForTickets(req.tickets)
                    activeItinerary = refreshed to req.tickets
                }
            },
            onReset = {
                viewModel.clearRouteOverride(req.routeKey)
                if (activeItinerary != null) {
                    val (_, refreshed) = viewModel.buildItineraryForTickets(req.tickets)
                    activeItinerary = refreshed to req.tickets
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
        FullscreenVectorTicketDialog(
            tickets = latestTickets,
            headerTitle = header,
            onPinCurrentToNowBar = {
                ensureNotificationPermission()
                viewModel.pinTicket(context, latestTickets.first())
            },
            onOpenRouteItinerary = {
                quickTicketDialogTickets = null
                val (_, applied) = viewModel.buildItineraryForTickets(latestTickets)
                activeItinerary = applied to latestTickets
            },
            onUpdateSeatNote = { ticketId, note ->
                viewModel.updateTicketSeatNote(ticketId, note)
            },
            onDismiss = { quickTicketDialogTickets = null }
        )
    }

    if (showStatsSheet) {
        RailStatsSheet(
            tickets = uiState.tickets,
            graph = viewModel.getLoadedGraph(),
            onDismiss = { showStatsSheet = false }
        )
    }

    if (showDisruptionsSheet) {
        DisruptionsFeedSheet(
            disruptions = uiState.disruptions,
            settings = uiState.disruptionSettings,
            onRefresh = { viewModel.refreshDisruptions(force = true) },
            onOpenSettings = { showDisruptionSettingsSheet = true },
            onDismiss = { showDisruptionsSheet = false }
        )
    }

    if (showDisruptionSettingsSheet) {
        DisruptionSettingsSheet(
            disruptionSettings = uiState.disruptionSettings,
            disruptionsCount = uiState.disruptions.size,
            onSave = viewModel::saveDisruptionSettings,
            onDismiss = { showDisruptionSettingsSheet = false }
        )
    }

    if (showSettingsSheet) {
        SettingsAndTestSheet(
            uiStyle = uiStyle,
            onChangeUiStyle = onChangeUiStyle,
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
            smartDelayMinConfidencePercent = uiState.smartDelayMinConfidencePercent,
            onChangeSmartDelayMinConfidence = viewModel::setSmartDelayMinConfidence,
            smartDelayMinDelayMinutes = uiState.smartDelayMinDelayMinutes,
            onChangeSmartDelayMinDelayMinutes = viewModel::setSmartDelayMinDelayMinutes,
            lockscreenPublicNowBar = uiState.lockscreenPublicNowBar,
            onToggleLockscreenPublicNowBar = viewModel::setLockscreenPublicNowBar,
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
            credentials = uiState.zsskCredentials,
            isNowBarActive = uiState.pinnedTripLabel != null,
            feedInfoText = uiState.feedInfoText,
            isUpdatingGtfs = uiState.isUpdatingGtfs,
            onSaveCredentials = { email, pass, autoLogin ->
                viewModel.saveZsskCredentials(email, pass, autoLogin)
            },
            onClearCredentials = viewModel::clearZsskCredentials,
            onUpdateGtfs = viewModel::updateGtfsFromZsr,
            onTestNowBar = {
                ensureNotificationPermission()
                viewModel.startDemoNowBar(context)
            },
            onStopNowBar = { viewModel.stopPinnedJourney(context) },
            onDismiss = { showSettingsSheet = false }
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
    var hasBackground by remember { mutableStateOf(SmartDelayPrefs.hasBackgroundLocation(context)) }

    fun refreshPerms() {
        hasFine = SmartDelayPrefs.hasFineLocation(context)
        hasBackground = SmartDelayPrefs.hasBackgroundLocation(context)
        if (hasFine && hasBackground) {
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

    val backgroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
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
        title = { Text("Vyžaduje sa Presná poloha + Povoliť vždy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Automatickú GPS kontrolu meškania na zastávkach nie je možné zapnúť bez oboch týchto oprávnení:",
                    style = MaterialTheme.typography.bodySmall
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${if (hasFine) "✅" else "❌"} Presná poloha (GPS)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Približná poloha má odchýlku niekoľko kilometrov – Čmeliak by nedokázal spoľahlivo rozlíšiť, v ktorej zastávke sa vlak nachádza.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${if (hasBackground) "✅" else "❌"} Poloha vždy povolená (na pozadí)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Kontrola meškania prebieha v čase očakávaného príchodu aj pri zamknutej obrazovke cez Now Bar. Bez „Povoliť vždy“ Android prístup k GPS na pozadí zablokuje. GPS sa pritom zobudí len jednorazovo na pár sekúnd a v šetriči batérie nebeží.",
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
                    Text("Povoliť presnú polohu")
                }
            } else if (!hasBackground) {
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            // On Android 11+, requesting ACCESS_BACKGROUND_LOCATION opens the system Location settings page directly
                            backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        } else {
                            openAppLocationSettings()
                        }
                    }
                ) {
                    Text("Nastaviť „Povoliť vždy“")
                }
            } else {
                Button(onClick = onAllPermissionsGranted) {
                    Text("Zapnúť kontrolu")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasFine && !hasBackground) {
                    TextButton(onClick = { openAppLocationSettings() }) {
                        Text("Nastavenia appky")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Zrušiť")
                }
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
        val clamped = newVal.coerceIn(0, 240)
        minutes = clamped
        textInput = clamped.toString()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Overené meškanie (istota ${pending.confidencePercent} %)",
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
                    minutes = digits.toIntOrNull()?.coerceIn(0, 240) ?: 0
                },
                label = { Text("Meškanie v minútach (0–240)") },
                suffix = { Text("min") },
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
                    Text("Ignorovať")
                }
                Button(
                    onClick = { onApply(minutes) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (minutes == 0) "Zapísať 0m" else "Zapísať +${minutes}m")
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun OneUiFloatingPillNavBar(
    currentTab: CmeliakTab,
    ticketCount: Int,
    onSelectTab: (CmeliakTab) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CmeliakTab.entries.forEach { tab ->
                    val isTabSelected = tab == currentTab
                    val bgColor by animateColorAsState(
                        targetValue = if (isTabSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        label = "oneui_nav_bg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isTabSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "oneui_nav_fg"
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgColor)
                            .semantics { selected = isTabSelected }
                            .clickable(role = Role.Tab) {
                                if (!isTabSelected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tab)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val icon = when (tab) {
                            CmeliakTab.SEARCH -> Icons.Default.Train
                            CmeliakTab.TICKETS -> Icons.Default.ConfirmationNumber
                            CmeliakTab.WEBSHOP -> Icons.Default.ShoppingCart
                        }
                        if (tab == CmeliakTab.TICKETS && ticketCount > 0) {
                            BadgedBox(badge = { Badge { Text("$ticketCount") } }) {
                                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                            }
                        } else {
                            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isTabSelected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsAndTestSheet(
    uiStyle: AppUiStyle,
    onChangeUiStyle: (AppUiStyle) -> Unit,
    autoPinNowBar: Boolean,
    onToggleAutoPinNowBar: (Boolean) -> Unit,
    smartDelayGpsEnabled: Boolean,
    onToggleSmartDelayGps: (Boolean) -> Unit,
    smartDelayMinConfidencePercent: Int,
    onChangeSmartDelayMinConfidence: (Int) -> Unit,
    smartDelayMinDelayMinutes: Int,
    onChangeSmartDelayMinDelayMinutes: (Int) -> Unit,
    lockscreenPublicNowBar: Boolean,
    onToggleLockscreenPublicNowBar: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    activeDisruptionSourcesCount: Int,
    onOpenDisruptionSettings: () -> Unit,
    credentials: ZsskCredentials,
    isNowBarActive: Boolean,
    feedInfoText: String,
    isUpdatingGtfs: Boolean,
    onSaveCredentials: (String, String, Boolean) -> Unit,
    onClearCredentials: () -> Unit,
    onUpdateGtfs: () -> Unit,
    onTestNowBar: () -> Unit,
    onStopNowBar: () -> Unit,
    onDismiss: () -> Unit
) {
    var email by remember(credentials) { mutableStateOf(credentials.email) }
    var password by remember(credentials) { mutableStateOf(credentials.password) }
    var autoLogin by remember(credentials) { mutableStateOf(credentials.autoLogin) }
    var showPassword by remember { mutableStateOf(false) }

    val haptic = LocalHapticFeedback.current
    val isOneUi = uiStyle == AppUiStyle.ONE_UI

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Vzhľad aplikácie a widgetov",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                        val pillBg by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            label = "theme_pill_bg"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(pillBg)
                                .clickable {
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
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            if (!isOneUi) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            }

            val zsskSection: @Composable ColumnScope.() -> Unit = {
                if (!isOneUi) {
                    Text(
                        "ZSSK konto (šifrované v Android Keystore)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("E-mail / prihlasovacie meno") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Heslo do ZSSK") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "Zobraziť heslo"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (isOneUi) {
                    OneUiMasterSwitchBar(
                        title = "Automaticky prihlásiť pri otvorení e-shopu",
                        checked = autoLogin,
                        onCheckedChange = { autoLogin = it }
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Automaticky prihlásiť pri otvorení e-shopu", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = autoLogin, onCheckedChange = { autoLogin = it })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    if (credentials.isConfigured) {
                        TextButton(onClick = onClearCredentials) {
                            Text("Vymazať", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Button(
                        onClick = {
                            onSaveCredentials(email, password, autoLogin)
                            onDismiss()
                        },
                        enabled = email.isNotBlank() && password.isNotBlank()
                    ) {
                        Text("Uložiť konto")
                    }
                }
            }
            if (isOneUi) {
                OneUiFocusBlock(header = "ZSSK konto (šifrované v Keystore)", content = zsskSection)
            } else {
                zsskSection()
            }

            if (!isOneUi) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }

            // Clean 1-line jump to dedicated Disruption RSS/JSON Sources sheet
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(onClick = onOpenDisruptionSettings)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Campaign,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Zdroje mimoriadností (RSS / JSON)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "ZSSK, ČD, ostatní dopravcovia a vlastný hook ($activeDisruptionSourcesCount aktívne)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                "Offline grafikon ŽSR (GTFS)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = feedInfoText.ifBlank { "Lokálny GTFS grafikon" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onUpdateGtfs,
                    enabled = !isUpdatingGtfs
                ) {
                    if (isUpdatingGtfs) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Sťahujem…")
                    } else {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Aktualizovať")
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                "Záloha a prenos dát (JSON)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Exportuje lístky (vrátane histórie pre štatistiky), zlúčené trasy, obľúbené spojenia a nastavenia. Heslo do ZSSK sa nikdy neexportuje.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onExportBackup,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Exportovať", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onImportBackup,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Obnoviť", maxLines = 1, softWrap = false)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                "One UI 9 Now Bar & Live Updates",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (isOneUi) {
                OneUiMasterSwitchBar(
                    title = "Auto-pripnutie lístka 15 min pred odchodom",
                    checked = autoPinNowBar,
                    onCheckedChange = onToggleAutoPinNowBar
                )
                OneUiMasterSwitchBar(
                    title = "GPS kontrola meškania na zastávkach (mimo šetriča)",
                    checked = smartDelayGpsEnabled,
                    onCheckedChange = onToggleSmartDelayGps
                )
                OneUiMasterSwitchBar(
                    title = "Zobraziť trasu aj na zamknutej obrazovke",
                    checked = lockscreenPublicNowBar,
                    onCheckedChange = onToggleLockscreenPublicNowBar
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Auto-pripnutie lístka 15 min pred odchodom",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = autoPinNowBar, onCheckedChange = onToggleAutoPinNowBar)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "GPS kontrola meškania na zastávkach",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Overuje polohu pri ohlásenom príchode aj odchode zo stanice (mimo šetriča batérie).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = smartDelayGpsEnabled, onCheckedChange = onToggleSmartDelayGps)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Zobraziť trasu na zamknutej obrazovke",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Po vypnutí sa na zamknutej obrazovke zobrazí len všeobecný stav bez názvov staníc.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = lockscreenPublicNowBar, onCheckedChange = onToggleLockscreenPublicNowBar)
                }
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Prahové hodnoty pre GPS notifikáciu",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Minimálna istota: $smartDelayMinConfidencePercent %",
                        style = MaterialTheme.typography.bodySmall
                    )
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
                    Text(
                        "Minimálne meškanie pre upozornenie: $smartDelayMinDelayMinutes min",
                        style = MaterialTheme.typography.bodySmall
                    )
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
            Text(
                "Spustí fiktívnu 15-minútovú jazdu s odpočtom, progress barom a skratkou na dopravcu – bez potreby kupovať lístok.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onTestNowBar,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Spustiť demo Now Bar")
                }
                if (isNowBarActive) {
                    OutlinedButton(onClick = onStopNowBar) {
                        Text("Zastaviť")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
