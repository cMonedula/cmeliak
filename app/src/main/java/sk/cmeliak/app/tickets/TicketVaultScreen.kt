package sk.cmeliak.app.tickets

import android.app.Activity
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import sk.cmeliak.app.trip.ZsskLauncher
import kotlin.math.ceil

@Composable
fun TicketVaultScreen(
    tickets: List<StoredTicket>,
    tripGroups: List<ResolvedTripGroup>,
    mergeSuggestion: MergeSuggestion?,
    onImportTicketUri: (android.net.Uri) -> Unit,
    onDeleteTicket: (StoredTicket) -> Unit,
    onCreateTripGroup: (List<String>) -> Unit,
    onDissolveTripGroup: (String) -> Unit,
    onPinTicketToNowBar: (StoredTicket) -> Unit,
    onPinTripGroupToNowBar: (ResolvedTripGroup) -> Unit,
    onOpenItineraryForTickets: (List<StoredTicket>) -> Unit,
    onOpenCodeForTickets: (List<StoredTicket>) -> Unit
) {
    var mergeMode by remember { mutableStateOf(false) }
    var selectedForMerge by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showArchive by remember { mutableStateOf(false) }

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
    val totalArchived = archivedGroups.size + archivedStandalone.size

    val ticketPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportTicketUri(uri)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            if (mergeMode) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Vyber 2+ lístky (${selectedForMerge.size} vybrané)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Button(
                            onClick = {
                                onCreateTripGroup(selectedForMerge.toList())
                                mergeMode = false
                                selectedForMerge = emptySet()
                            },
                            enabled = selectedForMerge.size >= 2
                        ) {
                            Text("Zlúčiť")
                        }
                    }
                }
            }

            // Smart 1-tap auto-merge banner when two standalone tickets connect on the same day
        if (!mergeMode && mergeSuggestion != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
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
                    Spacer(Modifier.width(6.dp))
                    FilledTonalButton(
                        onClick = { onCreateTripGroup(mergeSuggestion.ticketIds) }
                    ) {
                        Text("Zlúčiť", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (tickets.isEmpty()) {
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
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 120.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (!mergeMode && activeGroups.isNotEmpty()) {
                    items(activeGroups, key = { "grp_${it.group.id}" }) { resolved ->
                        TripGroupCard(
                            resolved = resolved,
                            onClick = { onOpenItineraryForTickets(resolved.tickets) },
                            onOpenCode = { onOpenCodeForTickets(resolved.tickets) },
                            onPinToNowBar = { onPinTripGroupToNowBar(resolved) },
                            onDissolve = { onDissolveTripGroup(resolved.group.id) }
                        )
                    }
                }

                val listToShow = if (mergeMode) tickets else activeStandalone
                items(listToShow, key = { it.id }) { ticket ->
                    val isChecked = ticket.id in selectedForMerge
                    StandaloneTicketCard(
                        ticket = ticket,
                        mergeMode = mergeMode,
                        isChecked = isChecked,
                        onToggleCheck = { checked ->
                            selectedForMerge = if (checked) selectedForMerge + ticket.id else selectedForMerge - ticket.id
                        },
                        onClick = { onOpenCodeForTickets(listOf(ticket)) },
                        onOpenItinerary = { onOpenItineraryForTickets(listOf(ticket)) },
                        onPinToNowBar = { onPinTicketToNowBar(ticket) },
                        onDelete = { onDeleteTicket(ticket) }
                    )
                }

                if (!mergeMode && totalArchived > 0) {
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
                        items(archivedGroups, key = { "arch_grp_${it.group.id}" }) { resolved ->
                            TripGroupCard(
                                resolved = resolved,
                                onClick = { onOpenItineraryForTickets(resolved.tickets) },
                                onOpenCode = { onOpenCodeForTickets(resolved.tickets) },
                                onPinToNowBar = { onPinTripGroupToNowBar(resolved) },
                                onDissolve = { onDissolveTripGroup(resolved.group.id) }
                            )
                        }
                        items(archivedStandalone, key = { "arch_${it.id}" }) { ticket ->
                            StandaloneTicketCard(
                                ticket = ticket,
                                mergeMode = false,
                                isChecked = false,
                                onToggleCheck = {},
                                onClick = { onOpenCodeForTickets(listOf(ticket)) },
                                onOpenItinerary = { onOpenItineraryForTickets(listOf(ticket)) },
                                onPinToNowBar = { onPinTicketToNowBar(ticket) },
                                onDelete = { onDeleteTicket(ticket) }
                            )
                        }
                    }
                }
            }
        }
        }

        // Clean bottom-right floating action buttons (icon-only, no redundant second toolbar!)
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            if (tickets.size >= 2) {
                SmallFloatingActionButton(
                    onClick = {
                        mergeMode = !mergeMode
                        selectedForMerge = emptySet()
                    },
                    containerColor = if (mergeMode) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Icon(
                        if (mergeMode) Icons.Default.Close else Icons.AutoMirrored.Filled.MergeType,
                        contentDescription = if (mergeMode) "Zrušiť zlučovanie" else "Zlúčiť lístky do trasy"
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

@Composable
private fun StandaloneTicketCard(
    ticket: StoredTicket,
    mergeMode: Boolean,
    isChecked: Boolean,
    onToggleCheck: (Boolean) -> Unit,
    onClick: () -> Unit,
    onOpenItinerary: () -> Unit,
    onPinToNowBar: () -> Unit,
    onDelete: () -> Unit
) {
    ElevatedCard(
        colors = if (mergeMode && isChecked) {
            CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (mergeMode) onToggleCheck(!isChecked) else onClick()
            }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (mergeMode) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = onToggleCheck
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ticket.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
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
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (!mergeMode) {
                    IconButton(onClick = onOpenItinerary) {
                        Icon(
                            Icons.Default.Map,
                            contentDescription = "Prehľad a rozpis cesty",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onPinToNowBar) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = "Pripnúť do Now Bar",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Odstrániť",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (ticket.priceDisplay.isNotBlank() || ticket.documentNumber.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = listOfNotNull(
                        ticket.priceDisplay.takeIf { it.isNotBlank() },
                        ticket.documentNumber.takeIf { it.isNotBlank() }?.let { "TČ $it" }
                    ).joinToString("  •  "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TripGroupCard(
    resolved: ResolvedTripGroup,
    onClick: () -> Unit,
    onOpenCode: () -> Unit,
    onPinToNowBar: () -> Unit,
    onDissolve: () -> Unit
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Route,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolved.combinedTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    val subtitle = listOfNotNull(
                        "${resolved.tickets.size} lístky",
                        resolved.viaHubsSummary.takeIf { it.isNotBlank() },
                        resolved.firstDepartureDisplay.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
                IconButton(onClick = onOpenCode) {
                    Icon(
                        Icons.Default.ConfirmationNumber,
                        contentDescription = "Zobraziť Aztec kódy",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                IconButton(onClick = onPinToNowBar) {
                    Icon(
                        Icons.Default.NotificationsActive,
                        contentDescription = "Pripnúť trasu do Now Bar",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                IconButton(onClick = onDissolve) {
                    Icon(
                        Icons.Default.LinkOff,
                        contentDescription = "Rozdeliť trasu späť na samostatné lístky",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.15f))
            Spacer(Modifier.height(8.dp))

            resolved.tickets.forEachIndexed { idx, t ->
                val timePart = t.validFromDisplay.substringAfter(' ', t.validFromDisplay)
                Text(
                    text = "${idx + 1}. ${t.title}  •  $timePart (${t.trainsSummary.ifBlank { t.travelClass }})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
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
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun FullscreenVectorTicketDialog(
    tickets: List<StoredTicket>,
    headerTitle: String,
    onPinCurrentToNowBar: () -> Unit,
    onOpenRouteItinerary: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeIndex by remember(tickets) { mutableIntStateOf(0) }
    val ticket = tickets.getOrElse(activeIndex) { tickets.first() }
    val bits = remember(ticket.id, ticket.matrixBitsBase64) { ticket.decodeMatrix() }
    var scale by remember(ticket.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(ticket.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(ticket.id) { mutableFloatStateOf(0f) }
    var isPureFullscreen by remember(ticket.id) { mutableStateOf(false) }

    // Android 17 Predictive Back peek state
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backFromLeft by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = 1.0f
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = prevBrightness
                window.attributes = lp
            }
        }
    }

    PredictiveBackHandler { progressFlow ->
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

    // Fullscreen overlay inside edge-to-edge root with live Predictive Back peek transform
    val peekScale = 1f - backProgress * 0.10f
    val peekCorner = (backProgress * 28f).dp
    val peekShiftPx = (if (backFromLeft) 1f else -1f) * backProgress * 48f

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
            color = MaterialTheme.colorScheme.surface
        ) {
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

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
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

                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = ticket.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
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
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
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
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(
                            onClick = onPinCurrentToNowBar,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Default.NotificationsActive,
                                contentDescription = "Pripnúť do Now Bar",
                                modifier = Modifier.size(20.dp)
                            )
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
