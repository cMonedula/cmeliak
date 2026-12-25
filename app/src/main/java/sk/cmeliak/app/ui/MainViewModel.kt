package sk.cmeliak.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.system.AppShortcutsManager
import sk.cmeliak.app.system.CmeliakBackupManager
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.CompactRoutePreview
import sk.cmeliak.app.tickets.ExtractedRailCardImport
import sk.cmeliak.app.tickets.ImportedRailCardBatch
import sk.cmeliak.app.tickets.MergeSuggestion
import sk.cmeliak.app.tickets.PendingTicketImport
import sk.cmeliak.app.tickets.RailCardRepository
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.RouteOverrideEngine
import sk.cmeliak.app.tickets.RouteOverrideStore
import sk.cmeliak.app.tickets.SeatReservationMatcher
import sk.cmeliak.app.tickets.StoredRailCard
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketImportAction
import sk.cmeliak.app.tickets.TicketImportOutcome
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.tickets.TicketTripGroup
import sk.cmeliak.app.tickets.TripRouteOverride
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.trip.ActiveTripSnapshot
import sk.cmeliak.app.trip.ActiveTripStateStore
import sk.cmeliak.app.trip.AutoNowBarScheduler
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.CommuterTrainStore
import sk.cmeliak.app.trip.CommuterTrainSubscription
import sk.cmeliak.app.trip.DisruptionRepository
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.PersonalStatEvent
import sk.cmeliak.app.trip.PersonalStatsStore
import sk.cmeliak.app.trip.LiveNotificationPrefs
import sk.cmeliak.app.trip.NowBarAccentMode
import sk.cmeliak.app.trip.LiveTripTimeline
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.PreAnnouncedDelayMatch
import sk.cmeliak.app.trip.ScheduledTripAlarm
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.trip.TripAlarmKind
import sk.cmeliak.app.trip.TripAlarmReceiver
import sk.cmeliak.app.trip.TripAlarmStore
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.webview.ZsskAccountStatus
import sk.cmeliak.app.webview.ZsskAgeCategory
import sk.cmeliak.app.webview.ZsskCredentialStore
import sk.cmeliak.app.webview.ZsskCredentials
import sk.cmeliak.app.webview.ZsskDiscountPreference
import sk.cmeliak.app.webview.ZsskShopPrefillPayload
import sk.cmeliak.app.webview.ZsskTicketPreferences
import sk.cmeliak.app.webview.ZsskTicketPreferencesStore
import sk.cmeliak.app.webview.ZsskWebCacheCleaner
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal fun detectMergeSuggestion(
    standalone: List<StoredTicket>,
    nowMs: Long = System.currentTimeMillis()
): MergeSuggestion? {
    val eligible = standalone.filter {
        it.origin.isNotBlank() && it.destination.isNotBlank() && it.departureEpochMillis > 0L
    }
    if (eligible.size < 2) return null

    fun findMatch(sorted: List<StoredTicket>, newestFirst: Boolean): MergeSuggestion? {
        val indices = if (newestFirst) (sorted.lastIndex - 1 downTo 0) else (0 until sorted.lastIndex)
        for (i in indices) {
            val a = sorted[i]
            for (j in (i + 1) until sorted.size) {
                val b = sorted[j]
                val diffMs = b.departureEpochMillis - a.departureEpochMillis
                if (diffMs > 18L * 3600_000L) break
                if (diffMs < 0L) continue
                if (a.arrivalEpochMillis > a.departureEpochMillis &&
                    b.departureEpochMillis < a.arrivalEpochMillis - 30L * 60_000L
                ) {
                    continue
                }
                if (StationNameMatcher.stationNamesMatch(a.destination, b.origin)) {
                    val hubName = if (a.destination.trim().endsWith(", MS", ignoreCase = true) &&
                        !b.origin.trim().endsWith(", MS", ignoreCase = true)
                    ) {
                        b.origin
                    } else {
                        a.destination
                    }
                    return MergeSuggestion(
                        ticketIds = listOf(a.id, b.id),
                        combinedRouteLabel = "${a.origin} → ${b.destination}",
                        hubName = hubName
                    )
                }
            }
        }
        return null
    }

    val active = eligible.filterNot { it.isExpired(nowMs) }.sortedBy { it.departureEpochMillis }
    findMatch(active, newestFirst = false)?.let { return it }

    val all = eligible.sortedBy { it.departureEpochMillis }
    return findMatch(all, newestFirst = true)
}

internal fun resolveWidgetFavoriteRoute(
    graph: GtfsGraph,
    originId: String,
    destId: String,
    originName: String = "",
    destName: String = ""
): Pair<Stop, Stop>? {
    val o = originId.takeIf { it.isNotBlank() }?.let { graph.stopIdToIndex[it] }?.let { graph.stops.getOrNull(it) }
        ?: originName.takeIf { it.isNotBlank() }?.let { graph.findBestStop(it) }
    val d = destId.takeIf { it.isNotBlank() }?.let { graph.stopIdToIndex[it] }?.let { graph.stops.getOrNull(it) }
        ?: destName.takeIf { it.isNotBlank() }?.let { graph.findBestStop(it) }
    return if (o != null && d != null && o.index != d.index) o to d else null
}

internal fun resolveWidgetDepartureRoute(
    graph: GtfsGraph,
    stationId: String,
    stationName: String,
    favoriteRoutes: List<Pair<Stop, Stop>>,
    currentOrigin: Stop?,
    currentDestination: Stop?
): Pair<Stop, Stop?>? {
    val origin = stationId.takeIf { it.isNotBlank() }?.let { graph.stopIdToIndex[it] }?.let { graph.stops.getOrNull(it) }
        ?: stationName.takeIf { it.isNotBlank() }?.let { graph.findBestStop(it) }
        ?: return null
    val dest = favoriteRoutes.firstOrNull { it.first.index == origin.index }?.second
        ?: favoriteRoutes.firstOrNull { it.second.index == origin.index }?.first
        ?: currentDestination?.takeIf { it.index != origin.index }
        ?: currentOrigin?.takeIf { it.index != origin.index }
        ?: favoriteRoutes.firstOrNull()?.second?.takeIf { it.index != origin.index }
        ?: favoriteRoutes.firstOrNull()?.first?.takeIf { it.index != origin.index }
    return origin to dest
}

private data class PendingFavoriteRouteRequest(
    val originId: String,
    val destId: String,
    val originName: String,
    val destName: String
)

internal fun shiftSearchDateTime(
    date: LocalDate,
    timeSec: Int,
    deltaMinutes: Int
): Pair<LocalDate, Int> {
    val totalSec = timeSec.toLong() + deltaMinutes.toLong() * 60L
    val dayDelta = Math.floorDiv(totalSec, 86_400L)
    val wrappedSec = Math.floorMod(totalSec, 86_400L).toInt()
    return date.plusDays(dayDelta) to wrappedSec
}

data class PendingRouteEditRequest(
    val routeKey: String,
    val tickets: List<StoredTicket>,
    val baseModel: ItineraryModel,
    val overlapWarning: String? = null
)

