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
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.system.CmeliakBackupManager
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.MergeSuggestion
import sk.cmeliak.app.tickets.PendingTicketImport
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.RouteOverrideEngine
import sk.cmeliak.app.tickets.RouteOverrideStore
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
import sk.cmeliak.app.trip.DisruptionRepository
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.LiveNotificationPrefs
import sk.cmeliak.app.trip.LiveTripTimeline
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.webview.ZsskAccountStatus
import sk.cmeliak.app.webview.ZsskCredentialStore
import sk.cmeliak.app.webview.ZsskCredentials
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
    val isLoadingGtfs: Boolean = true,
    val isUpdatingGtfs: Boolean = false,
    val feedInfoText: String = "",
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
    val lastSearchResult: SearchResult? = null,
    val lastReturnSearchResult: SearchResult? = null,
    val tickets: List<StoredTicket> = emptyList(),
    val pendingImports: List<PendingTicketImport> = emptyList(),
    val tripGroups: List<ResolvedTripGroup> = emptyList(),
    val mergeSuggestion: MergeSuggestion? = null,
    val pinnedTripLabel: String? = null,
    val nowBarDelayMinutes: Int = 0,
    val nowBarDelayTrainLabel: String? = null,
    val canAdjustNowBarDelay: Boolean = false,
    val activeTripSnapshot: ActiveTripSnapshot? = null,
    val missedConnectionAlert: MissedConnectionAlert? = null,
    val pendingOverlapPrompt: PendingRouteEditRequest? = null,
    val autoPinNowBar: Boolean = false,
    val smartDelayGpsEnabled: Boolean = false,
    val smartDelayAllowInPowerSave: Boolean = false,
    val smartDelayExactAlarmsEnabled: Boolean = false,
    val smartDelayExactInPowerSave: Boolean = false,
    val smartDelayMinConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT,
    val smartDelayMinDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES,
    val lockscreenPublicNowBar: Boolean = false,
    val showCarrierLinkInNowBar: Boolean = true,
    val showHeaderZsskButton: Boolean = true,
    val zsskAccountStatus: ZsskAccountStatus = ZsskAccountStatus(),
    val webShopPrefillJourney: Journey? = null,
    val disruptionSettings: DisruptionSettings = DisruptionSettings(),
    val disruptions: List<TrainDisruption> = emptyList()
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val gtfsRepo = GtfsRepository(app)
    val ticketRepo = TicketRepository(app)
    private val credentialStore = ZsskCredentialStore(app)
    private val favoritesStore = FavoriteRoutesStore(app)
    private val disruptionRepo = DisruptionRepository(app)
    val routeOverrideStore = RouteOverrideStore(app)

    private var pendingAltSearch: Triple<String, String, Long>? = null
    private var rawQuickRoutes: List<Pair<Stop, Stop>> = emptyList()
    private var lastKnownCoords: Pair<Double, Double>? = null
    private var hasSyncedTicketsOnce = false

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

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            refreshTicketsAndGroups()
            if (_uiState.value.pendingImports.isNotEmpty()) {
                val recovered = ticketRepo.retryAllPendingImports()
                refreshTicketsAndGroups()
                if (recovered.isNotEmpty()) {
                    _snackbarEvents.tryEmit(
                        "Automaticky dočítané čakajúce lístky (${recovered.size})."
                    )
                }
            }
            val accountStatus = withContext(Dispatchers.IO) { credentialStore.loadStatus() }
            val loadedDisruptionSettings = withContext(Dispatchers.IO) { disruptionRepo.loadSettings() }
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
            val showHeaderZssk = AppUiStyle.isShowHeaderZsskButton(app)
            _uiState.update {
                it.copy(
                    zsskAccountStatus = accountStatus,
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
                    showHeaderZsskButton = showHeaderZssk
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
            refreshDisruptions(force = false)

            val loadedSet = gtfsRepo.ensureLoadedSet()
            timetableSet = loadedSet
            val g = loadedSet.forDate(LocalDate.now()).graph

            val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(g) }
            rawQuickRoutes = savedFavs
            lastKnownCoords = readLastKnownCoordsSilent(app)

            // Leave origin and destination empty by default on startup
            _uiState.update {
                it.copy(
                    isLoadingGtfs = false,
                    feedInfoText = loadedSet.formatFeedInfoText(updatedJustNow = false),
                    origin = null,
                    destination = null,
                    quickRoutes = displayedQuickRoutes()
                )
            }
            // Re-resolve trip groups now that GTFS is loaded so exact arrival->departure layovers are computed
            refreshTicketsAndGroups()
            refreshDisruptions(force = false)
            pendingAltSearch?.let { (origName, destName, depMs) ->
                pendingAltSearch = null
                prefillAlternativeConnection(origName, destName, depMs)
            }
        }
    }

    fun refreshTicketsOnResume() {
        viewModelScope.launch {
            refreshTicketsAndGroups()
        }
    }

    private suspend fun refreshTicketsAndGroups() {
        val loadedTickets = ticketRepo.listTickets()
        val pending = ticketRepo.listPendingImports()
        val rawGroups = ticketRepo.listTripGroups()
        val byId = loadedTickets.associateBy { it.id }
        val resolved = rawGroups.mapNotNull { grp ->
            val resolvedTickets = grp.ticketIds.mapNotNull { byId[it] }
                .sortedBy { it.departureEpochMillis }
            if (resolvedTickets.size < 2) return@mapNotNull null

            val layovers = (0 until resolvedTickets.lastIndex).map { idx ->
                val pairGraph = graphForTickets(listOf(resolvedTickets[idx], resolvedTickets[idx + 1]))
                computeTicketLayoverMinutes(resolvedTickets[idx], resolvedTickets[idx + 1], pairGraph)
            }
            ResolvedTripGroup(grp, resolvedTickets, layovers)
        }
        val groupedIds = resolved.flatMap { it.tickets.map { t -> t.id } }.toSet()
        val standalone = loadedTickets.filterNot { it.id in groupedIds }
        val suggestion = detectMergeSuggestion(standalone)

        val prev = _uiState.value
        val changed = !hasSyncedTicketsOnce ||
            loadedTickets != prev.tickets ||
            pending != prev.pendingImports ||
            resolved != prev.tripGroups ||
            suggestion != prev.mergeSuggestion
        hasSyncedTicketsOnce = true

        if (changed) {
            _uiState.update {
                it.copy(
                    tickets = loadedTickets,
                    pendingImports = pending,
                    tripGroups = resolved,
                    mergeSuggestion = suggestion
                )
            }
            AutoNowBarScheduler.scheduleNext(getApplication(), loadedTickets, resolved)
            CmeliakTicketWidget.refreshAll(getApplication())
        }
    }

    private fun detectMergeSuggestion(standalone: List<StoredTicket>): MergeSuggestion? {
        if (standalone.size < 2) return null
        val sorted = standalone
            .filter { it.origin.isNotBlank() && it.destination.isNotBlank() && it.departureEpochMillis > 0L }
            .sortedBy { it.departureEpochMillis }
        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            val diffMs = b.departureEpochMillis - a.departureEpochMillis
            if (diffMs !in 0L..(18L * 3600_000L)) continue
            val aDest = normalizeSk(a.destination)
            val bOrig = normalizeSk(b.origin)
            if (aDest == bOrig || aDest.startsWith(bOrig) || bOrig.startsWith(aDest)) {
                return MergeSuggestion(
                    ticketIds = listOf(a.id, b.id),
                    combinedRouteLabel = "${a.origin} → ${b.destination}",
                    hubName = a.destination
                )
            }
        }
        return null
    }

    private fun computeTicketLayoverMinutes(
        first: StoredTicket,
        second: StoredTicket,
        graph: GtfsGraph?
    ): Int? {
        if (graph != null) {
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
        _snackbarEvents.tryEmit("Predvolené možnosti vyhľadávania obnovené.")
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
        runSearch()
    }

    fun selectViaStop(stop: Stop?) {
        _uiState.update { it.copy(viaStop = stop) }
        runSearch()
    }

    fun selectDestination(stop: Stop) {
        _uiState.update { it.copy(destination = stop) }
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
            "Spiatočné: ${journey.destination.name} → ${journey.origin.name} od ${formatGtfsTime(wrappedSec)}"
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
            _snackbarEvents.tryEmit("Trasa ${o.name} ↔ ${d.name} už je v obľúbených.")
            return
        }
        val updated = listOf(o to d) + rawQuickRoutes
        rawQuickRoutes = updated
        _uiState.update { it.copy(quickRoutes = displayedQuickRoutes()) }
        viewModelScope.launch(Dispatchers.IO) {
            favoritesStore.save(updated)
            CmeliakTicketWidget.refreshAll(getApplication())
        }
        _snackbarEvents.tryEmit("Trasa ${o.name} → ${d.name} pridaná medzi obľúbené.")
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
        }
    }

    fun setWebShopPrefill(journey: Journey) {
        _uiState.update { it.copy(webShopPrefillJourney = journey) }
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
            _snackbarEvents.tryEmit("Poloha zatiaľ nie je k dispozícii – zapni GPS a skús znova.")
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
            _snackbarEvents.tryEmit("Najbližšia stanica: ${nearest.first.name} (${nearest.second} m)")
            runSearch()
        }
    }

    fun syncActiveTripNotificationState() {
        val app = getApplication<Application>()
        val nowMs = System.currentTimeMillis()
        val liveSnap = ActiveTripService.activeTripSnapshot.value
        if (liveSnap != null) {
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
                val restoredSnap = ActiveTripService.buildSnapshot(savedSpec, nowMs)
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
                        pinnedTripLabel = it.pinnedTripLabel ?: "Aktívna živá notifikácia",
                        canAdjustNowBarDelay = false
                    )
                }
            }
        } else {
            ActiveTripStateStore.clear(app)
            clearPinnedTripUiState()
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
        _snackbarEvents.tryEmit("Cesta pripnutá do živých notifikácií (Now Bar)")
    }

    fun pinTicket(context: Context, ticket: StoredTicket) {
        pinTickets(context, listOf(ticket))
    }

    fun pinTickets(context: Context, tickets: List<StoredTicket>) {
        if (tickets.isEmpty()) return
        ActiveTripService.startForParsedTickets(context, tickets, graphForTickets(tickets))
        val first = tickets.first()
        val last = tickets.last()
        val label = if (tickets.size == 1) {
            "${first.title} (${first.validFromDisplay})"
        } else {
            "${first.origin} → ${last.destination} (${tickets.size} lístky)"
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
            "Lístok „${first.title}“ pripnutý do Now Bar"
        } else {
            "Trasa „${first.origin} → ${last.destination}“ pripnutá do Now Bar"
        }
        _snackbarEvents.tryEmit(msg)
    }

    fun pinTripGroup(context: Context, resolved: ResolvedTripGroup) {
        ActiveTripService.startForTripGroup(context, resolved, graphForTickets(resolved.tickets))
        val firstDepMs = resolved.tickets.firstOrNull()?.departureEpochMillis ?: 0L
        val canAdjust = LiveTripTimeline.shouldShowDelayControls(firstDepMs, System.currentTimeMillis())
        val label = "${resolved.combinedTitle} (${resolved.tickets.size} lístky)"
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
        _snackbarEvents.tryEmit("Zlúčená trasa „${resolved.combinedTitle}“ pripnutá do Now Bar")
    }

    fun createTripGroup(ticketIds: List<String>) {
        viewModelScope.launch {
            val created = ticketRepo.createTripGroup(ticketIds)
            if (created != null) {
                refreshTicketsAndGroups()
                val mergedTickets = _uiState.value.tripGroups
                    .firstOrNull { it.group.id == created.id }
                    ?.tickets
                    .orEmpty()
                val ticketGraph = graphForTickets(mergedTickets)
                val overlap = RouteOverrideEngine.detectOverlap(mergedTickets, ticketGraph)
                if (overlap != null && mergedTickets.size >= 2) {
                    val baseModel = ItineraryBuilder.fromTickets(mergedTickets, ticketGraph)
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
                    _snackbarEvents.tryEmit("Lístky boli zlúčené do jednej trasy!")
                }
            }
        }
    }

    fun consumeOverlapPrompt() {
        _uiState.update { it.copy(pendingOverlapPrompt = null) }
    }

    fun buildItineraryForTickets(tickets: List<StoredTicket>): Pair<ItineraryModel, ItineraryModel> {
        val ticketGraph = graphForTickets(tickets)
        val base = ItineraryBuilder.fromTickets(tickets, ticketGraph)
        val key = RouteOverrideStore.routeKeyForTickets(tickets)
        val override = routeOverrideStore.load(key)
        val applied = RouteOverrideEngine.applyOverrides(base, override, ticketGraph)
        return base to applied
    }

    fun saveRouteOverride(override: TripRouteOverride) {
        routeOverrideStore.save(override)
        _snackbarEvents.tryEmit("Upravená trasa uložená (pôvodný lístok ostal nezmenený).")
    }

    fun clearRouteOverride(routeKey: String) {
        routeOverrideStore.clear(routeKey)
        _snackbarEvents.tryEmit("Obnovená pôvodná trasa podľa lístka.")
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
        val origStop = g.searchStops(originName, 1).firstOrNull()
        val destStop = g.searchStops(destName, 1).firstOrNull()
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
                "Hľadám iný prípoj: ${origStop.name} → ${destStop.name} od ${formatGtfsTime(zdt.toLocalTime().toSecondOfDay())}"
            )
        } else {
            _snackbarEvents.tryEmit("Vyber prosím stanice pre náhradný prípoj ($originName → $destName).")
        }
    }

    fun dissolveTripGroup(groupId: String) {
        viewModelScope.launch {
            ticketRepo.dissolveTripGroup(groupId)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit("Trasa rozdelená späť na samostatné lístky.")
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
                missedConnectionAlert = null
            )
        }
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
        _snackbarEvents.tryEmit("Vylepšená demo Now Bar notifikácia spustená – zamkni displej!")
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
            _snackbarEvents.tryEmit("Prihlasovacie údaje ZSSK boli šifrovane uložené.")
        }
    }

    fun clearZsskCredentials() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { credentialStore.clear() }
            _uiState.update { it.copy(zsskAccountStatus = ZsskAccountStatus()) }
            _snackbarEvents.tryEmit("Uložené prihlasovacie údaje ZSSK boli vymazané.")
        }
    }

    fun importTicketFromUri(uri: Uri) {
        importTicketsFromUris(listOf(uri))
    }

    fun importTicketsFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val allOutcomes = ArrayList<TicketImportOutcome>()
            var savedPending = false
            for (u in uris) {
                val res = ticketRepo.importFromUriDetailed(u, source = "Importovaný súbor")
                allOutcomes.addAll(res.outcomes)
                if (res.savedPendingFile != null) savedPending = true
            }
            refreshTicketsAndGroups()
            if (allOutcomes.isNotEmpty()) {
                _snackbarEvents.tryEmit(formatImportSummary(allOutcomes, fromShop = false))
            } else if (savedPending) {
                _snackbarEvents.tryEmit(
                    "Aztec kód sa zatiaľ nepodarilo prečítať. Súbor ostal v dočasnom úložisku na opätovné spracovanie."
                )
            } else {
                _snackbarEvents.tryEmit("V súbore sa nepodarilo nájsť platný ZSSK Aztec kód.")
            }
        }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            val res = CmeliakBackupManager.exportToUri(
                context = getApplication(),
                uri = uri,
                ticketRepo = ticketRepo,
                favoritesStore = favoritesStore
            )
            res.onSuccess { count ->
                _snackbarEvents.tryEmit("Záloha uložená ($count lístkov, obľúbené trasy a nastavenia).")
            }.onFailure { err ->
                _snackbarEvents.tryEmit("Export zálohy zlyhal: ${err.message ?: "neznáma chyba"}")
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = CmeliakBackupManager.importFromUri(
                context = getApplication(),
                uri = uri,
                ticketRepo = ticketRepo,
                favoritesStore = favoritesStore
            )
            res.onSuccess { summary ->
                refreshTicketsAndGroups()
                val g = graph
                val favs = if (g != null) withContext(Dispatchers.IO) { favoritesStore.load(g) } else rawQuickRoutes
                rawQuickRoutes = favs
                _uiState.update {
                    it.copy(
                        quickRoutes = displayedQuickRoutes(),
                        discountProfile = ZsskDiscountProfile.load(getApplication()),
                        autoPinNowBar = AutoNowBarScheduler.isEnabled(getApplication()),
                        smartDelayGpsEnabled = SmartDelayPrefs.isEnabled(getApplication()),
                        smartDelayAllowInPowerSave = SmartDelayPrefs.isAllowInPowerSave(getApplication()),
                        smartDelayExactAlarmsEnabled = SmartDelayPrefs.isExactAlarmsEnabled(getApplication()),
                        smartDelayExactInPowerSave = SmartDelayPrefs.isExactAlarmsInPowerSave(getApplication()),
                        smartDelayMinConfidencePercent = SmartDelayPrefs.getMinConfidencePercent(getApplication()),
                        smartDelayMinDelayMinutes = SmartDelayPrefs.getMinDelayMinutes(getApplication()),
                        lockscreenPublicNowBar = LiveNotificationPrefs.isLockscreenPublic(getApplication()),
                        showCarrierLinkInNowBar = LiveNotificationPrefs.isShowCarrierLink(getApplication()),
                        showHeaderZsskButton = AppUiStyle.isShowHeaderZsskButton(getApplication())
                    )
                }
                CmeliakTicketWidget.refreshAll(getApplication())
                _snackbarEvents.tryEmit(
                    "Obnovené: +${summary.ticketsAdded} lístkov, +${summary.tripGroupsAdded} trás, +${summary.favoriteRoutesAdded} obľúbených."
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit("Import zálohy zlyhal: ${err.message ?: "neplatný súbor"}")
            }
        }
    }

    suspend fun importDownloadedTicketBytes(bytes: ByteArray): Boolean {
        val res = ticketRepo.importBytesDetailed(
            bytes = bytes,
            source = "ZSSK e-shop",
            savePendingOnFailure = true
        )
        refreshTicketsAndGroups()
        return if (res.outcomes.isNotEmpty()) {
            _snackbarEvents.tryEmit(formatImportSummary(res.outcomes, fromShop = true))
            true
        } else if (res.savedPendingFile != null) {
            val pendingId = res.savedPendingFile.id
            _snackbarEvents.tryEmit(
                "Lístok sa zatiaľ nepodarilo prečítať. Súbor ostal v dočasnom úložisku na opätovné spracovanie."
            )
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
            _snackbarEvents.tryEmit("Stiahnutý súbor neobsahoval rozpoznateľný ZSSK Aztec kód.")
            false
        }
    }

    fun retryPendingImport(pendingId: String) {
        viewModelScope.launch {
            val res = ticketRepo.retryPendingImport(pendingId)
            refreshTicketsAndGroups()
            if (res.outcomes.isNotEmpty()) {
                _snackbarEvents.tryEmit(formatImportSummary(res.outcomes, fromShop = false))
            } else {
                _snackbarEvents.tryEmit("Lístok sa zatiaľ nepodarilo prečítať; môžeš ho otvoriť priamo alebo skúsiť neskôr.")
            }
        }
    }

    fun discardPendingImport(pendingId: String) {
        viewModelScope.launch {
            ticketRepo.discardPendingImport(pendingId)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit("Čakajúci súbor bol zahodený.")
        }
    }

    fun openPendingImportExternally(context: Context, pendingId: String) {
        val pair = ticketRepo.getPendingImportFile(pendingId)
        if (pair == null) {
            _snackbarEvents.tryEmit("Dočasný súbor už neexistuje.")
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
            context.startActivity(Intent.createChooser(viewIntent, "Otvoriť stiahnutý lístok"))
        }.onFailure {
            _snackbarEvents.tryEmit("Nepodarilo sa otvoriť súbor v externej aplikácii.")
        }
    }

    private fun formatImportSummary(outcomes: List<TicketImportOutcome>, fromShop: Boolean): String {
        if (outcomes.size == 1) {
            val outcome = outcomes.first()
            val t = outcome.ticket
            val tc = t.documentNumber.takeIf { it.isNotBlank() }?.let { "TČ $it" } ?: "„${t.title}“"
            return when (outcome.action) {
                TicketImportAction.ADDED -> if (fromShop) {
                    "Lístok „${t.title}“ automaticky naparsovaný z e-shopu."
                } else {
                    "Lístok „${t.title}“ naparsovaný a uložený offline."
                }
                TicketImportAction.AZTEC_REGENERATED ->
                    "Lístok $tc už v appke existuje: Aztec kód bol pregenerovaný."
                TicketImportAction.UPDATED_WITH_DIFFS ->
                    "Lístok $tc aktualizovaný (${outcome.changedFields.joinToString(", ")})."
                TicketImportAction.UNCHANGED_VERIFIED ->
                    "Lístok $tc už v appke existuje: bez rozdielov, Aztec kód overený."
            }
        }
        val addedCount = outcomes.count { it.action == TicketImportAction.ADDED }
        val updatedCount = outcomes.size - addedCount
        return when {
            addedCount > 0 && updatedCount > 0 ->
                "Pridané $addedCount nové lístky a pregenerované/overené $updatedCount existujúce."
            updatedCount > 0 ->
                "Pregenerovaných/overených $updatedCount existujúcich lístkov podľa TČ."
            fromShop ->
                "Automaticky naparsované ${outcomes.size} lístky z e-shopu."
            else ->
                "Načítané ${outcomes.size} lístky: ${outcomes.take(3).joinToString(", ") { it.ticket.title }}"
        }
    }

    fun updateGtfsFromZsr() {
        if (_uiState.value.isUpdatingGtfs) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingGtfs = true) }
            val result = gtfsRepo.updateFromZsrOfficial()
            result.onSuccess { res ->
                timetableSet = res.timetableSet
                val activeGraph = res.timetableSet.forDate(LocalDate.now()).graph
                val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(activeGraph) }
                rawQuickRoutes = savedFavs
                _uiState.update {
                    it.copy(
                        isUpdatingGtfs = false,
                        feedInfoText = res.timetableSet.formatFeedInfoText(updatedJustNow = true),
                        quickRoutes = displayedQuickRoutes()
                    )
                }
                refreshTicketsAndGroups()
                CmeliakTicketWidget.refreshAll(getApplication())
                runSearch()
                val snackbarMsg = if (res.stagedAsUpcoming) {
                    val upStart = formatGtfsYmdSk(res.downloadedGraph.feedStartDate)
                    val upEnd = formatGtfsYmdSk(res.downloadedGraph.feedEndDate)
                    "Nový grafikon (platný od $upStart do $upEnd) bol pripravený do pamäte; aktuálny ostáva zachovaný."
                } else {
                    "Grafikon ŽSR úspešne aktualizovaný (platný do ${formatGtfsYmdSk(res.downloadedGraph.feedEndDate)})."
                }
                _snackbarEvents.tryEmit(snackbarMsg)
            }.onFailure { err ->
                _uiState.update { it.copy(isUpdatingGtfs = false) }
                _snackbarEvents.tryEmit("Aktualizácia GVD zlyhala: ${err.message ?: "skontroluj pripojenie"}")
            }
        }
    }

    fun setAutoPinNowBar(enabled: Boolean) {
        AutoNowBarScheduler.setEnabled(getApplication(), enabled)
        _uiState.update { it.copy(autoPinNowBar = enabled) }
        if (enabled) {
            val st = _uiState.value
            AutoNowBarScheduler.scheduleNext(getApplication(), st.tickets, st.tripGroups)
            _snackbarEvents.tryEmit("Auto-pripnutie Now Bar (-15 min) zapnuté.")
        } else {
            _snackbarEvents.tryEmit("Auto-pripnutie Now Bar vypnuté.")
        }
    }

    fun setSmartDelayGpsEnabled(enabled: Boolean): Boolean {
        if (enabled && !SmartDelayPrefs.hasAllRequiredPermissions(getApplication())) {
            _uiState.update { it.copy(smartDelayGpsEnabled = false) }
            return false
        }
        SmartDelayPrefs.setEnabled(getApplication(), enabled)
        ActiveTripService.refreshGpsTracking(getApplication())
        _uiState.update { it.copy(smartDelayGpsEnabled = enabled) }
        _snackbarEvents.tryEmit(
            if (enabled) "GPS kontrola meškania na zastávkach zapnutá."
            else "GPS kontrola meškania vypnutá."
        )
        return true
    }

    fun setSmartDelayAllowInPowerSave(enabled: Boolean) {
        val app = getApplication<Application>()
        SmartDelayPrefs.setAllowInPowerSave(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayAllowInPowerSave = enabled) }
        _snackbarEvents.tryEmit(
            if (enabled) "GPS kontrola meškania pobeží aj počas šetriča batérie."
            else "GPS kontrola meškania sa počas šetriča batérie pozastaví."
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
            if (enabled) "Presné načasovanie GPS kontrol zapnuté."
            else "Presné načasovanie GPS kontrol vypnuté (použije sa štandardný režim)."
        )
        return true
    }

    fun setSmartDelayExactInPowerSave(enabled: Boolean) {
        val app = getApplication<Application>()
        SmartDelayPrefs.setExactAlarmsInPowerSave(app, enabled)
        ActiveTripService.refreshGpsTracking(app)
        _uiState.update { it.copy(smartDelayExactInPowerSave = enabled) }
        _snackbarEvents.tryEmit(
            if (enabled) "Presné načasovanie GPS kontrol povolené aj počas šetriča batérie."
            else "Presné načasovanie sa počas šetriča batérie nepoužije."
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

    fun setLockscreenPublicNowBar(enabled: Boolean) {
        LiveNotificationPrefs.setLockscreenPublic(getApplication(), enabled)
        _uiState.update { it.copy(lockscreenPublicNowBar = enabled) }
        ActiveTripService.refreshNotification(getApplication())
        _snackbarEvents.tryEmit(
            if (enabled) "Trasa v živej notifikácii je viditeľná aj na zamknutej obrazovke."
            else "Trasa na zamknutej obrazovke bude skrytá (súkromný režim)."
        )
    }

    fun setShowCarrierLinkInNowBar(enabled: Boolean) {
        LiveNotificationPrefs.setShowCarrierLink(getApplication(), enabled)
        _uiState.update { it.copy(showCarrierLinkInNowBar = enabled) }
        ActiveTripService.refreshNotification(getApplication())
        _snackbarEvents.tryEmit(
            if (enabled) "Odkaz na aplikáciu dopravcu v notifikácii je zapnutý."
            else "Odkaz na aplikáciu dopravcu v notifikácii bol skrytý."
        )
    }

    fun setShowHeaderZsskButton(enabled: Boolean) {
        AppUiStyle.setShowHeaderZsskButton(getApplication(), enabled)
        _uiState.update { it.copy(showHeaderZsskButton = enabled) }
        _snackbarEvents.tryEmit(
            if (enabled) "Tlačidlo ZSSK v hlavičke je zobrazené."
            else "Tlačidlo ZSSK v hlavičke bolo skryté."
        )
    }

    fun setNowBarDelay(context: Context, minutes: Int, segmentIndex: Int = -1) {
        val clamped = minutes.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
        ActiveTripService.setDelay(context, clamped, segmentIndex)
        if (segmentIndex < 0) {
            _uiState.update { it.copy(nowBarDelayMinutes = clamped) }
        }
        val trainPart = _uiState.value.nowBarDelayTrainLabel?.let { " ($it)" }.orEmpty()
        _snackbarEvents.tryEmit(
            if (clamped == 0) "Meškanie$trainPart vynulované."
            else "Meškanie$trainPart nastavené na +$clamped min."
        )
    }

    fun shiftNowBarDelay(context: Context, deltaMinutes: Int) {
        ActiveTripService.shiftDelay(context, deltaMinutes)
        val next = (_uiState.value.nowBarDelayMinutes + deltaMinutes)
            .coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
        _uiState.update { it.copy(nowBarDelayMinutes = next) }
        val trainPart = _uiState.value.nowBarDelayTrainLabel?.let { " ($it)" }.orEmpty()
        _snackbarEvents.tryEmit(
            if (next == 0) "Meškanie$trainPart vynulované."
            else "Meškanie$trainPart upravené na +$next min."
        )
    }

    fun resetNowBarDelay(context: Context) {
        ActiveTripService.resetDelay(context)
        _uiState.update { it.copy(nowBarDelayMinutes = 0) }
        _snackbarEvents.tryEmit("Meškanie v Now Bar vynulované.")
    }

    fun updateTicketSeatNote(ticketId: String, seatNote: String) {
        viewModelScope.launch {
            ticketRepo.updateSeatNote(ticketId, seatNote)
            refreshTicketsAndGroups()
            _snackbarEvents.tryEmit(
                if (seatNote.isBlank()) "Poznámka k miestu vymazaná." else "Uložené miesto: ${seatNote.trim()}"
            )
        }
    }

    fun deleteTicket(ticket: StoredTicket) {
        viewModelScope.launch {
            ticketRepo.deleteTicket(ticket)
            refreshTicketsAndGroups()
        }
    }

    fun saveDisruptionSettings(settings: DisruptionSettings) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { disruptionRepo.saveSettings(settings) }
            _uiState.update { it.copy(disruptionSettings = settings) }
            if (settings.activeSources().isEmpty()) {
                _uiState.update { it.copy(disruptions = emptyList()) }
                _snackbarEvents.tryEmit("Živé mimoriadnosti vypnuté.")
            } else {
                val items = disruptionRepo.fetchLatest(graph = graph, force = true)
                _uiState.update { it.copy(disruptions = items) }
                _snackbarEvents.tryEmit("Zdroje mimoriadností uložené (${items.size} hlásení).")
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
                val outOrigIdx = outTt.graph.resolveStopIndex(orig)
                val outDestIdx = outTt.graph.resolveStopIndex(dest)
                val outViaIdx = state.viaStop?.let { outTt.graph.resolveStopIndex(it) }
                val out = if (outOrigIdx == null || outDestIdx == null || (state.viaStop != null && outViaIdx == null)) {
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
                val ret = if (retTt != null) {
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
