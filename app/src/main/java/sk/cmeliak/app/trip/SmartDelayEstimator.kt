package sk.cmeliak.app.trip

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import sk.cmeliak.app.gtfs.haversineMeters
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

object SmartDelayPrefs {
    private const val PREFS = "cmeliak_smart_delay_prefs"
    private const val KEY_ENABLED = "smart_delay_gps_enabled"
    private const val KEY_MIN_CONFIDENCE = "smart_delay_min_confidence_pct"
    private const val KEY_MIN_DELAY_MINUTES = "smart_delay_min_delay_min"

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

    fun hasBackgroundLocation(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            hasFineLocation(context)
        }
    }

    fun hasAllRequiredPermissions(context: Context): Boolean {
        return hasFineLocation(context) && hasBackgroundLocation(context)
    }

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
    val ageMs: Long
)

data class DelayEstimate(
    val estimatedTotalDelayMinutes: Int,
    val confidencePercent: Int,
    val expectedStopName: String,
    val nearestActualStopName: String,
    val distanceToExpectedMeters: Int
)

/**
 * Pure railway geometry + schedule estimator for single-shot GPS checks at scheduled station
 * arrival and departure times. Respects user-configured delay/confidence thresholds and station dwell.
 */
object SmartDelayEstimator {

    const val MIN_DELAY_MINUTES = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES
    const val MIN_CONFIDENCE_PERCENT = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT
    const val MIN_DELTA_FROM_CURRENT = 3

    fun buildCheckSchedule(
        spec: LiveTripSpec,
        minDelayMinutes: Int = SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES
    ): List<ScheduledGpsCheck> {
        val effMinDelayMs = minDelayMinutes
            .coerceIn(SmartDelayPrefs.MIN_DELAY_LOWER, SmartDelayPrefs.MIN_DELAY_UPPER) * 60_000L
        val checks = ArrayList<ScheduledGpsCheck>()

        for (segIdx in spec.segments.indices) {
            if (spec.segments[segIdx].isTransfer) continue
            val legDelayMs = (spec.segmentDelays[segIdx] ?: 0).coerceIn(0, 240) * 60_000L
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
        minConfidencePercent: Int = SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT
    ): DelayEstimate? {
        if (stops.size < 2 || targetStopIndex !in stops.indices) return null
        val target = stops[targetStopIndex]
        if (target.lat == 0.0 || target.lon == 0.0) return null

        val effMinDelay = minDelayMinutes.coerceIn(SmartDelayPrefs.MIN_DELAY_LOWER, SmartDelayPrefs.MIN_DELAY_UPPER)
        val effMinConf = minConfidencePercent.coerceIn(SmartDelayPrefs.MIN_CONFIDENCE_LOWER, SmartDelayPrefs.MIN_CONFIDENCE_UPPER)
        val effMinDelta = minOf(MIN_DELTA_FROM_CURRENT, effMinDelay)

        // Filter to valid GPS stops belonging to the same train leg as target
        val legStops = stops.filter {
            it.trainLabel == target.trainLabel && it.lat != 0.0 && it.lon != 0.0
        }
        val targetIdxInLeg = legStops.indexOfFirst { it.name == target.name && it.epochMs == target.epochMs }
        if (legStops.size < 2 || targetIdxInLeg < 0) return null
        if (phase == DelayCheckPhase.ARRIVAL && targetIdxInLeg <= 0) return null

        val distToTarget = haversineMeters(gps.lat, gps.lon, target.lat, target.lon)

        if (phase == DelayCheckPhase.ARRIVAL) {
            // If user is already physically at/near the scheduled arrival station (< 750 m), no arrival delay
            if (distToTarget < 750) return null
        } else if (distToTarget <= 650) {
            // Departure / post-departure check: user is still physically inside the target station
            val depBaseMs = target.departureEpochMs.coerceAtLeast(target.epochMs)
            val depDelayMin = ((nowMs - depBaseMs) / 60_000.0).roundToInt()
            if (depDelayMin < effMinDelay || depDelayMin > 240) return null
            if (currentAppliedDelayMinutes > 0 &&
                kotlin.math.abs(depDelayMin - currentAppliedDelayMinutes) < effMinDelta
            ) {
                return null
            }
            val confidence = computeConfidence(gps, distToTarget.toDouble())
            if (confidence < effMinConf) return null
            return DelayEstimate(
                estimatedTotalDelayMinutes = depDelayMin,
                confidencePercent = confidence,
                expectedStopName = target.name,
                nearestActualStopName = target.name,
                distanceToExpectedMeters = distToTarget
            )
        }

        // Project GPS position onto all consecutive track segments [i -> i+1] of this train leg
        var bestSegIdx = -1
        var bestT = 0.0
        var bestPerpM = Double.MAX_VALUE

        for (i in 0 until legStops.lastIndex) {
            val a = legStops[i]
            val b = legStops[i + 1]
            val (t, perpM) = projectPointOntoSegmentMeters(gps.lat, gps.lon, a.lat, a.lon, b.lat, b.lon)
            if (perpM < bestPerpM) {
                bestPerpM = perpM
                bestSegIdx = i
                bestT = t
            }
        }
        if (bestSegIdx < 0) return null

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
                return null
            }
        }

        // Scheduled time corresponding to user's projected track position:
        // Use segA.departureEpochMs -> segB.epochMs (arrival) so long dwell times at segA are respected.
        val segDepMs = segA.departureEpochMs.coerceAtLeast(segA.epochMs)
        val segArrMs = segB.epochMs.coerceAtLeast(segDepMs + 60_000L)
        val positionScheduleMs = if (distToNearest <= 650 && nearestStop == segA && nowMs > segDepMs) {
            segDepMs
        } else {
            (segDepMs + bestT * (segArrMs - segDepMs)).toLong()
        }

        val rawDelayMin = ((nowMs - positionScheduleMs) / 60_000.0).roundToInt()
        if (rawDelayMin < effMinDelay || rawDelayMin > 240) return null
        if (currentAppliedDelayMinutes > 0 &&
            kotlin.math.abs(rawDelayMin - currentAppliedDelayMinutes) < effMinDelta
        ) {
            return null
        }

        val confidence = computeConfidence(gps, bestPerpM)
        if (confidence < effMinConf) return null

        return DelayEstimate(
            estimatedTotalDelayMinutes = rawDelayMin,
            confidencePercent = confidence,
            expectedStopName = target.name,
            nearestActualStopName = nearestStop.name,
            distanceToExpectedMeters = distToTarget
        )
    }

    private fun computeConfidence(gps: GpsSample, perpTrackMeters: Double): Int {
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
        return confidence.coerceIn(0, 100)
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
