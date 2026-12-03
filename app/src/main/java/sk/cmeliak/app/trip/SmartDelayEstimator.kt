package sk.cmeliak.app.trip

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import sk.cmeliak.app.gtfs.haversineMeters
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

object SmartDelayPrefs {
    private const val PREFS = "cmeliak_smart_delay_prefs"
    private const val KEY_ENABLED = "smart_delay_gps_enabled"
    private const val KEY_MIN_CONFIDENCE = "smart_delay_min_confidence_pct"
    private const val KEY_MIN_DELAY_MINUTES = "smart_delay_min_delay_min"
    private const val KEY_EXACT_ALARMS_ENABLED = "smart_delay_exact_alarms_enabled"
    private const val KEY_ALLOW_IN_POWER_SAVE = "smart_delay_allow_power_save"
    private const val KEY_EXACT_IN_POWER_SAVE = "smart_delay_exact_alarms_power_save"

    const val DEFAULT_MIN_CONFIDENCE_PERCENT = 50
    const val MIN_CONFIDENCE_LOWER = 20
    const val MIN_CONFIDENCE_UPPER = 95

    const val DEFAULT_MIN_DELAY_MINUTES = 4
    const val MIN_DELAY_LOWER = 1
    const val MIN_DELAY_UPPER = 30

    fun hasFineLocation(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBackgroundLocation(context: Context): Boolean = hasFineLocation(context)

    fun hasAllRequiredPermissions(context: Context): Boolean = hasFineLocation(context)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false) &&
            hasAllRequiredPermissions(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        val effective = enabled && hasAllRequiredPermissions(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, effective)
            .apply()
    }

    fun getMinConfidencePercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_MIN_CONFIDENCE, DEFAULT_MIN_CONFIDENCE_PERCENT)
            .coerceIn(MIN_CONFIDENCE_LOWER, MIN_CONFIDENCE_UPPER)

    fun setMinConfidencePercent(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MIN_CONFIDENCE, percent.coerceIn(MIN_CONFIDENCE_LOWER, MIN_CONFIDENCE_UPPER))
            .apply()
    }

    fun getMinDelayMinutes(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_MIN_DELAY_MINUTES, DEFAULT_MIN_DELAY_MINUTES)
            .coerceIn(MIN_DELAY_LOWER, MIN_DELAY_UPPER)

    fun setMinDelayMinutes(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MIN_DELAY_MINUTES, minutes.coerceIn(MIN_DELAY_LOWER, MIN_DELAY_UPPER))
            .apply()
    }

    fun hasExactAlarmPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }

    fun isExactAlarmsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_EXACT_ALARMS_ENABLED, false) && hasExactAlarmPermission(context)

    fun setExactAlarmsEnabled(context: Context, enabled: Boolean) {
        val effective = enabled && hasExactAlarmPermission(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_EXACT_ALARMS_ENABLED, effective)
            .apply()
    }

    fun isAllowInPowerSave(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALLOW_IN_POWER_SAVE, false)

    fun setAllowInPowerSave(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALLOW_IN_POWER_SAVE, enabled)
            .apply()
    }

    fun isExactAlarmsInPowerSave(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_EXACT_IN_POWER_SAVE, false)

    fun setExactAlarmsInPowerSave(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_EXACT_IN_POWER_SAVE, enabled)
            .apply()
    }
}

enum class DelayCheckPhase {
    ARRIVAL,
    DEPARTURE,
    DEPARTURE_STUCK
}

data class ScheduledGpsCheck(
    val key: String,
    val segmentIndex: Int,
    val stopIndexInLeg: Int,
    val stopName: String,
    val phase: DelayCheckPhase,
    val triggerEpochMs: Long
)

data class GpsSample(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Float,
    val speedMps: Float?,
    val ageMs: Long,
    val bearingDegrees: Float? = null
)

