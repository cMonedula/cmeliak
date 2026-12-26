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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.R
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
    mapFocusMode: MapFocusMode = MapFocusMode.SK_ONLY,
    onSave: (DisruptionSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val haptic = LocalHapticFeedback.current
    var includeSlovakia by remember(disruptionSettings) { mutableStateOf(disruptionSettings.includeSlovakia) }
    var includeCzechia by remember(disruptionSettings) { mutableStateOf(disruptionSettings.includeCzechia) }
    var showMinorTrackClosures by remember(disruptionSettings) { mutableStateOf(disruptionSettings.showMinorTrackClosures) }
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
                        text = stringResource(R.string.disruption_settings_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.disruption_settings_loaded_count,
                            disruptionsCount,
                            disruptionsCount
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isOneUi) {
                OneUiSettingsGroup {
                    when (mapFocusMode) {
                        MapFocusMode.SK_ONLY -> {
                            OneUiSwitchRow(
                                title = stringResource(R.string.disruption_settings_sk_only),
                                checked = includeSlovakia && !includeCzechia,
                                onCheckedChange = { skOnly ->
                                    includeSlovakia = true
                                    includeCzechia = !skOnly
                                }
                            )
                        }
                        MapFocusMode.CZ_ONLY -> {
                            OneUiSwitchRow(
                                title = stringResource(R.string.disruption_settings_cz_only),
                                checked = includeCzechia && !includeSlovakia,
                                onCheckedChange = { czOnly ->
                                    includeCzechia = true
                                    includeSlovakia = !czOnly
                                }
                            )
                        }
                        MapFocusMode.CS_BOTH -> {
                            OneUiSwitchRow(
                                title = stringResource(R.string.disruption_settings_region_sk),
                                checked = includeSlovakia,
                                onCheckedChange = { checked ->
                                    if (checked || includeCzechia) includeSlovakia = checked
                                }
                            )
                            OneUiInsetDivider()
                            OneUiSwitchRow(
                                title = stringResource(R.string.disruption_settings_region_cz),
                                checked = includeCzechia,
                                onCheckedChange = { checked ->
                                    if (checked || includeSlovakia) includeCzechia = checked
                                }
                            )
                        }
                    }
                    OneUiInsetDivider()
                    OneUiSwitchRow(
                        title = stringResource(R.string.disruption_settings_minor_closures),
                        subtitle = stringResource(R.string.disruption_settings_minor_closures_desc),
                        checked = showMinorTrackClosures,
                        onCheckedChange = { showMinorTrackClosures = it }
                    )
                }
            } else {
                when (mapFocusMode) {
                    MapFocusMode.SK_ONLY -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.disruption_settings_sk_only),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = includeSlovakia && !includeCzechia,
                                onCheckedChange = { skOnly ->
                                    includeSlovakia = true
                                    includeCzechia = !skOnly
                                }
                            )
                        }
                    }
                    MapFocusMode.CZ_ONLY -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.disruption_settings_cz_only),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = includeCzechia && !includeSlovakia,
                                onCheckedChange = { czOnly ->
                                    includeCzechia = true
                                    includeSlovakia = !czOnly
                                }
                            )
                        }
                    }
                    MapFocusMode.CS_BOTH -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.disruption_settings_region_sk),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = includeSlovakia,
                                onCheckedChange = { checked ->
                                    if (checked || includeCzechia) includeSlovakia = checked
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.disruption_settings_region_cz),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = includeCzechia,
                                onCheckedChange = { checked ->
                                    if (checked || includeSlovakia) includeCzechia = checked
                                }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.disruption_settings_minor_closures),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            stringResource(R.string.disruption_settings_minor_closures_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = showMinorTrackClosures, onCheckedChange = { showMinorTrackClosures = it })
                }
            }

            val sourcesList: @Composable ColumnScope.() -> Unit = {
                sourceConfigs.forEachIndexed { index, cfg ->
                    val slotLabel = cfg.slot.localizedLabel(context)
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
                                    text = slotLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when {
                                        cfg.slot == DisruptionSourceSlot.CUSTOM -> stringResource(R.string.disruption_settings_custom_desc)
                                        cfg.url.isNotBlank() -> cfg.url
                                        else -> stringResource(R.string.disruption_settings_add_url)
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
                                label = { Text(stringResource(R.string.disruption_settings_url_label, slotLabel)) },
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
                OneUiFocusBlock(
                    header = stringResource(R.string.disruption_settings_carriers_header),
                    content = sourcesList
                )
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
                    text = stringResource(R.string.disruption_settings_format_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                val saveLabel = stringResource(R.string.common_save)
                if (isOneUi) {
                    OneUiPillButton(
                        text = saveLabel,
                        primary = true,
                        onClick = {
                            onSave(
                                DisruptionSettings(
                                    includeSlovakia = includeSlovakia,
                                    includeCzechia = includeCzechia,
                                    showMinorTrackClosures = showMinorTrackClosures,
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
                                    includeSlovakia = includeSlovakia,
                                    includeCzechia = includeCzechia,
                                    showMinorTrackClosures = showMinorTrackClosures,
                                    sources = sourceConfigs
                                )
                            )
                            onDismiss()
                        }
                    ) {
                        Text(saveLabel)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
