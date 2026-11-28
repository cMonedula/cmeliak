package sk.cmeliak.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.CarrierLauncher
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    uiState: MainUiState,
    onSelectOrigin: (Stop) -> Unit,
    onSelectDestination: (Stop) -> Unit,
    onSwapStops: () -> Unit,
    onShiftDateDays: (Long) -> Unit,
    onResetNow: () -> Unit,
    onShiftTimeMinutes: (Int) -> Unit,
    onToggleDirectOnly: () -> Unit,
    onToggleSearchByArrival: () -> Unit,
    onCycleMaxWalkMeters: () -> Unit,
    onToggleExactStopsOnly: () -> Unit,
    onFindNearestStop: () -> Unit,
    onPinJourneyToNowBar: (Journey) -> Unit,
    onStopNowBar: () -> Unit,
    onBuyJourneyInWebShop: (Journey) -> Unit,
    onOpenJourneyItinerary: (Journey) -> Unit,
    onOpenDepartureItinerary: (StationDeparture) -> Unit,
    onAddCurrentToFavorites: () -> Unit,
    onRemoveFavorite: (Pair<Stop, Stop>) -> Unit,
    getStationDepartures: (Stop) -> List<StationDeparture>,
    searchStops: (String) -> List<Stop>
) {
    var pickingForOrigin by remember { mutableStateOf<Boolean?>(null) }
    var editingFavorites by remember { mutableStateOf(false) }
    var departureBoardStop by remember { mutableStateOf<Stop?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        if (uiState.isLoadingGtfs) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Štartujem diesel-elektrický motor Čmeliaka…")
                    Text(
                        "Načítavam offline GTFS grafikon",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Column
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Search Form Card
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                StopSelectorRow(
                                    label = "Odkiaľ",
                                    stopName = uiState.origin?.name ?: "Vybrať stanicu",
                                    isOrigin = true,
                                    onClick = { pickingForOrigin = true }
                                )
                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                StopSelectorRow(
                                    label = "Kam",
                                    stopName = uiState.destination?.name ?: "Vybrať stanicu",
                                    isOrigin = false,
                                    onClick = { pickingForOrigin = false }
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                FilledTonalIconButton(onClick = onSwapStops) {
                                    Icon(Icons.Default.SwapVert, contentDescription = "Vymeniť stanice")
                                }
                                IconButton(onClick = onFindNearestStop) {
                                    Icon(
                                        Icons.Default.MyLocation,
                                        contentDescription = "Najbližšia stanica GPS",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // Date & Time quick controls
                        val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d. M.", Locale.forLanguageTag("sk-SK")) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { onShiftDateDays(-1) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Predchádzajúci deň")
                                }
                                Text(
                                    text = uiState.selectedDate.format(dateFmt),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(onClick = { onShiftDateDays(1) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.ChevronRight, contentDescription = "Nasledujúci deň")
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AssistChip(
                                    onClick = { onShiftTimeMinutes(-60) },
                                    label = { Text("-1h") }
                                )
                                AssistChip(
                                    onClick = onResetNow,
                                    label = {
                                        Text(
                                            formatGtfsTime(uiState.departureSec),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                )
                                AssistChip(
                                    onClick = { onShiftTimeMinutes(60) },
                                    label = { Text("+1h") }
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        // Search mode filters + Offline Station Departure Board trigger
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                FilterChip(
                                    selected = uiState.searchByArrival,
                                    onClick = onToggleSearchByArrival,
                                    label = { Text(if (uiState.searchByArrival) "Príchod do" else "Odchod od") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = uiState.directOnly,
                                    onClick = onToggleDirectOnly,
                                    label = { Text("Len priame") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = uiState.exactStopsOnly,
                                    onClick = onToggleExactStopsOnly,
                                    label = { Text("Len z uvedených bodov") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = uiState.maxWalkMeters != 600,
                                    onClick = onCycleMaxWalkMeters,
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.DirectionsWalk,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            if (uiState.maxWalkMeters == 0) "Pešo: 0 m" else "Pešo max ${uiState.maxWalkMeters} m"
                                        )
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

            // Editable Favorite Routes
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(uiState.quickRoutes, key = { "${it.first.id}_${it.second.id}" }) { pair ->
                        val isCurrent = uiState.origin?.id == pair.first.id && uiState.destination?.id == pair.second.id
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
                                { Icon(Icons.Default.Close, contentDescription = "Odstrániť", modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                    }
                    item {
                        val alreadySaved = uiState.origin != null && uiState.destination != null &&
                            uiState.quickRoutes.any { it.first.id == uiState.origin.id && it.second.id == uiState.destination.id }
                        if (!alreadySaved && uiState.origin != null && uiState.destination != null) {
                            AssistChip(
                                onClick = onAddCurrentToFavorites,
                                leadingIcon = { Icon(Icons.Default.StarBorder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Uložiť trasu") }
                            )
                        }
                    }
                    item {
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

            // Active Now Bar banner if pinned
            if (uiState.pinnedTripLabel != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Pripnuté v Now Bar",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    uiState.pinnedTripLabel,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            TextButton(onClick = onStopNowBar) {
                                Text("Zrušiť")
                            }
                        }
                    }
                }
            }

            // Engineering telemetry badge
            uiState.lastSearchResult?.let { res ->
                item {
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
                        Text(
                            text = String.format(
                                Locale.forLanguageTag("sk-SK"),
                                "⚡ %.2f ms • %,d úsekov • offline",
                                res.searchTimeMs,
                                res.scannedConnections
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (res.journeys.isEmpty()) {
                    item {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(20.dp)) {
                                Text(
                                    "Pre zvolený čas a dátum sa nenašlo žiadne spojenie.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Skús posunúť čas na skoršiu hodinu (-1h) alebo skontroluj platnosť GVD (${uiState.feedInfoText}).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(res.journeys) { journey ->
                        JourneyCard(
                            journey = journey,
                            onPinToNowBar = { onPinJourneyToNowBar(journey) },
                            onOpenItinerary = { onOpenJourneyItinerary(journey) },
                            onBuyInWebShop = { onBuyJourneyInWebShop(journey) }
                        )
                    }
                }
            }
        }
    }

    if (pickingForOrigin != null) {
        val isOrigin = pickingForOrigin == true
        StopPickerSheet(
            title = if (isOrigin) "Odkiaľ cestuješ?" else "Kam cestuješ?",
            searchStops = searchStops,
            onSelect = { stop ->
                if (isOrigin) onSelectOrigin(stop) else onSelectDestination(stop)
                pickingForOrigin = null
            },
            onDismiss = { pickingForOrigin = null }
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
            onDismiss = { departureBoardStop = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationDepartureBoardSheet(
    stop: Stop,
    departures: List<StationDeparture>,
    onSelectDeparture: (StationDeparture) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                Icon(Icons.Default.DepartureBoard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column {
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
            }
            HorizontalDivider()
            if (departures.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Pre zvolený čas už zo stanice nejde žiadny ďalší vlak.")
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(departures) { dep ->
                        val bgColor = remember(dep.trip.route.colorHex) {
                            runCatching { Color(android.graphics.Color.parseColor("#${dep.trip.route.colorHex.removePrefix("#")}")) }
                                .getOrDefault(Color(0xFF1B4332))
                        }
                        val fgColor = remember(dep.trip.route.textColorHex) {
                            runCatching { Color(android.graphics.Color.parseColor("#${dep.trip.route.textColorHex.removePrefix("#")}")) }
                                .getOrDefault(Color.White)
                        }
                        ListItem(
                            leadingContent = {
                                Text(
                                    text = formatGtfsTime(dep.departureSec),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            },
                            headlineContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = bgColor,
                                        contentColor = fgColor
                                    ) {
                                        Text(
                                            text = dep.combinedTrainLabel ?: dep.trip.route.shortName.ifBlank { dep.trip.shortName },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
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
                            modifier = Modifier.clickable { onSelectDeparture(dep) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun StopSelectorRow(
    label: String,
    stopName: String,
    isOrigin: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isOrigin) Icons.Default.TripOrigin else Icons.Default.Place,
            contentDescription = null,
            tint = if (isOrigin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stopName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun JourneyCard(
    journey: Journey,
    onPinToNowBar: () -> Unit,
    onOpenItinerary: () -> Unit,
    onBuyInWebShop: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val durH = journey.durationMinutes / 60
    val durM = journey.durationMinutes % 60
    val durStr = if (durH > 0) "${durH}h ${durM}m" else "${durM} min"

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.padding(if (isOneUi) 16.dp else 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatGtfsTime(journey.depSec)} → ${formatGtfsTime(journey.arrSec)}",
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

            Spacer(Modifier.height(8.dp))

            // Train badges row
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                journey.legs.forEachIndexed { idx, leg ->
                    if (idx > 0) {
                        Text("›", color = MaterialTheme.colorScheme.outline)
                    }
                    when (leg) {
                        is JourneyLeg.TrainLeg -> TrainBadge(leg)
                        is JourneyLeg.WalkLeg -> {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.DirectionsWalk,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(" ${leg.distanceMeters}m", style = MaterialTheme.typography.labelSmall)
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
                                Text(
                                    text = "⏱ Čakanie na prestup: $waitMin min v stanici ${leg.fromStop.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                )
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
                                Text(
                                    text = "🚶 Peší presun ${leg.fromStop.name} → ${leg.toStop.name} (${leg.distanceMeters} m)",
                                    style = MaterialTheme.typography.bodySmall
                                )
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedIconButton(onClick = onPinToNowBar) {
                            Icon(
                                Icons.Default.NotificationsActive,
                                contentDescription = "Pripnúť do Now Bar",
                                modifier = Modifier.size(20.dp)
                            )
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

                    if (hasZssk && externalCarriers.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            externalCarriers.forEach { ext ->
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

    if (isOneUi) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable { expanded = !expanded },
            content = cardContent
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
    val bgColor = remember(leg.trip.route.colorHex) {
        runCatching { Color(android.graphics.Color.parseColor("#${leg.trip.route.colorHex.removePrefix("#")}")) }
            .getOrDefault(Color(0xFF1B4332))
    }
    val fgColor = remember(leg.trip.route.textColorHex) {
        runCatching { Color(android.graphics.Color.parseColor("#${leg.trip.route.textColorHex.removePrefix("#")}")) }
            .getOrDefault(Color.White)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor,
        contentColor = fgColor
    ) {
        Text(
            text = leg.trainLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopPickerSheet(
    title: String,
    searchStops: (String) -> List<Stop>,
    onSelect: (Stop) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val results = remember(query) { searchStops(query) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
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
                        modifier = Modifier.clickable { onSelect(stop) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
