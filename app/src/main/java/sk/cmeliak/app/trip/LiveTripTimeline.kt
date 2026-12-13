package sk.cmeliak.app.trip

data class MissedConnectionAlert(
    val delayedTrainLabel: String,
    val delayMinutes: Int,
    val missedTrainLabel: String,
    val hubStationName: String,
    val destinationName: String,
    val delayedArrivalEpochMs: Long,
    val nextDepartureEpochMs: Long,
    val overlapMinutes: Int,
    val key: String
)

data class ResolvedLiveTrip(
    val segments: List<LiveSegment>,
    val stops: List<LiveStopEvent>,
    val activeSegmentIndex: Int?,
    val nextSegmentIndex: Int?,
    val delayTargetSegmentIndex: Int?,
    val delayTargetTrainLabel: String?,
    val activeDisplayDelayMinutes: Int,
    val tripStartMs: Long,
    val tripEndMs: Long,
    val missedConnection: MissedConnectionAlert? = null
) {
    val activeSegment: LiveSegment?
        get() = activeSegmentIndex?.let { segments.getOrNull(it) }

    val nextSegment: LiveSegment?
        get() = nextSegmentIndex?.let { segments.getOrNull(it) }
}

data class ProgressBarSegmentSpec(
    val length: Int,
    val colorInt: Int,
    val isTransfer: Boolean
)

data class LiveProgressBarLayout(
    val segments: List<ProgressBarSegmentSpec>,
    val pointPositions: List<Int>,
    val totalUnits: Int,
    val currentProgressUnits: Int
)

/**
 * Pure per-segment timeline & delay resolver for multi-leg train journeys.
 *
 * Key real-world rule:
 * - Delays NEVER carry over from one train leg to the next!
 * - Each train segment `i` is shifted ONLY by its own `segmentDelays[i]`.
 * - A transfer segment between train `i` and train `i+2` starts when train `i` actually arrives
 *   and ends when train `i+2` departs (with its own delay, defaulting to 0 min).
 * - The instant train `i` reaches its effective arrival time, the active phase advances to the
 *   transfer / next train and displayed delay resets to the next train's own delay (0 min by default).
 */
object LiveTripTimeline {

    /** Rounded up from the documented ZSSK record (Os 3429, May 2019, 472 min -> 480 min / 8 h). */
    const val MAX_DELAY_MINUTES = 480
    const val DELAY_CONTROLS_WINDOW_MINUTES = 60
    const val SHORT_TRANSFER_MAX_MINUTES = 5
    const val AUTO_STOP_AFTER_ARRIVAL_MS = 10 * 60_000L

    /**
     * Next timestamp strictly after [nowMs] when the live trip notification changes stop/segment/delay
     * phase or should auto-finish after final arrival. Used to wake OEM-throttled CPUs via AlarmManager.
     */
    fun nextNotificationMilestoneEpochMs(resolved: ResolvedLiveTrip, nowMs: Long): Long? {
        if (resolved.segments.isEmpty()) return null
        val candidates = ArrayList<Long>(resolved.segments.size * 2 + resolved.stops.size + 2)
        if (resolved.tripStartMs > nowMs) {
            candidates.add(resolved.tripStartMs)
        }
        resolved.segments.forEach { seg ->
            if (seg.startEpochMs > nowMs) candidates.add(seg.startEpochMs)
            if (seg.endEpochMs > nowMs) candidates.add(seg.endEpochMs)
        }
        resolved.stops.forEach { st ->
            if (!st.isBoardStop && st.epochMs > nowMs) {
                candidates.add(st.epochMs)
            }
        }
        val autoStopMs = resolved.tripEndMs + AUTO_STOP_AFTER_ARRIVAL_MS
        if (autoStopMs > nowMs) {
            candidates.add(autoStopMs)
        }
        return candidates.minOrNull()
    }

    /** Delay controls stay hidden when 60 or more minutes remain before the first train departs. */
    fun shouldShowDelayControls(
        firstTrainStartEpochMs: Long?,
        nowMs: Long,
        isDemo: Boolean = false
    ): Boolean {
        if (isDemo) return true
        if (firstTrainStartEpochMs == null || firstTrainStartEpochMs <= 0L) return true
        return (firstTrainStartEpochMs - nowMs) < DELAY_CONTROLS_WINDOW_MINUTES * 60_000L
    }

