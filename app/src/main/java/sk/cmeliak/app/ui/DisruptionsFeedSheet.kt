package sk.cmeliak.app.ui

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.CommuterTrainSubscription
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.DisruptionSeverity
import sk.cmeliak.app.trip.TrainDisruption
import sk.cmeliak.app.trip.TripAlarmLogic
import sk.cmeliak.app.trip.formatDisruptionBodyForDisplay
import sk.cmeliak.app.trip.formatDisruptionSectionTitle
import sk.cmeliak.app.trip.formatPlannedClosureWindow
import sk.cmeliak.app.trip.formatTrainLabelForDisplay
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillBar
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillItem
import sk.cmeliak.app.ui.theme.OneUiPillButton
import java.util.Locale

fun DisruptionSeverity.badgeIcon(): ImageVector = when (this) {
    DisruptionSeverity.CANCELLED -> Icons.Default.Block
    DisruptionSeverity.NAD -> Icons.Default.DirectionsBus
    DisruptionSeverity.COACH_ORDER -> Icons.Default.SwapHoriz
    DisruptionSeverity.DELAY -> Icons.Default.Warning
    DisruptionSeverity.RESOLVED -> Icons.Default.CheckCircle
    DisruptionSeverity.INFO -> Icons.Default.Info
}

private enum class DisruptionFilter(@StringRes val labelRes: Int) {
    ALL(R.string.disruption_filter_all),
    DELAYS(R.string.disruption_filter_delays),
    NAD_CANCEL(R.string.disruption_filter_nad_cancel),
    RESOLVED(R.string.disruption_filter_resolved)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisruptionsFeedSheet(
    disruptions: List<TrainDisruption>,
    settings: DisruptionSettings,
    commuterTrains: List<CommuterTrainSubscription> = emptyList(),
    onPinCommuterTrain: (CommuterTrainSubscription) -> Unit = {},
    onUpdateCommuterSchedule: (id: String, daysMask: Int, reminderLeadMinutes: Int?) -> Unit = { _, _, _ -> },
    onRemoveCommuterTrain: (String) -> Unit = {},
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
                it.isPlannedClosure ||
                    it.severity == DisruptionSeverity.NAD ||
                    it.severity == DisruptionSeverity.CANCELLED ||
                    it.severity == DisruptionSeverity.COACH_ORDER
            }
            DisruptionFilter.RESOLVED -> disruptions.filter { it.severity == DisruptionSeverity.RESOLVED }
        }
    }

    val activeSources = settings.activeSources()
    val sourceLabel = if (activeSources.isEmpty()) {
        stringResource(R.string.disruption_feed_no_sources)
    } else {
        val names = activeSources.joinToString(", ") { it.slot.localizedLabel(context) }
        val skTag = stringResource(
            if (settings.slovakiaOnly) R.string.disruption_feed_scope_sk else R.string.disruption_feed_scope_all
        )
        stringResource(R.string.disruption_feed_sources_summary, names, skTag)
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
                        text = stringResource(R.string.disruption_feed_title),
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
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.disruption_feed_refresh_cd)
                        )
                    }
                }
                IconButton(onClick = {
                    onDismiss()
                    onOpenSettings()
                }) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = stringResource(R.string.disruption_feed_settings_cd)
                    )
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
                            text = stringResource(R.string.disruption_feed_disabled),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        val enableLabel = stringResource(R.string.disruption_feed_enable_btn)
                        if (isOneUi) {
                            OneUiPillButton(
                                text = enableLabel,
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
                                Text(enableLabel)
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
                                    it.isPlannedClosure ||
                                        it.severity == DisruptionSeverity.NAD ||
                                        it.severity == DisruptionSeverity.CANCELLED ||
                                        it.severity == DisruptionSeverity.COACH_ORDER
                                }
                                DisruptionFilter.RESOLVED -> disruptions.count { it.severity == DisruptionSeverity.RESOLVED }
                            }
                            OneUiOutlinedPillItem(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = "${stringResource(f.labelRes)} ($count)"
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
                                    it.isPlannedClosure ||
                                        it.severity == DisruptionSeverity.NAD ||
                                        it.severity == DisruptionSeverity.CANCELLED ||
                                        it.severity == DisruptionSeverity.COACH_ORDER
                                }
                                DisruptionFilter.RESOLVED -> disruptions.count { it.severity == DisruptionSeverity.RESOLVED }
                            }
                            val fLabel = stringResource(f.labelRes)
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text("$fLabel ($count)") }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                val hasCommuterSection = commuterTrains.isNotEmpty() && filter == DisruptionFilter.ALL
                val emptyFeedMessage = stringResource(
                    if (disruptions.isEmpty()) R.string.disruption_feed_empty else R.string.disruption_feed_empty_category
                )
                if (filtered.isEmpty() && !hasCommuterSection) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emptyFeedMessage,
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
                        if (hasCommuterSection) {
                            item(key = "commuter_section_hdr") {
                                Text(
                                    text = stringResource(R.string.disruption_feed_my_commuter_trains),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            items(commuterTrains, key = { "comm_${it.id}" }) { sub ->
                                CommuterWatchCard(
                                    sub = sub,
                                    matches = remember(sub, disruptions) {
                                        CommuterTrainHelper.matchingDisruptions(sub, disruptions)
                                    },
                                    isOneUi = isOneUi,
                                    onPinToNowBar = { onPinCommuterTrain(sub) },
                                    onUpdateSchedule = { daysMask, lead ->
                                        onUpdateCommuterSchedule(sub.id, daysMask, lead)
                                    },
                                    onRemove = { onRemoveCommuterTrain(sub.id) }
                                )
                            }
                            item(key = "all_disruptions_hdr") {
                                OneUiDottedDivider()
                            }
                        }
                        if (filtered.isEmpty()) {
                            item(key = "empty_feed_notice") {
                                Text(
                                    text = emptyFeedMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        } else {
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisruptionFeedCard(
    item: TrainDisruption,
    nowMs: Long,
    isOneUi: Boolean,
    onOpenLink: (() -> Unit)?
) {
    val context = LocalContext.current
    val badgeBg = when {
        item.severity == DisruptionSeverity.CANCELLED || item.severity == DisruptionSeverity.NAD ->
            MaterialTheme.colorScheme.errorContainer
        item.severity == DisruptionSeverity.COACH_ORDER || item.severity == DisruptionSeverity.DELAY ->
            MaterialTheme.colorScheme.tertiaryContainer
        item.severity == DisruptionSeverity.RESOLVED ->
            MaterialTheme.colorScheme.primaryContainer
        item.isPlannedClosure && !item.isMinorTrackWork ->
            MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeFg = when {
        item.severity == DisruptionSeverity.CANCELLED || item.severity == DisruptionSeverity.NAD ->
            MaterialTheme.colorScheme.onErrorContainer
        item.severity == DisruptionSeverity.COACH_ORDER || item.severity == DisruptionSeverity.DELAY ->
            MaterialTheme.colorScheme.onTertiaryContainer
        item.severity == DisruptionSeverity.RESOLVED ->
            MaterialTheme.colorScheme.onPrimaryContainer
        item.isPlannedClosure && !item.isMinorTrackWork ->
            MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val sectionTitle = remember(item.id, item.affectedEndpoints) {
        formatDisruptionSectionTitle(item)
    }
    val bodyText = remember(item.id, item.text, item.affectedEndpoints) {
        formatDisruptionBodyForDisplay(item, includeSectionPrefix = false)
    }
    val scheduleText = formatPlannedClosureWindow(context, item, nowMs)
    var expanded by remember(item.id) { mutableStateOf(false) }
    var hasOverflow by remember(item.id) { mutableStateOf(false) }
    var showAllTrains by remember(item.id) { mutableStateOf(false) }

    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: status pill on left, subtle source + link icon on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg,
                    modifier = Modifier.weight(1f, fill = false)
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
                            text = item.shortBadge(context),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.localizedSourceLabel(context),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (onOpenLink != null) {
                        IconButton(
                            onClick = onOpenLink,
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = stringResource(R.string.disruption_feed_open_detail_cd),
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Row 2: prominent section headline (if available)
            if (!sectionTitle.isNullOrBlank()) {
                Text(
                    text = sectionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // Row 3: dedicated schedule/timestamp row
            if (scheduleText.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = scheduleText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Row 4: clean body text with optional expand/collapse
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { result ->
                        if (!expanded) {
                            hasOverflow = result.hasVisualOverflow
                        }
                    }
                )
                if (hasOverflow || expanded) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.disruption_feed_show_less else R.string.disruption_feed_show_more
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { expanded = !expanded }
                            .padding(vertical = 2.dp)
                    )
                }
            }

            // Row 5: formatted train chips (capped at 5 + interactive overflow chip)
            if (item.trainLabels.isNotEmpty()) {
                val formattedTrains = remember(item.id, item.trainLabels) {
                    item.trainLabels.map(::formatTrainLabelForDisplay)
                }
                val visibleTrains = if (showAllTrains) formattedTrains else formattedTrains.take(5)
                val remaining = formattedTrains.size - visibleTrains.size
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    visibleTrains.forEach { train ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = train,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (remaining > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showAllTrains = true }
                        ) {
                            Text(
                                text = stringResource(R.string.disruption_feed_more_trains, remaining),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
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

@Composable
private fun CommuterWatchCard(
    sub: CommuterTrainSubscription,
    matches: List<TrainDisruption>,
    isOneUi: Boolean,
    onPinToNowBar: () -> Unit,
    onUpdateSchedule: (daysMask: Int, reminderLeadMinutes: Int?) -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var expandedSchedule by remember(sub.id) { mutableStateOf(false) }
    val hasAlert = matches.isNotEmpty()
    val hasValidDepTime = remember(sub.depTimeHint) {
        CommuterTrainHelper.parseDepTimeHint(sub.depTimeHint) != null
    }
    val nextTrigger = remember(sub.daysMask, sub.depTimeHint, sub.reminderLeadMinutes) {
        CommuterTrainHelper.computeNextTrigger(sub)
    }
    val containerColor = if (hasAlert) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = if (hasAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${sub.trainCode} • ${sub.fromStopName} → ${sub.toStopName}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    val timePart = sub.depTimeHint.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                    val alarmPart = sub.reminderLeadMinutes?.let {
                        stringResource(R.string.disruption_feed_alarm_badge, it)
                    }.orEmpty()
                    Text(
                        text = "${CommuterTrainHelper.formatDays(context, sub.daysMask)}$timePart$alarmPart",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { expandedSchedule = !expandedSchedule },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        stringResource(
                            if (expandedSchedule) R.string.common_done else R.string.disruption_feed_schedule_btn
                        )
                    )
                }
                TextButton(
                    onClick = onPinToNowBar,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(stringResource(R.string.widget_btn_nowbar))
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.disruption_feed_remove_watch_cd),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (expandedSchedule) {
                if (isOneUi) {
                    OneUiInsetDivider()
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
                Text(
                    text = stringResource(R.string.disruption_feed_active_weekdays),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val dayLabels = listOf(
                    stringResource(R.string.day_short_mon),
                    stringResource(R.string.day_short_tue),
                    stringResource(R.string.day_short_wed),
                    stringResource(R.string.day_short_thu),
                    stringResource(R.string.day_short_fri),
                    stringResource(R.string.day_short_sat),
                    stringResource(R.string.day_short_sun)
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dayLabels.forEachIndexed { dayIdx, label ->
                        item(key = "day_$dayIdx") {
                            val bit = 1 shl dayIdx
                            val selected = (sub.daysMask and bit) != 0
                            val toggleDay = {
                                val nextMask = if (selected) {
                                    val candidate = sub.daysMask and bit.inv()
                                    if (candidate == 0) sub.daysMask else candidate
                                } else {
                                    sub.daysMask or bit
                                }
                                if (nextMask != sub.daysMask) {
                                    onUpdateSchedule(nextMask, sub.reminderLeadMinutes)
                                }
                            }
                            if (isOneUi) {
                                OneUiChipPill(
                                    label = label,
                                    selected = selected,
                                    onClick = toggleDay
                                )
                            } else {
                                FilterChip(
                                    selected = selected,
                                    onClick = toggleDay,
                                    label = { Text(label, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.disruption_feed_recurring_dep_alert),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!hasValidDepTime) {
                    Text(
                        text = stringResource(R.string.disruption_feed_missing_dep_time),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val offLabel = stringResource(R.string.disruption_feed_lead_off)
                    val unitMinLabel = stringResource(R.string.unit_min)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item(key = "lead_off") {
                            val selected = sub.reminderLeadMinutes == null
                            if (isOneUi) {
                                OneUiChipPill(
                                    label = offLabel,
                                    selected = selected,
                                    onClick = { onUpdateSchedule(sub.daysMask, null) }
                                )
                            } else {
                                FilterChip(
                                    selected = selected,
                                    onClick = { onUpdateSchedule(sub.daysMask, null) },
                                    label = { Text(offLabel, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        CommuterTrainHelper.REMINDER_LEAD_OPTIONS.forEach { leadMin ->
                            item(key = "lead_$leadMin") {
                                val selected = sub.reminderLeadMinutes == leadMin
                                val leadLabel = "$leadMin $unitMinLabel"
                                if (isOneUi) {
                                    OneUiChipPill(
                                        label = leadLabel,
                                        selected = selected,
                                        onClick = { onUpdateSchedule(sub.daysMask, leadMin) }
                                    )
                                } else {
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onUpdateSchedule(sub.daysMask, leadMin) },
                                        label = { Text(leadLabel, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }
                    }
                    if (nextTrigger != null) {
                        Text(
                            text = stringResource(
                                R.string.disruption_feed_next_trigger,
                                SlovakDateFormat.formatWeekdayDate(nextTrigger.date, Locale.getDefault()),
                                TripAlarmLogic.formatClockTime(nextTrigger.triggerAtMillis)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            if (hasAlert) {
                val top = matches.first()
                Text(
                    text = "${top.shortBadge(context)}: ${formatDisruptionBodyForDisplay(top, includeSectionPrefix = true)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            } else {
                Text(
                    text = stringResource(R.string.disruption_feed_clear),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
    if (isOneUi) {
        Card(
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    } else {
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}