data class DelayEstimate(
    val estimatedTotalDelayMinutes: Int,
    val confidencePercent: Int,
    val expectedStopName: String,
    val nearestActualStopName: String,
    val distanceToExpectedMeters: Int,
    val minSafeDelayMinutes: Int = estimatedTotalDelayMinutes,
    val maxSafeDelayMinutes: Int = estimatedTotalDelayMinutes,
    val confirmedTrackMeters: Double? = null
)

/**
 * ETCS LRVB (Last Relevant Virtual Balise) 1D track reference from a previously confirmed GPS fix.
 */
data class TrackAnchor(
    val segmentIndex: Int,
    val trackMeters: Double,
    val timestampMs: Long
)

data class DelayEstimationOutcome(
    val estimate: DelayEstimate?,
    val updatedAnchor: TrackAnchor?
)

/**
 * Pure railway geometry + schedule estimator for single-shot GPS checks at scheduled station
 * arrival and departure times. Respects user-configured delay/confidence thresholds and station dwell.
 */
object SmartDelayEstimator {

    const val MIN_DELAY_MINUTES = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES
    const val MIN_CONFIDENCE_PERCENT = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT
    const val MIN_DELTA_FROM_CURRENT = 3
    const val COARSE_FIX_REFINE_THRESHOLD_METERS = 100f
    const val COARSE_FIX_REFINE_TIMEOUT_MS = 5_500L

    fun shouldRefineFix(accuracyMeters: Float?): Boolean =
        accuracyMeters == null || accuracyMeters > COARSE_FIX_REFINE_THRESHOLD_METERS

    fun shouldRunGpsCheck(
        gpsEnabled: Boolean,
        hasPermissions: Boolean,
        isPowerSaveMode: Boolean,
        allowGpsInPowerSave: Boolean
    ): Boolean = gpsEnabled && hasPermissions && (!isPowerSaveMode || allowGpsInPowerSave)

    fun shouldUseExactAlarm(
        exactAlarmsEnabled: Boolean,
        canScheduleExactAlarms: Boolean,
        isPowerSaveMode: Boolean,
        allowExactInPowerSave: Boolean
    ): Boolean = exactAlarmsEnabled && canScheduleExactAlarms && (!isPowerSaveMode || allowExactInPowerSave)

    fun chooseBetterFix(first: GpsSample, second: GpsSample?): GpsSample {
        if (second == null) return first
        return if (second.accuracyMeters < first.accuracyMeters ||
            (second.accuracyMeters == first.accuracyMeters && second.ageMs < first.ageMs)
        ) {
            second
        } else {
            first
        }
    }