    fun buildTripMatchKey(
        originName: String,
        destinationName: String,
        firstTrainStartEpochMs: Long,
        trainLabels: List<String>
    ): String {
        val depMinute = firstTrainStartEpochMs / 60_000L
        val trains = trainLabels
            .map { it.trim().uppercase() }
            .filter { it.isNotBlank() }
            .joinToString(",")
        return "${originName.trim().lowercase()}|${destinationName.trim().lowercase()}|$depMinute|$trains"
    }

    fun resolve(spec: LiveTripSpec, nowMs: Long): ResolvedLiveTrip {
        if (spec.segments.isEmpty()) {
            return ResolvedLiveTrip(
                segments = emptyList(),
                stops = emptyList(),
                activeSegmentIndex = null,
                nextSegmentIndex = null,
                delayTargetSegmentIndex = null,
                delayTargetTrainLabel = null,
                activeDisplayDelayMinutes = 0,
                tripStartMs = nowMs,
                tripEndMs = nowMs
            )
        }

        // 1. Shift each train segment independently by its own delay (zero carry-over!)
        val resolvedSegs = spec.segments.mapIndexed { idx, seg ->
            if (seg.isTransfer) {
                seg
            } else {
                val delayMs = (spec.segmentDelays[idx] ?: 0).coerceIn(0, MAX_DELAY_MINUTES) * 60_000L
                seg.copy(
                    startEpochMs = seg.startEpochMs + delayMs,
                    endEpochMs = seg.endEpochMs + delayMs
                )
            }
        }.toMutableList()

        // 2. Recompute transfer windows strictly between adjacent trains' effective times
        for (i in resolvedSegs.indices) {
            if (!resolvedSegs[i].isTransfer) continue
            val prevEnd = if (i > 0) resolvedSegs[i - 1].endEpochMs else resolvedSegs[i].startEpochMs
            val nextStart = if (i < resolvedSegs.lastIndex) resolvedSegs[i + 1].startEpochMs else resolvedSegs[i].endEpochMs
            resolvedSegs[i] = resolvedSegs[i].copy(
                startEpochMs = prevEnd,
                endEpochMs = nextStart.coerceAtLeast(prevEnd)
            )
        }

        // 3. Shift every stop ONLY by its own train segment's delay
        val resolvedStops = spec.stops.map { st ->
            val segIdx = resolveStopSegmentIndex(st, spec.segments)
            val delayMs = if (segIdx >= 0) {
                (spec.segmentDelays[segIdx] ?: 0).coerceIn(0, MAX_DELAY_MINUTES) * 60_000L
            } else 0L
            st.copy(
                epochMs = st.epochMs + delayMs,
                departureEpochMs = st.departureEpochMs + delayMs,
                segmentIndex = segIdx
            )
        }

        val tripStartMs = resolvedSegs.first().startEpochMs
        val tripEndMs = resolvedSegs.last().endEpochMs

        // 4. Locate active segment using half-open [start, end) so arriving at Train 1's destination
        //    immediately ends Train 1 and transitions into the transfer / next train with 0 delay!
        val activeSegIdx: Int? = when {
            nowMs < tripStartMs -> null
            nowMs >= tripEndMs -> null
            else -> {
                // Prefer an active train segment if a zero-length transfer sits on the exact boundary
                val activeTrain = resolvedSegs.indices.firstOrNull { i ->
                    val s = resolvedSegs[i]
                    !s.isTransfer && nowMs >= s.startEpochMs && nowMs < s.endEpochMs
                }
                activeTrain ?: resolvedSegs.indices.firstOrNull { i ->
                    val s = resolvedSegs[i]
                    nowMs >= s.startEpochMs && nowMs < s.endEpochMs
                }
            }
        }

        val nextSegIdx: Int? = resolvedSegs.indices.firstOrNull { i ->
            resolvedSegs[i].startEpochMs > nowMs && (activeSegIdx == null || i > activeSegIdx)
        }

        // 5. Determine which train segment manual/GPS delay adjustments target right now:
        //    - Before departure: first train segment
        //    - On a train: that train segment
        //    - During a transfer: the UPCOMING train segment (never the completed previous train!)
        //    - After final arrival: null
        val targetTrainIdx: Int? = when {
            activeSegIdx != null && !resolvedSegs[activeSegIdx].isTransfer -> activeSegIdx
            activeSegIdx != null && resolvedSegs[activeSegIdx].isTransfer -> {
                ((activeSegIdx + 1) until resolvedSegs.size).firstOrNull { !resolvedSegs[it].isTransfer }
            }
            nowMs < tripStartMs -> resolvedSegs.indices.firstOrNull { !resolvedSegs[it].isTransfer }
            else -> null
        }

        val displayDelay = if (targetTrainIdx != null) {
            (spec.segmentDelays[targetTrainIdx] ?: 0).coerceIn(0, MAX_DELAY_MINUTES)
        } else 0

        val targetLabel = targetTrainIdx?.let { resolvedSegs[it].trainLabel }
        val missedConnection = detectMissedConnection(
            rawSegments = spec.segments,
            resolvedSegments = resolvedSegs,
            segmentDelays = spec.segmentDelays,
            finalTripDestination = spec.destinationName,
            nowMs = nowMs
        )

        return ResolvedLiveTrip(
            segments = resolvedSegs,
            stops = resolvedStops,
            activeSegmentIndex = activeSegIdx,
            nextSegmentIndex = nextSegIdx,
            delayTargetSegmentIndex = targetTrainIdx,
            delayTargetTrainLabel = targetLabel,
            activeDisplayDelayMinutes = displayDelay,
            tripStartMs = tripStartMs,
            tripEndMs = tripEndMs,
            missedConnection = missedConnection
        )
    }

