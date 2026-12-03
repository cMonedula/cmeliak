package sk.cmeliak.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.DisruptionSeverity
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillBar
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillItem
import sk.cmeliak.app.ui.theme.OneUiPillButton
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun DisruptionSeverity.badgeIcon(): ImageVector = when (this) {
    DisruptionSeverity.CANCELLED -> Icons.Default.Block
    DisruptionSeverity.NAD -> Icons.Default.DirectionsBus
    DisruptionSeverity.DELAY -> Icons.Default.Warning
    DisruptionSeverity.RESOLVED -> Icons.Default.CheckCircle
    DisruptionSeverity.INFO -> Icons.Default.Info
}

private enum class DisruptionFilter(val label: String) {
    ALL("Všetky"),
    DELAYS("Meškania"),
    NAD_CANCEL("NAD & Výluky"),
    RESOLVED("Obnovené")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisruptionsFeedSheet(
    disruptions: List<TrainDisruption>,
    settings: DisruptionSettings,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    var filter by remember { mutableStateOf(DisruptionFilter.ALL) }
    val nowMs = remember(disruptions) { System.currentTimeMillis() }

    val filtered = remember(disruptions, filter) {
        when (filter) {
            DisruptionFilter.ALL -> disruptions
            DisruptionFilter.DELAYS -> disruptions.filter { it.severity == DisruptionSeverity.DELAY }
            DisruptionFilter.NAD_CANCEL -> disruptions.filter {
                it.severity == DisruptionSeverity.NAD || it.severity == DisruptionSeverity.CANCELLED
            }
            DisruptionFilter.RESOLVED -> disruptions.filter { it.severity == DisruptionSeverity.RESOLVED }
        }
    }

    val activeSources = settings.activeSources()
    val sourceLabel = if (activeSources.isEmpty()) {
        "Žiadny aktívny zdroj mimoriadností"
    } else {
        val names = activeSources.joinToString(", ") { it.slot.label }
        val skTag = if (settings.slovakiaOnly) " • len SK" else " • všetky krajiny"
        "Zdroje: $names$skTag"
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp)
                .then(if (isOneUi) Modifier.padding(bottom = 8.dp) else Modifier.navigationBarsPadding())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Campaign,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mimoriadnosti na trati",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                if (activeSources.isNotEmpty()) {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Obnoviť feed")
                    }
                }
                IconButton(onClick = {
                    onDismiss()
                    onOpenSettings()
                }) {
                    Icon(Icons.Default.Tune, contentDescription = "Nastaviť zdroje mimoriadností")
                }
            }

            Spacer(Modifier.height(10.dp))

            if (activeSources.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Živé mimoriadnosti sú momentálne vypnuté.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        if (isOneUi) {
                            OneUiPillButton(
                                text = "Zapnúť v nastaveniach",
                                primary = true,
                                onClick = {
                                    onDismiss()
                                    onOpenSettings()
                                }
                            )
                        } else {
                            FilledTonalButton(onClick = {
                                onDismiss()
                                onOpenSettings()
                            }) {
                                Text("Zapnúť v nastaveniach")
                            }
                        }
                    }
                }
            } else {
                if (isOneUi) {
                    OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                        DisruptionFilter.entries.forEach { f ->
                            val count = when (f) {
                                DisruptionFilter.ALL -> disruptions.size
                                DisruptionFilter.DELAYS -> disruptions.count { it.severity == DisruptionSeverity.DELAY }
                                DisruptionFilter.NAD_CANCEL -> disruptions.count {
                                    it.severity == DisruptionSeverity.NAD || it.severity == DisruptionSeverity.CANCELLED
                                }
                                DisruptionFilter.RESOLVED -> disruptions.count { it.severity == DisruptionSeverity.RESOLVED }
                            }
                            OneUiOutlinedPillItem(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = "${f.label} ($count)"
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OneUiDottedDivider()
                    Spacer(Modifier.height(4.dp))
                } else {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(DisruptionFilter.entries) { f ->
                            val count = when (f) {
                                DisruptionFilter.ALL -> disruptions.size
                                DisruptionFilter.DELAYS -> disruptions.count { it.severity == DisruptionSeverity.DELAY }
                                DisruptionFilter.NAD_CANCEL -> disruptions.count {
                                    it.severity == DisruptionSeverity.NAD || it.severity == DisruptionSeverity.CANCELLED
                                }
                                DisruptionFilter.RESOLVED -> disruptions.count { it.severity == DisruptionSeverity.RESOLVED }
                            }
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text("${f.label} ($count)") }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (disruptions.isEmpty()) {
                                "Žiadne načítané hlásenia. Skús obnoviť alebo skontroluj pripojenie."
                            } else {
                                "V tejto kategórii nie sú žiadne aktuálne mimoriadnosti."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            DisruptionFeedCard(
                                item = item,
                                nowMs = nowMs,
                                isOneUi = isOneUi,
                                onOpenLink = item.link.takeIf { SecurityValidators.isValidPublicHttpsUrl(it) }?.let { url ->
                                    {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DisruptionFeedCard(
    item: TrainDisruption,
    nowMs: Long,
    isOneUi: Boolean,
    onOpenLink: (() -> Unit)?
) {
    val badgeBg = when (item.severity) {
        DisruptionSeverity.CANCELLED, DisruptionSeverity.NAD -> MaterialTheme.colorScheme.errorContainer
        DisruptionSeverity.DELAY -> MaterialTheme.colorScheme.tertiaryContainer
        DisruptionSeverity.RESOLVED -> MaterialTheme.colorScheme.primaryContainer
        DisruptionSeverity.INFO -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeFg = when (item.severity) {
        DisruptionSeverity.CANCELLED, DisruptionSeverity.NAD -> MaterialTheme.colorScheme.onErrorContainer
        DisruptionSeverity.DELAY -> MaterialTheme.colorScheme.onTertiaryContainer
        DisruptionSeverity.RESOLVED -> MaterialTheme.colorScheme.onPrimaryContainer
        DisruptionSeverity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = item.severity.badgeIcon(),
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = item.shortBadge(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatRelativeTimeSk(item.publishedEpochMs, nowMs),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onOpenLink != null) {
                        IconButton(
                            onClick = onOpenLink,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Otvoriť detail",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = item.sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                items(item.trainLabels) { train ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = train,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Text(
                text = item.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }

    if (isOneUi) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
            content = cardContent
        )
    } else {
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            content = cardContent
        )
    }
}

private fun formatRelativeTimeSk(epochMs: Long, nowMs: Long): String {
    val diffMin = ((nowMs - epochMs) / 60_000L).coerceAtLeast(0L)
    val timeStr = Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.of("Europe/Bratislava"))
        .format(DateTimeFormatter.ofPattern("HH:mm"))
    return when {
        diffMin < 1 -> "práve teraz"
        diffMin < 60 -> "pred $diffMin min ($timeStr)"
        diffMin < 24 * 60 -> "pred ${diffMin / 60} h ($timeStr)"
        else -> timeStr
    }
}