    fun buildCheckSchedule(
        spec: LiveTripSpec,
        minDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES
    ): List<ScheduledGpsCheck> {
        val effMinDelayMs = minDelayMinutes
            .coerceIn(SmartDelayPrefs.MIN_DELAY_LOWER, SmartDelayPrefs.MIN_DELAY_UPPER) * 60_000L
        val checks = ArrayList<ScheduledGpsCheck>()

        for (segIdx in spec.segments.indices) {
            if (spec.segments[segIdx].isTransfer) continue
            val legDelayMs = (spec.segmentDelays[segIdx] ?: 0)
                .coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES) * 60_000L
            val legStops = spec.stops.filter {
                LiveTripTimeline.resolveStopSegmentIndex(it, spec.segments) == segIdx &&
                    it.lat != 0.0 && it.lon != 0.0
            }
            if (legStops.size < 2) continue

            legStops.forEachIndexed { idx, st ->
                if (!st.isBoardStop && idx > 0) {
                    checks.add(
                        ScheduledGpsCheck(
                            key = "arr_${segIdx}_${idx}_${st.epochMs}",
                            segmentIndex = segIdx,
                            stopIndexInLeg = idx,
                            stopName = st.name,
                            phase = DelayCheckPhase.ARRIVAL,
                            triggerEpochMs = st.epochMs + legDelayMs
                        )
                    )
                }
                if (idx < legStops.lastIndex) {
                    val depBaseMs = st.departureEpochMs.coerceAtLeast(st.epochMs)
                    if (st.isBoardStop || depBaseMs > st.epochMs) {
                        checks.add(
                            ScheduledGpsCheck(
                                key = "dep_${segIdx}_${idx}_${depBaseMs}",
                                segmentIndex = segIdx,
                                stopIndexInLeg = idx,
                                stopName = st.name,
                                phase = DelayCheckPhase.DEPARTURE,
                                triggerEpochMs = depBaseMs + legDelayMs
                            )
                        )
                    }
                    checks.add(
                        ScheduledGpsCheck(
                            key = "stuck_${segIdx}_${idx}_${depBaseMs}",
                            segmentIndex = segIdx,
                            stopIndexInLeg = idx,
                            stopName = st.name,
                            phase = DelayCheckPhase.DEPARTURE_STUCK,
                            triggerEpochMs = depBaseMs + legDelayMs + effMinDelayMs
                        )
                    )
                }
            }
        }
        return checks.sortedBy { it.triggerEpochMs }
    }

    fun estimate(
        stops: List<LiveStopEvent>,
        targetStopIndex: Int,
        nowMs: Long,
        currentAppliedDelayMinutes: Int,
        gps: GpsSample,
        phase: DelayCheckPhase = DelayCheckPhase.ARRIVAL,
        minDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES,
        minConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT,
        segmentPolylines: List<List<Pair<Double, Double>>>? = null,
        lastAnchor: TrackAnchor? = null
    ): DelayEstimate? {
        return estimateDetailed(
            stops = stops,
            targetStopIndex = targetStopIndex,
            nowMs = nowMs,
            currentAppliedDelayMinutes = currentAppliedDelayMinutes,
            gps = gps,
            phase = phase,
            minDelayMinutes = minDelayMinutes,
            minConfidencePercent = minConfidencePercent,
            segmentPolylines = segmentPolylines,
            lastAnchor = lastAnchor
        ).estimate
    }

    fun estimateDetailed(
        stops: List<LiveStopEvent>,
        targetStopIndex: Int,
        nowMs: Long,
        currentAppliedDelayMinutes: Int,
        gps: GpsSample,
        phase: DelayCheckPhase = DelayCheckPhase.ARRIVAL,
        minDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES,
        minConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT,
        segmentPolylines: List<List<Pair<Double, Double>>>? = null,
        lastAnchor: TrackAnchor? = null
    ): DelayEstimationOutcome {
        if (stops.size < 2 || targetStopIndex !in stops.indices) return DelayEstimationOutcome(null, null)
        val target = stops[targetStopIndex]
        if (target.lat == 0.0 || target.lon == 0.0) return DelayEstimationOutcome(null, null)

        val effMinDelay = minDelayMinutes.coerceIn(SmartDelayPrefs.MIN_DELAY_LOWER, SmartDelayPrefs.MIN_DELAY_UPPER)
        val effMinConf = minConfidencePercent.coerceIn(SmartDelayPrefs.MIN_CONFIDENCE_LOWER, SmartDelayPrefs.MIN_CONFIDENCE_UPPER)
        val effMinDelta = minOf(MIN_DELTA_FROM_CURRENT, effMinDelay)

        // Filter to valid GPS stops belonging to the same train leg as target
        val legStops = stops.filter {
            it.trainLabel == target.trainLabel && it.lat != 0.0 && it.lon != 0.0
        }
        val targetIdxInLeg = legStops.indexOfFirst { it.name == target.name && it.epochMs == target.epochMs }
        if (legStops.size < 2 || targetIdxInLeg < 0) return DelayEstimationOutcome(null, null)
        if (phase == DelayCheckPhase.ARRIVAL && targetIdxInLeg <= 0) return DelayEstimationOutcome(null, null)

        // Build per-segment polylines and 1D cumulative track kilometrage
        val segCount = legStops.lastIndex
        val segPolys = ArrayList<List<Pair<Double, Double>>>(segCount)
        val segLengthsM = DoubleArray(segCount)
        val legCumStartM = DoubleArray(legStops.size)
        for (i in 0 until segCount) {
            val a = legStops[i]
            val b = legStops[i + 1]
            val poly = segmentPolylines?.getOrNull(i)?.takeIf { it.size >= 2 }
                ?: listOf(a.lat to a.lon, b.lat to b.lon)
            segPolys.add(poly)
            val lenM = polylineLengthMeters(poly)
            segLengthsM[i] = lenM
            legCumStartM[i + 1] = legCumStartM[i] + lenM
        }

        val anchorSegIdx = lastAnchor?.segmentIndex ?: target.segmentIndex.coerceAtLeast(0)
        val distToTarget = haversineMeters(gps.lat, gps.lon, target.lat, target.lon)
        val targetTrackM = legCumStartM[targetIdxInLeg]

        // Reject station-level checks that jump backward before LRVB expectation window
        val minExpectedM: Double
        val maxExpectedM: Double
        if (lastAnchor != null) {
            val dtSec = ((nowMs - lastAnchor.timestampMs) / 1000.0).coerceAtLeast(0.0)
            minExpectedM = (lastAnchor.trackMeters - 450.0 - gps.accuracyMeters).coerceAtLeast(0.0)
            maxExpectedM = lastAnchor.trackMeters + 50.0 * dtSec + 1_500.0 + gps.accuracyMeters
        } else {
            minExpectedM = 0.0
            maxExpectedM = Double.MAX_VALUE
        }

        val targetAnchor = if (gps.accuracyMeters <= 150f && distToTarget <= 1500 &&
            (lastAnchor == null || targetTrackM in minExpectedM..maxExpectedM)
        ) {
            TrackAnchor(anchorSegIdx, targetTrackM, nowMs)
        } else {
            null
        }

        if (phase == DelayCheckPhase.ARRIVAL) {
            // If user is already physically at/near the scheduled arrival station (< 750 m), no arrival delay
            if (distToTarget < 750) {
                return DelayEstimationOutcome(null, targetAnchor)
            }
        } else if (distToTarget <= 650) {
            // Departure / post-departure check: user is still physically inside the target station
            if (lastAnchor != null && targetTrackM !in minExpectedM..maxExpectedM) {
                return DelayEstimationOutcome(null, null)
            }
            val depBaseMs = target.departureEpochMs.coerceAtLeast(target.epochMs)
            val depDelayMin = ((nowMs - depBaseMs) / 60_000.0).roundToInt()
            if (depDelayMin < effMinDelay || depDelayMin > LiveTripTimeline.MAX_DELAY_MINUTES) {
                return DelayEstimationOutcome(null, targetAnchor)
            }
            if (currentAppliedDelayMinutes > 0 &&
                abs(depDelayMin - currentAppliedDelayMinutes) < effMinDelta
            ) {
                return DelayEstimationOutcome(null, targetAnchor)
            }
            val confidence = computeConfidence(gps, distToTarget.toDouble(), null)
            if (confidence < effMinConf) return DelayEstimationOutcome(null, targetAnchor)
            return DelayEstimationOutcome(
                estimate = DelayEstimate(
                    estimatedTotalDelayMinutes = depDelayMin,
                    confidencePercent = confidence,
                    expectedStopName = target.name,
                    nearestActualStopName = target.name,
                    distanceToExpectedMeters = distToTarget,
                    minSafeDelayMinutes = depDelayMin,
                    maxSafeDelayMinutes = depDelayMin,
                    confirmedTrackMeters = targetTrackM
                ),
                updatedAnchor = targetAnchor
            )
        }

        // Project GPS position onto all consecutive track segments [i -> i+1] within ETCS expectation window
        var bestSegIdx = -1
        var bestT = 0.0
        var bestPerpM = Double.MAX_VALUE
        var bestTrackBearingDeg: Double? = null
        var bestTrackMeters = 0.0

        for (i in 0 until segCount) {
            val proj = projectPointOntoPolylineWithBearingMeters(gps.lat, gps.lon, segPolys[i])
            val trackMeters = legCumStartM[i] + proj.t * segLengthsM[i]
            if (lastAnchor != null && trackMeters !in minExpectedM..maxExpectedM) continue
            if (proj.perpMeters < bestPerpM) {
                bestPerpM = proj.perpMeters
                bestSegIdx = i
                bestT = proj.t
                bestTrackBearingDeg = proj.bearingDegrees
                bestTrackMeters = trackMeters
            }
        }
        if (bestSegIdx < 0) return DelayEstimationOutcome(null, null)

        // ETCS track-direction supervision: reject fixes moving opposite to track direction at speed
        val bearingDeltaDeg = if (gps.bearingDegrees != null &&
            bestTrackBearingDeg != null &&
            (gps.speedMps ?: 0f) >= 5.0f
        ) {
            angularDiffDegrees(gps.bearingDegrees.toDouble(), bestTrackBearingDeg)
        } else {
            null
        }
        if (bearingDeltaDeg != null && bearingDeltaDeg > 115.0) {
            return DelayEstimationOutcome(null, null)
        }

        val freshAnchor = if (bestPerpM <= 1500.0 && gps.accuracyMeters <= 150f) {
            TrackAnchor(anchorSegIdx, bestTrackMeters, nowMs)
        } else {
            null
        }

        val segA = legStops[bestSegIdx]
        val segB = legStops[bestSegIdx + 1]

        // Nearest physical station name for human-readable notification
        val nearestStop = legStops.minByOrNull { haversineMeters(gps.lat, gps.lon, it.lat, it.lon) } ?: segA
        val distToNearest = haversineMeters(gps.lat, gps.lon, nearestStop.lat, nearestStop.lon)

        // Long dwell-time protection: if user is sitting at a station (<= 650 m) during its scheduled
        // dwell window [arrival .. departure + 45 s], train is waiting out scheduled dwell.
        if (distToNearest <= 650) {
            val dwellEndMs = nearestStop.departureEpochMs.coerceAtLeast(nearestStop.epochMs)
            if (nowMs in (nearestStop.epochMs - 120_000L)..(dwellEndMs + 45_000L)) {
                return DelayEstimationOutcome(null, freshAnchor)
            }
        }

        // Scheduled time with ETCS-style accel/decel kinematic profile + Max/Min Safe front-end interval
        val segDepMs = segA.departureEpochMs.coerceAtLeast(segA.epochMs)
        val segArrMs = segB.epochMs.coerceAtLeast(segDepMs + 60_000L)
        val segDurMs = (segArrMs - segDepMs).toDouble()
        val segLen = segLengthsM[bestSegIdx].coerceAtLeast(1.0)
        val useKinematic = segArrMs - segDepMs >= 180_000L && segLen >= 2_000.0

        val positionScheduleMs: Long
        val schedMinMs: Long
        val schedMaxMs: Long
        if (distToNearest <= 650 && nearestStop == segA && nowMs > segDepMs) {
            positionScheduleMs = segDepMs
            schedMinMs = segDepMs
            schedMaxMs = segDepMs
        } else {
            val deltaT = (gps.accuracyMeters.toDouble().coerceAtLeast(0.0) / segLen).coerceIn(0.0, 0.5)
            val tEst = if (useKinematic) trackFractionToScheduleFraction(bestT) else bestT
            val tMinSafe = (bestT - deltaT).coerceAtLeast(0.0).let { if (useKinematic) trackFractionToScheduleFraction(it) else it }
            val tMaxSafe = (bestT + deltaT).coerceAtMost(1.0).let { if (useKinematic) trackFractionToScheduleFraction(it) else it }
            positionScheduleMs = (segDepMs + tEst * segDurMs).toLong()
            schedMinMs = (segDepMs + tMinSafe * segDurMs).toLong()
            schedMaxMs = (segDepMs + tMaxSafe * segDurMs).toLong()
        }

        val rawDelayMin = ((nowMs - positionScheduleMs) / 60_000.0).roundToInt()
        val minSafeDelayMin = ((nowMs - schedMaxMs) / 60_000.0).roundToInt().coerceAtLeast(0)
        val maxSafeDelayMin = ((nowMs - schedMinMs) / 60_000.0).roundToInt().coerceAtLeast(minSafeDelayMin)

        if (rawDelayMin < effMinDelay || rawDelayMin > LiveTripTimeline.MAX_DELAY_MINUTES) {
            return DelayEstimationOutcome(null, freshAnchor)
        }
        if (minSafeDelayMin < (effMinDelay - 1).coerceAtLeast(1)) {
            return DelayEstimationOutcome(null, freshAnchor)
        }
        if (currentAppliedDelayMinutes > 0 &&
            abs(rawDelayMin - currentAppliedDelayMinutes) < effMinDelta
        ) {
            return DelayEstimationOutcome(null, freshAnchor)
        }

        val confidence = computeConfidence(gps, bestPerpM, bearingDeltaDeg)
        if (confidence < effMinConf) return DelayEstimationOutcome(null, freshAnchor)

        return DelayEstimationOutcome(
            estimate = DelayEstimate(
                estimatedTotalDelayMinutes = rawDelayMin,
                confidencePercent = confidence,
                expectedStopName = target.name,
                nearestActualStopName = nearestStop.name,
                distanceToExpectedMeters = distToTarget,
                minSafeDelayMinutes = minSafeDelayMin,
                maxSafeDelayMinutes = maxSafeDelayMin,
                confirmedTrackMeters = bestTrackMeters
            ),
            updatedAnchor = freshAnchor
        )
    }

    private fun computeConfidence(
        gps: GpsSample,
        perpTrackMeters: Double,
        bearingDeltaDeg: Double?
    ): Int {
        var confidence = 100
        confidence -= when {
            gps.accuracyMeters <= 30f -> 0
            gps.accuracyMeters <= 80f -> 10
            gps.accuracyMeters <= 180f -> 25
            gps.accuracyMeters <= 350f -> 45
            else -> 70
        }
        confidence -= when {
            perpTrackMeters <= 1500.0 -> 0
            perpTrackMeters <= 3500.0 -> 15
            perpTrackMeters <= 6000.0 -> 30
            else -> 65
        }
        confidence -= when {
            gps.ageMs <= 15_000L -> 0
            gps.ageMs <= 45_000L -> 15
            else -> 40
        }
        if (gps.speedMps == null) {
            confidence -= 5
        }
        if (bearingDeltaDeg != null && bearingDeltaDeg > 70.0) {
            confidence -= 25
        }
        return confidence.coerceIn(0, 100)
    }

    /**
     * C^1-smooth constant acceleration / cruising / braking distance-to-schedule mapping.
     * Accel + decel ends run slower than cruise speed so progress near endpoints changes faster
     * in schedule time than midpoint cruising.
     */
    internal fun trackFractionToScheduleFraction(
        t: Double,
        accelFraction: Double = 0.10
    ): Double {
        val tc = t.coerceIn(0.0, 1.0)
        val a = accelFraction.coerceIn(0.0, 0.45)
        if (a <= 1e-6) return tc
        val weight = 1.0 + 2.0 * a
        return when {
            tc < a -> (2.0 * sqrt(a * tc)) / weight
            tc <= 1.0 - a -> (a + tc) / weight
            else -> 1.0 - (2.0 * sqrt(a * (1.0 - tc))) / weight
        }.coerceIn(0.0, 1.0)
    }

    private data class PolylineProjection(
        val t: Double,
        val perpMeters: Double,
        val bearingDegrees: Double?
    )

    private fun polylineLengthMeters(polyline: List<Pair<Double, Double>>): Double {
        if (polyline.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val midLatRad = Math.toRadians((a.first + b.first) * 0.5)
            val dx = (b.second - a.second) * (111_320.0 * cos(midLatRad))
            val dy = (b.first - a.first) * 111_132.0
            total += sqrt(dx * dx + dy * dy)
        }
        return total
    }

    private fun angularDiffDegrees(deg1: Double, deg2: Double): Double {
        val n1 = ((deg1 % 360.0) + 360.0) % 360.0
        val n2 = ((deg2 % 360.0) + 360.0) % 360.0
        val diff = abs(n1 - n2)
        return minOf(diff, 360.0 - diff)
    }

    private fun projectPointOntoPolylineWithBearingMeters(
        pLat: Double,
        pLon: Double,
        polyline: List<Pair<Double, Double>>
    ): PolylineProjection {
        if (polyline.size < 2) return PolylineProjection(0.0, Double.MAX_VALUE, null)
        val cumLen = DoubleArray(polyline.size)
        var totalLen = 0.0
        for (i in 0 until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val midLatRad = Math.toRadians((a.first + b.first) * 0.5)
            val dx = (b.second - a.second) * (111_320.0 * cos(midLatRad))
            val dy = (b.first - a.first) * 111_132.0
            totalLen += sqrt(dx * dx + dy * dy)
            cumLen[i + 1] = totalLen
        }
        if (totalLen < 1.0) {
            val d = haversineMeters(pLat, pLon, polyline[0].first, polyline[0].second).toDouble()
            return PolylineProjection(0.0, d, null)
        }

        var bestT = 0.0
        var bestPerpM = Double.MAX_VALUE
        var bestBearing: Double? = null
        for (i in 0 until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val (subT, perpM) = projectPointOntoSegmentMeters(pLat, pLon, a.first, a.second, b.first, b.second)
            if (perpM < bestPerpM) {
                bestPerpM = perpM
                val segLen = cumLen[i + 1] - cumLen[i]
                bestT = ((cumLen[i] + subT * segLen) / totalLen).coerceIn(0.0, 1.0)
                if (segLen >= 1.0) {
                    val midLatRad = Math.toRadians((a.first + b.first) * 0.5)
                    val dx = (b.second - a.second) * (111_320.0 * cos(midLatRad))
                    val dy = (b.first - a.first) * 111_132.0
                    bestBearing = ((Math.toDegrees(atan2(dx, dy)) % 360.0) + 360.0) % 360.0
                } else {
                    bestBearing = null
                }
            }
        }
        return PolylineProjection(bestT, bestPerpM, bestBearing)
    }

    /**
     * Along-track projection onto an ordered polyline (lat, lon) points.
     * Returns Pair(fraction along total polyline length in [0, 1], minimum perpendicular distance in meters).
     */
    internal fun projectPointOntoPolylineMeters(
        pLat: Double,
        pLon: Double,
        polyline: List<Pair<Double, Double>>
    ): Pair<Double, Double> {
        val proj = projectPointOntoPolylineWithBearingMeters(pLat, pLon, polyline)
        return proj.t to proj.perpMeters
    }

    /**
     * Local tangent-plane projection of (pLat, pLon) onto segment (aLat, aLon) -> (bLat, bLon).
     * Returns Pair(t in [0, 1], perpendicular distance in meters).
     */
    private fun projectPointOntoSegmentMeters(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double
    ): Pair<Double, Double> {
        val midLatRad = Math.toRadians((aLat + bLat) * 0.5)
        val mPerDegLat = 111_132.0
        val mPerDegLon = 111_320.0 * cos(midLatRad)

        val ax = 0.0
        val ay = 0.0
        val bx = (bLon - aLon) * mPerDegLon
        val by = (bLat - aLat) * mPerDegLat
        val px = (pLon - aLon) * mPerDegLon
        val py = (pLat - aLat) * mPerDegLat

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq < 1e-6) 0.0 else ((px * dx + py * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = t * dx
        val projY = t * dy
        val dist = sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
        return t to dist
    }
}
