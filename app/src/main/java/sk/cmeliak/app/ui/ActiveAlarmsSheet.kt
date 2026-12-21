package sk.cmeliak.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.trip.CommuterTrainCandidate
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.CommuterTrainSubscription
import sk.cmeliak.app.trip.ScheduledTripAlarm
import sk.cmeliak.app.trip.TripAlarmKind
import sk.cmeliak.app.trip.TripAlarmLogic
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillBar
import sk.cmeliak.app.ui.theme.OneUiOutlinedPillItem
import sk.cmeliak.app.ui.theme.OneUiPillButton
import java.util.Locale

@Composable
fun ActiveAlarmsSheet(
    alarms: List<ScheduledTripAlarm>,
    hasExactAlarmPermission: Boolean,
    isIgnoringBatteryOptimizations: Boolean = true,
    isXiaomiFamily: Boolean = false,
    commuterTrains: List<CommuterTrainSubscription> = emptyList(),
    graph: GtfsGraph? = null,
    onAddCommuterTrain: (
        trainCode: String,
        fromStopName: String,
        toStopName: String,
        daysMask: Int,
        depTimeHint: String,
        reminderLeadMinutes: Int?
    ) -> Unit = { _, _, _, _, _, _ -> },
    onUpdateCommuterSchedule: (id: String, daysMask: Int, reminderLeadMinutes: Int?) -> Unit = { _, _, _ -> },
    onPinCommuterTrain: (CommuterTrainSubscription) -> Unit = {},
    onRemoveCommuterTrain: (String) -> Unit = {},
    onRequestExactAlarmPermission: () -> Unit,
    onOpenBatteryOptimization: () -> Unit = {},
    onOpenXiaomiAutostart: () -> Unit = {},
    onCancelAlarm: (ScheduledTripAlarm) -> Unit,
    onCancelAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val visibleAlarms = remember(alarms, nowMs) {
        TripAlarmLogic.pruneExpired(alarms, nowMs)
    }
    val wakeupCount = visibleAlarms.count { it.kind == TripAlarmKind.ARRIVAL_WAKEUP }
    val depCount = visibleAlarms.count { it.kind == TripAlarmKind.DEPARTURE_REMINDER }
    val hasAnyScheduledReminder = visibleAlarms.isNotEmpty() || commuterTrains.any { it.reminderLeadMinutes != null }
    var confirmClearAll by remember { mutableStateOf(false) }
    var showAddCommuterDialog by remember { mutableStateOf(false) }
    var commuterExpanded by remember { mutableStateOf(commuterTrains.isNotEmpty()) }

    val subtitleText = when {
        visibleAlarms.isEmpty() && commuterTrains.isEmpty() ->
            stringResource(R.string.alarms_sheet_empty_subtitle)
        visibleAlarms.isNotEmpty() && commuterTrains.isEmpty() ->
            stringResource(R.string.alarms_sheet_active_subtitle, visibleAlarms.size, wakeupCount, depCount)
        visibleAlarms.isEmpty() && commuterTrains.isNotEmpty() ->
            pluralStringResource(R.plurals.alarms_commuter_count_subtitle, commuterTrains.size, commuterTrains.size)
        else -> {
            val alarmsPart = stringResource(R.string.alarms_sheet_active_subtitle, visibleAlarms.size, wakeupCount, depCount)
            val commuterPart = pluralStringResource(
                R.plurals.alarms_commuter_count_subtitle,
                commuterTrains.size,
                commuterTrains.size
            )
            "$alarmsPart • $commuterPart"
        }
    }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp)
                .then(if (isOneUi) Modifier.padding(bottom = 8.dp) else Modifier.navigationBarsPadding())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Alarm,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.alarms_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (visibleAlarms.size >= 2) {
                    val clearAllLabel = stringResource(R.string.alarms_sheet_clear_all)
                    if (isOneUi) {
                        OneUiPillButton(
                            text = clearAllLabel,
                            icon = Icons.Default.DeleteSweep,
                            destructive = true,
                            compact = true,
                            onClick = { confirmClearAll = true }
                        )
                    } else {
                        TextButton(
                            onClick = { confirmClearAll = true },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(clearAllLabel)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (!hasExactAlarmPermission && hasAnyScheduledReminder) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.alarms_exact_missing_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = stringResource(R.string.alarms_exact_missing_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        val allowLabel = stringResource(R.string.alarms_action_allow)
                        if (isOneUi) {
                            OneUiPillButton(
                                text = allowLabel,
                                primary = true,
                                compact = true,
                                onClick = onRequestExactAlarmPermission
                            )
                        } else {
                            TextButton(onClick = onRequestExactAlarmPermission) {
                                Text(allowLabel)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (!isIgnoringBatteryOptimizations && hasAnyScheduledReminder) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.BatteryAlert,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.alarms_battery_opt_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = stringResource(
                                    if (isXiaomiFamily) R.string.alarms_battery_opt_xiaomi else R.string.alarms_battery_opt_generic
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        val configureLabel = stringResource(R.string.alarms_action_configure)
                        val autostartLabel = stringResource(R.string.alarms_action_autostart)
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isOneUi) {
                                OneUiPillButton(
                                    text = configureLabel,
                                    primary = true,
                                    compact = true,
                                    onClick = onOpenBatteryOptimization
                                )
                                if (isXiaomiFamily) {
                                    OneUiPillButton(
                                        text = autostartLabel,
                                        compact = true,
                                        onClick = onOpenXiaomiAutostart
                                    )
                                }
                            } else {
                                TextButton(onClick = onOpenBatteryOptimization) {
                                    Text(configureLabel)
                                }
                                if (isXiaomiFamily) {
                                    TextButton(onClick = onOpenXiaomiAutostart) {
                                        Text(autostartLabel)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "scheduled_header") {
                    Text(
                        text = stringResource(R.string.alarms_scheduled_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (visibleAlarms.isEmpty()) {
                    item(key = "alarms_empty") {
                        val emptyContent: @Composable ColumnScope.() -> Unit = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Default.AlarmOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = stringResource(R.string.alarms_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.alarms_empty_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (isOneUi) {
                            OneUiFocusBlock(content = emptyContent)
                        } else {
                            OutlinedCard(
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp), content = emptyContent)
                            }
                        }
                    }
                } else {
                    items(visibleAlarms, key = { it.id }) { alarm ->
                        ActiveAlarmCard(
                            alarm = alarm,
                            nowMs = nowMs,
                            isOneUi = isOneUi,
                            onCancel = { onCancelAlarm(alarm) }
                        )
                    }
                    item(key = "persistence_note") {
                        Text(
                            text = stringResource(R.string.alarms_persistence_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }

                item(key = "commuter_divider") {
                    Spacer(Modifier.height(2.dp))
                    if (isOneUi) {
                        OneUiDottedDivider()
                    } else {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    }
                }

                item(key = "commuter_header") {
                    val sectionLabel = if (commuterTrains.isNotEmpty()) {
                        "${stringResource(R.string.alarms_commuter_section_title)} (${commuterTrains.size})"
                    } else {
                        stringResource(R.string.alarms_commuter_section_title)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { commuterExpanded = !commuterExpanded }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Train,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = sectionLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.weight(1f))
                        if (commuterExpanded) {
                            val addLabel = stringResource(R.string.alarms_commuter_add_btn)
                            if (isOneUi) {
                                OneUiPillButton(
                                    text = addLabel,
                                    icon = Icons.Default.Add,
                                    primary = true,
                                    compact = true,
                                    onClick = { showAddCommuterDialog = true }
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = { showAddCommuterDialog = true },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(addLabel)
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Icon(
                            imageVector = if (commuterExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (commuterExpanded) {
                    if (commuterTrains.isEmpty()) {
                        item(key = "commuter_empty") {
                            val emptyCommuterContent: @Composable ColumnScope.() -> Unit = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Train,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.alarms_commuter_empty_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (isOneUi) {
                                OneUiFocusBlock(content = emptyCommuterContent)
                            } else {
                                OutlinedCard(
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), content = emptyCommuterContent)
                                }
                            }
                        }
                    } else {
                        items(commuterTrains, key = { "comm_${it.id}" }) { sub ->
                            CommuterTrainManagementCard(
                                sub = sub,
                                isOneUi = isOneUi,
                                onPinToNowBar = { onPinCommuterTrain(sub) },
                                onUpdateSchedule = { daysMask, lead ->
                                    onUpdateCommuterSchedule(sub.id, daysMask, lead)
                                },
                                onRemove = { onRemoveCommuterTrain(sub.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddCommuterDialog) {
        AddCommuterTrainDialog(
            graph = graph,
            isOneUi = isOneUi,
            onAdd = { trainCode, fromStop, toStop, daysMask, depTimeHint, leadMinutes ->
                onAddCommuterTrain(trainCode, fromStop, toStop, daysMask, depTimeHint, leadMinutes)
                commuterExpanded = true
                showAddCommuterDialog = false
            },
            onDismiss = { showAddCommuterDialog = false }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            title = { Text(stringResource(R.string.alarms_clear_dialog_title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.alarms_clear_dialog_body,
                        visibleAlarms.size,
                        visibleAlarms.size
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearAll = false
                        onCancelAll()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(stringResource(R.string.alarms_sheet_clear_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text(stringResource(R.string.alarms_clear_keep))
                }
            }
        )
    }
}

@Composable
private fun CommuterTrainManagementCard(
    sub: CommuterTrainSubscription,
    isOneUi: Boolean,
    onPinToNowBar: () -> Unit,
    onUpdateSchedule: (daysMask: Int, reminderLeadMinutes: Int?) -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var expandedSchedule by remember(sub.id) { mutableStateOf(false) }
    val hasValidDepTime = remember(sub.depTimeHint) {
        CommuterTrainHelper.parseDepTimeHint(sub.depTimeHint) != null
    }
    val nextTrigger = remember(sub.daysMask, sub.depTimeHint, sub.reminderLeadMinutes) {
        CommuterTrainHelper.computeNextTrigger(sub)
    }

    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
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
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = stringResource(R.string.disruption_feed_remove_watch_cd),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val scheduleLabel = stringResource(
                if (expandedSchedule) R.string.common_done else R.string.disruption_feed_schedule_btn
            )
            val nowBarLabel = stringResource(R.string.widget_btn_nowbar)
            if (isOneUi) {
                OneUiPillButton(
                    text = scheduleLabel,
                    compact = true,
                    primary = expandedSchedule,
                    onClick = { expandedSchedule = !expandedSchedule }
                )
                OneUiPillButton(
                    text = nowBarLabel,
                    compact = true,
                    onClick = onPinToNowBar
                )
            } else {
                OutlinedButton(
                    onClick = { expandedSchedule = !expandedSchedule },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(scheduleLabel)
                }
                TextButton(
                    onClick = onPinToNowBar,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(nowBarLabel)
                }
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
            CommuterDaysSelector(
                daysMask = sub.daysMask,
                isOneUi = isOneUi,
                onMaskChange = { nextMask -> onUpdateSchedule(nextMask, sub.reminderLeadMinutes) }
            )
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
                CommuterLeadSelector(
                    selectedLeadMinutes = sub.reminderLeadMinutes,
                    isOneUi = isOneUi,
                    onSelectLead = { nextLead -> onUpdateSchedule(sub.daysMask, nextLead) }
                )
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
    }

    if (isOneUi) {
        OneUiFocusBlock(content = content)
    } else {
        OutlinedCard(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    }
}

@Composable
private fun CommuterDaysSelector(
    daysMask: Int,
    isOneUi: Boolean,
    onMaskChange: (Int) -> Unit
) {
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
                val selected = (daysMask and bit) != 0
                val toggleDay = {
                    val nextMask = if (selected) {
                        val candidate = daysMask and bit.inv()
                        if (candidate == 0) daysMask else candidate
                    } else {
                        daysMask or bit
                    }
                    if (nextMask != daysMask) {
                        onMaskChange(nextMask)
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
}

@Composable
private fun CommuterLeadSelector(
    selectedLeadMinutes: Int?,
    isOneUi: Boolean,
    onSelectLead: (Int?) -> Unit
) {
    val offLabel = stringResource(R.string.disruption_feed_lead_off)
    val unitMinLabel = stringResource(R.string.unit_min)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "lead_off") {
            val selected = selectedLeadMinutes == null
            if (isOneUi) {
                OneUiChipPill(
                    label = offLabel,
                    selected = selected,
                    onClick = { onSelectLead(null) }
                )
            } else {
                FilterChip(
                    selected = selected,
                    onClick = { onSelectLead(null) },
                    label = { Text(offLabel, maxLines = 1, softWrap = false) }
                )
            }
        }
        CommuterTrainHelper.REMINDER_LEAD_OPTIONS.forEach { leadMin ->
            item(key = "lead_$leadMin") {
                val selected = selectedLeadMinutes == leadMin
                val leadLabel = "$leadMin $unitMinLabel"
                if (isOneUi) {
                    OneUiChipPill(
                        label = leadLabel,
                        selected = selected,
                        onClick = { onSelectLead(leadMin) }
                    )
                } else {
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectLead(leadMin) },
                        label = { Text(leadLabel, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }
    }
}

private enum class AddCommuterMode { ROUTE, CODE }

@Composable
private fun AddCommuterTrainDialog(
    graph: GtfsGraph?,
    isOneUi: Boolean,
    onAdd: (
        trainCode: String,
        fromStopName: String,
        toStopName: String,
        daysMask: Int,
        depTimeHint: String,
        reminderLeadMinutes: Int?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(AddCommuterMode.ROUTE) }

    var fromQuery by remember { mutableStateOf("") }
    var toQuery by remember { mutableStateOf("") }
    var selectedFrom by remember { mutableStateOf<Stop?>(null) }
    var selectedTo by remember { mutableStateOf<Stop?>(null) }
    var codeQuery by remember { mutableStateOf("") }

    var selectedCandidate by remember { mutableStateOf<CommuterTrainCandidate?>(null) }
    var boardStopIdx by remember { mutableIntStateOf(0) }
    var alightStopIdx by remember { mutableIntStateOf(0) }
    var showBoardList by remember { mutableStateOf(false) }
    var showAlightList by remember { mutableStateOf(false) }

    var daysMask by remember { mutableIntStateOf(CommuterTrainHelper.WEEKDAYS_MASK) }
    var reminderLeadMinutes by remember { mutableStateOf<Int?>(null) }

    val fromSuggestions = remember(graph, fromQuery, selectedFrom) {
        if (graph == null || selectedFrom != null || fromQuery.trim().length < 2) {
            emptyList()
        } else {
            graph.searchStops(fromQuery, limit = 5)
        }
    }
    val toSuggestions = remember(graph, toQuery, selectedTo) {
        if (graph == null || selectedTo != null || toQuery.trim().length < 2) {
            emptyList()
        } else {
            graph.searchStops(toQuery, limit = 5)
        }
    }
    val routeCandidates = remember(graph, mode, selectedFrom, selectedTo) {
        if (graph == null || mode != AddCommuterMode.ROUTE || selectedFrom == null || selectedTo == null) {
            emptyList()
        } else {
            CommuterTrainHelper.findDirectTrainsBetween(
                graph = graph,
                fromStopIndex = selectedFrom!!.index,
                toStopIndex = selectedTo!!.index,
                limit = 40
            )
        }
    }
    val codeCandidates = remember(graph, mode, codeQuery) {
        if (graph == null || mode != AddCommuterMode.CODE || codeQuery.trim().length < 2) {
            emptyList()
        } else {
            CommuterTrainHelper.searchTrainsByCode(graph = graph, query = codeQuery, limit = 15)
        }
    }

    val resolvedSegment = remember(mode, selectedCandidate, boardStopIdx, alightStopIdx) {
        val c = selectedCandidate ?: return@remember null
        if (mode == AddCommuterMode.CODE && c.stopNames.size >= 2) {
            val safeBoard = boardStopIdx.coerceIn(0, c.stopNames.lastIndex - 1)
            val safeAlight = alightStopIdx.coerceIn(safeBoard + 1, c.stopNames.lastIndex)
            val depHint = c.stopDepSecs.getOrNull(safeBoard)?.let { formatGtfsTime(it) }
                ?: CommuterTrainHelper.formatCandidateDepTime(c.depSec)
            Triple(c.stopNames[safeBoard], c.stopNames[safeAlight], depHint)
        } else {
            Triple(c.fromStopName, c.toStopName, CommuterTrainHelper.formatCandidateDepTime(c.depSec))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alarms_commuter_dialog_title)) },
        text = {
            if (graph == null) {
                Text(
                    text = stringResource(R.string.alarms_commuter_add_gtfs_loading),
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val routeLabel = stringResource(R.string.alarms_commuter_mode_route)
                    val codeLabel = stringResource(R.string.alarms_commuter_mode_code)
                    if (isOneUi) {
                        OneUiOutlinedPillBar(modifier = Modifier.fillMaxWidth()) {
                            OneUiOutlinedPillItem(
                                selected = mode == AddCommuterMode.ROUTE,
                                onClick = {
                                    mode = AddCommuterMode.ROUTE
                                    selectedCandidate = null
                                },
                                label = routeLabel,
                                modifier = Modifier.weight(1f)
                            )
                            OneUiOutlinedPillItem(
                                selected = mode == AddCommuterMode.CODE,
                                onClick = {
                                    mode = AddCommuterMode.CODE
                                    selectedCandidate = null
                                },
                                label = codeLabel,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = mode == AddCommuterMode.ROUTE,
                                onClick = {
                                    mode = AddCommuterMode.ROUTE
                                    selectedCandidate = null
                                },
                                label = { Text(routeLabel, maxLines = 1, softWrap = false) }
                            )
                            FilterChip(
                                selected = mode == AddCommuterMode.CODE,
                                onClick = {
                                    mode = AddCommuterMode.CODE
                                    selectedCandidate = null
                                },
                                label = { Text(codeLabel, maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    if (mode == AddCommuterMode.ROUTE) {
                        OutlinedTextField(
                            value = fromQuery,
                            onValueChange = {
                                fromQuery = it
                                selectedFrom = null
                                selectedCandidate = null
                            },
                            label = { Text(stringResource(R.string.alarms_commuter_from_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (fromSuggestions.isNotEmpty()) {
                            StopSuggestionsBlock(fromSuggestions) { stop ->
                                selectedFrom = stop
                                fromQuery = stop.name
                                selectedCandidate = null
                            }
                        }

                        OutlinedTextField(
                            value = toQuery,
                            onValueChange = {
                                toQuery = it
                                selectedTo = null
                                selectedCandidate = null
                            },
                            label = { Text(stringResource(R.string.alarms_commuter_to_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (toSuggestions.isNotEmpty()) {
                            StopSuggestionsBlock(toSuggestions) { stop ->
                                selectedTo = stop
                                toQuery = stop.name
                                selectedCandidate = null
                            }
                        }

                        if (selectedFrom != null && selectedTo != null) {
                            Text(
                                text = stringResource(R.string.alarms_commuter_select_train),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (routeCandidates.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.alarms_commuter_no_direct_trains),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 170.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    routeCandidates.forEach { candidate ->
                                        val isSelected = selectedCandidate?.tripIndex == candidate.tripIndex &&
                                            selectedCandidate?.depSec == candidate.depSec
                                        val depText = CommuterTrainHelper.formatCandidateDepTime(candidate.depSec)
                                        val arrText = CommuterTrainHelper.formatCandidateDepTime(candidate.arrSec)
                                        CandidateSelectRow(
                                            title = "$depText → $arrText • ${candidate.trainCode}",
                                            subtitle = CommuterTrainHelper.formatDays(context, candidate.daysMask),
                                            selected = isSelected,
                                            onClick = {
                                                selectedCandidate = candidate
                                                daysMask = candidate.daysMask
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = codeQuery,
                            onValueChange = {
                                codeQuery = it
                                selectedCandidate = null
                            },
                            label = { Text(stringResource(R.string.alarms_commuter_code_label)) },
                            placeholder = { Text(stringResource(R.string.alarms_commuter_code_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (codeQuery.trim().length >= 2 && selectedCandidate == null) {
                            if (codeCandidates.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.alarms_commuter_no_code_matches),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 170.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    codeCandidates.forEach { candidate ->
                                        val depText = CommuterTrainHelper.formatCandidateDepTime(candidate.depSec)
                                        CandidateSelectRow(
                                            title = "${candidate.trainCode} • ${candidate.fromStopName} → ${candidate.toStopName}",
                                            subtitle = "$depText • ${CommuterTrainHelper.formatDays(context, candidate.daysMask)}",
                                            selected = false,
                                            onClick = {
                                                selectedCandidate = candidate
                                                daysMask = candidate.daysMask
                                                boardStopIdx = 0
                                                alightStopIdx = (candidate.stopNames.size - 1).coerceAtLeast(0)
                                                showBoardList = false
                                                showAlightList = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        val chosen = selectedCandidate
                        if (chosen != null && chosen.stopNames.size >= 2) {
                            val safeBoard = boardStopIdx.coerceIn(0, chosen.stopNames.lastIndex - 1)
                            val safeAlight = alightStopIdx.coerceIn(safeBoard + 1, chosen.stopNames.lastIndex)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = chosen.trainCode,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { selectedCandidate = null }) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            }
                            Text(
                                text = stringResource(R.string.alarms_commuter_select_segment),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            CandidateSelectRow(
                                title = "${stringResource(R.string.alarms_commuter_from_label)}: ${chosen.stopNames[safeBoard]}",
                                subtitle = chosen.stopDepSecs.getOrNull(safeBoard)?.let { formatGtfsTime(it) }.orEmpty(),
                                selected = showBoardList,
                                onClick = {
                                    showBoardList = !showBoardList
                                    showAlightList = false
                                }
                            )
                            if (showBoardList) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 140.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (idx in 0 until chosen.stopNames.lastIndex) {
                                        val timeHint = chosen.stopDepSecs.getOrNull(idx)?.let { formatGtfsTime(it) }.orEmpty()
                                        CandidateSelectRow(
                                            title = chosen.stopNames[idx],
                                            subtitle = timeHint,
                                            selected = idx == safeBoard,
                                            onClick = {
                                                boardStopIdx = idx
                                                if (alightStopIdx <= idx) {
                                                    alightStopIdx = chosen.stopNames.lastIndex
                                                }
                                                showBoardList = false
                                            }
                                        )
                                    }
                                }
                            }
                            CandidateSelectRow(
                                title = "${stringResource(R.string.alarms_commuter_to_label)}: ${chosen.stopNames[safeAlight]}",
                                subtitle = "",
                                selected = showAlightList,
                                onClick = {
                                    showAlightList = !showAlightList
                                    showBoardList = false
                                }
                            )
                            if (showAlightList) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 140.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (idx in (safeBoard + 1)..chosen.stopNames.lastIndex) {
                                        val timeHint = chosen.stopDepSecs.getOrNull(idx)?.let { formatGtfsTime(it) }.orEmpty()
                                        CandidateSelectRow(
                                            title = chosen.stopNames[idx],
                                            subtitle = timeHint,
                                            selected = idx == safeAlight,
                                            onClick = {
                                                alightStopIdx = idx
                                                showAlightList = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (selectedCandidate != null && resolvedSegment != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        Text(
                            text = stringResource(R.string.disruption_feed_active_weekdays),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        CommuterDaysSelector(
                            daysMask = daysMask,
                            isOneUi = isOneUi,
                            onMaskChange = { daysMask = it }
                        )
                        Text(
                            text = stringResource(R.string.disruption_feed_recurring_dep_alert),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        CommuterLeadSelector(
                            selectedLeadMinutes = reminderLeadMinutes,
                            isOneUi = isOneUi,
                            onSelectLead = { reminderLeadMinutes = it }
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (graph != null) {
                val chosen = selectedCandidate
                val segment = resolvedSegment
                Button(
                    enabled = chosen != null && segment != null,
                    onClick = {
                        if (chosen != null && segment != null) {
                            onAdd(
                                chosen.trainCode,
                                segment.first,
                                segment.second,
                                daysMask,
                                segment.third,
                                reminderLeadMinutes
                            )
                        }
                    }
                ) {
                    Text(stringResource(R.string.alarms_commuter_add_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
private fun StopSuggestionsBlock(
    suggestions: List<Stop>,
    onSelect: (Stop) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            suggestions.forEach { stop ->
                Text(
                    text = stop.name,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(stop) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun CandidateSelectRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
private fun ActiveAlarmCard(
    alarm: ScheduledTripAlarm,
    nowMs: Long,
    isOneUi: Boolean,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val isWakeup = alarm.kind == TripAlarmKind.ARRIVAL_WAKEUP
    val kindLabel = stringResource(if (isWakeup) R.string.alarm_kind_wakeup else R.string.alarm_kind_departure)
    val kindIcon = if (isWakeup) Icons.Default.Alarm else Icons.Default.NotificationsActive
    val activationClock = TripAlarmLogic.formatClockTime(alarm.triggerAtMillis)
    val activationFull = TripAlarmLogic.formatFullActivationDateTime(context, alarm.triggerAtMillis)
    val countdown = TripAlarmLogic.formatCountdown(context, alarm.triggerAtMillis, nowMs)
    val targetTime = TripAlarmLogic.formatClockTime(alarm.targetEventMillis)
    val recurringSuffix = if (alarm.commuterSubscriptionId != null && alarm.commuterDaysMask != 0) {
        stringResource(R.string.alarms_recurring_suffix, CommuterTrainHelper.formatDays(context, alarm.commuterDaysMask))
    } else {
        ""
    }
    val targetDesc = stringResource(
        if (isWakeup) R.string.alarms_target_arrival else R.string.alarms_target_departure,
        alarm.stationName,
        targetTime,
        alarm.leadMinutes,
        recurringSuffix
    )

    val cardContent: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isWakeup) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                },
                contentColor = if (isWakeup) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = kindIcon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = kindLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (alarm.trainCode.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = alarm.trainCode,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            ) {
                Text(
                    text = countdown,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = activationClock,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.alarms_activates_at, activationFull),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (alarm.routeTitle.isNotBlank()) {
                    Text(
                        text = alarm.routeTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = targetDesc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            val cancelLabel = stringResource(R.string.common_cancel)
            if (isOneUi) {
                OneUiPillButton(
                    text = cancelLabel,
                    icon = Icons.Default.Close,
                    destructive = true,
                    compact = true,
                    onClick = onCancel
                )
            } else {
                OutlinedButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(cancelLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    if (isOneUi) {
        OneUiFocusBlock(content = cardContent)
    } else {
        OutlinedCard(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = cardContent
            )
        }
    }
}
