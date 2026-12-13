package sk.cmeliak.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.*
import sk.cmeliak.app.tickets.LegRouteOverride
import sk.cmeliak.app.tickets.TripRouteOverride
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiCheckbox
import sk.cmeliak.app.ui.theme.OneUiChipPill
import sk.cmeliak.app.ui.theme.OneUiFloatingModalSheet
import sk.cmeliak.app.ui.theme.OneUiFocusBlock
import sk.cmeliak.app.ui.theme.OneUiPillButton

/**
 * Allows shortening legs (selecting active stop range), disabling overlapping/unused legs,
 * or replacing a leg with an alternative train from the offline GTFS timetable.
 * Affects ONLY the in-app route itinerary and Now Bar notification; original ticket & Aztec code stay intact.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RouteEditorSheet(
    routeKey: String,
    baseModel: ItineraryModel,
    initialOverride: TripRouteOverride?,
    overlapWarning: String? = null,
    graph: GtfsGraph?,
    onSave: (TripRouteOverride) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val initialByIdx = remember(initialOverride) {
        initialOverride?.legOverrides?.associateBy { it.legIndex }.orEmpty()
    }
    val draftMap = remember(routeKey, baseModel, initialOverride) {
        mutableStateMapOf<Int, LegRouteOverride>().apply {
            baseModel.legs.indices.forEach { idx ->
                put(idx, initialByIdx[idx] ?: LegRouteOverride(legIndex = idx, enabled = true))
            }
        }
    }
    var pickingReplacementForLeg by remember { mutableStateOf<Int?>(null) }
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI

    OneUiFloatingModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (isOneUi) 0.84f else 0.88f)
                .padding(horizontal = 16.dp)
                .then(if (isOneUi) Modifier else Modifier.navigationBarsPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.EditRoad, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (overlapWarning != null) R.string.route_editor_title_overlap else R.string.route_editor_title
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.route_editor_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (overlapWarning != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = stringResource(R.string.route_editor_overlap_instruction, overlapWarning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                baseModel.legs.forEachIndexed { idx, baseLeg ->
                    val ov = draftMap[idx] ?: LegRouteOverride(legIndex = idx, enabled = true)
                    val previewLeg = remember(baseLeg, ov, graph) {
                        sk.cmeliak.app.tickets.RouteOverrideEngine.applyOverrides(
                            baseModel = baseModel.copy(legs = listOf(baseLeg)),
                            override = TripRouteOverride(routeKey, listOf(ov.copy(legIndex = 0, enabled = true))),
                            graph = graph
                        ).legs.firstOrNull() ?: baseLeg
                    }

                    val legCardContent: @Composable ColumnScope.() -> Unit = {
                        Column(
                            modifier = if (isOneUi) Modifier else Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isOneUi) {
                                    OneUiCheckbox(
                                        checked = ov.enabled,
                                        onCheckedChange = { checked ->
                                            draftMap[idx] = ov.copy(enabled = checked)
                                        }
                                    )
                                    Spacer(Modifier.width(10.dp))
                                } else {
                                    Checkbox(
                                        checked = ov.enabled,
                                        onCheckedChange = { checked ->
                                            draftMap[idx] = ov.copy(enabled = checked)
                                        }
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(previewLeg.carrier.brandBgArgb),
                                    contentColor = Color(previewLeg.carrier.brandFgArgb),
                                    border = previewLeg.carrier.brandBorderArgb?.let { BorderStroke(1.dp, Color(it)) }
                                ) {
                                    Text(
                                        text = previewLeg.trainCode,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${previewLeg.fromName} → ${previewLeg.toName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (ov.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val timeRange = listOf(previewLeg.depTime, previewLeg.arrTime)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" → ")
                                    if (timeRange.isNotBlank()) {
                                        Text(
                                            text = if (ov.replacementTrainCode != null) {
                                                stringResource(R.string.route_editor_replacement_time, timeRange)
                                            } else {
                                                timeRange
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            if (ov.enabled) {
                                // Stop checkboxes / chips to shorten board/alight stations
                                if (previewLeg.allStops.size >= 2) {
                                    val curBoardIdx = previewLeg.allStops.indexOfFirst { it.isBoardStop }.coerceAtLeast(0)
                                    val curAlightIdx = previewLeg.allStops.indexOfLast { it.isAlightStop }
                                        .let { if (it > curBoardIdx) it else previewLeg.allStops.lastIndex }

                                    Text(
                                        text = stringResource(R.string.route_editor_stops_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        previewLeg.allStops.forEachIndexed { sIdx, st ->
                                            val isSelected = sIdx in curBoardIdx..curAlightIdx
                                            val t = st.departureTime.ifBlank { st.arrivalTime }
                                            val stopLabel = if (t.isNotBlank()) "${st.name} ($t)" else st.name
                                            val onStopClick = {
                                                val (newBoard, newAlight) = computeNextStopSpan(
                                                    clickedIdx = sIdx,
                                                    curBoard = curBoardIdx,
                                                    curAlight = curAlightIdx,
                                                    totalCount = previewLeg.allStops.size
                                                )
                                                draftMap[idx] = ov.copy(
                                                    customBoardStopName = previewLeg.allStops[newBoard].name,
                                                    customAlightStopName = previewLeg.allStops[newAlight].name
                                                )
                                            }
                                            if (isOneUi) {
                                                OneUiChipPill(
                                                    selected = isSelected,
                                                    label = stopLabel,
                                                    onClick = onStopClick
                                                )
                                            } else {
                                                FilterChip(
                                                    selected = isSelected,
                                                    onClick = onStopClick,
                                                    label = { Text(stopLabel) }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Replace leg with another GTFS train
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (graph != null) {
                                        val replaceBtnText = stringResource(
                                            if (pickingReplacementForLeg == idx) {
                                                R.string.route_editor_hide_replacements
                                            } else {
                                                R.string.route_editor_replace_train
                                            }
                                        )
                                        if (isOneUi) {
                                            OneUiPillButton(
                                                text = replaceBtnText,
                                                icon = Icons.Default.SwapHoriz,
                                                outlined = true,
                                                compact = true,
                                                onClick = {
                                                    pickingReplacementForLeg = if (pickingReplacementForLeg == idx) null else idx
                                                }
                                            )
                                        } else {
                                            OutlinedButton(
                                                onClick = {
                                                    pickingReplacementForLeg = if (pickingReplacementForLeg == idx) null else idx
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    replaceBtnText,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                    if (ov.replacementTrainCode != null || ov.customBoardStopName != null || ov.customAlightStopName != null) {
                                        val resetLegLabel = stringResource(R.string.route_editor_reset_leg)
                                        if (isOneUi) {
                                            OneUiPillButton(
                                                text = resetLegLabel,
                                                compact = true,
                                                onClick = {
                                                    draftMap[idx] = LegRouteOverride(legIndex = idx, enabled = true)
                                                    if (pickingReplacementForLeg == idx) pickingReplacementForLeg = null
                                                }
                                            )
                                        } else {
                                            TextButton(
                                                onClick = {
                                                    draftMap[idx] = LegRouteOverride(legIndex = idx, enabled = true)
                                                    if (pickingReplacementForLeg == idx) pickingReplacementForLeg = null
                                                }
                                            ) {
                                                Text(resetLegLabel)
                                            }
                                        }
                                    }
                                }

                                // Inline GTFS alternative train picker
                                if (pickingReplacementForLeg == idx && graph != null) {
                                    val alternatives = remember(previewLeg.fromName, previewLeg.toName, baseModel.tripDate) {
                                        findAlternativeTrainsForLeg(
                                            graph = graph,
                                            fromName = previewLeg.fromName,
                                            toName = previewLeg.toName,
                                            date = baseModel.tripDate,
                                            referenceDepTime = previewLeg.depTime
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.route_editor_alternatives_header, previewLeg.fromName, previewLeg.toName),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (alternatives.isEmpty()) {
                                                Text(
                                                    text = stringResource(R.string.route_editor_no_alternatives),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            } else {
                                                alternatives.forEach { alt ->
                                                    val carrier = Carrier.detect(alt.trip.route, alt.trainLabel, alt.trip.headsign)
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable {
                                                                draftMap[idx] = ov.copy(
                                                                    enabled = true,
                                                                    customBoardStopName = null,
                                                                    customAlightStopName = null,
                                                                    replacementTrainCode = alt.trainLabel,
                                                                    replacementTrainName = alt.trip.route.longName,
                                                                    replacementAgencyName = alt.trip.route.agencyName,
                                                                    replacementFromName = alt.fromStop.name,
                                                                    replacementToName = alt.toStop.name,
                                                                    replacementDepTime = formatGtfsTime(alt.depSec),
                                                                    replacementArrTime = formatGtfsTime(alt.arrSec)
                                                                )
                                                                pickingReplacementForLeg = null
                                                            }
                                                            .padding(vertical = 6.dp, horizontal = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = Color(carrier.brandBgArgb),
                                                            contentColor = Color(carrier.brandFgArgb),
                                                            border = carrier.brandBorderArgb?.let { BorderStroke(1.dp, Color(it)) }
                                                        ) {
                                                            Text(
                                                                text = alt.trainLabel,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                        Text(
                                                            text = "${formatGtfsTime(alt.depSec)} → ${formatGtfsTime(alt.arrSec)}",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Icon(
                                                            Icons.Default.ChevronRight,
                                                            contentDescription = stringResource(R.string.route_editor_select_train_cd),
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isOneUi) {
                        OneUiFocusBlock(content = legCardContent)
                    } else {
                        OutlinedCard(modifier = Modifier.fillMaxWidth(), content = legCardContent)
                    }
                }
            }

            val enabledCount = draftMap.values.count { it.enabled }
            val resetAllLabel = stringResource(R.string.route_editor_reset_all)
            val saveRouteLabel = stringResource(R.string.route_editor_save_route, enabledCount)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isOneUi) {
                    OneUiPillButton(
                        text = resetAllLabel,
                        outlined = true,
                        onClick = {
                            onReset()
                            onDismiss()
                        }
                    )
                    OneUiPillButton(
                        text = saveRouteLabel,
                        primary = true,
                        enabled = enabledCount > 0,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val overrides = baseModel.legs.indices.map { i ->
                                draftMap[i] ?: LegRouteOverride(legIndex = i, enabled = true)
                            }
                            onSave(TripRouteOverride(routeKey, overrides))
                            onDismiss()
                        }
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            onReset()
                            onDismiss()
                        }
                    ) {
                        Text(resetAllLabel)
                    }
                    Button(
                        onClick = {
                            val overrides = baseModel.legs.indices.map { i ->
                                draftMap[i] ?: LegRouteOverride(legIndex = i, enabled = true)
                            }
                            onSave(TripRouteOverride(routeKey, overrides))
                            onDismiss()
                        },
                        enabled = enabledCount > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(saveRouteLabel)
                    }
                }
            }
        }
    }
}

internal fun computeNextStopSpan(
    clickedIdx: Int,
    curBoard: Int,
    curAlight: Int,
    totalCount: Int
): Pair<Int, Int> {
    if (totalCount < 2) return 0 to (totalCount - 1).coerceAtLeast(0)
    return when {
        // Clicking before board extends boarding earlier
        clickedIdx < curBoard -> clickedIdx to curAlight
        // Clicking after alight extends alighting later
        clickedIdx > curAlight -> curBoard to clickedIdx
        // Clicking current board shrinks from start by 1 (if span >= 2 stops)
        clickedIdx == curBoard && curAlight - curBoard >= 2 -> (curBoard + 1) to curAlight
        // Clicking current alight shrinks from end by 1 (if span >= 2 stops)
        clickedIdx == curAlight && curAlight - curBoard >= 2 -> curBoard to (curAlight - 1)
        // Clicking an interior stop trims the closer side so user can quickly shorten start or end
        else -> {
            val distFromBoard = clickedIdx - curBoard
            val distFromAlight = curAlight - clickedIdx
            if (distFromBoard <= distFromAlight && clickedIdx < curAlight) {
                clickedIdx to curAlight
            } else if (clickedIdx > curBoard) {
                curBoard to clickedIdx
            } else {
                curBoard to curAlight
            }
        }
    }
}

private fun findAlternativeTrainsForLeg(
    graph: GtfsGraph,
    fromName: String,
    toName: String,
    date: java.time.LocalDate,
    referenceDepTime: String
): List<JourneyLeg.TrainLeg> {
    val orig = graph.searchStops(fromName, 1).firstOrNull() ?: return emptyList()
    val dest = graph.searchStops(toName, 1).firstOrNull() ?: return emptyList()
    if (orig.index == dest.index) return emptyList()
    val refSec = if (referenceDepTime.contains(':')) {
        (parseGtfsTimeToSec(referenceDepTime) - 30 * 60).coerceAtLeast(0)
    } else 0
    val router = graph.sharedRouter
    return router.search(
        originStopIndex = orig.index,
        destStopIndex = dest.index,
        date = date,
        earliestDepSec = refSec,
        maxResults = 8,
        directOnly = true
    ).journeys.mapNotNull { it.legs.firstOrNull() as? JourneyLeg.TrainLeg }
}