    /**
     * Detects when a delayed train leg overlaps with (or leaves < 2 min before) the next connecting train.
     */
    private fun detectMissedConnection(
        rawSegments: List<LiveSegment>,
        resolvedSegments: List<LiveSegment>,
        segmentDelays: Map<Int, Int>,
        finalTripDestination: String,
        nowMs: Long
    ): MissedConnectionAlert? {
        for (i in resolvedSegments.indices) {
            val seg = resolvedSegments[i]
            if (seg.isTransfer) continue
            val delayMin = (segmentDelays[i] ?: 0).coerceIn(0, MAX_DELAY_MINUTES)
            if (delayMin <= 0) continue
            if (nowMs >= seg.endEpochMs) continue // Already arrived

            val nextTrainIdx = ((i + 1) until resolvedSegments.size).firstOrNull { !resolvedSegments[it].isTransfer }
                ?: continue
            val nextTrain = resolvedSegments[nextTrainIdx]
            val gapMs = nextTrain.startEpochMs - seg.endEpochMs
            if (gapMs < 2 * 60_000L) {
                val overlapMin = ((seg.endEpochMs - nextTrain.startEpochMs) / 60_000L).toInt().coerceAtLeast(0)
                val dest = nextTrain.toName.ifBlank { finalTripDestination }
                return MissedConnectionAlert(
                    delayedTrainLabel = seg.trainLabel,
                    delayMinutes = delayMin,
                    missedTrainLabel = nextTrain.trainLabel,
                    hubStationName = nextTrain.fromName.ifBlank { seg.toName },
                    destinationName = dest,
                    delayedArrivalEpochMs = seg.endEpochMs,
                    nextDepartureEpochMs = nextTrain.startEpochMs,
                    overlapMinutes = overlapMin,
                    key = "${i}_${nextTrainIdx}_${rawSegments[nextTrainIdx].trainLabel}"
                )
            }
        }
        return null
    }

    /** Returns updated LiveTripSpec with the active/upcoming train segment's delay set to `minutes`. */
    fun withDelayForCurrentOrTarget(
        spec: LiveTripSpec,
        nowMs: Long,
        exactMinutes: Int,
        explicitSegmentIndex: Int? = null
    ): Pair<LiveTripSpec, Int> {
        val resolved = resolve(spec, nowMs)
        val targetIdx = explicitSegmentIndex?.takeIf { it in spec.segments.indices && !spec.segments[it].isTransfer }
            ?: resolved.delayTargetSegmentIndex
            ?: return spec to 0

        val clamped = exactMinutes.coerceIn(0, MAX_DELAY_MINUTES)
        val updatedMap = spec.segmentDelays.toMutableMap()
        if (clamped == 0) {
            updatedMap.remove(targetIdx)
        } else {
            updatedMap[targetIdx] = clamped
        }
        val updatedSpec = spec.copy(segmentDelays = updatedMap)
        val after = resolve(updatedSpec, nowMs)
        return updatedSpec to after.activeDisplayDelayMinutes
    }

