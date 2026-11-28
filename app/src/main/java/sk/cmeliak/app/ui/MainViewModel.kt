package sk.cmeliak.app.ui

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.LocationManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.system.CmeliakTicketWidget
import sk.cmeliak.app.tickets.MergeSuggestion
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.tickets.TicketTripGroup
import sk.cmeliak.app.trip.ActiveTripService
import sk.cmeliak.app.webview.ZsskCredentialStore
import sk.cmeliak.app.webview.ZsskCredentials
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalTime

data class MainUiState(
    val isLoadingGtfs: Boolean = true,
    val isUpdatingGtfs: Boolean = false,
    val feedInfoText: String = "",
    val origin: Stop? = null,
    val destination: Stop? = null,
    val selectedDate: LocalDate = LocalDate.now(),
    val departureSec: Int = LocalTime.now().toSecondOfDay(),
    val directOnly: Boolean = false,
    val searchByArrival: Boolean = false,
    val maxWalkMeters: Int = 600,
    val exactStopsOnly: Boolean = false,
    val quickRoutes: List<Pair<Stop, Stop>> = emptyList(),
    val lastSearchResult: SearchResult? = null,
    val tickets: List<StoredTicket> = emptyList(),
    val tripGroups: List<ResolvedTripGroup> = emptyList(),
    val mergeSuggestion: MergeSuggestion? = null,
    val pinnedTripLabel: String? = null,
    val zsskCredentials: ZsskCredentials = ZsskCredentials(),
    val webShopPrefillJourney: Journey? = null
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val gtfsRepo = GtfsRepository(app)
    val ticketRepo = TicketRepository(app)
    private val credentialStore = ZsskCredentialStore(app)
    private val favoritesStore = FavoriteRoutesStore(app)

    private var graph: GtfsGraph? = null
    private var router: CsaRouter? = null

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            refreshTicketsAndGroups()
            val loadedCreds = withContext(Dispatchers.IO) { credentialStore.load() }
            _uiState.update { it.copy(zsskCredentials = loadedCreds) }

            val (g, r) = gtfsRepo.ensureLoaded()
            graph = g
            router = r

            val savedFavs = withContext(Dispatchers.IO) { favoritesStore.load(g) }

            // Leave origin and destination empty by default on startup
            _uiState.update {
                it.copy(
                    isLoadingGtfs = false,
                    feedInfoText = "GVD do ${g.feedEndDate} (${g.loadDurationMs} ms)",
                    origin = null,
                    destination = null,
                    quickRoutes = savedFavs
                )
            }
            // Re-resolve trip groups now that GTFS is loaded so exact arrival->departure layovers are computed
            refreshTicketsAndGroups()
        }
    }

    private suspend fun refreshTicketsAndGroups() {
        val loadedTickets = ticketRepo.listTickets()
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
                tripGroups = resolved,
                mergeSuggestion = suggestion
            )
        }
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

    fun toggleDirectOnly() {
        _uiState.update { it.copy(directOnly = !it.directOnly) }
        runSearch()
    }

    fun toggleSearchByArrival() {
        _uiState.update { it.copy(searchByArrival = !it.searchByArrival) }
        runSearch()
    }

    fun cycleMaxWalkMeters() {
        val steps = listOf(0, 300, 600, 1100)
        _uiState.update { st ->
            val nextIdx = (steps.indexOf(st.maxWalkMeters) + 1) % steps.size
            st.copy(maxWalkMeters = steps[nextIdx])
        }
        runSearch()
    }

    fun toggleExactStopsOnly() {
        _uiState.update { it.copy(exactStopsOnly = !it.exactStopsOnly) }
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

    fun selectDestination(stop: Stop) {
        _uiState.update { it.copy(destination = stop) }
        runSearch()
    }

    fun swapStops() {
        _uiState.update { it.copy(origin = it.destination, destination = it.origin) }
        runSearch()
    }

    fun addCurrentRouteToFavorites() {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return
        if (o.id == d.id) return
        if (state.quickRoutes.any { it.first.id == o.id && it.second.id == d.id }) return
        val updated = listOf(o to d) + state.quickRoutes
        _uiState.update { it.copy(quickRoutes = updated) }
        viewModelScope.launch(Dispatchers.IO) {
            favoritesStore.save(updated)
            CmeliakTicketWidget.refreshAll(getApplication())
        }
        _snackbarEvents.tryEmit("Trasa ${o.name} → ${d.name} pridaná medzi obľúbené.")
    }

    fun removeFavoriteRoute(pair: Pair<Stop, Stop>) {
        val updated = _uiState.value.quickRoutes.filterNot {
            it.first.id == pair.first.id && it.second.id == pair.second.id
        }
        _uiState.update { it.copy(quickRoutes = updated) }
        viewModelScope.launch(Dispatchers.IO) {
            favoritesStore.save(updated)
            CmeliakTicketWidget.refreshAll(getApplication())
        }
    }

    fun setWebShopPrefill(journey: Journey) {
        _uiState.update { it.copy(webShopPrefillJourney = journey) }
    }

    fun shiftDateDays(deltaDays: Long) {
        _uiState.update { it.copy(selectedDate = it.selectedDate.plusDays(deltaDays)) }
        runSearch()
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
    fun setOriginFromLastKnownLocation(context: Context) {
        val g = graph ?: return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val loc = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }

        if (loc == null) {
            _snackbarEvents.tryEmit("Poloha zatiaľ nie je k dispozícii – zapni GPS a skús znova.")
            return
        }
        val nearest = g.findNearestStops(loc.latitude, loc.longitude, limit = 1).firstOrNull()
        if (nearest != null) {
            _uiState.update { it.copy(origin = nearest.first) }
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
                _snackbarEvents.tryEmit("Lístky boli zlúčené do jednej trasy!")
            }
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
        _uiState.update { it.copy(pinnedTripLabel = null) }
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
        viewModelScope.launch {
            val saved = ticketRepo.importFromUri(uri)
            if (saved != null) {
                refreshTicketsAndGroups()
                _snackbarEvents.tryEmit("Lístok „${saved.title}“ naparsovaný a uložený offline!")
            } else {
                _snackbarEvents.tryEmit("V súbore sa nepodarilo nájsť platný ZSSK Aztec kód.")
            }
        }
    }

    suspend fun importDownloadedTicketBytes(bytes: ByteArray): Boolean {
        val savedList = ticketRepo.importBytesAutoDetect(bytes)
        return if (savedList.isNotEmpty()) {
            refreshTicketsAndGroups()
            val msg = if (savedList.size == 1) {
                "Lístok „${savedList.first().title}“ automaticky naparsovaný z e-shopu!"
            } else {
                "Automaticky naparsované ${savedList.size} lístky z e-shopu!"
            }
            _snackbarEvents.tryEmit(msg)
            true
        } else {
            _snackbarEvents.tryEmit("Stiahnutý súbor neobsahoval rozpoznateľný ZSSK Aztec kód.")
            false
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
                _uiState.update {
                    it.copy(
                        isUpdatingGtfs = false,
                        feedInfoText = "GVD do ${newGraph.feedEndDate} (aktualizované)",
                        quickRoutes = savedFavs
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

    fun deleteTicket(ticket: StoredTicket) {
        viewModelScope.launch {
            ticketRepo.deleteTicket(ticket)
            refreshTicketsAndGroups()
        }
    }

    private fun runSearch() {
        val r = router ?: return
        val state = _uiState.value
        val orig = state.origin ?: return
        val dest = state.destination ?: return
        val date = state.selectedDate
        val timeSec = state.departureSec
        val directOnly = state.directOnly
        val byArrival = state.searchByArrival
        val maxWalk = state.maxWalkMeters
        val exactOnly = state.exactStopsOnly

        viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                if (byArrival) {
                    r.searchByArrival(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = date,
                        latestArrSec = timeSec,
                        maxResults = 8,
                        directOnly = directOnly,
                        maxWalkMeters = maxWalk,
                        exactStopsOnly = exactOnly
                    )
                } else {
                    r.search(
                        originStopIndex = orig.index,
                        destStopIndex = dest.index,
                        date = date,
                        earliestDepSec = timeSec,
                        maxResults = 10,
                        directOnly = directOnly,
                        maxWalkMeters = maxWalk,
                        exactStopsOnly = exactOnly
                    )
                }
            }
            _uiState.update { it.copy(lastSearchResult = res) }
        }
    }
}
