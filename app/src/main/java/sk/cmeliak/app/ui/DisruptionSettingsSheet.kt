package sk.cmeliak.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.trip.DisruptionSettings
import sk.cmeliak.app.trip.DisruptionSourceSlot
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiDottedDivider
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.ui.theme.OneUiPillButton
import sk.cmeliak.app.ui.theme.OneUiSettingsGroup
import sk.cmeliak.app.ui.theme.OneUiSwitch
import sk.cmeliak.app.ui.theme.OneUiSwitchRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisruptionSettingsSheet(
    disruptionSettings: DisruptionSettings,
    disruptionsCount: Int,
    onSave: (DisruptionSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val haptic = LocalHapticFeedback.current
    var slovakiaOnly by remember(disruptionSettings) { mutableStateOf(disruptionSettings.slovakiaOnly) }
    var sourceConfigs by remember(disruptionSettings) { mutableStateOf(disruptionSettings.sources) }

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Zdroje mimoriadností (RSS / JSON)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Aktuálne načítaných $disruptionsCount hlásení",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isOneUi) {
                OneUiSettingsGroup {
                    OneUiSwitchRow(
                        title = "Len Slovensko (spoje cez SK)",
                        checked = slovakiaOnly,
                        onCheckedChange = { slovakiaOnly = it }
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Len Slovensko (spoje cez SK)",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = slovakiaOnly, onCheckedChange = { slovakiaOnly = it })
                }
            }

            val sourcesList: @Composable ColumnScope.() -> Unit = {
                sourceConfigs.forEachIndexed { index, cfg ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cfg.slot.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when {
                                        cfg.slot == DisruptionSourceSlot.CUSTOM -> "Nezávislý hook pre vlastný RSS/JSON backend"
                                        cfg.url.isNotBlank() -> cfg.url
                                        else -> "Pridaj RSS alebo JSON URL pre tohto dopravcu"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            if (isOneUi) {
                                OneUiSwitch(
                                    checked = cfg.enabled,
                                    onCheckedChange = { checked ->
                                        sourceConfigs = sourceConfigs.toMutableList().apply {
                                            this[index] = cfg.copy(enabled = checked)
                                        }
                                    }
                                )
                            } else {
                                Switch(
                                    checked = cfg.enabled,
                                    onCheckedChange = { checked ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        sourceConfigs = sourceConfigs.toMutableList().apply {
                                            this[index] = cfg.copy(enabled = checked)
                                        }
                                    }
                                )
                            }
                        }
                        if (cfg.enabled) {
                            OutlinedTextField(
                                value = cfg.url,
                                onValueChange = { newUrl ->
                                    sourceConfigs = sourceConfigs.toMutableList().apply {
                                        this[index] = cfg.copy(url = newUrl)
                                    }
                                },
                                label = { Text("RSS / JSON URL (${cfg.slot.label})") },
                                placeholder = {
                                    Text(cfg.slot.defaultUrl.ifBlank { "https://server.sk/feed.json" })
                                },
                                singleLine = true,
                                shape = if (isOneUi) RoundedCornerShape(16.dp) else OutlinedTextFieldDefaults.shape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (isOneUi && index < sourceConfigs.lastIndex) {
                            Spacer(Modifier.height(6.dp))
                            OneUiInsetDivider(modifier = Modifier.padding(horizontal = 0.dp))
                        }
                    }
                }
            }

            if (isOneUi) {
                OneUiDottedDivider()
                OneUiFocusBlock(header = "Dopravcovia a vlastný hook", content = sourcesList)
                OneUiDottedDivider()
            } else {
                sourcesList()
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Podporuje RSS/XML aj JSON ({items:[{text,trains,delayMinutes,severity}]}).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                if (isOneUi) {
                    OneUiPillButton(
                        text = "Uložiť",
                        primary = true,
                        onClick = {
                            onSave(
                                DisruptionSettings(
                                    slovakiaOnly = slovakiaOnly,
                                    sources = sourceConfigs
                                )
                            )
                            onDismiss()
                        }
                    )
                } else {
                    Button(
                        onClick = {
                            onSave(
                                DisruptionSettings(
                                    slovakiaOnly = slovakiaOnly,
                                    sources = sourceConfigs
                                )
                            )
                            onDismiss()
                        }
                    ) {
                        Text("Uložiť")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
