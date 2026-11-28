package sk.cmeliak.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.FullscreenVectorTicketDialog
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketVaultScreen
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryModel
import sk.cmeliak.app.ui.MainViewModel
import sk.cmeliak.app.ui.RailStatsSheet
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

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var requestedTab by mutableStateOf<CmeliakTab?>(null)
    private var requestedOpenTicketIds by mutableStateOf<List<String>?>(null)
    private var requestedOpenNextTicket by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                    onConsumeForcedOpenNextTicket = { requestedOpenNextTicket = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingTicketIntent(intent)
    }

    private fun handleIncomingTicketIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == CmeliakTicketWidget.ACTION_OPEN_NEXT_TICKET) {
            requestedTab = CmeliakTab.TICKETS
            requestedOpenNextTicket = true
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
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }
        if (uri != null) {
            viewModel.importTicketFromUri(uri)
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
    onConsumeForcedOpenNextTicket: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    var currentTab by remember { mutableStateOf(CmeliakTab.SEARCH) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var activeItinerary by remember { mutableStateOf<Pair<ItineraryModel, List<StoredTicket>>?>(null) }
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
            viewModel.setOriginFromLastKnownLocation(context)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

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
            if (uiStyle == AppUiStyle.ONE_UI) {
                OneUiFloatingPillNavBar(
                    currentTab = currentTab,
                    ticketCount = uiState.tickets.size,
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
                                    if (uiState.tickets.isNotEmpty()) {
                                        Badge { Text("${uiState.tickets.size}") }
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
                    onSelectDestination = viewModel::selectDestination,
                    onSwapStops = viewModel::swapStops,
                    onShiftDateDays = viewModel::shiftDateDays,
                    onResetNow = viewModel::resetToNow,
                    onShiftTimeMinutes = viewModel::shiftTimeMinutes,
                    onToggleDirectOnly = viewModel::toggleDirectOnly,
                    onToggleSearchByArrival = viewModel::toggleSearchByArrival,
                    onCycleMaxWalkMeters = viewModel::cycleMaxWalkMeters,
                    onToggleExactStopsOnly = viewModel::toggleExactStopsOnly,
                    onFindNearestStop = {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            viewModel.setOriginFromLastKnownLocation(context)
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
                    tripGroups = uiState.tripGroups,
                    mergeSuggestion = uiState.mergeSuggestion,
                    onImportTicketUri = viewModel::importTicketFromUri,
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
                        val model = ItineraryBuilder.fromTickets(tickets, viewModel.getLoadedGraph())
                        activeItinerary = model to tickets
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
            onPinToNowBar = if (attachedTickets.size == 1) {
                {
                    ensureNotificationPermission()
                    viewModel.pinTicket(context, attachedTickets.first())
                }
            } else null,
            onDismiss = { activeItinerary = null }
        )
    }

    quickTicketDialogTickets?.let { tickets ->
        val header = if (tickets.size > 1) {
            "${tickets.first().origin} → ${tickets.last().destination}"
        } else {
            tickets.first().title
        }
        FullscreenVectorTicketDialog(
            tickets = tickets,
            headerTitle = header,
            onPinCurrentToNowBar = {
                ensureNotificationPermission()
                viewModel.pinTicket(context, tickets.first())
            },
            onOpenRouteItinerary = {
                quickTicketDialogTickets = null
                val model = ItineraryBuilder.fromTickets(tickets, viewModel.getLoadedGraph())
                activeItinerary = model to tickets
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

    if (showSettingsSheet) {
        SettingsAndTestSheet(
            uiStyle = uiStyle,
            onChangeUiStyle = onChangeUiStyle,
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
                    val selected = tab == currentTab
                    val bgColor by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        label = "oneui_nav_bg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) {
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
                            .clickable {
                                if (!selected) {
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
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
                "Test dynamickej notifikácie (One UI 9 Now Bar)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Spustí fiktívnu 15-minútovú jazdu Os 7313 s odpočtom, progress barom a skratkou na ZSSK – bez potreby kupovať lístok.",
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