    /** Returns updated LiveTripSpec with the active/upcoming train segment's delay shifted by `deltaMinutes`. */
    fun withShiftedDelay(
        spec: LiveTripSpec,
        nowMs: Long,
        deltaMinutes: Int
    ): Pair<LiveTripSpec, Int> {
        val resolved = resolve(spec, nowMs)
        val targetIdx = resolved.delayTargetSegmentIndex ?: return spec to 0
        val current = spec.segmentDelays[targetIdx] ?: 0
        return withDelayForCurrentOrTarget(spec, nowMs, current + deltaMinutes, targetIdx)
    }

    fun resolveStopSegmentIndex(stop: LiveStopEvent, segments: List<LiveSegment>): Int {
        if (stop.segmentIndex in segments.indices && !segments[stop.segmentIndex].isTransfer) {
            return stop.segmentIndex
        }
        val byLabel = segments.indices.firstOrNull { i ->
            !segments[i].isTransfer && segments[i].trainLabel == stop.trainLabel
        }
        return byLabel ?: -1
    }

    /**
     * Converts a resolved multi-leg timeline into ProgressStyle bar segments and transfer points:
     * - Short transfers (<= 5 min or < 3% of total trip duration, plus back-to-back 0-min transfers)
     *   render ONLY as a Point marker without inflating the bar with an artificial grey sliver.
     * - Longer transfers/layovers render ONLY as a proportional bar segment without redundant Points.
     */
    fun buildProgressBarLayout(resolved: ResolvedLiveTrip, nowMs: Long): LiveProgressBarLayout {
        if (resolved.segments.isEmpty()) {
            return LiveProgressBarLayout(
                segments = emptyList(),
                pointPositions = emptyList(),
                totalUnits = 1,
                currentProgressUnits = 0
            )
        }

        val totalTripMin = ((resolved.tripEndMs - resolved.tripStartMs) / 60_000L).toInt().coerceAtLeast(1)
        var accUnits = 0
        var progress = 0
        val outSegments = ArrayList<ProgressBarSegmentSpec>(resolved.segments.size)
        val outPoints = LinkedHashSet<Int>()

        for (i in resolved.segments.indices) {
            val seg = resolved.segments[i]
            val rawMin = ((seg.endEpochMs - seg.startEpochMs) / 60_000L).toInt().coerceAtLeast(0)

            if (!seg.isTransfer) {
                if (i > 0 && !resolved.segments[i - 1].isTransfer && accUnits > 0) {
                    outPoints.add(accUnits)
                }
                val len = rawMin.coerceAtLeast(2)
                outSegments.add(
                    ProgressBarSegmentSpec(
                        length = len,
                        colorInt = seg.colorInt,
                        isTransfer = false
                    )
                )
                if (nowMs >= seg.endEpochMs) {
                    progress = accUnits + len
                } else if (nowMs >= seg.startEpochMs) {
                    val frac = (nowMs - seg.startEpochMs).toDouble() /
                        (seg.endEpochMs - seg.startEpochMs).coerceAtLeast(1L).toDouble()
                    progress = accUnits + (len * frac).toInt()
                }
                accUnits += len
            } else {
                val isShortTransfer = rawMin <= SHORT_TRANSFER_MAX_MINUTES || (rawMin * 100 < totalTripMin * 3)
                if (isShortTransfer) {
                    if (accUnits > 0) {
                        outPoints.add(accUnits)
                    }
                    if (nowMs >= seg.startEpochMs && nowMs < seg.endEpochMs) {
                        progress = accUnits
                    }
                } else {
                    val len = rawMin.coerceAtLeast(2)
                    outSegments.add(
                        ProgressBarSegmentSpec(
                            length = len,
                            colorInt = seg.colorInt,
                            isTransfer = true
                        )
                    )
                    if (nowMs >= seg.endEpochMs) {
                        progress = accUnits + len
                    } else if (nowMs >= seg.startEpochMs) {
                        val frac = (nowMs - seg.startEpochMs).toDouble() /
                            (seg.endEpochMs - seg.startEpochMs).coerceAtLeast(1L).toDouble()
                        progress = accUnits + (len * frac).toInt()
                    }
                    accUnits += len
                }
            }
        }

        val totalUnits = accUnits.coerceAtLeast(1)
        val finalProgress = when {
            nowMs <= resolved.tripStartMs -> 0
            nowMs >= resolved.tripEndMs -> totalUnits
            else -> progress.coerceIn(0, totalUnits)
        }
        val validPoints = outPoints.filter { it in 1 until totalUnits }

        return LiveProgressBarLayout(
            segments = outSegments,
            pointPositions = validPoints,
            totalUnits = totalUnits,
            currentProgressUnits = finalProgress
        )
    }
}
