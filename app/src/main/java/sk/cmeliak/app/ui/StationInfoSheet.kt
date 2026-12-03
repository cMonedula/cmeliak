package sk.cmeliak.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.gtfs.StationInfoRepository
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.ZsrStationInfo
import sk.cmeliak.app.gtfs.ZsrStationInfoParser
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiDialogWindowBlur
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiPillButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationInfoSheet(
    stop: Stop,
    onOpenDepartureBoard: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val repo = remember(context) { StationInfoRepository(context.applicationContext) }

    var info by remember(stop.id) { mutableStateOf<ZsrStationInfo?>(null) }
    var isLoading by remember(stop.id) { mutableStateOf(true) }
    val zsrId = remember(stop.id) { ZsrStationInfoParser.computeZsrStationId(stop.id) }

    LaunchedEffect(stop.id) {
        isLoading = true
        info = repo.loadForStop(stop)
        isLoading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (isOneUi) MaterialTheme.colorScheme.surfaceContainer else BottomSheetDefaults.ContainerColor,
        shape = if (isOneUi) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else BottomSheetDefaults.ExpandedShape
    ) {
        OneUiDialogWindowBlur(enabled = isOneUi)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Train,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = info?.name?.ifBlank { stop.name } ?: stop.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    val addr = listOfNotNull(
                        info?.address?.takeIf { it.isNotBlank() },
                        info?.city?.takeIf { it.isNotBlank() && info?.address?.contains(it, ignoreCase = true) != true }
                    ).joinToString(", ")
                    Text(
                        text = addr.ifBlank { "UIC ${stop.id} • ${String.format("%.4f, %.4f", stop.lat, stop.lon)}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Quick actions row (Navigate, Departure Board, ŽSR web)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (stop.lat != 0.0 && stop.lon != 0.0) {
                    item {
                        val onNavigate = {
                            val geoUri = Uri.parse(
                                "geo:${stop.lat},${stop.lon}?q=${stop.lat},${stop.lon}(${Uri.encode(stop.name)})"
                            )
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, geoUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            Unit
                        }
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Navigovať",
                                icon = Icons.Default.Directions,
                                primary = true,
                                compact = true,
                                onClick = onNavigate
                            )
                        } else {
                            FilledTonalButton(
                                onClick = onNavigate,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Directions, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Navigovať")
                            }
                        }
                    }
                }
                if (onOpenDepartureBoard != null) {
                    item {
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Odchody",
                                icon = Icons.Default.DepartureBoard,
                                compact = true,
                                onClick = {
                                    onDismiss()
                                    onOpenDepartureBoard()
                                }
                            )
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    onDismiss()
                                    onOpenDepartureBoard()
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.DepartureBoard, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Odchody")
                            }
                        }
                    }
                }
                if (zsrId != null) {
                    item {
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Živá tabuľa",
                                icon = Icons.Default.Tv,
                                compact = true,
                                onClick = { ZsrLiveBoardLauncher.openLiveBoard(context) }
                            )
                        } else {
                            FilledTonalButton(
                                onClick = { ZsrLiveBoardLauncher.openLiveBoard(context) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Živá tabuľa (nástupištia)")
                            }
                        }
                    }
                    item {
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Mapa vlakov",
                                icon = Icons.Default.Map,
                                outlined = true,
                                compact = true,
                                onClick = { ZsrLiveBoardLauncher.openLiveTrainMap(context) }
                            )
                        } else {
                            OutlinedButton(
                                onClick = { ZsrLiveBoardLauncher.openLiveTrainMap(context) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Mapa vlakov")
                            }
                        }
                    }
                    item {
                        val onOpenZsr = {
                            val url = ZsrStationInfoParser.buildZsrUrl(zsrId)
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            Unit
                        }
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "ŽSR.sk",
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                outlined = true,
                                compact = true,
                                onClick = onOpenZsr
                            )
                        } else {
                            OutlinedButton(
                                onClick = onOpenZsr,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("ŽSR.sk")
                            }
                        }
                    }
                }
            }

            if (isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        "Načítavam vybavenie stanice z ŽSR…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (info != null) {
                val st = info!!

                // Feature badges
                val badges = buildList {
                    if (st.wheelchairPlatformAccess == true || st.stepFreeAccess.startsWith("Áno", ignoreCase = true)) {
                        add(StationFeatureBadge(Icons.AutoMirrored.Filled.Accessible, "Bezbariérová", true))
                    } else if (st.wheelchairPlatformAccess == false) {
                        add(StationFeatureBadge(Icons.AutoMirrored.Filled.Accessible, "Obmedzený prístup", false))
                    }
                    if (st.boardingAid.isNotBlank()) add(StationFeatureBadge(Icons.Default.Elevator, st.boardingAid, true))
                    if (st.visualBoards == true) add(StationFeatureBadge(Icons.Default.Tv, "Tabule odchodov", true))
                    if (st.audioAnnouncements == true) add(StationFeatureBadge(Icons.AutoMirrored.Filled.VolumeUp, "Rozhlas", true))
                    if (st.accessibleWc == true) {
                        add(
                            StationFeatureBadge(
                                Icons.Default.Wc,
                                if (st.euroKeyWc == true) "WC (Eurokľúč)" else "Bezbariérové WC",
                                true
                            )
                        )
                    }
                    if (st.parkingSpaces.isNotBlank()) add(StationFeatureBadge(Icons.Default.LocalParking, "Parkovisko (${st.parkingSpaces})", true))
                }

                if (badges.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(badges) { badge ->
                            val fg = if (badge.positive) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (badge.positive) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = badge.icon,
                                        contentDescription = null,
                                        tint = fg,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = badge.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fg
                                    )
                                }
                            }
                        }
                    }
                }

                val detailsBody: @Composable ColumnScope.() -> Unit = {
                    if (st.platforms.isNotEmpty()) {
                        StationMetaRow("Nástupištia", st.platforms.joinToString(", "))
                    }
                    if (st.stepFreeAccess.isNotBlank()) {
                        StationMetaRow("Prístup bez schodov", st.stepFreeAccess)
                    }
                    if (st.accessNote.isNotBlank()) {
                        StationMetaRow("Prístupnosť (PRM)", st.accessNote)
                    }
                    if (st.assistanceContact.isNotBlank()) {
                        StationMetaRow("Pomoc pri nástupe", st.assistanceContact)
                    }
                }

                if (st.platforms.isNotEmpty() || st.stepFreeAccess.isNotBlank() || st.accessNote.isNotBlank() || st.assistanceContact.isNotBlank()) {
                    if (isOneUi) {
                        OneUiFocusBlock(header = "Údaje ŽSR (uložené offline)", content = detailsBody)
                    } else {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                content = detailsBody
                            )
                        }
                    }
                }
            } else if (zsrId == null) {
                Text(
                    "Zahraničná stanica (UIC ${stop.id}) – podrobnosti ŽSR sú dostupné len pre stanice na Slovensku.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    "Detail zo ŽSR sa nepodarilo načítať (si offline). Navigácia a offline odchody fungujú aj bez internetu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

private data class StationFeatureBadge(
    val icon: ImageVector,
    val label: String,
    val positive: Boolean
)

@Composable
private fun StationMetaRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
