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
                val delayMs = (spec.segmentDelays[idx] ?: 0).coerceIn(0, 240) * 60_000L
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
                (spec.segmentDelays[segIdx] ?: 0).coerceIn(0, 240) * 60_000L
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
            (spec.segmentDelays[targetTrainIdx] ?: 0).coerceIn(0, 240)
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
            val delayMin = (segmentDelays[i] ?: 0).coerceIn(0, 240)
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

        val clamped = exactMinutes.coerceIn(0, 240)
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
}
