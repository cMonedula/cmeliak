package sk.cmeliak.app.tickets

import android.app.Activity
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import sk.cmeliak.app.trip.ActiveTripSnapshot
import sk.cmeliak.app.trip.DisruptionMatcher
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.trip.ZsskLauncher
import sk.cmeliak.app.ui.CompatPredictiveBackHandler
import sk.cmeliak.app.ui.badgeIcon
import sk.cmeliak.app.ui.isExpandedWidthScreen
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiBlurTier
import sk.cmeliak.app.ui.theme.OneUiCheckbox
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiColorTokens
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiGlassCapsuleButton
import sk.cmeliak.app.ui.theme.OneUiGlassIconButton
import sk.cmeliak.app.ui.theme.OneUiGlassTokens
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillBar
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillItem
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiProgressiveEdgeBlur
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.oneUiGlass
import sk.cmeliak.app.ui.theme.oneUiRecoilScale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@Composable
fun TicketVaultScreen(
    tickets: List<StoredTicket>,
    pendingImports: List<PendingTicketImport> = emptyList(),
    tripGroups: List<ResolvedTripGroup>,
    mergeSuggestion: MergeSuggestion?,
    disruptions: List<TrainDisruption> = emptyList(),
    activeTripSnapshot: ActiveTripSnapshot? = null,
    onImportTicketUri: (android.net.Uri) -> Unit,
    onRetryPendingImport: (String) -> Unit = {},
    onOpenPendingImport: (String) -> Unit = {},
    onDiscardPendingImport: (String) -> Unit = {},
    onDeleteTicket: (StoredTicket) -> Unit,
    onCreateTripGroup: (List<String>) -> Unit,
    onDissolveTripGroup: (String) -> Unit,
    onPinTicketToNowBar: (StoredTicket) -> Unit,
    onPinTripGroupToNowBar: (ResolvedTripGroup) -> Unit,
    onOpenItineraryForTickets: (List<StoredTicket>) -> Unit,
    onOpenCodeForTickets: (List<StoredTicket>) -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    showAddFab: Boolean = true,
    mergeMode: Boolean? = null,
    onMergeModeChange: ((Boolean) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState()
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    var localMergeMode by remember { mutableStateOf(false) }
    val activeMergeMode = mergeMode ?: localMergeMode
    val setMergeMode: (Boolean) -> Unit = { next ->
        if (onMergeModeChange != null) onMergeModeChange(next) else localMergeMode = next
    }
    var selectedForMerge by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showArchive by remember { mutableStateOf(false) }

    LaunchedEffect(activeMergeMode) {
        if (!activeMergeMode) selectedForMerge = emptySet()
    }

    BackHandler(enabled = activeMergeMode) {
        setMergeMode(false)
        selectedForMerge = emptySet()
    }

    val now = remember(tickets, tripGroups) { System.currentTimeMillis() }
    val groupedTicketIds = remember(tripGroups) {
        tripGroups.flatMap { it.tickets.map { t -> t.id } }.toSet()
    }
    val standaloneTickets = remember(tickets, groupedTicketIds) {
        tickets.filterNot { it.id in groupedTicketIds }
    }
    val activeGroups = remember(tripGroups, now) { tripGroups.filterNot { it.isExpired(now) } }
    val archivedGroups = remember(tripGroups, now) { tripGroups.filter { it.isExpired(now) } }
    val activeStandalone = remember(standaloneTickets, now) { standaloneTickets.filterNot { it.isExpired(now) } }
    val archivedStandalone = remember(standaloneTickets, now) { standaloneTickets.filter { it.isExpired(now) } }

    // Unified chronological ordering:
    // - Active trips: soonest upcoming first -> furthest future last
    // - Archived trips: most recent past first -> oldest last
    val activeEntries = remember(activeGroups, activeStandalone) {
        val entries = buildList<Pair<Long, Any>> {
            activeGroups.forEach { g ->
                val dep = g.tickets.minOfOrNull { t -> if (t.departureEpochMillis > 0L) t.departureEpochMillis else Long.MAX_VALUE }
                    ?: Long.MAX_VALUE
                add(dep to g)
            }
            activeStandalone.forEach { t ->
                val dep = if (t.departureEpochMillis > 0L) t.departureEpochMillis else Long.MAX_VALUE
                add(dep to t)
            }
        }
        entries.sortedBy { it.first }.map { it.second }
    }
    val archivedEntries = remember(archivedGroups, archivedStandalone) {
        val entries = buildList<Pair<Long, Any>> {
            archivedGroups.forEach { g ->
                val dep = g.tickets.maxOfOrNull { it.departureEpochMillis } ?: 0L
                add(dep to g)
            }
            archivedStandalone.forEach { t ->
                add(t.departureEpochMillis to t)
            }
        }
        entries.sortedByDescending { it.first }.map { it.second }
    }
    val totalArchived = archivedEntries.size

    val ticketPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportTicketUri(uri)
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            if (activeMergeMode) {
                Surface(
                    shape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = contentPadding.calculateTopPadding(), bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Vyber 2+ lístky (${selectedForMerge.size} vybrané)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Zlúčiť",
                                primary = true,
                                compact = true,
                                enabled = selectedForMerge.size >= 2,
                                onClick = {
                                    onCreateTripGroup(selectedForMerge.toList())
                                    setMergeMode(false)
                                    selectedForMerge = emptySet()
                                }
                            )
                        } else {
                            Button(
                                onClick = {
                                    onCreateTripGroup(selectedForMerge.toList())
                                    setMergeMode(false)
                                    selectedForMerge = emptySet()
                                },
                                enabled = selectedForMerge.size >= 2
                            ) {
                                Text("Zlúčiť")
                            }
                        }
                    }
                }
            }

        if (tickets.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(
                        top = if (activeMergeMode) 0.dp else contentPadding.calculateTopPadding(),
                        bottom = contentPadding.calculateBottomPadding()
                    )
            ) {
                if (!activeMergeMode && mergeSuggestion != null) {
                    Surface(
                        shape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Route,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Nadväzujúce lístky (${mergeSuggestion.combinedRouteLabel})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "Prestup v ${mergeSuggestion.hubName} – zlúčiť do jednej trasy?",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            if (isOneUi) {
                                OneUiPillButton(
                                    text = "Zlúčiť",
                                    primary = true,
                                    compact = true,
                                    onClick = { onCreateTripGroup(mergeSuggestion.ticketIds) }
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = { onCreateTripGroup(mergeSuggestion.ticketIds) }
                                ) {
                                    Text("Zlúčiť", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
                if (pendingImports.isNotEmpty() && !activeMergeMode) {
                    PendingImportsCard(
                        pendingImports = pendingImports,
                        onRetry = onRetryPendingImport,
                        onOpen = onOpenPendingImport,
                        onDiscard = onDiscardPendingImport
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    ) {
                        Icon(
                            Icons.Default.ConfirmationNumber,
                            contentDescription = null,
                            modifier = Modifier.size(52.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Žiadne naparsované lístky",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Pridaj ZSSK PDF alebo obrázok (PNG/screenshot) tlačidlom vyššie, alebo ich pošli cez Zdieľať → Čmeliak. Viac lístkov si potom môžeš zlúčiť do jednej trasy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(
                    top = if (activeMergeMode) 0.dp else contentPadding.calculateTopPadding(),
                    bottom = 120.dp + contentPadding.calculateBottomPadding()
                ),
                modifier = Modifier.weight(1f)
            ) {
                // Smart 1-tap auto-merge banner when two standalone tickets connect on the same day
                if (!activeMergeMode && mergeSuggestion != null) {
                    item(key = "vault_merge_suggestion") {
                        Surface(
                            shape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Route,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Nadväzujúce lístky (${mergeSuggestion.combinedRouteLabel})",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = "Prestup v ${mergeSuggestion.hubName} – zlúčiť do jednej trasy?",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (isOneUi) {
                                    OneUiPillButton(
                                        text = "Zlúčiť",
                                        primary = true,
                                        compact = true,
                                        onClick = { onCreateTripGroup(mergeSuggestion.ticketIds) }
                                    )
                                } else {
                                    FilledTonalButton(
                                        onClick = { onCreateTripGroup(mergeSuggestion.ticketIds) }
                                    ) {
                                        Text("Zlúčiť", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                if (pendingImports.isNotEmpty() && !activeMergeMode) {
                    item(key = "vault_pending_imports") {
                        PendingImportsCard(
                            pendingImports = pendingImports,
                            onRetry = onRetryPendingImport,
                            onOpen = onOpenPendingImport,
                            onDiscard = onDiscardPendingImport
                        )
                    }
                }
                if (activeMergeMode) {
                    val dayPalette = listOf(
                        Color(0xFF3E91FF), // Blue
                        Color(0xFF2ECC71), // Emerald
                        Color(0xFFFFB703), // Amber
                        Color(0xFFAB6BFF), // Purple
                        Color(0xFFFF6B6B), // Coral
                        Color(0xFF2EC4B6)  // Teal
                    )
                    val zone = ZoneId.of("Europe/Bratislava")
                    val dayHeaderFmt = DateTimeFormatter.ofPattern("EEEE dd.MM.yyyy", Locale.forLanguageTag("sk-SK"))

                    // Group all tickets by calendar day: upcoming days ascending first, then past days descending
                    val groupedByDay = tickets
                        .groupBy { t ->
                            if (t.departureEpochMillis > 0L) {
                                Instant.ofEpochMilli(t.departureEpochMillis).atZone(zone).toLocalDate()
                            } else null
                        }
                        .entries
                        .sortedWith(
                            compareBy<Map.Entry<java.time.LocalDate?, List<StoredTicket>>> { entry ->
                                val isPast = entry.value.all { it.isExpired(now) }
                                if (isPast) 1 else 0
                            }.thenBy { entry ->
                                val isPast = entry.value.all { it.isExpired(now) }
                                val ep = entry.value.minOfOrNull { it.departureEpochMillis } ?: Long.MAX_VALUE
                                if (isPast) -ep else ep
                            }
                        )

                    groupedByDay.forEachIndexed { dayIdx, (localDate, dayTickets) ->
                        val dayColor = dayPalette[dayIdx % dayPalette.size]
                        val isPastDay = dayTickets.all { it.isExpired(now) }
                        val dayLabel = localDate?.format(dayHeaderFmt)?.replaceFirstChar { it.uppercase() }
                            ?: "Neznámy dátum"
                        val sortedDayTickets = dayTickets.sortedBy {
                            if (it.departureEpochMillis > 0L) it.departureEpochMillis else Long.MAX_VALUE
                        }

                        item(key = "merge_day_hdr_${localDate ?: "unknown"}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (dayIdx == 0) 2.dp else 10.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(dayColor)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = dayLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = dayColor
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = dayColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = if (isPastDay) "${sortedDayTickets.size} • archív" else "${sortedDayTickets.size} lístk.",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dayColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        items(sortedDayTickets, key = { it.id }) { ticket ->
                            val isChecked = ticket.id in selectedForMerge
                            StandaloneTicketCard(
                                ticket = ticket,
                                mergeMode = true,
                                isChecked = isChecked,
                                onToggleCheck = { checked ->
                                    selectedForMerge = if (checked) selectedForMerge + ticket.id else selectedForMerge - ticket.id
                                },
                                onClick = { onOpenCodeForTickets(listOf(ticket)) },
                                onOpenItinerary = { onOpenItineraryForTickets(listOf(ticket)) },
                                isPinnedToNowBar = activeTripSnapshot?.matchesTickets(listOf(ticket.id)) == true,
                                onPinToNowBar = { onPinTicketToNowBar(ticket) },
                                onDelete = { onDeleteTicket(ticket) },
                                disruptions = disruptions,
                                dayAccentColor = dayColor
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = activeEntries,
                        key = { _, entry ->
                            when (entry) {
                                is ResolvedTripGroup -> "grp_${entry.group.id}"
                                is StoredTicket -> entry.id
                                else -> entry.hashCode()
                            }
                        }
                    ) { idx, entry ->
                        val isNextTrip = idx == 0
                        when (entry) {
                            is ResolvedTripGroup -> {
                                val firstDep = entry.tickets.minOfOrNull { it.departureEpochMillis } ?: 0L
                                val isInProgress = isNextTrip && firstDep in 1L..now
                                TripGroupCard(
                                    resolved = entry,
                                    isNextTrip = isNextTrip,
                                    isInProgress = isInProgress,
                                    isArchived = false,
                                    isPinnedToNowBar = activeTripSnapshot?.matchesTickets(entry.tickets.map { it.id }) == true,
                                    onClick = { onOpenItineraryForTickets(entry.tickets) },
                                    onOpenCode = { onOpenCodeForTickets(entry.tickets) },
                                    onPinToNowBar = { onPinTripGroupToNowBar(entry) },
                                    onDissolve = { onDissolveTripGroup(entry.group.id) }
                                )
                            }
                            is StoredTicket -> {
                                val isInProgress = isNextTrip && entry.departureEpochMillis in 1L..now
                                StandaloneTicketCard(
                                    ticket = entry,
                                    mergeMode = false,
                                    isChecked = false,
                                    onToggleCheck = {},
                                    onClick = { onOpenCodeForTickets(listOf(entry)) },
                                    onOpenItinerary = { onOpenItineraryForTickets(listOf(entry)) },
                                    isPinnedToNowBar = activeTripSnapshot?.matchesTickets(listOf(entry.id)) == true,
                                    onPinToNowBar = { onPinTicketToNowBar(entry) },
                                    onDelete = { onDeleteTicket(entry) },
                                    disruptions = disruptions,
                                    isNextTrip = isNextTrip,
                                    isInProgress = isInProgress,
                                    isArchived = false
                                )
                            }
                        }
                    }
                }

                if (!activeMergeMode && totalArchived > 0) {
                    item(key = "archive_header") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showArchive = !showArchive }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Archive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Archív / uplynuté ($totalArchived)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    if (showArchive) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (showArchive) {
                        items(
                            items = archivedEntries,
                            key = { entry ->
                                when (entry) {
                                    is ResolvedTripGroup -> "arch_grp_${entry.group.id}"
                                    is StoredTicket -> "arch_${entry.id}"
                                    else -> "arch_${entry.hashCode()}"
                                }
                            }
                        ) { entry ->
                            when (entry) {
                                is ResolvedTripGroup -> TripGroupCard(
                                    resolved = entry,
                                    isNextTrip = false,
                                    isInProgress = false,
                                    isArchived = true,
                                    isPinnedToNowBar = activeTripSnapshot?.matchesTickets(entry.tickets.map { it.id }) == true,
                                    onClick = { onOpenItineraryForTickets(entry.tickets) },
                                    onOpenCode = { onOpenCodeForTickets(entry.tickets) },
                                    onPinToNowBar = { onPinTripGroupToNowBar(entry) },
                                    onDissolve = { onDissolveTripGroup(entry.group.id) }
                                )
                                is StoredTicket -> StandaloneTicketCard(
                                    ticket = entry,
                                    mergeMode = false,
                                    isChecked = false,
                                    onToggleCheck = {},
                                    onClick = { onOpenCodeForTickets(listOf(entry)) },
                                    onOpenItinerary = { onOpenItineraryForTickets(listOf(entry)) },
                                    isPinnedToNowBar = activeTripSnapshot?.matchesTickets(listOf(entry.id)) == true,
                                    onPinToNowBar = { onPinTicketToNowBar(entry) },
                                    onDelete = { onDeleteTicket(entry) },
                                    isNextTrip = false,
                                    isInProgress = false,
                                    isArchived = true
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
        // Clean bottom-right floating action buttons (Material modes only; One UI 9 puts both in the bottom glass capsule)
        if (showAddFab) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        start = 16.dp,
                        top = 16.dp,
                        end = 16.dp,
                        bottom = 16.dp + contentPadding.calculateBottomPadding()
                    )
            ) {
                if (tickets.size >= 2) {
                    SmallFloatingActionButton(
                        onClick = {
                            setMergeMode(!activeMergeMode)
                            selectedForMerge = emptySet()
                        },
                        shape = if (isOneUi) CircleShape else FloatingActionButtonDefaults.smallShape,
                        containerColor = if (activeMergeMode) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Icon(
                            if (activeMergeMode) Icons.Default.Close else Icons.AutoMirrored.Filled.MergeType,
                            contentDescription = if (activeMergeMode) "Zrušiť zlučovanie" else "Zlúčiť lístky do trasy"
                        )
                    }
                }
                FloatingActionButton(
                    onClick = { ticketPicker.launch(arrayOf("application/pdf", "image/*")) }
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Pridať PDF alebo obrázok lístka")
                }
            }
        }
    }
}

@Composable
private fun StandaloneTicketCard(
    ticket: StoredTicket,
    mergeMode: Boolean,
    isChecked: Boolean,
    onToggleCheck: (Boolean) -> Unit,
    onClick: () -> Unit,
    onOpenItinerary: () -> Unit,
    onPinToNowBar: () -> Unit,
    onDelete: () -> Unit,
    disruptions: List<TrainDisruption> = emptyList(),
    dayAccentColor: Color? = null,
    isNextTrip: Boolean = false,
    isInProgress: Boolean = false,
    isArchived: Boolean = false,
    isPinnedToNowBar: Boolean = false
) {
    val matchedDisruptions = remember(ticket, disruptions) {
        DisruptionMatcher.matchForTicket(ticket, disruptions)
    }
    val cardBg = when {
        mergeMode && isChecked -> (dayAccentColor ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.22f)
        isNextTrip -> MaterialTheme.colorScheme.primaryContainer
        isArchived -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val fgMain = when {
        isNextTrip -> MaterialTheme.colorScheme.onPrimaryContainer
        isArchived -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val fgSub = when {
        isNextTrip -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isArchived) 0.72f else 1f)
    }
    val iconTint = if (isNextTrip) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary

    val a11yTicketText = buildString {
        if (isNextTrip) append(if (isInProgress) "Práve prebiehajúca cesta. " else "Najbližšia cesta. ")
        if (isArchived) append("Archivovaný lístok. ")
        append("Lístok ${ticket.title.replace("→", "do")}. ")
        if (ticket.validFromDisplay.isNotBlank()) append("Platnosť ${ticket.validFromDisplay}. ")
        if (ticket.trainsSummary.isNotBlank()) append("Vlaky ${ticket.trainsSummary}. ")
        if (ticket.seatNote.isNotBlank()) append("Miesto ${ticket.seatNote}. ")
        if (matchedDisruptions.isNotEmpty()) append("Pozor, mimoriadnosť na trati.")
    }

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val cardInteraction = remember { MutableInteractionSource() }
    val cardShape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium
    val cardModifier = Modifier
        .fillMaxWidth()
        .then(if (isOneUi) Modifier.oneUiRecoilScale(cardInteraction, OneUiRecoilPreset.CARD) else Modifier)
        .clip(cardShape)
        .clickable(
            interactionSource = cardInteraction,
            indication = LocalIndication.current
        ) {
            if (mergeMode) onToggleCheck(!isChecked) else onClick()
        }

    val cardInner: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            if (dayAccentColor != null) {
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .fillMaxHeight()
                        .background(dayAccentColor)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(16.dp)
            ) {
                if (isNextTrip && !mergeMode) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = if (isInProgress) "Práve prebieha" else "Najbližšia cesta",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (mergeMode) {
                    if (isOneUi) {
                        OneUiCheckbox(
                            checked = isChecked,
                            onCheckedChange = null
                        )
                        Spacer(Modifier.width(12.dp))
                    } else {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = onToggleCheck
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            contentDescription = a11yTicketText
                        }
                ) {
                    Text(
                        text = ticket.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fgMain
                    )
                    val meta = listOfNotNull(
                        ticket.validFromDisplay.takeIf { it.isNotBlank() },
                        ticket.trainsSummary.takeIf { it.isNotBlank() },
                        ticket.travelClass.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isNextTrip) fgMain else if (isArchived) fgSub else MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (!mergeMode) {
                    IconButton(onClick = onOpenItinerary) {
                        Icon(
                            Icons.Default.Map,
                            contentDescription = "Prehľad a rozpis cesty",
                            tint = iconTint
                        )
                    }
                    if (isPinnedToNowBar) {
                        FilledIconButton(
                            onClick = onPinToNowBar,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = if (isNextTrip) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                                contentColor = if (isNextTrip) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .size(38.dp)
                                .semantics { selected = true }
                        ) {
                            Icon(
                                Icons.Default.NotificationsActive,
                                contentDescription = "Živá notifikácia aktívna – ťuknutím zrušíš",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onPinToNowBar,
                            modifier = Modifier.semantics { selected = false }
                        ) {
                            Icon(
                                Icons.Outlined.Notifications,
                                contentDescription = "Pripnúť do Now Bar",
                                tint = iconTint.copy(alpha = 0.78f)
                            )
                        }
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Odstrániť",
                            tint = if (isNextTrip) fgMain.copy(alpha = 0.8f) else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (matchedDisruptions.isNotEmpty()) {
                val alert = matchedDisruptions.first()
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = alert.severity.badgeIcon(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = alert.shortBadge(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = alert.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 2
                        )
                    }
                }
            }
            if (ticket.seatNote.isNotBlank() || ticket.priceDisplay.isNotBlank() || ticket.documentNumber.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                val restMeta = listOfNotNull(
                    ticket.priceDisplay.takeIf { it.isNotBlank() },
                    ticket.documentNumber.takeIf { it.isNotBlank() }?.let { "TČ $it" }
                ).joinToString("  •  ")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (ticket.seatNote.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Default.EventSeat,
                            contentDescription = null,
                            tint = fgSub,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = ticket.seatNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = fgSub
                        )
                    }
                    if (restMeta.isNotBlank()) {
                        Text(
                            text = if (ticket.seatNote.isNotBlank()) "•  $restMeta" else restMeta,
                            style = MaterialTheme.typography.labelSmall,
                            color = fgSub
                        )
                    }
                }
            }
            }
        }
    }

    if (isOneUi) {
        Surface(
            color = cardBg,
            shape = cardShape,
            modifier = cardModifier,
            content = cardInner
        )
    } else {
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(containerColor = cardBg),
            shape = cardShape,
            modifier = cardModifier
        ) {
            cardInner()
        }
    }
}

@Composable
private fun PendingImportsCard(
    pendingImports: List<PendingTicketImport>,
    onRetry: (String) -> Unit,
    onOpen: (String) -> Unit,
    onDiscard: (String) -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Čakajúce stiahnuté súbory (${pendingImports.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Text(
                text = "Appka tieto súbory nezahodila; pri ďalšom štarte ich skúsi prečítať znova, alebo ich môžeš otvoriť ručne.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
            )
            pendingImports.forEach { item ->
                val sizeKb = ((item.sizeBytes + 512L) / 1024L).coerceAtLeast(1L)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.fileName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${item.source} • ${sizeKb} KB • pokusov: ${item.retryCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onDiscard(item.id) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Zahodiť súbor",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isOneUi) {
                                OneUiPillButton(
                                    text = "Skúsiť znova",
                                    icon = Icons.Default.Refresh,
                                    primary = true,
                                    compact = true,
                                    onClick = { onRetry(item.id) }
                                )
                                OneUiPillButton(
                                    text = "Otvoriť",
                                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                                    outlined = true,
                                    compact = true,
                                    onClick = { onOpen(item.id) }
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = { onRetry(item.id) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Skúsiť znova")
                                }
                                OutlinedButton(
                                    onClick = { onOpen(item.id) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Otvoriť")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripGroupCard(
    resolved: ResolvedTripGroup,
    isNextTrip: Boolean = false,
    isInProgress: Boolean = false,
    isArchived: Boolean = false,
    isPinnedToNowBar: Boolean = false,
    onClick: () -> Unit,
    onOpenCode: () -> Unit,
    onPinToNowBar: () -> Unit,
    onDissolve: () -> Unit
) {
    val containerColor = when {
        isNextTrip -> MaterialTheme.colorScheme.primaryContainer
        isArchived -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val fgMain = when {
        isNextTrip -> MaterialTheme.colorScheme.onPrimaryContainer
        isArchived -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val fgSub = when {
        isNextTrip -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isArchived) 0.72f else 1f)
    }
    val iconTint = if (isNextTrip) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary

    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val groupInteraction = remember { MutableInteractionSource() }
    val groupShape = if (isOneUi) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium
    val groupModifier = Modifier
        .fillMaxWidth()
        .then(if (isOneUi) Modifier.oneUiRecoilScale(groupInteraction, OneUiRecoilPreset.CARD) else Modifier)
        .clip(groupShape)
        .clickable(
            interactionSource = groupInteraction,
            indication = LocalIndication.current,
            onClick = onClick
        )
    val groupInner: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(16.dp)) {
            if (isNextTrip) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    Text(
                        text = if (isInProgress) "Práve prebieha" else "Najbližšia cesta",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Route,
                    contentDescription = null,
                    tint = iconTint
                )
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            val prefix = when {
                                isNextTrip && isInProgress -> "Práve prebiehajúca zlúčená trasa. "
                                isNextTrip -> "Najbližšia zlúčená trasa. "
                                isArchived -> "Archivovaná trasa. "
                                else -> "Zlúčená trasa. "
                            }
                            contentDescription = "$prefix${resolved.combinedTitle.replace("→", "do")}, ${resolved.tickets.size} lístky, ${resolved.viaHubsSummary}, ${resolved.firstDepartureDisplay}"
                        }
                ) {
                    Text(
                        text = resolved.combinedTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = fgMain
                    )
                    val subtitle = listOfNotNull(
                        "${resolved.tickets.size} lístky",
                        resolved.viaHubsSummary.takeIf { it.isNotBlank() },
                        resolved.firstDepartureDisplay.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = fgSub
                    )
                }
                IconButton(onClick = onOpenCode) {
                    Icon(
                        Icons.Default.ConfirmationNumber,
                        contentDescription = "Zobraziť Aztec kódy",
                        tint = iconTint
                    )
                }
                if (isPinnedToNowBar) {
                    FilledIconButton(
                        onClick = onPinToNowBar,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isNextTrip) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                            contentColor = if (isNextTrip) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .size(38.dp)
                            .semantics { selected = true }
                    ) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = "Živá notifikácia aktívna – ťuknutím zrušíš",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onPinToNowBar,
                        modifier = Modifier.semantics { selected = false }
                    ) {
                        Icon(
                            Icons.Outlined.Notifications,
                            contentDescription = "Pripnúť trasu do Now Bar",
                            tint = iconTint.copy(alpha = 0.78f)
                        )
                    }
                }
                IconButton(onClick = onDissolve) {
                    Icon(
                        Icons.Default.LinkOff,
                        contentDescription = "Rozdeliť trasu späť na samostatné lístky",
                        tint = fgSub
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = fgMain.copy(alpha = 0.14f))
            Spacer(Modifier.height(8.dp))

            resolved.tickets.forEachIndexed { idx, t ->
                val timePart = t.validFromDisplay.substringAfter(' ', t.validFromDisplay)
                Text(
                    text = "${idx + 1}. ${t.title}  •  $timePart (${t.trainsSummary.ifBlank { t.travelClass }})",
                    style = MaterialTheme.typography.bodySmall,
                    color = fgMain
                )
                if (idx < resolved.tickets.lastIndex) {
                    val next = resolved.tickets[idx + 1]
                    val layoverMin = resolved.layoverMinutesBetweenTickets.getOrNull(idx)
                    val hub = t.destination.ifBlank { next.origin }
                    val layoverText = if (layoverMin != null) {
                        val h = layoverMin / 60
                        val m = layoverMin % 60
                        val dur = if (h > 0) "${h}h ${m}m" else "${m} min"
                        "   ↓ prestoj v $hub: $dur"
                    } else {
                        "   ↓ prestup v $hub"
                    }
                    Text(
                        text = layoverText,
                        style = MaterialTheme.typography.labelSmall,
                        color = fgSub,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }

    if (isOneUi) {
        Surface(
            color = containerColor,
            shape = groupShape,
            modifier = groupModifier,
            content = groupInner
        )
    } else {
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
            shape = groupShape,
            modifier = groupModifier
        ) {
            groupInner()
        }
    }
}

@Composable
fun FullscreenVectorTicketDialog(
    tickets: List<StoredTicket>,
    headerTitle: String,
    isPinnedToNowBar: Boolean = false,
    onPinCurrentToNowBar: () -> Unit,
    onOpenRouteItinerary: (() -> Unit)? = null,
    onUpdateSeatNote: (String, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val haptic = LocalHapticFeedback.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isWide = isExpandedWidthScreen()
    var activeIndex by remember(tickets) { mutableIntStateOf(0) }
    val ticket = tickets.getOrElse(activeIndex) { tickets.first() }
    var editingSeat by remember(ticket.id) { mutableStateOf(false) }
    val initialSeatParts = remember(ticket.id, ticket.seatNote) { SeatNoteFormatter.parse(ticket.seatNote) }
    var wagonDraft by remember(ticket.id, ticket.seatNote) { mutableStateOf(initialSeatParts.first) }
    var seatNumberDraft by remember(ticket.id, ticket.seatNote) { mutableStateOf(initialSeatParts.second) }
    val bits = remember(ticket.id, ticket.matrixBitsBase64) { ticket.decodeMatrix() }
    var scale by remember(ticket.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(ticket.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(ticket.id) { mutableFloatStateOf(0f) }
    var isPureFullscreen by remember(ticket.id) { mutableStateOf(false) }

    // Android 14+ Predictive Back peek state (with classic BackHandler fallback on API 29-33)
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backFromLeft by remember { mutableStateOf(true) }

    // Prevent Xiaomi HyperOS / MIUI Force Dark Mode from inverting the white Aztec quiet zone!
    DisposableEffect(hostView) {
        val prevForceDark = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hostView.isForceDarkAllowed
        } else true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hostView.isForceDarkAllowed = false
        }
        val window = (context as? Activity)?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        if (window != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.decorView.isForceDarkAllowed = false
            }
            val lp = window.attributes
            lp.screenBrightness = 1.0f
            window.attributes = lp
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                hostView.isForceDarkAllowed = prevForceDark
            }
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = prevBrightness
                window.attributes = lp
            }
        }
    }

    CompatPredictiveBackHandler(
        onSimpleBack = {
            if (isPureFullscreen) isPureFullscreen = false else onDismiss()
        },
        onPredictiveBack = { progressFlow ->
            try {
                progressFlow.collect { event ->
                    backProgress = event.progress
                    backFromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                }
                backProgress = 0f
                if (isPureFullscreen) {
                    isPureFullscreen = false
                } else {
                    onDismiss()
                }
            } catch (_: CancellationException) {
                backProgress = 0f
            }
        }
    )

    // Fullscreen overlay inside edge-to-edge root with live Predictive Back peek transform
    val peekScale = 1f - backProgress * 0.10f
    val peekCorner = (backProgress * 28f).dp
    val peekShiftPx = (if (backFromLeft) 1f else -1f) * backProgress * 48f
    val ticketHazeState = remember { HazeState() }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillTint = OneUiColorTokens.floatingChrome(isDark)

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (!isPureFullscreen && backProgress > 0f) {
                        scaleX = peekScale
                        scaleY = peekScale
                        translationX = peekShiftPx
                        shadowElevation = 18f
                    }
                }
                .clip(if (!isPureFullscreen && backProgress > 0f) RoundedCornerShape(peekCorner) else RoundedCornerShape(0.dp)),
            color = if (isOneUi) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface
        ) {
            val aztecCard: @Composable (Modifier) -> Unit = { cardModifier ->
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(if (isOneUi) 26.dp else 16.dp),
                    shadowElevation = if (isOneUi) 0.dp else 2.dp,
                    modifier = cardModifier
                        .clip(RoundedCornerShape(if (isOneUi) 26.dp else 16.dp))
                        .semantics {
                            contentDescription = "Aztec kód lístka ${ticket.title}. Ťuknutím zobrazíš na celú obrazovku."
                        }
                        .pointerInput(ticket.id) {
                            detectTapGestures(onTap = { isPureFullscreen = true })
                        }
                        .pointerInput(ticket.id) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val next = (scale * zoom).coerceIn(1f, 4f)
                                scale = next
                                if (next > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        VectorAztecCanvas(
                            matrixSize = ticket.matrixSize,
                            bits = bits,
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .aspectRatio(1f)
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY
                                )
                        )
                    }
                }
            }

            val detailsBody: @Composable ColumnScope.() -> Unit = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = ticket.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    if (isOneUi) {
                        OneUiChipPill(
                            selected = editingSeat || ticket.seatNote.isNotBlank(),
                            leadingIcon = Icons.Default.EventSeat,
                            label = ticket.seatNote.ifBlank { "Miesto" },
                            onClick = {
                                val parsed = SeatNoteFormatter.parse(ticket.seatNote)
                                wagonDraft = parsed.first
                                seatNumberDraft = parsed.second
                                editingSeat = !editingSeat
                            }
                        )
                    } else {
                        AssistChip(
                            onClick = {
                                val parsed = SeatNoteFormatter.parse(ticket.seatNote)
                                wagonDraft = parsed.first
                                seatNumberDraft = parsed.second
                                editingSeat = !editingSeat
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.EventSeat,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    ticket.seatNote.ifBlank { "Miesto" },
                                    maxLines = 1
                                )
                            }
                        )
                    }
                }
                if (editingSeat) {
                    val commitSeat = {
                        onUpdateSeatNote(ticket.id, SeatNoteFormatter.format(wagonDraft, seatNumberDraft))
                        editingSeat = false
                    }
                    val fieldShape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = wagonDraft,
                            onValueChange = { wagonDraft = it.take(16) },
                            label = { Text("Vozeň") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            shape = fieldShape,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = seatNumberDraft,
                            onValueChange = { seatNumberDraft = it.take(16) },
                            label = { Text("Miesto") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { commitSeat() }),
                            shape = fieldShape,
                            modifier = Modifier.weight(1f)
                        )
                        if (isOneUi) {
                            val saveInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .oneUiRecoilScale(saveInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable(
                                        interactionSource = saveInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        commitSeat()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Uložiť miesto",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            FilledIconButton(onClick = commitSeat) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Uložiť miesto"
                                )
                            }
                        }
                    }
                }
                if (ticket.seatNote.isNotBlank() && !editingSeat) {
                    DetailRow("Kde sedím", ticket.seatNote)
                }
                if (ticket.validFromDisplay.isNotBlank()) {
                    DetailRow("Platnosť od", ticket.validFromDisplay)
                }
                if (ticket.validToDisplay.isNotBlank()) {
                    DetailRow("Platnosť do", ticket.validToDisplay)
                }
                if (ticket.trainsSummary.isNotBlank()) {
                    DetailRow("Vlaky", ticket.trainsSummary)
                }
                if (ticket.travelClass.isNotBlank()) {
                    DetailRow("Trieda", ticket.travelClass)
                }
                if (ticket.priceDisplay.isNotBlank()) {
                    DetailRow("Cena", ticket.priceDisplay)
                }
                if (ticket.passengerName.isNotBlank()) {
                    DetailRow("Cestujúci", ticket.passengerName)
                }
                if (ticket.customerCardId.isNotBlank()) {
                    DetailRow("Preukaz", ticket.customerCardId)
                }
                if (ticket.tariff.isNotBlank()) {
                    DetailRow("Tarifa", ticket.tariff)
                }
                if (ticket.documentNumber.isNotBlank()) {
                    DetailRow("Číslo dokladu (TČ)", ticket.documentNumber)
                }

                if (ticket.legs.isNotEmpty()) {
                    if (isOneUi) {
                        OneUiInsetDivider(modifier = Modifier.padding(vertical = 4.dp))
                    } else {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }
                    Text(
                        "Úseky na lístku",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    ticket.legs.forEach { leg ->
                        val cleanInfo = sk.cmeliak.app.ui.ItineraryBuilder.formatReadableLegInfo(leg.info, ticket.travelClass)
                        val suffix = if (cleanInfo.isNotBlank()) " ($cleanInfo)" else ""
                        Text(
                            text = "• ${leg.train}: ${leg.from} → ${leg.to}$suffix",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (isOneUi) {
                val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val bellInteraction = remember { MutableInteractionSource() }
                val itineraryInteraction = remember { MutableInteractionSource() }

                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = ticketHazeState)
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        if (isWide) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        top = statusTop + 76.dp,
                                        bottom = navBottom + 92.dp
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(20.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                aztecCard(Modifier.weight(0.45f))
                                Column(
                                    modifier = Modifier
                                        .weight(0.55f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    if (tickets.size > 1) {
                                        OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                                            tickets.forEachIndexed { idx, t ->
                                                OneUiOutlinedPillItem(
                                                    selected = idx == activeIndex,
                                                    onClick = { activeIndex = idx },
                                                    label = "${idx + 1}. ${t.origin.ifBlank { t.title }} → ${t.destination}"
                                                )
                                            }
                                        }
                                    }
                                    OneUiFocusBlock(content = detailsBody)
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = statusTop + 76.dp,
                                        bottom = navBottom + 92.dp
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                if (tickets.size > 1) {
                                    OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                                        tickets.forEachIndexed { idx, t ->
                                            OneUiOutlinedPillItem(
                                                selected = idx == activeIndex,
                                                onClick = { activeIndex = idx },
                                                label = "${idx + 1}. ${t.origin.ifBlank { t.title }} → ${t.destination}"
                                            )
                                        }
                                    }
                                }
                                aztecCard(Modifier.fillMaxWidth())
                                OneUiFocusBlock(content = detailsBody)
                            }
                        }
                    }

                    // Floating frosted glass top header matching RouteItineraryDialog
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                    ) {
                        OneUiProgressiveEdgeBlur(
                            hazeState = ticketHazeState,
                            isTop = true,
                            modifier = Modifier.matchParentSize()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OneUiGlassIconButton(
                                hazeState = ticketHazeState,
                                onClick = onDismiss,
                                blurRadius = OneUiGlassTokens.BLUR_SM_DP.dp,
                                shadowElevation = 6.dp,
                                isCompactPod = false,
                                tintColorOverride = pillTint,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Zavrieť",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .oneUiGlass(
                                        hazeState = ticketHazeState,
                                        shape = CircleShape,
                                        blurTier = OneUiBlurTier.MD,
                                        shadowElevation = 6.dp,
                                        isCompactPod = false,
                                        tintColorOverride = pillTint
                                    )
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.LightMode,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OneUiGlassCapsuleButton(
                                hazeState = ticketHazeState,
                                onClick = { ZsskLauncher.openZsskApp(context) },
                                blurRadius = OneUiGlassTokens.BLUR_MD_DP.dp,
                                shadowElevation = 6.dp,
                                isCompactPod = false,
                                tintColorOverride = pillTint,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "ZSSK",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // Floating frosted glass bottom bar matching RouteItineraryDialog
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                    ) {
                        OneUiProgressiveEdgeBlur(
                            hazeState = ticketHazeState,
                            isTop = false,
                            modifier = Modifier.matchParentSize()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .oneUiRecoilScale(bellInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .oneUiGlass(
                                        hazeState = ticketHazeState,
                                        shape = CircleShape,
                                        blurTier = OneUiBlurTier.MD,
                                        shadowElevation = 6.dp,
                                        isCompactPod = false,
                                        tintColorOverride = if (isPinnedToNowBar) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            pillTint
                                        }
                                    )
                                    .semantics { selected = isPinnedToNowBar }
                                    .clickable(
                                        interactionSource = bellInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPinCurrentToNowBar()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isPinnedToNowBar) {
                                        Icons.Default.NotificationsActive
                                    } else {
                                        Icons.Outlined.Notifications
                                    },
                                    contentDescription = if (isPinnedToNowBar) {
                                        "Živá notifikácia aktívna – ťuknutím zrušíš"
                                    } else {
                                        "Pripnúť do Now Bar"
                                    },
                                    tint = if (isPinnedToNowBar) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            if (onOpenRouteItinerary != null) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .oneUiRecoilScale(itineraryInteraction, OneUiRecoilPreset.BUTTON)
                                        .oneUiGlass(
                                            hazeState = ticketHazeState,
                                            shape = CircleShape,
                                            blurTier = OneUiBlurTier.MD,
                                            shadowElevation = 6.dp,
                                            isCompactPod = false,
                                            tintColorOverride = pillTint
                                        )
                                        .clickable(
                                            interactionSource = itineraryInteraction,
                                            indication = LocalIndication.current,
                                            role = Role.Button
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenRouteItinerary()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Map,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "ROZPIS CESTY",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primary)
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.LightMode,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = headerTitle,
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        TextButton(onClick = { ZsskLauncher.openZsskApp(context) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("ZSSK", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Zavrieť",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }

                    // Switcher for multi-ticket merged trips
                    if (tickets.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            itemsIndexed(tickets) { idx, t ->
                                FilterChip(
                                    selected = idx == activeIndex,
                                    onClick = { activeIndex = idx },
                                    label = {
                                        Text("${idx + 1}. ${t.origin.ifBlank { t.title }} → ${t.destination}")
                                    }
                                )
                            }
                        }
                    }

                    val detailsColumn: @Composable ColumnScope.() -> Unit = {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                content = detailsBody
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isPinnedToNowBar) {
                                FilledIconButton(
                                    onClick = onPinCurrentToNowBar,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .semantics { selected = true }
                                ) {
                                    Icon(
                                        Icons.Default.NotificationsActive,
                                        contentDescription = "Živá notifikácia aktívna – ťuknutím zrušíš",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            } else {
                                OutlinedIconButton(
                                    onClick = onPinCurrentToNowBar,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .semantics { selected = false }
                                ) {
                                    Icon(
                                        Icons.Outlined.Notifications,
                                        contentDescription = "Pripnúť do Now Bar",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            if (onOpenRouteItinerary != null) {
                                OutlinedButton(
                                    onClick = onOpenRouteItinerary,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Rozpis cesty", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    if (isWide) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .navigationBarsPadding()
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            aztecCard(Modifier.weight(0.45f))
                            Column(
                                modifier = Modifier
                                    .weight(0.55f)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                content = detailsColumn
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .navigationBarsPadding()
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            aztecCard(Modifier.fillMaxWidth())
                            detailsColumn()
                        }
                    }
                }
            }
        }

        // Pure white edge-to-edge 1:1 Aztec fullscreen mode on tap (with Predictive Back peek)
        if (isPureFullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (backProgress > 0f) {
                            scaleX = peekScale
                            scaleY = peekScale
                            translationX = peekShiftPx
                            shadowElevation = 18f
                        }
                    }
                    .clip(if (backProgress > 0f) RoundedCornerShape(peekCorner) else RoundedCornerShape(0.dp))
                    .background(Color.White)
                    .clickable { isPureFullscreen = false }
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                VectorAztecCanvas(
                    matrixSize = ticket.matrixSize,
                    bits = bits,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                )
            }
        }
    }
}
@Composable
private fun VectorAztecCanvas(
    matrixSize: Int,
    bits: BooleanArray,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.background(Color.White)) {
        if (matrixSize <= 0 || bits.size < matrixSize * matrixSize) return@Canvas
        val side = minOf(size.width, size.height)
        val quietModules = 2
        val totalModules = matrixSize + quietModules * 2
        val modulePx = side / totalModules
        val startX = (size.width - side) / 2f + quietModules * modulePx
        val startY = (size.height - side) / 2f + quietModules * modulePx

        for (y in 0 until matrixSize) {
            val rowOffset = y * matrixSize
            val y0 = kotlin.math.floor(startY + y * modulePx)
            val y1 = kotlin.math.floor(startY + (y + 1) * modulePx)
            val h = (y1 - y0).coerceAtLeast(1f)
            for (x in 0 until matrixSize) {
                if (bits[rowOffset + x]) {
                    val x0 = kotlin.math.floor(startX + x * modulePx)
                    val x1 = kotlin.math.floor(startX + (x + 1) * modulePx)
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x0, y0),
                        size = Size((x1 - x0).coerceAtLeast(1f), h)
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
