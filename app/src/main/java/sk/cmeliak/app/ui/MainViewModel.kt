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
import sk.cmeliak.app.trip.AutoNowBarScheduler
import sk.cmeliak.app.trip.DisruptionRepository
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.LiveNotificationPrefs
import sk.cmeliak.app.trip.MissedConnectionAlert
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.webview.ZsskCredentialStore
import sk.cmeliak.app.webview.ZsskCredentials
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
    val returnDate: LocalDate = LocalDate.now(),
    val returnDepartureSec: Int = (LocalTime.now().toSecondOfDay() + 3 * 3600).coerceAtMost(23 * 3600 + 30 * 60),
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
    val missedConnectionAlert: MissedConnectionAlert? = null,
    val pendingOverlapPrompt: PendingRouteEditRequest? = null,
    val autoPinNowBar: Boolean = false,
    val smartDelayGpsEnabled: Boolean = false,
    val smartDelayMinConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT,
    val smartDelayMinDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES,
    val lockscreenPublicNowBar: Boolean = true,
    val zsskCredentials: ZsskCredentials = ZsskCredentials(),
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

    private var graph: GtfsGraph? = null
    private var router: CsaRouter? = null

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
            val loadedCreds = withContext(Dispatchers.IO) { credentialStore.load() }
            val loadedDisruptionSettings = withContext(Dispatchers.IO) { disruptionRepo.loadSettings() }
            val autoPin = AutoNowBarScheduler.isEnabled(app)
            val smartDelay = SmartDelayPrefs.isEnabled(app)
            val minConf = SmartDelayPrefs.getMinConfidencePercent(app)
            val minDelayMin = SmartDelayPrefs.getMinDelayMinutes(app)
            val discount = ZsskDiscountProfile.load(app)
            val lockPublic = LiveNotificationPrefs.isLockscreenPublic(app)
            _uiState.update {
                it.copy(
                    zsskCredentials = loadedCreds,
                    disruptionSettings = loadedDisruptionSettings,
                    autoPinNowBar = autoPin,
                    smartDelayGpsEnabled = smartDelay,
                    smartDelayMinConfidencePercent = minConf,
                    smartDelayMinDelayMinutes = minDelayMin,
                    discountProfile = discount,
                    lockscreenPublicNowBar = lockPublic
                )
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
            refreshDisruptions(force = false)

            val (g, r) = gtfsRepo.ensureLoaded()
            graph = g
            router = r

            val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(g) }
            rawQuickRoutes = savedFavs
            lastKnownCoords = readLastKnownCoordsSilent(app)

            // Leave origin and destination empty by default on startup
            _uiState.update {
                it.copy(
                    isLoadingGtfs = false,
                    feedInfoText = "GVD do ${g.feedEndDate} (${g.loadDurationMs} ms)",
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

    private suspend fun refreshTicketsAndGroups() {
        val loadedTickets = ticketRepo.listTickets()
        val pending = ticketRepo.listPendingImports()
        val rawGroups = ticketRepo.listTripGroups()
        val byId = loadedTickets.associateBy { it.id }
        val g = graph
        val resolved = rawGroups.mapNotNull { grp ->
            val resolvedTickets = grp.ticketIds.mapNotNull { byId[it] }
                .sortedBy { it.departureEpochMillis }
            if (resolvedTickets.size < 2) return@mapNotNull null

            val layovers = (0 until resolvedTickets.lastIndex).map { idx ->
                computeTicketLayoverMinutes(resolvedTickets[idx], resolvedTickets[idx + 1], g)
            }
            ResolvedTripGroup(grp, resolvedTickets, layovers)
        }
        val groupedIds = resolved.flatMap { it.tickets.map { t -> t.id } }.toSet()
        val standalone = loadedTickets.filterNot { it.id in groupedIds }
        val suggestion = detectMergeSuggestion(standalone)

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
        return graph?.searchStops(query, limit = 30) ?: emptyList()
    }

    fun getLoadedGraph(): GtfsGraph? = graph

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
                val baseDate = st.returnDate.takeIf { !it.isBefore(st.selectedDate) } ?: st.selectedDate
                val minReturnSec = if (baseDate == st.selectedDate) {
                    (st.departureSec + 2 * 3600).coerceAtMost(23 * 3600 + 30 * 60)
                } else st.returnDepartureSec
                st.copy(
                    returnTripEnabled = true,
                    returnDate = baseDate,
                    returnDepartureSec = if (baseDate == st.selectedDate && st.returnDepartureSec <= st.departureSec) {
                        minReturnSec
                    } else st.returnDepartureSec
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
        val r = router ?: return emptyList()
        val state = _uiState.value
        return r.getStationDepartures(
            stopIndex = stop.index,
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
            val next = (it.departureSec + deltaMinutes * 60).coerceIn(0, 23 * 3600 + 59 * 60)
            it.copy(departureSec = next)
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

    fun pinJourney(context: Context, journey: Journey) {
        ActiveTripService.startForJourney(context, journey)
        val label = "${journey.origin.name} → ${journey.destination.name} (${formatGtfsTime(journey.depSec)})"
        _uiState.update { it.copy(pinnedTripLabel = label) }
        _snackbarEvents.tryEmit("Cesta pripnutá do živých notifikácií (Now Bar)")
    }

    fun pinTicket(context: Context, ticket: StoredTicket) {
        ActiveTripService.startForParsedTickets(context, listOf(ticket), graph)
        _uiState.update { it.copy(pinnedTripLabel = "${ticket.title} (${ticket.validFromDisplay})") }
        _snackbarEvents.tryEmit("Lístok „${ticket.title}“ pripnutý do Now Bar")
    }

    fun pinTripGroup(context: Context, resolved: ResolvedTripGroup) {
        ActiveTripService.startForTripGroup(context, resolved, graph)
        _uiState.update { it.copy(pinnedTripLabel = "${resolved.combinedTitle} (${resolved.tickets.size} lístky)") }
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
                val overlap = RouteOverrideEngine.detectOverlap(mergedTickets, graph)
                if (overlap != null && mergedTickets.size >= 2) {
                    val baseModel = ItineraryBuilder.fromTickets(mergedTickets, graph)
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
        val base = ItineraryBuilder.fromTickets(tickets, graph)
        val key = RouteOverrideStore.routeKeyForTickets(tickets)
        val override = routeOverrideStore.load(key)
        val applied = RouteOverrideEngine.applyOverrides(base, override, graph)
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

    fun stopPinnedJourney(context: Context) {
        ActiveTripService.stop(context)
        _uiState.update { it.copy(pinnedTripLabel = null, nowBarDelayMinutes = 0) }
    }

    fun startDemoNowBar(context: Context) {
        val sampleIds = _uiState.value.tickets.take(1).map { it.id }
        ActiveTripService.startDemoNowBar(context, sampleIds)
        _uiState.update { it.copy(pinnedTripLabel = "Demo: R 916 → Os 7320 (farebné segmenty + Čmeliak tracker)") }
        _snackbarEvents.tryEmit("Vylepšená demo Now Bar notifikácia spustená – zamkni displej!")
    }

    fun saveZsskCredentials(email: String, password: String, autoLogin: Boolean) {
        viewModelScope.launch {
            val creds = ZsskCredentials(email = email.trim(), password = password, autoLogin = autoLogin)
            withContext(Dispatchers.IO) { credentialStore.save(creds) }
            _uiState.update { it.copy(zsskCredentials = creds) }
            _snackbarEvents.tryEmit("Prihlasovacie údaje ZSSK boli šifrovane uložené.")
        }
    }

    fun clearZsskCredentials() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { credentialStore.clear() }
            _uiState.update { it.copy(zsskCredentials = ZsskCredentials()) }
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
                        smartDelayMinConfidencePercent = SmartDelayPrefs.getMinConfidencePercent(getApplication()),
                        smartDelayMinDelayMinutes = SmartDelayPrefs.getMinDelayMinutes(getApplication()),
                        lockscreenPublicNowBar = LiveNotificationPrefs.isLockscreenPublic(getApplication())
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
            result.onSuccess { (newGraph, newRouter) ->
                graph = newGraph
                router = newRouter
                val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(newGraph) }
                rawQuickRoutes = savedFavs
                _uiState.update {
                    it.copy(
                        isUpdatingGtfs = false,
                        feedInfoText = "GVD do ${newGraph.feedEndDate} (aktualizované)",
                        quickRoutes = displayedQuickRoutes()
                    )
                }
                CmeliakTicketWidget.refreshAll(getApplication())
                runSearch()
                _snackbarEvents.tryEmit("Grafikon ŽSR úspešne aktualizovaný (platný do ${newGraph.feedEndDate})!")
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
            if (enabled) "GPS kontrola meškania na zastávkach zapnutá (mimo šetriča batérie)."
            else "GPS kontrola meškania vypnutá."
        )
        return true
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
        val effective = SmartDelayPrefs.isEnabled(getApplication())
        if (_uiState.value.smartDelayGpsEnabled != effective) {
            _uiState.update { it.copy(smartDelayGpsEnabled = effective) }
            ActiveTripService.refreshGpsTracking(getApplication())
        }
    }

    fun setLockscreenPublicNowBar(enabled: Boolean) {
        LiveNotificationPrefs.setLockscreenPublic(getApplication(), enabled)
        _uiState.update { it.copy(lockscreenPublicNowBar = enabled) }
        _snackbarEvents.tryEmit(
            if (enabled) "Trasa v živej notifikácii je viditeľná aj na zamknutej obrazovke."
            else "Trasa na zamknutej obrazovke bude skrytá (súkromný režim)."
        )
    }

    fun setNowBarDelay(context: Context, minutes: Int, segmentIndex: Int = -1) {
        val clamped = minutes.coerceIn(0, 240)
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
        val next = (_uiState.value.nowBarDelayMinutes + deltaMinutes).coerceIn(0, 240)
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
        val r = router ?: return
        val state = _uiState.value
        val orig = state.origin ?: return
        val dest = state.destination ?: return
        val viaIdx = state.viaStop?.index
        val date = state.selectedDate
        val timeSec = state.departureSec
        val byArrival = state.searchByArrival
        val filters = state.searchFilters
        val wantReturn = state.returnTripEnabled
        val retDate = state.returnDate
        val retTimeSec = state.returnDepartureSec

        viewModelScope.launch {
            val (outboundRes, returnRes) = withContext(Dispatchers.Default) {
                val out = if (byArrival) {
                    r.searchByArrival(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = date,
                        latestArrSec = timeSec,
                        maxResults = 8,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = viaIdx,
                        minTransferSec = filters.effectiveMinTransferSec,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
                } else {
                    r.search(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = date,
                        earliestDepSec = timeSec,
                        maxResults = 10,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = viaIdx,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
                }
                val ret = if (wantReturn) {
                    r.search(
                        originStopIndex = dest.index,
                        destStopIndex = orig.index,
                        date = retDate,
                        earliestDepSec = retTimeSec,
                        maxResults = 10,
                        minTransferSec = filters.effectiveMinTransferSec,
                        directOnly = filters.effectiveDirectOnly,
                        maxWalkMeters = filters.effectiveMaxWalkMeters,
                        exactStopsOnly = filters.exactStopsOnly,
                        viaStopIndex = viaIdx,
                        maxTransfers = filters.effectiveMaxTransfers,
                        maxTransferSec = filters.effectiveMaxTransferSec,
                        wheelchairOnly = filters.wheelchairOnly,
                        allowedCategories = filters.allowedCategories
                    )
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
