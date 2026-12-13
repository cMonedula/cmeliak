package sk.cmeliak.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sk.cmeliak.app.R
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.ScheduledTripAlarm
import sk.cmeliak.app.trip.TripAlarmKind
import sk.cmeliak.app.trip.TripAlarmLogic
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiPillButton

@Composable
fun ActiveAlarmsSheet(
    alarms: List<ScheduledTripAlarm>,
    hasExactAlarmPermission: Boolean,
    isIgnoringBatteryOptimizations: Boolean = true,
    isXiaomiFamily: Boolean = false,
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
    var confirmClearAll by remember { mutableStateOf(false) }

    val subtitleText = if (visibleAlarms.isEmpty()) {
        stringResource(R.string.alarms_sheet_empty_subtitle)
    } else {
        stringResource(R.string.alarms_sheet_active_subtitle, visibleAlarms.size, wakeupCount, depCount)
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

            if (!hasExactAlarmPermission && visibleAlarms.isNotEmpty()) {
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

            if (!isIgnoringBatteryOptimizations && visibleAlarms.isNotEmpty()) {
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

            if (visibleAlarms.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val emptyContent: @Composable ColumnScope.() -> Unit = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.AlarmOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(38.dp)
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
                            Column(modifier = Modifier.padding(20.dp), content = emptyContent)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleAlarms, key = { it.id }) { alarm ->
                        ActiveAlarmCard(
                            alarm = alarm,
                            nowMs = nowMs,
                            isOneUi = isOneUi,
                            onCancel = { onCancelAlarm(alarm) }
                        )
                    }
                    item {
                        Text(
                            text = stringResource(R.string.alarms_persistence_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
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