data class MainUiState(
    val isStartupUiReady: Boolean = false,
    val isLoadingGtfs: Boolean = true,
    val isUpdatingGtfs: Boolean = false,
    val feedInfoText: String = "",
    val slovakRailEnabled: Boolean = true,
    val czechRailEnabled: Boolean = false,
    val isUpdatingCzechGtfs: Boolean = false,
    val czechFeedInfoText: String = "",
    val gtfsAutoCheckPolicy: GtfsAutoCheckPolicy = GtfsAutoCheckPolicy.DEFAULT,
    val skGtfsUpdateAvailable: Boolean = false,
    val czGtfsUpdateAvailable: Boolean = false,
    val origin: Stop? = null,
    val viaStop: Stop? = null,
    val destination: Stop? = null,
    val selectedDate: LocalDate = LocalDate.now(),
    val departureSec: Int = LocalTime.now().toSecondOfDay(),
    val searchByArrival: Boolean = false,
    val searchFilters: SearchFilterOptions = SearchFilterOptions(),
    val returnTripEnabled: Boolean = false,
    val returnDate: LocalDate = shiftSearchDateTime(selectedDate, departureSec, 180).first,
    val returnDepartureSec: Int = shiftSearchDateTime(selectedDate, departureSec, 180).second,
    val discountProfile: ZsskDiscountProfile = ZsskDiscountProfile.STANDARD,
    val quickRoutes: List<Pair<Stop, Stop>> = emptyList(),
    val recentStops: List<Stop> = emptyList(),
    val lastSearchResult: SearchResult? = null,
    val lastReturnSearchResult: SearchResult? = null,
    val tickets: List<StoredTicket> = emptyList(),
    val railCards: List<StoredRailCard> = emptyList(),
    val commuterTrains: List<CommuterTrainSubscription> = emptyList(),
    val pendingImports: List<PendingTicketImport> = emptyList(),
    val tripGroups: List<ResolvedTripGroup> = emptyList(),
    val ticketRouteOverrides: Map<String, CompactRoutePreview> = emptyMap(),
    val mergeSuggestion: MergeSuggestion? = null,
    val pinnedTripLabel: String? = null,
    val nowBarDelayMinutes: Int = 0,
    val nowBarDelayTrainLabel: String? = null,
    val canAdjustNowBarDelay: Boolean = false,
    val activeTripSnapshot: ActiveTripSnapshot? = null,
    val missedConnectionAlert: MissedConnectionAlert? = null,
    val preAnnouncedDelayPrompt: PreAnnouncedDelayMatch? = null,
    val pendingOverlapPrompt: PendingRouteEditRequest? = null,
    val railNetworkReady: Boolean = false,
    val autoPinNowBar: Boolean = false,
    val smartDelayGpsEnabled: Boolean = false,
    val smartDelayAllowInPowerSave: Boolean = false,
    val smartDelayExactAlarmsEnabled: Boolean = false,
    val smartDelayExactInPowerSave: Boolean = false,
    val smartDelayMinConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT,
    val smartDelayMinDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES,
    val lockscreenPublicNowBar: Boolean = false,
    val showCarrierLinkInNowBar: Boolean = true,
    val nowBarAccentMode: NowBarAccentMode = NowBarAccentMode.SYSTEM_PRIMARY,
    val nowBarCmeliakSwatchIndex: Int = 0,
    val showHeaderZsskButton: Boolean = true,
    val showWebShopTab: Boolean = true,
    val showPerLegAlarmButtons: Boolean = true,
    val showStationNavigationButtons: Boolean = true,
    val showAlightingConnections: Boolean = true,
    val zsskAccountStatus: ZsskAccountStatus = ZsskAccountStatus(),
    val zsskTicketPrefs: ZsskTicketPreferences = ZsskTicketPreferences(),
    val webShopPrefill: ZsskShopPrefillPayload? = null,
    val disruptionSettings: DisruptionSettings = DisruptionSettings(),
    val disruptions: List<TrainDisruption> = emptyList(),
    val activeAlarms: List<ScheduledTripAlarm> = emptyList(),
    val personalStatsEnabled: Boolean = false,
    val personalStatsEvents: List<PersonalStatEvent> = emptyList()
) {
    val mapFocusMode: MapFocusMode
        get() = MapFocusMode.fromEnabledFeeds(slovakRailEnabled, czechRailEnabled)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val gtfsRepo = GtfsRepository(app)
    val ticketRepo = TicketRepository(app)
    private val railCardRepo = RailCardRepository(app)
    private val commuterTrainStore = CommuterTrainStore(app)
    private val stationHistoryStore = StationHistoryStore(app)
    private val credentialStore = ZsskCredentialStore(app)
    private val zsskTicketPrefsStore = ZsskTicketPreferencesStore(app)
    private val favoritesStore = FavoriteRoutesStore(app)
    private val disruptionRepo = DisruptionRepository(app)
    val routeOverrideStore = RouteOverrideStore(app)

    private var pendingAltSearch: Triple<String, String, Long>? = null
    private var pendingFavoriteRoute: PendingFavoriteRouteRequest? = null
    private var pendingDepartureStation: Pair<String, String>? = null
    private var rawQuickRoutes: List<Pair<Stop, Stop>> = emptyList()
    private var lastKnownCoords: Pair<Double, Double>? = null
    private var hasSyncedTicketsOnce = false

    @Volatile
    private var timetableSet: GtfsTimetableSet? = null

    private val graph: GtfsGraph?
        get() = timetableSet?.forDate(LocalDate.now())?.graph

    private fun timetableForDate(date: LocalDate): LoadedTimetable? =
        timetableSet?.forDate(date)

    private fun graphForTickets(tickets: List<StoredTicket>): GtfsGraph? {
        val depMs = tickets.map { it.departureEpochMillis }
            .filter { it > 0L }
            .minOrNull()
        return if (depMs != null) {
            timetableSet?.forEpochMillis(depMs)?.graph ?: graph
        } else {
            graph
        }
    }

    private val _uiState = MutableStateFlow(
        MainUiState(
            slovakRailEnabled = gtfsRepo.isSlovakRailEnabled(),
            czechRailEnabled = gtfsRepo.isCzechRailEnabled(),
            gtfsAutoCheckPolicy = gtfsRepo.getAutoCheckPolicy(),
            showHeaderZsskButton = AppUiStyle.isShowHeaderZsskButton(app),
            showWebShopTab = AppUiStyle.isShowWebShopTab(app),
            showPerLegAlarmButtons = AppUiStyle.isShowPerLegAlarmButtons(app),
            showStationNavigationButtons = AppUiStyle.isShowStationNavigationButtons(app),
            showAlightingConnections = AppUiStyle.isShowAlightingConnections(app)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            val twoStageCz = gtfsRepo.isCzechRailEnabled() && gtfsRepo.hasDownloadedCzechRail()
            val skGtfsDeferred = if (twoStageCz) async(Dispatchers.IO) { gtfsRepo.ensureLoadedSkOnly() } else null
            val fullGtfsDeferred = if (!twoStageCz) async(Dispatchers.IO) { gtfsRepo.ensureLoadedSet() } else null
            val accountDeferred = async(Dispatchers.IO) { credentialStore.loadStatus() }
            val ticketPrefsDeferred = async(Dispatchers.IO) { zsskTicketPrefsStore.load() }
            val disruptionSettingsDeferred = async(Dispatchers.IO) { disruptionRepo.loadSettings() }
            val personalEventsDeferred = async(Dispatchers.IO) { PersonalStatsStore.loadEvents(app) }
            val commuterDeferred = async(Dispatchers.IO) { commuterTrainStore.loadAll() }
            val alarmsJob = launch(Dispatchers.IO) { TripAlarmReceiver.rescheduleAllPendingAlarms(app) }

            refreshTicketsAndGroups()
            if (_uiState.value.pendingImports.isNotEmpty()) {
                val recovered = ticketRepo.retryAllPendingImports()
                refreshTicketsAndGroups()
                if (recovered.isNotEmpty()) {
                    _snackbarEvents.tryEmit(
                        app.getString(R.string.vm_pending_auto_recovered, recovered.size)
                    )
                }
            }
            val accountStatus = accountDeferred.await()
            val loadedTicketPrefs = ticketPrefsDeferred.await()
            val loadedDisruptionSettings = disruptionSettingsDeferred.await()
            alarmsJob.join()
            val autoPin = AutoNowBarScheduler.isEnabled(app)
            val smartDelay = SmartDelayPrefs.isEnabled(app)
            val smartDelayAllowPowerSave = SmartDelayPrefs.isAllowInPowerSave(app)
            val smartDelayExactAlarms = SmartDelayPrefs.isExactAlarmsEnabled(app)
            val smartDelayExactPowerSave = SmartDelayPrefs.isExactAlarmsInPowerSave(app)
            val minConf = SmartDelayPrefs.getMinConfidencePercent(app)
            val minDelayMin = SmartDelayPrefs.getMinDelayMinutes(app)
            val discount = ZsskDiscountProfile.load(app)
            val lockPublic = LiveNotificationPrefs.isLockscreenPublic(app)
            val showCarrierLink = LiveNotificationPrefs.isShowCarrierLink(app)
            val nowBarAccent = LiveNotificationPrefs.getAccentMode(app)
            val nowBarSwatch = LiveNotificationPrefs.getCmeliakSwatchIndex(app)
            val showHeaderZssk = AppUiStyle.isShowHeaderZsskButton(app)
            val showWebShop = AppUiStyle.isShowWebShopTab(app)
            val showPerLegAlarm = AppUiStyle.isShowPerLegAlarmButtons(app)
            val showStationNav = AppUiStyle.isShowStationNavigationButtons(app)
            val showAlightingConn = AppUiStyle.isShowAlightingConnections(app)
            val autoCheckPolicy = gtfsRepo.getAutoCheckPolicy()
            val personalStatsOn = PersonalStatsStore.isEnabled(app)
            val personalEvents = personalEventsDeferred.await()
            _uiState.update {
                it.copy(
                    isStartupUiReady = true,
                    zsskAccountStatus = accountStatus,
                    zsskTicketPrefs = loadedTicketPrefs,
                    disruptionSettings = loadedDisruptionSettings,
                    autoPinNowBar = autoPin,
                    smartDelayGpsEnabled = smartDelay,
                    smartDelayAllowInPowerSave = smartDelayAllowPowerSave,
                    smartDelayExactAlarmsEnabled = smartDelayExactAlarms,
                    smartDelayExactInPowerSave = smartDelayExactPowerSave,
                    smartDelayMinConfidencePercent = minConf,
                    smartDelayMinDelayMinutes = minDelayMin,
                    discountProfile = discount,
                    lockscreenPublicNowBar = lockPublic,
                    showCarrierLinkInNowBar = showCarrierLink,
                    nowBarAccentMode = nowBarAccent,
                    nowBarCmeliakSwatchIndex = nowBarSwatch,
                    showHeaderZsskButton = showHeaderZssk,
                    showWebShopTab = showWebShop,
                    showPerLegAlarmButtons = showPerLegAlarm,
                    showStationNavigationButtons = showStationNav,
                    showAlightingConnections = showAlightingConn,
                    gtfsAutoCheckPolicy = autoCheckPolicy,
                    personalStatsEnabled = personalStatsOn,
                    personalStatsEvents = personalEvents
                )
            }
            viewModelScope.launch {
                TicketRepository.dataVersion.drop(1).collect {
                    refreshTicketsAndGroups()
                }
            }
            viewModelScope.launch {
                ActiveTripService.activeTripSnapshot.collect { snap ->
                    if (snap != null) {
                        _uiState.update {
                            it.copy(
                                pinnedTripLabel = snap.label,
                                nowBarDelayMinutes = snap.delayMinutes,
                                nowBarDelayTrainLabel = snap.delayTrainLabel,
                                canAdjustNowBarDelay = snap.canAdjustDelay,
                                activeTripSnapshot = snap
                            )
                        }
                    }
                }
            }
            viewModelScope.launch {
                ActiveTripService.stopVersion.drop(1).collect {
                    clearPinnedTripUiState()
                }
            }
            syncActiveTripNotificationState()
            viewModelScope.launch {
                TripAlarmStore.activeAlarms.collect { alarms ->
                    _uiState.update { it.copy(activeAlarms = alarms) }
                }
            }
            viewModelScope.launch {
                ActiveTripService.liveDelayMinutes.collect { mins ->
                    _uiState.update { it.copy(nowBarDelayMinutes = mins) }
                }
            }
            viewModelScope.launch {
                ActiveTripService.liveDelayTrainLabel.collect { train ->
                    _uiState.update { it.copy(nowBarDelayTrainLabel = train) }
                }
            }
            viewModelScope.launch {
                ActiveTripService.missedConnectionAlert.collect { alert ->
                    _uiState.update { it.copy(missedConnectionAlert = alert) }
                }
            }
            viewModelScope.launch {
                ActiveTripService.preAnnouncedDelayPrompt.collect { prompt ->
                    _uiState.update { it.copy(preAnnouncedDelayPrompt = prompt) }
                }
            }
            viewModelScope.launch(Dispatchers.IO) {
                if (RailTrackNetwork.load(app) != null) {
                    _uiState.update { it.copy(railNetworkReady = true) }
                }
            }
            refreshDisruptions(force = false)

            val loadedCommuter = commuterDeferred.await()
            lastKnownCoords = readLastKnownCoordsSilent(app)

            if (twoStageCz) {
                val skSet = skGtfsDeferred!!.await()
                timetableSet = skSet
                val skGraph = skSet.forDate(LocalDate.now()).graph
                rawQuickRoutes = withContext(Dispatchers.IO) { favoritesStore.load(skGraph) }
                val skRecent = withContext(Dispatchers.IO) { stationHistoryStore.load(skGraph) }
                _uiState.update {
                    it.copy(
                        isLoadingGtfs = false,
                        feedInfoText = skSet.formatFeedInfoText(app, updatedJustNow = false),
                        czechRailEnabled = true,
                        czechFeedInfoText = app.getString(R.string.vm_cz_loading),
                        origin = null,
                        destination = null,
                        quickRoutes = displayedQuickRoutes(),
                        recentStops = skRecent,
                        commuterTrains = loadedCommuter
                    )
                }
                applyPendingWidgetNavigation(skGraph, consume = false)
            }

            val loadedSet = fullGtfsDeferred?.await() ?: gtfsRepo.ensureLoadedSet()
            timetableSet = loadedSet
            ticketRepo.freezeTicketsWithTimetableSet(loadedSet)
            val g = loadedSet.forDate(LocalDate.now()).graph

            val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(g) }
            rawQuickRoutes = savedFavs
            val savedRecentStops = withContext(Dispatchers.IO) { stationHistoryStore.load(g) }

            val czEnabled = gtfsRepo.isCzechRailEnabled()
            // Leave origin and destination empty by default on startup
            _uiState.update {
                it.copy(
                    isLoadingGtfs = false,
                    feedInfoText = loadedSet.formatFeedInfoText(app, updatedJustNow = false),
                    czechRailEnabled = czEnabled,
                    czechFeedInfoText = loadedSet.formatCzechFeedInfoText(app, czEnabled),
                    origin = it.origin.takeIf { o -> twoStageCz && o != null },
                    destination = it.destination.takeIf { d -> twoStageCz && d != null },
                    quickRoutes = displayedQuickRoutes(),
                    recentStops = savedRecentStops,
                    commuterTrains = loadedCommuter
                )
            }
            if (twoStageCz) {
                runSearch()
            }
            AppShortcutsManager.refresh(getApplication(), _uiState.value.tickets, displayedQuickRoutes())
            // Re-resolve trip groups now that GTFS is loaded so exact arrival->departure layovers are computed
            refreshTicketsAndGroups()
            refreshDisruptions(force = false)
            applyPendingWidgetNavigation(g, consume = true)
            pendingAltSearch?.let { (origName, destName, depMs) ->
                pendingAltSearch = null
                prefillAlternativeConnection(origName, destName, depMs)
            }
            launch { runStartupGtfsPolicyCheck() }
        }
    }

    fun refreshTicketsOnResume() {
        viewModelScope.launch {
            refreshTicketsAndGroups()
        }
    }

    private suspend fun refreshTicketsAndGroups() {
        val currentSet = timetableSet
        if (currentSet != null) {
            ticketRepo.freezeTicketsWithTimetableSet(currentSet)
        }
        val loadedTickets = ticketRepo.listTickets()
        val loadedCards = railCardRepo.listCards()
        val pending = ticketRepo.listPendingImports()
        val rawGroups = ticketRepo.listTripGroups()
        val personalStatsOn = PersonalStatsStore.isEnabled(getApplication())
        val personalEvents = withContext(Dispatchers.IO) { PersonalStatsStore.loadEvents(getApplication()) }
        val app = getApplication<Application>()
        val byId = loadedTickets.associateBy { it.id }
        val (resolved, standaloneOverrides) = withContext(Dispatchers.Default) {
            val resolvedGroups = rawGroups.mapNotNull { grp ->
                val resolvedTickets = grp.ticketIds.mapNotNull { byId[it] }
                    .sortedBy { it.departureEpochMillis }
                if (resolvedTickets.size < 2) return@mapNotNull null

                val layovers = (0 until resolvedTickets.lastIndex).map { idx ->
                    val pairGraph = graphForTickets(listOf(resolvedTickets[idx], resolvedTickets[idx + 1]))
                    computeTicketLayoverMinutes(resolvedTickets[idx], resolvedTickets[idx + 1], pairGraph)
                }
                val routeKey = RouteOverrideStore.routeKeyForTickets(resolvedTickets)
                val override = routeOverrideStore.load(routeKey)?.takeIf { it.hasAnyCustomizations() }
                val overridePreview = if (override != null) {
                    val groupGraph = graphForTickets(resolvedTickets)
                    val base = ItineraryBuilder.fromTickets(resolvedTickets, groupGraph, context = app)
                    val applied = RouteOverrideEngine.applyOverrides(base, override, groupGraph, app)
                    RouteOverrideEngine.buildCompactPreview(applied)
                } else {
                    null
                }
                ResolvedTripGroup(grp, resolvedTickets, layovers, overridePreview)
            }
            val grpIds = resolvedGroups.flatMap { it.tickets.map { t -> t.id } }.toSet()
            val singleOverrides = buildMap {
                for (t in loadedTickets) {
                    if (t.id in grpIds) continue
                    val routeKey = RouteOverrideStore.routeKeyForTickets(listOf(t))
                    val override = routeOverrideStore.load(routeKey)?.takeIf { it.hasAnyCustomizations() } ?: continue
                    val ticketGraph = graphForTickets(listOf(t))
                    val base = ItineraryBuilder.fromTickets(listOf(t), ticketGraph, context = app)
                    val applied = RouteOverrideEngine.applyOverrides(base, override, ticketGraph, app)
                    val preview = RouteOverrideEngine.buildCompactPreview(applied)
                    if (preview != null) {
                        put(t.id, preview)
                    }
                }
            }
            resolvedGroups to singleOverrides
        }
        val groupedIds = resolved.flatMap { it.tickets.map { t -> t.id } }.toSet()
        val standalone = loadedTickets.filterNot { it.id in groupedIds }
        val suggestion = detectMergeSuggestion(standalone)

        val prev = _uiState.value
        val changed = !hasSyncedTicketsOnce ||
            loadedTickets != prev.tickets ||
            loadedCards != prev.railCards ||
            pending != prev.pendingImports ||
            resolved != prev.tripGroups ||
            standaloneOverrides != prev.ticketRouteOverrides ||
            suggestion != prev.mergeSuggestion ||
            personalStatsOn != prev.personalStatsEnabled ||
            personalEvents != prev.personalStatsEvents
        hasSyncedTicketsOnce = true

        if (changed) {
            _uiState.update {
                it.copy(
                    tickets = loadedTickets,
                    railCards = loadedCards,
                    pendingImports = pending,
                    tripGroups = resolved,
                    ticketRouteOverrides = standaloneOverrides,
                    mergeSuggestion = suggestion,
                    personalStatsEnabled = personalStatsOn,
                    personalStatsEvents = personalEvents
                )
            }
            AutoNowBarScheduler.scheduleNext(getApplication(), loadedTickets, resolved)
            CmeliakTicketWidget.refreshAll(getApplication())
            AppShortcutsManager.refresh(getApplication(), loadedTickets, displayedQuickRoutes())
        }
    }

    private fun computeTicketLayoverMinutes(
        first: StoredTicket,
        second: StoredTicket,
        graph: GtfsGraph?
    ): Int? {
        if (graph != null || (first.frozenRoute != null && second.frozenRoute != null)) {
            val firstModel = ItineraryBuilder.fromTickets(listOf(first), graph)
            val secondModel = ItineraryBuilder.fromTickets(listOf(second), graph)
            val firstArrStr = firstModel.legs.lastOrNull()?.arrTime.orEmpty()
            val secondDepStr = secondModel.legs.firstOrNull()?.depTime.orEmpty()
            if (firstArrStr.contains(':') && secondDepStr.contains(':')) {
                val arrSec = parseGtfsTimeToSec(firstArrStr)
                val depSec = parseGtfsTimeToSec(secondDepStr)
                val diffMin = (depSec - arrSec) / 60
                if (diffMin in 0..720) return diffMin
            }
        }
        return null
    }

    fun searchStops(query: String): List<Stop> {
        val targetGraph = timetableForDate(_uiState.value.selectedDate)?.graph ?: graph
        return targetGraph?.searchStops(query, limit = 30) ?: emptyList()
    }

    fun getLoadedGraph(): GtfsGraph? = timetableForDate(_uiState.value.selectedDate)?.graph ?: graph

    fun getLoadedGraphForDate(date: LocalDate): GtfsGraph? = timetableForDate(date)?.graph ?: graph

    fun updateSearchFilters(transform: (SearchFilterOptions) -> SearchFilterOptions) {
        _uiState.update { st -> st.copy(searchFilters = transform(st.searchFilters)) }
        runSearch()
    }

    fun resetSearchFilters() {
        _uiState.update {
            it.copy(
                searchFilters = SearchFilterOptions(),
                returnTripEnabled = false,
                lastReturnSearchResult = null
            )
        }
        runSearch()
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_search_filters_reset))
    }

    fun toggleDirectOnly() {
        updateSearchFilters { f -> f.copy(directOnly = !f.directOnly) }
    }

    fun toggleSearchByArrival() {
        _uiState.update { it.copy(searchByArrival = !it.searchByArrival) }
        runSearch()
    }

    fun cycleMaxWalkMeters() {
        val steps = listOf(0) + SearchFilterOptions.WALK_STEPS_METERS
        updateSearchFilters { f ->
            val currentVal = if (f.allowWalkTransfers) f.maxWalkMeters else 0
            val nextVal = steps[(steps.indexOf(currentVal) + 1) % steps.size]
            if (nextVal == 0) {
                f.copy(allowWalkTransfers = false)
            } else {
                f.copy(allowWalkTransfers = true, maxWalkMeters = nextVal)
            }
        }
    }

    fun toggleExactStopsOnly() {
        updateSearchFilters { f -> f.copy(exactStopsOnly = !f.exactStopsOnly) }
    }

    fun setDate(date: LocalDate) {
        _uiState.update { st ->
            val adjustedReturnDate = if (st.returnDate.isBefore(date)) date else st.returnDate
            st.copy(selectedDate = date, returnDate = adjustedReturnDate)
        }
        runSearch()
    }

    fun setTimeMinutes(hour: Int, minute: Int) {
        val sec = (hour.coerceIn(0, 23) * 3600) + (minute.coerceIn(0, 59) * 60)
        _uiState.update { it.copy(departureSec = sec) }
        runSearch()
    }

    fun setReturnTripEnabled(enabled: Boolean) {
        _uiState.update { st ->
            if (enabled) {
                val (suggestedReturnDate, suggestedReturnSec) =
                    shiftSearchDateTime(st.selectedDate, st.departureSec, 120)
                val baseDate = st.returnDate.takeIf { !it.isBefore(st.selectedDate) } ?: suggestedReturnDate
                val needsDefaultReturnTime =
                    baseDate == st.selectedDate && st.returnDepartureSec <= st.departureSec
                val effectiveDate = if (needsDefaultReturnTime) suggestedReturnDate else baseDate
                val effectiveSec = if (needsDefaultReturnTime) suggestedReturnSec else st.returnDepartureSec
                st.copy(
                    returnTripEnabled = true,
                    returnDate = effectiveDate,
                    returnDepartureSec = effectiveSec
                )
            } else {
                st.copy(returnTripEnabled = false, lastReturnSearchResult = null)
            }
        }
        runSearch()
    }

    fun setReturnDate(date: LocalDate) {
        _uiState.update { it.copy(returnDate = date, returnTripEnabled = true) }
        runSearch()
    }

    fun setReturnTimeMinutes(hour: Int, minute: Int) {
        val sec = (hour.coerceIn(0, 23) * 3600) + (minute.coerceIn(0, 59) * 60)
        _uiState.update { it.copy(returnDepartureSec = sec, returnTripEnabled = true) }
        runSearch()
    }

    fun getStationDepartures(stop: Stop): List<StationDeparture> {
        val state = _uiState.value
        val tt = timetableForDate(state.selectedDate) ?: return emptyList()
        val stopIdx = tt.graph.resolveStopIndex(stop) ?: return emptyList()
        return tt.router.getStationDepartures(
            stopIndex = stopIdx,
            date = state.selectedDate,
            fromSec = state.departureSec,
            limit = 20
        )
    }

    fun selectOrigin(stop: Stop) {
        _uiState.update { it.copy(origin = stop) }
        recordRecentStop(stop)
        runSearch()
    }

    fun selectViaStop(stop: Stop?) {
        _uiState.update { it.copy(viaStop = stop) }
        if (stop != null) recordRecentStop(stop)
        runSearch()
    }

    fun selectDestination(stop: Stop) {
        _uiState.update { it.copy(destination = stop) }
        recordRecentStop(stop)
        runSearch()
    }

    private fun recordRecentStop(stop: Stop) {
        val g = graph ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val updated = stationHistoryStore.record(stop, g)
            _uiState.update { it.copy(recentStops = updated) }
        }
    }

    fun clearRecentStops() {
        viewModelScope.launch(Dispatchers.IO) {
            stationHistoryStore.clear()
            _uiState.update { it.copy(recentStops = emptyList()) }
        }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_search_history_cleared))
    }

    private fun applyPendingWidgetNavigation(targetGraph: GtfsGraph, consume: Boolean) {
        val favReq = pendingFavoriteRoute
        if (favReq != null) {
            if (consume) pendingFavoriteRoute = null
            val resolved = resolveWidgetFavoriteRoute(
                graph = targetGraph,
                originId = favReq.originId,
                destId = favReq.destId,
                originName = favReq.originName,
                destName = favReq.destName
            )
            if (resolved != null) {
                _uiState.update {
                    it.copy(
                        origin = resolved.first,
                        destination = resolved.second,
                        viaStop = null,
                        searchByArrival = false,
                        returnTripEnabled = false,
                        selectedDate = LocalDate.now(),
                        departureSec = LocalTime.now().toSecondOfDay()
                    )
                }
                runSearch()
            }
            return
        }
        val depReq = pendingDepartureStation
        if (depReq != null) {
            if (consume) pendingDepartureStation = null
            val resolved = resolveWidgetDepartureRoute(
                graph = targetGraph,
                stationId = depReq.first,
                stationName = depReq.second,
                favoriteRoutes = rawQuickRoutes,
                currentOrigin = _uiState.value.origin,
                currentDestination = _uiState.value.destination
            )
            if (resolved != null) {
                _uiState.update {
                    it.copy(
                        origin = resolved.first,
                        destination = resolved.second,
                        viaStop = null,
                        searchByArrival = false,
                        returnTripEnabled = false,
                        selectedDate = LocalDate.now(),
                        departureSec = LocalTime.now().toSecondOfDay()
                    )
                }
                runSearch()
            }
        }
    }

    fun openFavoriteRouteByIds(
        originId: String,
        destId: String,
        originName: String = "",
        destName: String = ""
    ) {
        pendingDepartureStation = null
        val g = graph
        if (g == null) {
            pendingFavoriteRoute = PendingFavoriteRouteRequest(originId, destId, originName, destName)
            return
        }
        val (o, d) = resolveWidgetFavoriteRoute(g, originId, destId, originName, destName) ?: return
        _uiState.update {
            it.copy(
                origin = o,
                destination = d,
                viaStop = null,
                searchByArrival = false,
                returnTripEnabled = false,
                selectedDate = LocalDate.now(),
                departureSec = LocalTime.now().toSecondOfDay()
            )
        }
        runSearch()
    }

    fun openDepartureBoardStation(stationId: String, stationName: String) {
        pendingFavoriteRoute = null
        val g = graph
        if (g == null) {
            pendingDepartureStation = stationId to stationName
            return
        }
        val (o, d) = resolveWidgetDepartureRoute(
            graph = g,
            stationId = stationId,
            stationName = stationName,
            favoriteRoutes = rawQuickRoutes,
            currentOrigin = _uiState.value.origin,
            currentDestination = _uiState.value.destination
        ) ?: return
        _uiState.update {
            it.copy(
                origin = o,
                destination = d,
                viaStop = null,
                searchByArrival = false,
                returnTripEnabled = false,
                selectedDate = LocalDate.now(),
                departureSec = LocalTime.now().toSecondOfDay()
            )
        }
        runSearch()
    }

    fun swapStops() {
        _uiState.update { it.copy(origin = it.destination, destination = it.origin) }
        runSearch()
    }

    /** 1-tap return journey search: swaps origin/dest and sets departure 15 min after arrival. */
    fun searchReturnForJourney(journey: Journey) {
        val nextDepRaw = journey.arrSec + 15 * 60
        val dayDelta = if (nextDepRaw >= 24 * 3600) 1L else 0L
        val wrappedSec = nextDepRaw % (24 * 3600)
        _uiState.update {
            it.copy(
                origin = journey.destination,
                destination = journey.origin,
                selectedDate = journey.date.plusDays(dayDelta),
                departureSec = wrappedSec,
                searchByArrival = false
            )
        }
        runSearch()
        _snackbarEvents.tryEmit(
            getApplication<Application>().getString(
                R.string.vm_search_return_snackbar,
                journey.destination.name,
                journey.origin.name,
                formatGtfsTime(wrappedSec)
            )
        )
    }

    fun setDiscountProfile(profile: ZsskDiscountProfile) {
        ZsskDiscountProfile.save(getApplication(), profile)
        _uiState.update { it.copy(discountProfile = profile) }
    }

    fun cycleDiscountProfile() {
        val entries = ZsskDiscountProfile.entries
        val next = entries[(entries.indexOf(_uiState.value.discountProfile) + 1) % entries.size]
        setDiscountProfile(next)
    }

    fun addCurrentRouteToFavorites() {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return
        if (o.id == d.id) return
        if (rawQuickRoutes.any {
                (it.first.id == o.id && it.second.id == d.id) ||
                    (it.first.id == d.id && it.second.id == o.id)
            }
        ) {
            _snackbarEvents.tryEmit(
                getApplication<Application>().getString(R.string.vm_fav_already_added, o.name, d.name)
            )
            return
        }
        val updated = listOf(o to d) + rawQuickRoutes
        rawQuickRoutes = updated
        _uiState.update { it.copy(quickRoutes = displayedQuickRoutes()) }
        viewModelScope.launch(Dispatchers.IO) {
            favoritesStore.save(updated)
            CmeliakTicketWidget.refreshAll(getApplication())
            AppShortcutsManager.refresh(getApplication(), _uiState.value.tickets, displayedQuickRoutes())
        }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_fav_added, o.name, d.name))
    }

    fun removeFavoriteRoute(pair: Pair<Stop, Stop>) {
        val updated = rawQuickRoutes.filterNot {
            (it.first.id == pair.first.id && it.second.id == pair.second.id) ||
                (it.first.id == pair.second.id && it.second.id == pair.first.id)
        }
        rawQuickRoutes = updated
        _uiState.update { it.copy(quickRoutes = displayedQuickRoutes()) }
        viewModelScope.launch(Dispatchers.IO) {
            favoritesStore.save(updated)
            CmeliakTicketWidget.refreshAll(getApplication())
            AppShortcutsManager.refresh(getApplication(), _uiState.value.tickets, displayedQuickRoutes())
        }
    }

    fun setWebShopPrefill(journey: Journey) {
        _uiState.update { st ->
            st.copy(
                webShopPrefill = ZsskShopPrefillPayload(
                    journey = journey,
                    viaStopName = st.viaStop?.name,
                    searchByArrival = st.searchByArrival,
                    filters = st.searchFilters,
                    returnTripEnabled = st.returnTripEnabled,
                    returnDate = st.returnDate,
                    returnDepartureSec = st.returnDepartureSec,
                    ticketPrefs = st.zsskTicketPrefs
                )
            )
        }
    }

    fun updateZsskTicketPrefs(prefs: ZsskTicketPreferences) {
        zsskTicketPrefsStore.save(prefs)
        _uiState.update { st ->
            st.copy(
                zsskTicketPrefs = prefs,
                webShopPrefill = st.webShopPrefill?.copy(ticketPrefs = prefs)
            )
        }
    }

    fun shiftDateDays(deltaDays: Long) {
        setDate(_uiState.value.selectedDate.plusDays(deltaDays))
    }

    fun resetToNow() {
        _uiState.update {
            it.copy(
                selectedDate = LocalDate.now(),
                departureSec = LocalTime.now().toSecondOfDay()
            )
        }
        runSearch()
    }

    fun shiftTimeMinutes(deltaMinutes: Int) {
        _uiState.update {
            val (nextDate, nextSec) = shiftSearchDateTime(it.selectedDate, it.departureSec, deltaMinutes)
            val adjustedReturnDate = if (it.returnDate.isBefore(nextDate)) nextDate else it.returnDate
            it.copy(
                selectedDate = nextDate,
                departureSec = nextSec,
                returnDate = adjustedReturnDate
            )
        }
        runSearch()
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownCoordsSilent(context: Context): Pair<Double, Double>? {
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCoarse && !hasFine) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val loc = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time } ?: return null
        return loc.latitude to loc.longitude
    }

    private fun displayedQuickRoutes(): List<Pair<Stop, Stop>> {
        val coords = lastKnownCoords ?: return rawQuickRoutes
        return FavoriteRouteOrdering.sortAndOrientForLocation(rawQuickRoutes, coords.first, coords.second)
    }

    @SuppressLint("MissingPermission")
    fun setOriginFromLastKnownLocation(context: Context) {
        selectNearestStop(context, isOrigin = true, isVia = false)
    }

    @SuppressLint("MissingPermission")
    fun selectNearestStop(context: Context, isOrigin: Boolean, isVia: Boolean) {
        val g = graph ?: return
        val coords = readLastKnownCoordsSilent(context)
        if (coords == null) {
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_gps_unavailable))
            return
        }
        lastKnownCoords = coords
        val nearest = g.findNearestStops(coords.first, coords.second, limit = 1).firstOrNull()
        if (nearest != null) {
            _uiState.update { st ->
                val withFavs = st.copy(quickRoutes = displayedQuickRoutes())
                when {
                    isVia -> withFavs.copy(viaStop = nearest.first)
                    isOrigin -> withFavs.copy(origin = nearest.first)
                    else -> withFavs.copy(destination = nearest.first)
                }
            }
            _snackbarEvents.tryEmit(
                getApplication<Application>().getString(
                    R.string.vm_nearest_station,
                    nearest.first.name,
                    nearest.second
                )
            )
            runSearch()
        }
    }

    fun syncActiveTripNotificationState() {
        val app = getApplication<Application>()
        val nowMs = System.currentTimeMillis()
        val liveSnap = ActiveTripService.activeTripSnapshot.value
        if (liveSnap != null) {
            if (ActiveTripService.isRunning &&
                ActiveTripService.startedWithoutLocationType &&
                SmartDelayPrefs.isEnabled(app) &&
                SmartDelayPrefs.hasFineLocation(app)
            ) {
                ActiveTripService.refreshGpsTracking(app)
            }
            val updatedSnap = liveSnap.copy(
                canAdjustDelay = LiveTripTimeline.shouldShowDelayControls(
                    firstTrainStartEpochMs = liveSnap.firstTrainStartEpochMs,
                    nowMs = nowMs,
                    isDemo = liveSnap.isDemo
                )
            )
            _uiState.update {
                it.copy(
                    pinnedTripLabel = updatedSnap.label,
                    nowBarDelayMinutes = updatedSnap.delayMinutes,
                    nowBarDelayTrainLabel = updatedSnap.delayTrainLabel,
                    canAdjustNowBarDelay = updatedSnap.canAdjustDelay,
                    activeTripSnapshot = updatedSnap
                )
            }
            return
        }

        if (ActiveTripService.wasRecentlyStopped(nowMs) && !ActiveTripService.isRunning) {
            clearPinnedTripUiState()
            return
        }

        val notificationPosted = ActiveTripService.isNotificationCurrentlyPosted(app)
        if (notificationPosted || ActiveTripService.isRunning) {
            val savedSpec = ActiveTripStateStore.load(app)
            if (savedSpec != null) {
                val restoredSnap = ActiveTripService.buildSnapshot(savedSpec, nowMs, app)
                _uiState.update {
                    it.copy(
                        pinnedTripLabel = restoredSnap.label,
                        nowBarDelayMinutes = restoredSnap.delayMinutes,
                        nowBarDelayTrainLabel = restoredSnap.delayTrainLabel,
                        canAdjustNowBarDelay = restoredSnap.canAdjustDelay,
                        activeTripSnapshot = restoredSnap
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        pinnedTripLabel = it.pinnedTripLabel ?: app.getString(R.string.vm_nowbar_active_fallback),
                        canAdjustNowBarDelay = false
                    )
                }
            }
        } else {
            val savedSpec = ActiveTripStateStore.load(app)
            if (savedSpec != null && ActiveTripService.isPersistedTripRestorable(savedSpec, nowMs)) {
                val restored = ActiveTripService.restoreIfPersisted(
                    context = app,
                    fromBackgroundBroadcast = false,
                    nowMs = nowMs
                )
                if (restored) {
                    val restoredSnap = ActiveTripService.buildSnapshot(savedSpec, nowMs, app)
                    _uiState.update {
                        it.copy(
                            pinnedTripLabel = restoredSnap.label,
                            nowBarDelayMinutes = restoredSnap.delayMinutes,
                            nowBarDelayTrainLabel = restoredSnap.delayTrainLabel,
                            canAdjustNowBarDelay = restoredSnap.canAdjustDelay,
                            activeTripSnapshot = restoredSnap
                        )
                    }
                } else {
                    clearPinnedTripUiState()
                }
            } else {
                ActiveTripStateStore.clear(app)
                clearPinnedTripUiState()
            }
        }
    }

    fun pinJourney(context: Context, journey: Journey) {
        ActiveTripService.startForJourney(context, journey)
        val label = "${journey.origin.name} → ${journey.destination.name} (${formatGtfsTime(journey.depSec)})"
        val depEpochMs = journey.date.atStartOfDay(ZoneId.of("Europe/Bratislava"))
            .toInstant().toEpochMilli() + journey.depSec * 1000L
        val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
        val canAdjust = LiveTripTimeline.shouldShowDelayControls(depEpochMs, System.currentTimeMillis())
        val optimisticSnap = ActiveTripSnapshot(
            label = label,
            firstTrainStartEpochMs = depEpochMs,
            delayMinutes = 0,
            delayTrainLabel = trainLegs.firstOrNull()?.trainLabel,
            isDemo = false,
            canAdjustDelay = canAdjust,
            tripKey = LiveTripTimeline.buildTripMatchKey(
                originName = journey.origin.name,
                destinationName = journey.destination.name,
                firstTrainStartEpochMs = depEpochMs,
                trainLabels = trainLegs.map { it.trainLabel }
            )
        )
        _uiState.update {
            it.copy(
                pinnedTripLabel = label,
                nowBarDelayMinutes = 0,
                nowBarDelayTrainLabel = optimisticSnap.delayTrainLabel,
                canAdjustNowBarDelay = canAdjust,
                activeTripSnapshot = optimisticSnap
            )
        }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_nowbar_journey_pinned))
    }

    fun pinTicket(context: Context, ticket: StoredTicket) {
        pinTickets(context, listOf(ticket))
    }

    fun pinTickets(context: Context, tickets: List<StoredTicket>) {
        if (tickets.isEmpty()) return
        val app = getApplication<Application>()
        ActiveTripService.startForParsedTickets(context, tickets, graphForTickets(tickets))
        val first = tickets.first()
        val last = tickets.last()
        val label = if (tickets.size == 1) {
            "${first.title} (${first.validFromDisplay})"
        } else {
            val countStr = app.resources.getQuantityString(R.plurals.common_ticket_count, tickets.size, tickets.size)
            "${first.origin} → ${last.destination} ($countStr)"
        }
        val depMs = first.departureEpochMillis
        val canAdjust = LiveTripTimeline.shouldShowDelayControls(depMs, System.currentTimeMillis())
        val optimisticSnap = ActiveTripSnapshot(
            label = label,
            firstTrainStartEpochMs = depMs,
            delayMinutes = 0,
            delayTrainLabel = first.trainsSummary.ifBlank { null },
            isDemo = false,
            canAdjustDelay = canAdjust,
            ticketIds = tickets.map { it.id }.toSet()
        )
        _uiState.update {
            it.copy(
                pinnedTripLabel = label,
                nowBarDelayMinutes = 0,
                nowBarDelayTrainLabel = optimisticSnap.delayTrainLabel,
                canAdjustNowBarDelay = canAdjust,
                activeTripSnapshot = optimisticSnap
            )
        }
        val msg = if (tickets.size == 1) {
            app.getString(R.string.vm_nowbar_ticket_pinned, first.title)
        } else {
            app.getString(R.string.vm_nowbar_route_pinned, first.origin, last.destination)
        }
        _snackbarEvents.tryEmit(msg)
    }

    fun pinTripGroup(context: Context, resolved: ResolvedTripGroup) {
        val app = getApplication<Application>()
        ActiveTripService.startForTripGroup(context, resolved, graphForTickets(resolved.tickets))
        val firstDepMs = resolved.tickets.firstOrNull()?.departureEpochMillis ?: 0L
        val canAdjust = LiveTripTimeline.shouldShowDelayControls(firstDepMs, System.currentTimeMillis())
        val groupTitle = resolved.combinedTitle(app)
        val countStr = app.resources.getQuantityString(R.plurals.common_ticket_count, resolved.tickets.size, resolved.tickets.size)
        val label = "$groupTitle ($countStr)"
        val optimisticSnap = ActiveTripSnapshot(
            label = label,
            firstTrainStartEpochMs = firstDepMs,
            delayMinutes = 0,
            delayTrainLabel = resolved.tickets.firstOrNull()?.trainsSummary?.ifBlank { null },
            isDemo = false,
            canAdjustDelay = canAdjust,
            ticketIds = resolved.tickets.map { it.id }.toSet()
        )
        _uiState.update {
            it.copy(
                pinnedTripLabel = label,
                nowBarDelayMinutes = 0,
                nowBarDelayTrainLabel = optimisticSnap.delayTrainLabel,
                canAdjustNowBarDelay = canAdjust,
                activeTripSnapshot = optimisticSnap
            )
        }
        _snackbarEvents.tryEmit(app.getString(R.string.vm_nowbar_group_pinned, groupTitle))
    }

    fun createTripGroup(ticketIds: List<String>) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val created = ticketRepo.createTripGroup(ticketIds)
            if (created != null) {
                refreshTicketsAndGroups()
                val mergedTickets = _uiState.value.tripGroups
                    .firstOrNull { it.group.id == created.id }
                    ?.tickets
                    .orEmpty()
                val overlapResult = withContext(Dispatchers.Default) {
                    val ticketGraph = graphForTickets(mergedTickets)
                    val overlap = RouteOverrideEngine.detectOverlap(mergedTickets, ticketGraph, app)
                    if (overlap != null && mergedTickets.size >= 2) {
                        overlap to ItineraryBuilder.fromTickets(mergedTickets, ticketGraph, context = app)
                    } else null
                }
                if (overlapResult != null) {
                    val (overlap, baseModel) = overlapResult
                    val routeKey = RouteOverrideStore.routeKeyForTickets(mergedTickets)
                    _uiState.update {
                        it.copy(
                            pendingOverlapPrompt = PendingRouteEditRequest(
                                routeKey = routeKey,
                                tickets = mergedTickets,
                                baseModel = baseModel,
                                overlapWarning = overlap.reason
                            )
                        )
                    }
                } else {
                    _snackbarEvents.tryEmit(app.getString(R.string.vm_tickets_merged))
                }
            }
        }
    }

    fun consumeOverlapPrompt() {
        _uiState.update { it.copy(pendingOverlapPrompt = null) }
    }

    fun buildItineraryForTickets(tickets: List<StoredTicket>): Pair<ItineraryModel, ItineraryModel> {
        val app = getApplication<Application>()
        val ticketGraph = graphForTickets(tickets)
        val base = ItineraryBuilder.fromTickets(tickets, ticketGraph, context = app)
        val key = RouteOverrideStore.routeKeyForTickets(tickets)
        val override = routeOverrideStore.load(key)
        val applied = RouteOverrideEngine.applyOverrides(base, override, ticketGraph, app)
        return base to applied
    }

    fun saveRouteOverride(override: TripRouteOverride) {
        routeOverrideStore.save(override)
        viewModelScope.launch { refreshTicketsAndGroups() }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_route_override_saved))
    }

    fun clearRouteOverride(routeKey: String) {
        routeOverrideStore.clear(routeKey)
        viewModelScope.launch { refreshTicketsAndGroups() }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_route_override_cleared))
    }

    /**
     * Prefills Search with an alternative connection from a missed transfer hub to the destination
     * starting right after the delayed train's arrival.
     */
    fun prefillAlternativeConnection(originName: String, destName: String, earliestDepEpochMs: Long) {
        val g = graph
        if (g == null) {
            pendingAltSearch = Triple(originName, destName, earliestDepEpochMs)
            return
        }
        val origStop = g.findBestStop(originName)
        val destStop = g.findBestStop(destName)
        val zone = ZoneId.of("Europe/Bratislava")
        val zdt = Instant.ofEpochMilli(earliestDepEpochMs).atZone(zone)
        _uiState.update {
            it.copy(
                origin = origStop ?: it.origin,
                viaStop = null,
                destination = destStop ?: it.destination,
                selectedDate = zdt.toLocalDate(),
                departureSec = zdt.toLocalTime().toSecondOfDay(),
                searchByArrival = false
            )
        }
        if (origStop != null && destStop != null) {
            runSearch()
            _snackbarEvents.tryEmit(
                getApplication<Application>().getString(
                    R.string.vm_alt_searching,
                    origStop.name,
                    destStop.name,
                    formatGtfsTime(zdt.toLocalTime().toSecondOfDay())
                )
            )
        } else {
            _snackbarEvents.tryEmit(
                getApplication<Application>().getString(R.string.vm_alt_pick_stations, originName, destName)
            )
        }
    }

    fun dissolveTripGroup(groupId: String) {
        viewModelScope.launch {
            ticketRepo.dissolveTripGroup(groupId)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_route_split))
        }
    }

    private fun clearPinnedTripUiState() {
        _uiState.update {
            it.copy(
                pinnedTripLabel = null,
                nowBarDelayMinutes = 0,
                nowBarDelayTrainLabel = null,
                canAdjustNowBarDelay = false,
                activeTripSnapshot = null,
                missedConnectionAlert = null,
                preAnnouncedDelayPrompt = null
            )
        }
    }

    fun dismissPreAnnouncedDelayPrompt(context: Context) {
        ActiveTripService.clearPreAnnouncedDelayPrompt()
        runCatching {
            context.startService(
                Intent(context, ActiveTripService::class.java).apply {
                    action = ActiveTripService.ACTION_DISMISS_DELAY_SUGGESTION
                }
            )
        }
        _uiState.update { it.copy(preAnnouncedDelayPrompt = null) }
    }

    fun stopPinnedJourney(context: Context) {
        ActiveTripService.stop(context)
        clearPinnedTripUiState()
    }

    fun startDemoNowBar(context: Context) {
        val sampleIds = _uiState.value.tickets.take(1).map { it.id }
        ActiveTripService.startDemoNowBar(context, sampleIds)
        _uiState.update {
            it.copy(
                pinnedTripLabel = "Demo: R 916 → Os 7320",
                canAdjustNowBarDelay = true,
                activeTripSnapshot = ActiveTripSnapshot(
                    label = "Demo: R 916 → Os 7320",
                    firstTrainStartEpochMs = System.currentTimeMillis(),
                    delayMinutes = 0,
                    delayTrainLabel = "R 916",
                    isDemo = true,
                    canAdjustDelay = true
                )
            )
        }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_demo_started))
    }

    suspend fun loadZsskCredentialsOnDemand(): ZsskCredentials = withContext(Dispatchers.IO) {
        credentialStore.load()
    }

    fun saveZsskCredentials(email: String, password: String, autoLogin: Boolean) {
        viewModelScope.launch {
            val creds = ZsskCredentials(email = email.trim(), password = password, autoLogin = autoLogin)
            withContext(Dispatchers.IO) { credentialStore.save(creds) }
            _uiState.update {
                it.copy(
                    zsskAccountStatus = ZsskAccountStatus(
                        isConfigured = creds.isConfigured,
                        autoLogin = creds.autoLogin
                    )
                )
            }
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_creds_saved))
        }
    }

    fun clearZsskCredentials() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { credentialStore.clear() }
            _uiState.update { it.copy(zsskAccountStatus = ZsskAccountStatus()) }
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_creds_cleared))
        }
    }

    fun clearWebShopCache() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val freed = ZsskWebCacheCleaner.clearWebViewHttpCache(app)
            val msg = if (freed > 0L) {
                app.getString(R.string.vm_cache_cleared_bytes, ZsskWebCacheCleaner.formatBytesSk(freed))
            } else {
                app.getString(R.string.vm_cache_cleared)
            }
            _snackbarEvents.tryEmit(msg)
        }
    }

    fun importTicketFromUri(uri: Uri) {
        importTicketsFromUris(listOf(uri))
    }

    fun importHistoricJsonText(rawJson: String) {
        if (rawJson.isBlank()) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val res = ticketRepo.importBytesDetailed(
                bytes = rawJson.toByteArray(Charsets.UTF_8),
                source = app.getString(R.string.vm_import_source_file),
                savePendingOnFailure = false
            )
            refreshTicketsAndGroups()
            if (res.outcomes.isNotEmpty()) {
                _snackbarEvents.tryEmit(formatImportSummary(res.outcomes, fromShop = false))
            } else {
                _snackbarEvents.tryEmit(app.getString(R.string.vm_import_no_code))
            }
        }
    }

    fun importTicketsFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val allOutcomes = ArrayList<TicketImportOutcome>()
            val cardBatches = ArrayList<ImportedRailCardBatch>()
            var savedPending = false
            for (u in uris) {
                val cardBatch = railCardRepo.tryImportCustomerCardPdfFromUri(u)
                if (cardBatch != null) {
                    cardBatches.add(cardBatch)
                    continue
                }
                val res = ticketRepo.importFromUriDetailed(u, source = app.getString(R.string.vm_import_source_file))
                allOutcomes.addAll(res.outcomes)
                if (res.savedPendingFile != null) savedPending = true
            }
            refreshTicketsAndGroups()
            val cardMsg = formatImportedRailCardSummary(cardBatches)
            when {
                cardMsg != null && allOutcomes.isNotEmpty() -> {
                    _snackbarEvents.tryEmit("$cardMsg ${formatImportSummary(allOutcomes, fromShop = false)}")
                }
                cardMsg != null -> {
                    _snackbarEvents.tryEmit(cardMsg)
                }
                allOutcomes.isNotEmpty() -> {
                    _snackbarEvents.tryEmit(formatImportSummary(allOutcomes, fromShop = false))
                }
                savedPending -> {
                    _snackbarEvents.tryEmit(app.getString(R.string.vm_import_pending_saved))
                }
                else -> {
                    _snackbarEvents.tryEmit(app.getString(R.string.vm_import_no_code))
                }
            }
        }
    }

    private fun formatImportedRailCardSummary(batches: List<ImportedRailCardBatch>): String? {
        if (batches.isEmpty()) return null
        val app = getApplication<Application>()
        if (batches.size == 1) {
            val b = batches.first()
            val passVerb = app.getString(
                if (b.passUpdated) R.string.vm_card_verb_updated else R.string.vm_card_verb_saved
            )
            val acctPart = b.accountCard?.let {
                app.getString(R.string.vm_card_account_suffix, it.cardNumber)
            }.orEmpty()
            return app.getString(R.string.vm_card_imported_single, b.passCard.cardNumber, passVerb, acctPart)
        }
        val countStr = app.resources.getQuantityString(R.plurals.common_card_count, batches.size, batches.size)
        return app.getString(R.string.vm_card_imported_multi, countStr)
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val res = CmeliakBackupManager.exportToUri(
                context = app,
                uri = uri,
                ticketRepo = ticketRepo,
                favoritesStore = favoritesStore,
                railCardRepo = railCardRepo,
                commuterTrainStore = commuterTrainStore
            )
            res.onSuccess { count ->
                val countStr = app.resources.getQuantityString(R.plurals.common_ticket_count, count, count)
                _snackbarEvents.tryEmit(app.getString(R.string.vm_backup_saved, countStr))
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    app.getString(R.string.vm_backup_export_failed, err.message ?: app.getString(R.string.vm_backup_unknown_error))
                )
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val res = CmeliakBackupManager.importFromUri(
                context = app,
                uri = uri,
                ticketRepo = ticketRepo,
                favoritesStore = favoritesStore,
                railCardRepo = railCardRepo,
                commuterTrainStore = commuterTrainStore
            )
            res.onSuccess { summary ->
                refreshTicketsAndGroups()
                val restoredCommuter = withContext(Dispatchers.IO) {
                    val items = commuterTrainStore.loadAll()
                    TripAlarmReceiver.syncCommuterAlarms(app)
                    items
                }
                val g = graph
                val favs = if (g != null) withContext(Dispatchers.IO) { favoritesStore.load(g) } else rawQuickRoutes
                rawQuickRoutes = favs
                val restoredPersonalOn = PersonalStatsStore.isEnabled(app)
                val restoredPersonalEvents = withContext(Dispatchers.IO) { PersonalStatsStore.loadEvents(app) }
                _uiState.update {
                    it.copy(
                        quickRoutes = displayedQuickRoutes(),
                        commuterTrains = restoredCommuter,
                        discountProfile = ZsskDiscountProfile.load(app),
                        autoPinNowBar = AutoNowBarScheduler.isEnabled(app),
                        smartDelayGpsEnabled = SmartDelayPrefs.isEnabled(app),
                        smartDelayAllowInPowerSave = SmartDelayPrefs.isAllowInPowerSave(app),
                        smartDelayExactAlarmsEnabled = SmartDelayPrefs.isExactAlarmsEnabled(app),
                        smartDelayExactInPowerSave = SmartDelayPrefs.isExactAlarmsInPowerSave(app),
                        smartDelayMinConfidencePercent = SmartDelayPrefs.getMinConfidencePercent(app),
                        smartDelayMinDelayMinutes = SmartDelayPrefs.getMinDelayMinutes(app),
                        lockscreenPublicNowBar = LiveNotificationPrefs.isLockscreenPublic(app),
                        showCarrierLinkInNowBar = LiveNotificationPrefs.isShowCarrierLink(app),
                        nowBarAccentMode = LiveNotificationPrefs.getAccentMode(app),
                        nowBarCmeliakSwatchIndex = LiveNotificationPrefs.getCmeliakSwatchIndex(app),
                        showHeaderZsskButton = AppUiStyle.isShowHeaderZsskButton(app),
                        showWebShopTab = AppUiStyle.isShowWebShopTab(app),
                        showPerLegAlarmButtons = AppUiStyle.isShowPerLegAlarmButtons(app),
                        showStationNavigationButtons = AppUiStyle.isShowStationNavigationButtons(app),
                        showAlightingConnections = AppUiStyle.isShowAlightingConnections(app),
                        gtfsAutoCheckPolicy = gtfsRepo.getAutoCheckPolicy(),
                        personalStatsEnabled = restoredPersonalOn,
                        personalStatsEvents = restoredPersonalEvents
                    )
                }
                CmeliakTicketWidget.refreshAll(app)
                val ticketsStr = app.resources.getQuantityString(R.plurals.common_ticket_count, summary.ticketsAdded, summary.ticketsAdded)
                val tripsStr = app.resources.getQuantityString(R.plurals.common_trip_count, summary.tripGroupsAdded, summary.tripGroupsAdded)
                val routesStr = app.resources.getQuantityString(R.plurals.common_route_count, summary.favoriteRoutesAdded, summary.favoriteRoutesAdded)
                _snackbarEvents.tryEmit(app.getString(R.string.vm_backup_restored, ticketsStr, tripsStr, routesStr))
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    app.getString(R.string.vm_backup_import_failed, err.message ?: app.getString(R.string.vm_backup_invalid_file))
                )
            }
        }
    }

    suspend fun importDownloadedTicketBytes(bytes: ByteArray): Boolean {
        val app = getApplication<Application>()
        val res = ticketRepo.importBytesDetailed(
            bytes = bytes,
            source = app.getString(R.string.vm_import_source_shop),
            savePendingOnFailure = true
        )
        refreshTicketsAndGroups()
        return if (res.outcomes.isNotEmpty()) {
            _snackbarEvents.tryEmit(formatImportSummary(res.outcomes, fromShop = true))
            true
        } else if (res.savedPendingFile != null) {
            val pendingId = res.savedPendingFile.id
            _snackbarEvents.tryEmit(app.getString(R.string.vm_import_pending_saved))
            viewModelScope.launch {
                delay(2500L)
                val retryRes = ticketRepo.retryPendingImport(pendingId)
                refreshTicketsAndGroups()
                if (retryRes.outcomes.isNotEmpty()) {
                    _snackbarEvents.tryEmit(formatImportSummary(retryRes.outcomes, fromShop = true))
                }
            }
            false
        } else {
            _snackbarEvents.tryEmit(app.getString(R.string.vm_import_shop_no_aztec))
            false
        }
    }

    fun retryPendingImport(pendingId: String) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val res = ticketRepo.retryPendingImport(pendingId)
            refreshTicketsAndGroups()
            if (res.outcomes.isNotEmpty()) {
                _snackbarEvents.tryEmit(formatImportSummary(res.outcomes, fromShop = false))
            } else {
                _snackbarEvents.tryEmit(app.getString(R.string.vm_import_retry_failed))
            }
        }
    }

    fun discardPendingImport(pendingId: String) {
        viewModelScope.launch {
            ticketRepo.discardPendingImport(pendingId)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_pending_discarded))
        }
    }

    fun openPendingImportExternally(context: Context, pendingId: String) {
        val app = getApplication<Application>()
        val pair = ticketRepo.getPendingImportFile(pendingId)
        if (pair == null) {
            _snackbarEvents.tryEmit(app.getString(R.string.vm_pending_missing))
            viewModelScope.launch { refreshTicketsAndGroups() }
            return
        }
        val (file, meta) = pair
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, meta.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(viewIntent, app.getString(R.string.vm_open_downloaded_ticket)))
        }.onFailure {
            _snackbarEvents.tryEmit(app.getString(R.string.vm_open_external_failed))
        }
    }

    private fun formatImportSummary(outcomes: List<TicketImportOutcome>, fromShop: Boolean): String {
        val app = getApplication<Application>()
        if (outcomes.size == 1) {
            val outcome = outcomes.first()
            val t = outcome.ticket
            val tc = t.documentNumber.takeIf { it.isNotBlank() }?.let {
                app.getString(R.string.vm_tc_prefix, it)
            } ?: "„${t.title}“"
            return when (outcome.action) {
                TicketImportAction.ADDED -> if (t.isSeatReservation) {
                    val isUnpaired = SeatReservationMatcher.isUnpairedSeatReservation(
                        ticket = t,
                        allTickets = _uiState.value.tickets,
                        groups = _uiState.value.tripGroups.map { it.group }
                    )
                    if (isUnpaired) {
                        app.getString(R.string.vm_import_seat_unpaired, t.title)
                    } else {
                        app.getString(R.string.vm_import_seat_paired, t.title)
                    }
                } else if (fromShop) {
                    app.getString(R.string.vm_import_shop_added, t.title)
                } else {
                    app.getString(R.string.vm_import_file_added, t.title)
                }
                TicketImportAction.AZTEC_REGENERATED ->
                    app.getString(R.string.vm_import_aztec_regen, tc)
                TicketImportAction.UPDATED_WITH_DIFFS ->
                    app.getString(R.string.vm_import_updated_fields, tc, outcome.changedFields.joinToString(", "))
                TicketImportAction.UNCHANGED_VERIFIED ->
                    app.getString(R.string.vm_import_unchanged, tc)
            }
        }
        val addedCount = outcomes.count { it.action == TicketImportAction.ADDED }
        val updatedCount = outcomes.size - addedCount
        val countStr = app.resources.getQuantityString(R.plurals.common_ticket_count, outcomes.size, outcomes.size)
        return when {
            addedCount > 0 && updatedCount > 0 ->
                app.getString(R.string.vm_import_multi_mixed, addedCount, updatedCount)
            updatedCount > 0 -> {
                val upStr = app.resources.getQuantityString(R.plurals.common_ticket_count, updatedCount, updatedCount)
                app.getString(R.string.vm_import_multi_updated, upStr)
            }
            fromShop ->
                app.getString(R.string.vm_import_multi_shop, countStr)
            else ->
                app.getString(R.string.vm_import_multi_file, countStr, outcomes.take(3).joinToString(", ") { it.ticket.title })
        }
    }

    fun updateGtfsFromZsr() {
        if (_uiState.value.isUpdatingGtfs) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            _uiState.update { it.copy(isUpdatingGtfs = true) }
            val result = gtfsRepo.updateFromZsrOfficial(origin = GtfsUpdateOrigin.MANUAL)
            result.onSuccess { res ->
                timetableSet = res.timetableSet
                ticketRepo.freezeTicketsWithTimetableSet(res.timetableSet)
                val activeGraph = res.timetableSet.forDate(LocalDate.now()).graph
                val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(activeGraph) }
                rawQuickRoutes = savedFavs
                _uiState.update {
                    it.copy(
                        isUpdatingGtfs = false,
                        skGtfsUpdateAvailable = false,
                        feedInfoText = res.timetableSet.formatFeedInfoText(app, updatedJustNow = true),
                        czechFeedInfoText = res.timetableSet.formatCzechFeedInfoText(app, gtfsRepo.isCzechRailEnabled()),
                        quickRoutes = displayedQuickRoutes()
                    )
                }
                refreshTicketsAndGroups()
                CmeliakTicketWidget.refreshAll(app)
                runSearch()
                val snackbarMsg = if (res.stagedAsUpcoming) {
                    val upStart = formatGtfsYmdSk(res.downloadedGraph.feedStartDate)
                    val upEnd = formatGtfsYmdSk(res.downloadedGraph.feedEndDate)
                    app.getString(R.string.vm_gtfs_staged, upStart, upEnd)
                } else {
                    app.getString(R.string.vm_gtfs_updated, formatGtfsYmdSk(res.downloadedGraph.feedEndDate))
                }
                _snackbarEvents.tryEmit(snackbarMsg)
            }.onFailure { err ->
                _uiState.update { it.copy(isUpdatingGtfs = false) }
                _snackbarEvents.tryEmit(
                    app.getString(R.string.vm_gtfs_failed, err.message ?: app.getString(R.string.vm_check_connection))
                )
            }
        }
    }

    fun setCzechRailEnabled(enabled: Boolean) {
        if (_uiState.value.isUpdatingCzechGtfs) return
        val app = getApplication<Application>()
        if (enabled) {
            viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        czechRailEnabled = true,
                        isUpdatingCzechGtfs = true,
                        czechFeedInfoText = app.getString(R.string.vm_cz_downloading)
                    )
                }
                applyCzechRailUpdateResult(gtfsRepo.updateCzechRail(origin = GtfsUpdateOrigin.MANUAL))
            }
        } else {
            viewModelScope.launch {
                val pureSkSet = gtfsRepo.disableAndClearCzechRail()
                timetableSet = pureSkSet
                val activeGraph = pureSkSet.forDate(LocalDate.now()).graph
                val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(activeGraph) }
                rawQuickRoutes = savedFavs
                val savedRecentStops = withContext(Dispatchers.IO) { stationHistoryStore.load(activeGraph) }
                _uiState.update { st ->
                    val nextOrigin = st.origin?.takeIf { activeGraph.resolveStopIndex(it) != null }
                    val nextDest = st.destination?.takeIf { activeGraph.resolveStopIndex(it) != null }
                    val nextVia = st.viaStop?.takeIf { activeGraph.resolveStopIndex(it) != null }
                    st.copy(
                        czechRailEnabled = false,
                        isUpdatingCzechGtfs = false,
                        feedInfoText = pureSkSet.formatFeedInfoText(app, updatedJustNow = false),
                        czechFeedInfoText = pureSkSet.formatCzechFeedInfoText(app, false),
                        origin = nextOrigin,
                        destination = nextDest,
                        viaStop = nextVia,
                        quickRoutes = displayedQuickRoutes(),
                        recentStops = savedRecentStops,
                        lastSearchResult = if (nextOrigin != null && nextDest != null) st.lastSearchResult else null,
                        lastReturnSearchResult = if (nextOrigin != null && nextDest != null) st.lastReturnSearchResult else null
                    )
                }
                refreshTicketsAndGroups()
                CmeliakTicketWidget.refreshAll(app)
                runSearch()
                _snackbarEvents.tryEmit(app.getString(R.string.vm_cz_disabled))
            }
        }
    }

    fun updateCzechRailGtfs() {
        if (_uiState.value.isUpdatingCzechGtfs || !gtfsRepo.isCzechRailEnabled()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingCzechGtfs = true) }
            applyCzechRailUpdateResult(gtfsRepo.updateCzechRail(origin = GtfsUpdateOrigin.MANUAL))
        }
    }

    fun setGtfsAutoCheckPolicy(policy: GtfsAutoCheckPolicy) {
        val app = getApplication<Application>()
        gtfsRepo.setAutoCheckPolicy(policy)
        _uiState.update { it.copy(gtfsAutoCheckPolicy = policy) }
        val labelRes = when (policy) {
            GtfsAutoCheckPolicy.OFF -> R.string.settings_gtfs_policy_off
            GtfsAutoCheckPolicy.CHECK_WIFI_ONLY -> R.string.settings_gtfs_policy_check_wifi
            GtfsAutoCheckPolicy.CHECK_ANY_NETWORK -> R.string.settings_gtfs_policy_check_any
            GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY -> R.string.settings_gtfs_policy_auto_wifi
            GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK -> R.string.settings_gtfs_policy_auto_any
        }
        _snackbarEvents.tryEmit(app.getString(R.string.vm_gtfs_policy_saved, app.getString(labelRes)))
        if (policy.checksForUpdates) {
            viewModelScope.launch { runStartupGtfsPolicyCheck() }
        }
    }

    private suspend fun runStartupGtfsPolicyCheck() {
        val app = getApplication<Application>()
        when (val outcome = gtfsRepo.runAutoCheckOrUpdate()) {
            GtfsAutoCheckOutcome.None -> Unit
            is GtfsAutoCheckOutcome.UpdatesAvailable -> {
                val res = outcome.result
                _uiState.update {
                    it.copy(
                        skGtfsUpdateAvailable = res.skUpdateAvailable,
                        czGtfsUpdateAvailable = res.czUpdateAvailable
                    )
                }
                val msgRes = when {
                    res.skUpdateAvailable && res.czUpdateAvailable -> R.string.vm_gtfs_update_available_both
                    res.czUpdateAvailable -> R.string.vm_gtfs_update_available_cz
                    else -> R.string.vm_gtfs_update_available_sk
                }
                _snackbarEvents.tryEmit(app.getString(msgRes))
            }
            is GtfsAutoCheckOutcome.AutoUpdated -> {
                timetableSet = outcome.timetableSet
                ticketRepo.freezeTicketsWithTimetableSet(outcome.timetableSet)
                val activeGraph = outcome.timetableSet.forDate(LocalDate.now()).graph
                val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(activeGraph) }
                rawQuickRoutes = savedFavs
                val savedRecentStops = withContext(Dispatchers.IO) { stationHistoryStore.load(activeGraph) }
                val czEnabled = gtfsRepo.isCzechRailEnabled()
                _uiState.update {
                    it.copy(
                        skGtfsUpdateAvailable = if (outcome.skUpdated) false else it.skGtfsUpdateAvailable,
                        czGtfsUpdateAvailable = if (outcome.czUpdated) false else it.czGtfsUpdateAvailable,
                        feedInfoText = outcome.timetableSet.formatFeedInfoText(app, updatedJustNow = outcome.skUpdated),
                        czechFeedInfoText = outcome.timetableSet.formatCzechFeedInfoText(app, czEnabled),
                        quickRoutes = displayedQuickRoutes(),
                        recentStops = savedRecentStops
                    )
                }
                refreshTicketsAndGroups()
                CmeliakTicketWidget.refreshAll(app)
                if (_uiState.value.origin != null && _uiState.value.destination != null) {
                    runSearch()
                }
                val msgRes = when {
                    outcome.skUpdated && outcome.czUpdated -> R.string.vm_gtfs_auto_updated_both
                    outcome.czUpdated -> R.string.vm_gtfs_auto_updated_cz
                    else -> R.string.vm_gtfs_auto_updated_sk
                }
                _snackbarEvents.tryEmit(app.getString(msgRes))
            }
        }
    }

    private suspend fun applyCzechRailUpdateResult(result: Result<sk.cmeliak.app.gtfs.GtfsUpdateResult>) {
        val app = getApplication<Application>()
        result.onSuccess { res ->
            timetableSet = res.timetableSet
            ticketRepo.freezeTicketsWithTimetableSet(res.timetableSet)
            val activeGraph = res.timetableSet.forDate(LocalDate.now()).graph
            val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(activeGraph) }
            rawQuickRoutes = savedFavs
            val savedRecentStops = withContext(Dispatchers.IO) { stationHistoryStore.load(activeGraph) }
            val czEnabled = gtfsRepo.isCzechRailEnabled()
            _uiState.update {
                it.copy(
                    czechRailEnabled = czEnabled,
                    isUpdatingCzechGtfs = false,
                    czGtfsUpdateAvailable = false,
                    feedInfoText = res.timetableSet.formatFeedInfoText(app, updatedJustNow = false),
                    czechFeedInfoText = res.timetableSet.formatCzechFeedInfoText(app, czEnabled),
                    quickRoutes = displayedQuickRoutes(),
                    recentStops = savedRecentStops
                )
            }
            refreshTicketsAndGroups()
            CmeliakTicketWidget.refreshAll(app)
            runSearch()
            val snackbarMsg = if (res.stagedAsUpcoming) {
                val upStart = formatGtfsYmdSk(res.downloadedGraph.feedStartDate)
                val upEnd = formatGtfsYmdSk(res.downloadedGraph.feedEndDate)
                app.getString(R.string.vm_cz_staged, upStart, upEnd)
            } else {
                val endDisplay = formatGtfsYmdSk(res.downloadedGraph.feedEndDate)
                val stCount = res.downloadedGraph.stops.size
                val stStr = app.resources.getQuantityString(R.plurals.common_station_count, stCount, stCount)
                app.getString(R.string.vm_cz_downloaded, stStr, endDisplay)
            }
            _snackbarEvents.tryEmit(snackbarMsg)
        }.onFailure { err ->
            if (!gtfsRepo.hasDownloadedCzechRail()) {
                gtfsRepo.setCzechRailEnabledPref(false)
            }
            val czEnabled = gtfsRepo.isCzechRailEnabled()
            _uiState.update {
                it.copy(
                    czechRailEnabled = czEnabled,
                    isUpdatingCzechGtfs = false,
                    czechFeedInfoText = timetableSet?.formatCzechFeedInfoText(app, czEnabled)
                        ?: app.getString(if (czEnabled) R.string.gtfs_cz_waiting else R.string.gtfs_cz_disabled)
                )
            }
            _snackbarEvents.tryEmit(
                app.getString(R.string.vm_cz_failed, err.message ?: app.getString(R.string.vm_check_connection))
            )
        }
    }

    fun setAutoPinNowBar(enabled: Boolean) {
        val app = getApplication<Application>()
        AutoNowBarScheduler.setEnabled(app, enabled)
        _uiState.update { it.copy(autoPinNowBar = enabled) }
        if (enabled) {
            val st = _uiState.value
            AutoNowBarScheduler.scheduleNext(app, st.tickets, st.tripGroups)
            _snackbarEvents.tryEmit(app.getString(R.string.vm_autopin_on))
        } else {
            _snackbarEvents.tryEmit(app.getString(R.string.vm_autopin_off))
        }
    }

    fun refreshAutoNowBarSchedule() {
        val app = getApplication<Application>()
        if (!AutoNowBarScheduler.isEnabled(app)) return
        val st = _uiState.value
        AutoNowBarScheduler.scheduleNext(app, st.tickets, st.tripGroups)
    }

    fun setSmartDelayGpsEnabled(enabled: Boolean): Boolean {
        val app = getApplication<Application>()
        if (enabled && !SmartDelayPrefs.hasAllRequiredPermissions(app)) {
            _uiState.update { it.copy(smartDelayGpsEnabled = false) }
            return false
        }
        SmartDelayPrefs.setEnabled(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayGpsEnabled = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_smartdelay_on else R.string.vm_smartdelay_off)
        )
        return true
    }

    fun setSmartDelayAllowInPowerSave(enabled: Boolean) {
        val app = getApplication<Application>()
        SmartDelayPrefs.setAllowInPowerSave(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayAllowInPowerSave = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_smartdelay_powersave_on else R.string.vm_smartdelay_powersave_off)
        )
    }

    fun setSmartDelayExactAlarmsEnabled(enabled: Boolean): Boolean {
        val app = getApplication<Application>()
        if (enabled && !SmartDelayPrefs.hasExactAlarmPermission(app)) {
            _uiState.update { it.copy(smartDelayExactAlarmsEnabled = false) }
            return false
        }
        SmartDelayPrefs.setExactAlarmsEnabled(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayExactAlarmsEnabled = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_smartdelay_exact_on else R.string.vm_smartdelay_exact_off)
        )
        return true
    }

    fun setSmartDelayExactInPowerSave(enabled: Boolean) {
        val app = getApplication<Application>()
        SmartDelayPrefs.setExactAlarmsInPowerSave(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayExactInPowerSave = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_smartdelay_exact_ps_on else R.string.vm_smartdelay_exact_ps_off)
        )
    }

    fun setSmartDelayMinConfidence(percent: Int) {
        val clamped = percent.coerceIn(SmartDelayPrefs.MIN_CONFIDENCE_LOWER, SmartDelayPrefs.MIN_CONFIDENCE_UPPER)
        SmartDelayPrefs.setMinConfidencePercent(getApplication(), clamped)
        _uiState.update { it.copy(smartDelayMinConfidencePercent = clamped) }
        ActiveTripService.refreshGpsTracking(getApplication())
    }

    fun setSmartDelayMinDelayMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(SmartDelayPrefs.MIN_DELAY_LOWER, SmartDelayPrefs.MIN_DELAY_UPPER)
        SmartDelayPrefs.setMinDelayMinutes(getApplication(), clamped)
        _uiState.update { it.copy(smartDelayMinDelayMinutes = clamped) }
        ActiveTripService.refreshGpsTracking(getApplication())
    }

    fun refreshSmartDelayGpsPermissionState() {
        val app = getApplication<Application>()
        val effectiveGps = SmartDelayPrefs.isEnabled(app)
        val effectiveExact = SmartDelayPrefs.isExactAlarmsEnabled(app)
        if (_uiState.value.smartDelayGpsEnabled != effectiveGps ||
            _uiState.value.smartDelayExactAlarmsEnabled != effectiveExact
        ) {
            _uiState.update {
                it.copy(
                    smartDelayGpsEnabled = effectiveGps,
                    smartDelayExactAlarmsEnabled = effectiveExact
                )
            }
            ActiveTripService.refreshGpsTracking(app)
        }
    }

    fun refreshActiveAlarms() {
        val app = getApplication<Application>()
        val active = TripAlarmStore.loadActive(app)
        if (active.isNotEmpty() && TripAlarmReceiver.canScheduleExactAlarms(app)) {
            TripAlarmReceiver.rescheduleAllPendingAlarms(app)
        }
    }

    fun cancelTripAlarm(alarm: ScheduledTripAlarm) {
        val app = getApplication<Application>()
        TripAlarmReceiver.cancelAlarm(app, alarm.id)
        val commuterId = alarm.commuterSubscriptionId
        if (commuterId != null) {
            viewModelScope.launch {
                val updated = withContext(Dispatchers.IO) {
                    val existing = commuterTrainStore.loadAll().firstOrNull { it.id == commuterId }
                    if (existing != null && existing.reminderLeadMinutes != null) {
                        commuterTrainStore.updateSchedule(existing.id, existing.daysMask, null)
                    } else {
                        null
                    }
                }
                if (updated != null) {
                    _uiState.update { it.copy(commuterTrains = updated) }
                }
            }
        }
        _snackbarEvents.tryEmit(
            app.getString(
                when (alarm.kind) {
                    TripAlarmKind.ARRIVAL_WAKEUP -> R.string.vm_alarm_arrival_cancelled
                    TripAlarmKind.DEPARTURE_REMINDER -> R.string.vm_alarm_dep_cancelled
                }
            )
        )
    }

    fun cancelAllTripAlarms() {
        val app = getApplication<Application>()
        TripAlarmReceiver.cancelAllAlarms(app)
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val all = commuterTrainStore.loadAll()
                var changed = false
                all.filter { it.reminderLeadMinutes != null }.forEach { sub ->
                    commuterTrainStore.updateSchedule(sub.id, sub.daysMask, null)
                    changed = true
                }
                if (changed) commuterTrainStore.loadAll() else null
            }
            if (updated != null) {
                _uiState.update { it.copy(commuterTrains = updated) }
            }
        }
        _snackbarEvents.tryEmit(app.getString(R.string.vm_alarms_all_cancelled))
    }

    fun setPersonalStatsEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        PersonalStatsStore.setEnabled(app, enabled)
        _uiState.update { it.copy(personalStatsEnabled = enabled) }
        _snackbarEvents.tryEmit(app.getString(if (enabled) R.string.vm_stats_on else R.string.vm_stats_off))
    }

    fun clearPersonalStats() {
        val app = getApplication<Application>()
        PersonalStatsStore.clearEvents(app)
        _uiState.update { it.copy(personalStatsEvents = emptyList()) }
        _snackbarEvents.tryEmit(app.getString(R.string.vm_stats_cleared))
    }

    fun refreshPersonalStats() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val enabled = PersonalStatsStore.isEnabled(app)
            val events = withContext(Dispatchers.IO) { PersonalStatsStore.loadEvents(app) }
            val prev = _uiState.value
            if (enabled != prev.personalStatsEnabled || events != prev.personalStatsEvents) {
                _uiState.update {
                    it.copy(
                        personalStatsEnabled = enabled,
                        personalStatsEvents = events
                    )
                }
            }
        }
    }

    fun setLockscreenPublicNowBar(enabled: Boolean) {
        val app = getApplication<Application>()
        LiveNotificationPrefs.setLockscreenPublic(app, enabled)
        _uiState.update { it.copy(lockscreenPublicNowBar = enabled) }
        ActiveTripService.refreshNotification(app)
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_lockscreen_public_on else R.string.vm_lockscreen_public_off)
        )
    }

    fun setShowCarrierLinkInNowBar(enabled: Boolean) {
        val app = getApplication<Application>()
        LiveNotificationPrefs.setShowCarrierLink(app, enabled)
        _uiState.update { it.copy(showCarrierLinkInNowBar = enabled) }
        ActiveTripService.refreshNotification(app)
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_carrier_link_on else R.string.vm_carrier_link_off)
        )
    }

    fun setNowBarAccentMode(mode: NowBarAccentMode) {
        val app = getApplication<Application>()
        LiveNotificationPrefs.setAccentMode(app, mode)
        _uiState.update { it.copy(nowBarAccentMode = mode) }
        ActiveTripService.refreshNotification(app)
    }

    fun setNowBarCmeliakSwatchIndex(index: Int) {
        val safeIdx = index.coerceAtLeast(0)
        val app = getApplication<Application>()
        LiveNotificationPrefs.setCmeliakSwatchIndex(app, safeIdx)
        _uiState.update { it.copy(nowBarCmeliakSwatchIndex = safeIdx) }
        ActiveTripService.refreshNotification(app)
    }

    fun setShowHeaderZsskButton(enabled: Boolean) {
        val app = getApplication<Application>()
        AppUiStyle.setShowHeaderZsskButton(app, enabled)
        _uiState.update { it.copy(showHeaderZsskButton = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_header_zssk_on else R.string.vm_header_zssk_off)
        )
    }

    fun setShowWebShopTab(enabled: Boolean) {
        val app = getApplication<Application>()
        AppUiStyle.setShowWebShopTab(app, enabled)
        _uiState.update { it.copy(showWebShopTab = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_shop_tab_on else R.string.vm_shop_tab_off)
        )
    }

    fun setShowPerLegAlarmButtons(enabled: Boolean) {
        val app = getApplication<Application>()
        AppUiStyle.setShowPerLegAlarmButtons(app, enabled)
        _uiState.update { it.copy(showPerLegAlarmButtons = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_per_leg_alarms_on else R.string.vm_per_leg_alarms_off)
        )
    }

    fun setShowStationNavigationButtons(enabled: Boolean) {
        val app = getApplication<Application>()
        AppUiStyle.setShowStationNavigationButtons(app, enabled)
        _uiState.update { it.copy(showStationNavigationButtons = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_station_nav_on else R.string.vm_station_nav_off)
        )
    }

    fun setShowAlightingConnections(enabled: Boolean) {
        val app = getApplication<Application>()
        AppUiStyle.setShowAlightingConnections(app, enabled)
        _uiState.update { it.copy(showAlightingConnections = enabled) }
        _snackbarEvents.tryEmit(
            app.getString(if (enabled) R.string.vm_alighting_connections_on else R.string.vm_alighting_connections_off)
        )
    }

    fun setNowBarDelay(context: Context, minutes: Int, segmentIndex: Int = -1) {
        val app = getApplication<Application>()
        val clamped = minutes.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
        ActiveTripService.clearPreAnnouncedDelayPrompt()
        ActiveTripService.setDelay(context, clamped, segmentIndex)
        _uiState.update { it.copy(preAnnouncedDelayPrompt = null) }
        if (segmentIndex < 0) {
            _uiState.update { it.copy(nowBarDelayMinutes = clamped) }
        }
        val trainPart = _uiState.value.nowBarDelayTrainLabel?.let { " ($it)" }.orEmpty()
        _snackbarEvents.tryEmit(
            if (clamped == 0) app.getString(R.string.vm_delay_reset, trainPart)
            else app.getString(R.string.vm_delay_set, trainPart, clamped)
        )
    }

    fun shiftNowBarDelay(context: Context, deltaMinutes: Int) {
        val app = getApplication<Application>()
        ActiveTripService.shiftDelay(context, deltaMinutes)
        val next = (_uiState.value.nowBarDelayMinutes + deltaMinutes)
            .coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
        _uiState.update { it.copy(nowBarDelayMinutes = next) }
        val trainPart = _uiState.value.nowBarDelayTrainLabel?.let { " ($it)" }.orEmpty()
        _snackbarEvents.tryEmit(
            if (next == 0) app.getString(R.string.vm_delay_reset, trainPart)
            else app.getString(R.string.vm_delay_adjusted, trainPart, next)
        )
    }

    fun resetNowBarDelay(context: Context) {
        ActiveTripService.resetDelay(context)
        _uiState.update { it.copy(nowBarDelayMinutes = 0) }
        _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_delay_nowbar_reset))
    }

    fun updateTicketSeatNote(ticketId: String, seatNote: String) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            ticketRepo.updateSeatNote(ticketId, seatNote)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(
                if (seatNote.isBlank()) app.getString(R.string.vm_seat_cleared)
                else app.getString(R.string.vm_seat_saved, seatNote.trim())
            )
        }
    }

    fun deleteTicket(ticket: StoredTicket) {
        viewModelScope.launch {
            ticketRepo.deleteTicket(ticket)
            refreshTicketsAndGroups()
        }
    }

    fun saveRailCard(card: StoredRailCard) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            railCardRepo.saveCard(card)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(app.getString(R.string.vm_card_saved, card.displayTitle(app)))
        }
    }

    fun deleteRailCard(cardId: String) {
        viewModelScope.launch {
            railCardRepo.deleteCard(cardId)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_card_deleted))
        }
    }

    suspend fun extractRailCardAztecFromUri(uri: Uri): ExtractedRailCardImport? =
        railCardRepo.extractAztecFromUri(uri)

    fun applyRailCardDiscountToDefaults(discount: ZsskDiscountPreference) {
        val app = getApplication<Application>()
        val currentPrefs = _uiState.value.zsskTicketPrefs
        val updatedAge = if (discount.studentOnly && !currentPrefs.ageCategory.isYouthOrChild) {
            ZsskAgeCategory.YOUTH_18_25
        } else {
            currentPrefs.ageCategory
        }
        updateZsskTicketPrefs(
            currentPrefs.copy(
                ageCategory = updatedAge,
                discountPreference = discount
            )
        )
        val tariffProfile = discount.toTariffDiscountProfile()
        setDiscountProfile(tariffProfile)
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            runSearch()
        }
        _snackbarEvents.tryEmit(
            app.getString(
                R.string.vm_discount_applied,
                app.getString(discount.labelRes),
                app.getString(tariffProfile.shortLabelRes)
            )
        )
    }

    fun addCommuterTrain(
        trainCode: String,
        fromStopName: String,
        toStopName: String,
        daysMask: Int = CommuterTrainHelper.WEEKDAYS_MASK,
        depTimeHint: String = "",
        reminderLeadMinutes: Int? = null
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val updated = withContext(Dispatchers.IO) {
                val items = commuterTrainStore.addOrUpdate(
                    trainCode = trainCode,
                    fromStopName = fromStopName,
                    toStopName = toStopName,
                    daysMask = daysMask,
                    depTimeHint = depTimeHint,
                    reminderLeadMinutes = reminderLeadMinutes,
                    overrideSchedule = true
                )
                TripAlarmReceiver.syncCommuterAlarms(app)
                items
            }
            _uiState.update { it.copy(commuterTrains = updated) }
            _snackbarEvents.tryEmit(app.getString(R.string.vm_commuter_added, trainCode))
        }
    }

    fun updateCommuterTrainSchedule(
        id: String,
        daysMask: Int,
        reminderLeadMinutes: Int?
    ) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val items = commuterTrainStore.updateSchedule(id, daysMask, reminderLeadMinutes)
                TripAlarmReceiver.syncCommuterAlarms(getApplication())
                items
            }
            _uiState.update { it.copy(commuterTrains = updated) }
        }
    }

    fun removeCommuterTrain(id: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val items = commuterTrainStore.remove(id)
                TripAlarmReceiver.syncCommuterAlarms(getApplication())
                items
            }
            _uiState.update { it.copy(commuterTrains = updated) }
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_commuter_removed))
        }
    }

    fun pinCommuterTrainToNowBar(context: Context, sub: CommuterTrainSubscription) {
        val g = graph
        if (g == null) {
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_gtfs_still_loading))
            return
        }
        val journey = CommuterTrainHelper.buildTodayJourney(sub, g, LocalDate.now())
        if (journey != null) {
            pinJourney(context, journey)
        } else {
            _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_commuter_not_found_today, sub.trainCode))
        }
    }

    fun loadEarlierConnections(forReturn: Boolean = false) {
        val state = _uiState.value
        val orig = if (forReturn) state.destination else state.origin
        val dest = if (forReturn) state.origin else state.destination
        val currentRes = if (forReturn) state.lastReturnSearchResult else state.lastSearchResult
        val first = currentRes?.journeys?.firstOrNull()
        if (orig == null || dest == null || first == null) return
        val filters = state.searchFilters

        viewModelScope.launch {
            val merged = withContext(Dispatchers.Default) {
                fun searchBack(offsetMinutes: Int): List<Journey> {
                    val (winDate, winSec) = shiftSearchDateTime(first.date, first.depSec, offsetMinutes)
                    val tt = timetableForDate(winDate) ?: return emptyList()
                    val oIdx = tt.graph.resolveStopIndex(orig) ?: return emptyList()
                    val dIdx = tt.graph.resolveStopIndex(dest) ?: return emptyList()
                    val vIdx = state.viaStop?.let { tt.graph.resolveStopIndex(it) }
                    if (state.viaStop != null && vIdx == null) return emptyList()
                    val res = tt.router.search(
                        originStopIndex = oIdx,
                        destStopIndex = dIdx,
                        date = winDate,
                        earliestDepSec = winSec,
                        maxResults = 16,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = vIdx,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
                    return res.journeys.filter { j ->
                        j.date.isBefore(first.date) || (j.date == first.date && j.depSec < first.depSec)
                    }
                }

                var earlier = searchBack(-240)
                if (earlier.isEmpty()) {
                    earlier = searchBack(-720)
                }
                if (earlier.isEmpty()) return@withContext null
                val slice = earlier.takeLast(4)
                val railGraph = RailTrackNetwork.getCached()
                if (railGraph != null) {
                    slice.forEach { ZsskTariffCalculator.estimateForJourney(it, state.discountProfile, railGraph) }
                }
                JourneyPaginationHelper.mergeAndSort(
                    existing = currentRes.journeys,
                    incoming = slice,
                    maxTotal = 24,
                    keepLatest = false
                )
            }
            if (merged == null || merged.size == currentRes.journeys.size) {
                _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_earlier_not_found))
                return@launch
            }
            val updatedRes = currentRes.copy(journeys = merged)
            _uiState.update { st ->
                if (forReturn) st.copy(lastReturnSearchResult = updatedRes)
                else st.copy(lastSearchResult = updatedRes)
            }
        }
    }

    fun loadLaterConnections(forReturn: Boolean = false) {
        val state = _uiState.value
        val orig = if (forReturn) state.destination else state.origin
        val dest = if (forReturn) state.origin else state.destination
        val currentRes = if (forReturn) state.lastReturnSearchResult else state.lastSearchResult
        if (orig == null || dest == null || currentRes == null) return
        val last = currentRes.journeys.lastOrNull()
        val filters = state.searchFilters

        viewModelScope.launch {
            val merged = withContext(Dispatchers.Default) {
                fun queryLater(winDate: LocalDate, winSec: Int): List<Journey> {
                    val tt = timetableForDate(winDate) ?: return emptyList()
                    val oIdx = tt.graph.resolveStopIndex(orig) ?: return emptyList()
                    val dIdx = tt.graph.resolveStopIndex(dest) ?: return emptyList()
                    val vIdx = state.viaStop?.let { tt.graph.resolveStopIndex(it) }
                    if (state.viaStop != null && vIdx == null) return emptyList()
                    return tt.router.search(
                        originStopIndex = oIdx,
                        destStopIndex = dIdx,
                        date = winDate,
                        earliestDepSec = winSec,
                        maxResults = 6,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = vIdx,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    ).journeys
                }

                val later = if (last != null) {
                    val (winDate, winSec) = shiftSearchDateTime(last.date, last.depSec, 1)
                    val sameDay = queryLater(winDate, winSec).filter { j ->
                        j.date.isAfter(last.date) || (j.date == last.date && j.depSec > last.depSec)
                    }
                    if (sameDay.isNotEmpty()) {
                        sameDay
                    } else {
                        val nextDate = winDate.plusDays(1)
                        queryLater(nextDate, 0).filter { j ->
                            j.date.isAfter(last.date) || (j.date == last.date && j.depSec > last.depSec)
                        }
                    }
                } else {
                    val baseDate = if (forReturn) state.returnDate else state.selectedDate
                    val baseSec = if (forReturn) state.returnDepartureSec else state.departureSec
                    val sameDay = queryLater(baseDate, baseSec).filter { it.depSec >= baseSec }
                    if (sameDay.isNotEmpty()) {
                        sameDay
                    } else {
                        queryLater(baseDate.plusDays(1), 0)
                    }
                }
                if (later.isEmpty()) return@withContext null
                val railGraph = RailTrackNetwork.getCached()
                if (railGraph != null) {
                    later.forEach { ZsskTariffCalculator.estimateForJourney(it, state.discountProfile, railGraph) }
                }
                JourneyPaginationHelper.mergeAndSort(
                    existing = currentRes.journeys,
                    incoming = later,
                    maxTotal = 24,
                    keepLatest = last != null
                )
            }
            if (merged == null || merged.size == currentRes.journeys.size) {
                _snackbarEvents.tryEmit(getApplication<Application>().getString(R.string.vm_later_not_found))
                return@launch
            }
            val updatedRes = currentRes.copy(
                journeys = merged,
                nextLaterDate = null,
                nextLaterDepSec = null
            )
            _uiState.update { st ->
                if (forReturn) st.copy(lastReturnSearchResult = updatedRes)
                else st.copy(lastSearchResult = updatedRes)
            }
        }
    }

    fun saveDisruptionSettings(settings: DisruptionSettings) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            withContext(Dispatchers.IO) { disruptionRepo.saveSettings(settings) }
            _uiState.update { it.copy(disruptionSettings = settings) }
            if (settings.activeSources().isEmpty()) {
                _uiState.update { it.copy(disruptions = emptyList()) }
                _snackbarEvents.tryEmit(app.getString(R.string.vm_disruptions_disabled))
            } else {
                val items = disruptionRepo.fetchLatest(graph = graph, force = true)
                _uiState.update { it.copy(disruptions = items) }
                val countStr = app.resources.getQuantityString(R.plurals.common_report_count, items.size, items.size)
                _snackbarEvents.tryEmit(app.getString(R.string.vm_disruptions_saved, countStr))
            }
        }
    }

    fun refreshDisruptions(force: Boolean = false) {
        viewModelScope.launch {
            val items = disruptionRepo.fetchLatest(graph = graph, force = force)
            _uiState.update { it.copy(disruptions = items) }
        }
    }

    private fun runSearch() {
        val state = _uiState.value
        val orig = state.origin ?: return
        val dest = state.destination ?: return
        val date = state.selectedDate
        val outTt = timetableForDate(date) ?: return
        val timeSec = state.departureSec
        val byArrival = state.searchByArrival
        val filters = state.searchFilters
        val wantReturn = state.returnTripEnabled
        val retDate = state.returnDate
        val retTimeSec = state.returnDepartureSec
        val retTt = if (wantReturn) timetableForDate(retDate) ?: outTt else null

        viewModelScope.launch {
            val (outboundRes, returnRes) = withContext(Dispatchers.Default) {
                fun probeNextDayFirst(
                    searchDate: LocalDate,
                    searchTimeSec: Int,
                    fromStop: Stop,
                    toStop: Stop
                ): Pair<LocalDate, Int>? {
                    val nextDate = searchDate.plusDays(1)
                    val nextTt = timetableForDate(nextDate) ?: return null
                    val nOrig = nextTt.graph.resolveStopIndex(fromStop) ?: return null
                    val nDest = nextTt.graph.resolveStopIndex(toStop) ?: return null
                    val nVia = state.viaStop?.let { nextTt.graph.resolveStopIndex(it) }
                    if (state.viaStop != null && nVia == null) return null
                    val probe = nextTt.router.search(
                        originStopIndex = nOrig,
                        destStopIndex = nDest,
                        date = nextDate,
                        earliestDepSec = 0,
                        maxResults = 1,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = nVia,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    ).journeys.firstOrNull() ?: return null
                    return if (JourneyPaginationHelper.isWithinNextDayRolloverWindow(
                            searchDate = searchDate,
                            searchTimeSec = searchTimeSec,
                            candidateDate = probe.date,
                            candidateDepSec = probe.depSec
                        )
                    ) {
                        probe.date to probe.depSec
                    } else null
                }

                val outOrigIdx = outTt.graph.resolveStopIndex(orig)
                val outDestIdx = outTt.graph.resolveStopIndex(dest)
                val outViaIdx = state.viaStop?.let { outTt.graph.resolveStopIndex(it) }
                var out = if (outOrigIdx == null || outDestIdx == null || (state.viaStop != null && outViaIdx == null)) {
                    SearchResult(emptyList(), 0.0, 0)
                } else if (byArrival) {
                    outTt.router.searchByArrival(
                        originStopIndex = outOrigIdx,
                        destStopIndex = outDestIdx,
                        date = date,
                        latestArrSec = timeSec,
                        maxResults = 8,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = outViaIdx,
                        minTransferSec = filters.effectiveMinTransferSec,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
                } else {
                    outTt.router.search(
                        originStopIndex = outOrigIdx,
                        destStopIndex = outDestIdx,
                        date = date,
                        earliestDepSec = timeSec,
                        maxResults = 10,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = outViaIdx,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
                }
                if (out.journeys.isEmpty() && !byArrival) {
                    probeNextDayFirst(date, timeSec, orig, dest)?.let { (nd, ns) ->
                        out = out.copy(nextLaterDate = nd, nextLaterDepSec = ns)
                    }
                }
                var ret = if (retTt != null) {
                    val retOrigIdx = retTt.graph.resolveStopIndex(dest)
                    val retDestIdx = retTt.graph.resolveStopIndex(orig)
                    val retViaIdx = state.viaStop?.let { retTt.graph.resolveStopIndex(it) }
                    if (retOrigIdx == null || retDestIdx == null || (state.viaStop != null && retViaIdx == null)) {
                        SearchResult(emptyList(), 0.0, 0)
                    } else {
                        retTt.router.search(
                            originStopIndex = retOrigIdx,
                            destStopIndex = retDestIdx,
                            date = retDate,
                            earliestDepSec = retTimeSec,
                            maxResults = 10,
                            minTransferSec = filters.effectiveMinTransferSec,
                            directOnly = filters.effectiveDirectOnly,
                            maxWalkMeters = filters.effectiveMaxWalkMeters,
                            exactStopsOnly = filters.exactStopsOnly,
                            viaStopIndex = retViaIdx,
                            maxTransfers = filters.effectiveMaxTransfers,
                            maxTransferSec = filters.effectiveMaxTransferSec,
                            wheelchairOnly = filters.wheelchairOnly,
                            allowedCategories = filters.allowedCategories
                        )
                    }
                } else null
                if (ret != null && ret.journeys.isEmpty()) {
                    probeNextDayFirst(retDate, retTimeSec, dest, orig)?.let { (nd, ns) ->
                        ret = ret.copy(nextLaterDate = nd, nextLaterDepSec = ns)
                    }
                }
                val railGraph = RailTrackNetwork.getCached()
                if (railGraph != null) {
                    out.journeys.forEach { ZsskTariffCalculator.estimateForJourney(it, state.discountProfile, railGraph) }
                    ret?.journeys?.forEach { ZsskTariffCalculator.estimateForJourney(it, state.discountProfile, railGraph) }
                }
                out to ret
            }
            _uiState.update {
                it.copy(
                    lastSearchResult = outboundRes,
                    lastReturnSearchResult = returnRes
                )
            }
        }
    }
}
