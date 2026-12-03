package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDelayEstimatorTest {

    private val t0 = 1_795_900_000_000L
    private fun min(m: Int) = t0 + m * 60_000L

    // Realistic Slovak corridor: Lučenec -> Kriváň -> Detva -> Zvolen os.st. (10 min dwell!) -> Banská Bystrica
    private val sampleStops = listOf(
        LiveStopEvent("Lučenec", min(0), "R 916", departureEpochMs = min(0), lat = 48.332, lon = 19.667, isBoardStop = true),
        LiveStopEvent("Kriváň", min(18), "R 916", departureEpochMs = min(19), lat = 48.523, lon = 19.442),
        LiveStopEvent("Detva", min(25), "R 916", departureEpochMs = min(26), lat = 48.545, lon = 19.402),
        LiveStopEvent("Zvolen os.st.", min(45), "R 916", departureEpochMs = min(55), lat = 48.570, lon = 19.124),
        LiveStopEvent("Banská Bystrica", min(75), "R 916", departureEpochMs = min(75), lat = 48.736, lon = 19.156)
    )

    @Test
    fun detectsRealisticDelayWithHighConfidence() {
        // Scheduled arrival at Zvolen is min(45), but at min(45) user is still right at Detva (scheduled dep min(26)) -> ~19 min delay!
        val est = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = GpsSample(lat = 48.545, lon = 19.402, accuracyMeters = 20f, speedMps = 22f, ageMs = 2_000L)
        )
        assertNotNull(est)
        assertTrue("Expected delay ~19 min, got ${est!!.estimatedTotalDelayMinutes}", est.estimatedTotalDelayMinutes in 17..21)
        assertTrue("Expected confidence > 80%, got ${est.confidencePercent}", est.confidencePercent > 80)
    }

    @Test
    fun ignoresOnTimeOrSmallDelayUnderThreeMinutes() {
        // User is already within 300m of Zvolen at scheduled arrival min(45)
        val onTime = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = GpsSample(lat = 48.571, lon = 19.126, accuracyMeters = 15f, speedMps = 5f, ageMs = 1_000L)
        )
        assertNull(onTime)
    }

    @Test
    fun rejectsNoisyGpsBelowFiftyPercentConfidence() {
        // Poor accuracy (400m) + stale fix (50s) -> confidence <= 50% -> MUST return null
        val noisy = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = GpsSample(lat = 48.545, lon = 19.402, accuracyMeters = 400f, speedMps = null, ageMs = 50_000L)
        )
        assertNull(noisy)
    }

    @Test
    fun protectsLongStationDwellWindow() {
        // Zvolen has a 10-minute scheduled dwell (min 45 .. min 55).
        // At min(53), user is parked at Zvolen -> MUST NOT report a false delay!
        val duringDwell = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 4, // checking next stop or Zvolen
            nowMs = min(53),
            currentAppliedDelayMinutes = 0,
            gps = GpsSample(lat = 48.570, lon = 19.124, accuracyMeters = 15f, speedMps = 0f, ageMs = 2_000L)
        )
        assertNull(duringDwell)
    }

    @Test
    fun rejectsUserFarOffRailCorridor() {
        // User is 25 km off the track (e.g. driving a car in a different valley) -> confidence <= 50%
        val offTrack = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = GpsSample(lat = 48.300, lon = 19.100, accuracyMeters = 25f, speedMps = 20f, ageMs = 2_000L)
        )
        assertNull(offTrack)
    }

    @Test
    fun respectsCustomConfidenceThreshold() {
        // accuracy=150m (-25), age=20s (-15), speed=null (-5) => 55% confidence
        val mediumGps = GpsSample(lat = 48.545, lon = 19.402, accuracyMeters = 150f, speedMps = null, ageMs = 20_000L)
        val rejected = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = mediumGps,
            minConfidencePercent = 70
        )
        assertNull(rejected)

        val accepted = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = mediumGps,
            minConfidencePercent = 50
        )
        assertNotNull(accepted)
        assertEquals(55, accepted!!.confidencePercent)
    }

    @Test
    fun respectsCustomMinDelayMinutesThreshold() {
        // 2 minutes past Detva departure (min 26 -> min 28) while still right at Detva
        val gpsAtDetva = GpsSample(lat = 48.545, lon = 19.402, accuracyMeters = 15f, speedMps = 0f, ageMs = 2_000L)
        val rejected = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 2,
            nowMs = min(28),
            currentAppliedDelayMinutes = 0,
            gps = gpsAtDetva,
            phase = DelayCheckPhase.DEPARTURE_STUCK,
            minDelayMinutes = 5,
            minConfidencePercent = 50
        )
        assertNull(rejected)

        val accepted = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 2,
            nowMs = min(28),
            currentAppliedDelayMinutes = 0,
            gps = gpsAtDetva,
            phase = DelayCheckPhase.DEPARTURE_STUCK,
            minDelayMinutes = 2,
            minConfidencePercent = 50
        )
        assertNotNull(accepted)
        assertEquals(2, accepted!!.estimatedTotalDelayMinutes)
    }

    @Test
    fun detectsDepartureDelayAtBoardingStopWhenStillAtStation() {
        val gpsAtOrigin = GpsSample(lat = 48.332, lon = 19.667, accuracyMeters = 20f, speedMps = 0f, ageMs = 2_000L)
        val est = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 0,
            nowMs = min(6),
            currentAppliedDelayMinutes = 0,
            gps = gpsAtOrigin,
            phase = DelayCheckPhase.DEPARTURE_STUCK,
            minDelayMinutes = 4,
            minConfidencePercent = 50
        )
        assertNotNull(est)
        assertEquals(6, est!!.estimatedTotalDelayMinutes)
        assertEquals("Lučenec", est.expectedStopName)
        assertEquals("Lučenec", est.nearestActualStopName)
    }

    @Test
    fun buildCheckScheduleGeneratesArrivalAndDepartureChecksWithSegmentDelay() {
        val spec = LiveTripSpec(
            originName = "Lučenec",
            destinationName = "Banská Bystrica",
            segments = listOf(
                LiveSegment("R 916", "Lučenec", "Banská Bystrica", min(0), min(75), 0xFFFF671F.toInt(), false)
            ),
            stops = sampleStops.map { it.copy(segmentIndex = 0) },
            segmentDelays = mapOf(0 to 5)
        )
        val schedule = SmartDelayEstimator.buildCheckSchedule(spec, minDelayMinutes = 3)
        // Boarding stop Lučenec: no ARRIVAL, has DEPARTURE (min 0+5=5) & DEPARTURE_STUCK (min 0+5+3=8)
        assertFalse(schedule.any { it.stopName == "Lučenec" && it.phase == DelayCheckPhase.ARRIVAL })
        assertEquals(
            min(5),
            schedule.first { it.stopName == "Lučenec" && it.phase == DelayCheckPhase.DEPARTURE }.triggerEpochMs
        )
        assertEquals(
            min(8),
            schedule.first { it.stopName == "Lučenec" && it.phase == DelayCheckPhase.DEPARTURE_STUCK }.triggerEpochMs
        )

        // Intermediate stop Zvolen os.st. (arr 45, dep 55 + delay 5): ARRIVAL at 50, DEPARTURE at 60, STUCK at 63
        assertEquals(
            min(50),
            schedule.first { it.stopName == "Zvolen os.st." && it.phase == DelayCheckPhase.ARRIVAL }.triggerEpochMs
        )
        assertEquals(
            min(60),
            schedule.first { it.stopName == "Zvolen os.st." && it.phase == DelayCheckPhase.DEPARTURE }.triggerEpochMs
        )
        assertEquals(
            min(63),
            schedule.first { it.stopName == "Zvolen os.st." && it.phase == DelayCheckPhase.DEPARTURE_STUCK }.triggerEpochMs
        )

        // Terminal stop Banská Bystrica: ARRIVAL at 75+5=80, no DEPARTURE or STUCK
        assertEquals(
            min(80),
            schedule.first { it.stopName == "Banská Bystrica" && it.phase == DelayCheckPhase.ARRIVAL }.triggerEpochMs
        )
        assertFalse(schedule.any { it.stopName == "Banská Bystrica" && it.phase != DelayCheckPhase.ARRIVAL })
    }

    @Test
    fun usesCurvedTrackPolylineForAccurateMidSegmentProjection() {
        // Two stops separated by an east-west horseshoe valley bend (~5.5 km north of straight chord)
        val curvedStops = listOf(
            LiveStopEvent("A", min(0), "R 900", departureEpochMs = min(0), lat = 48.700, lon = 19.000, isBoardStop = true),
            LiveStopEvent("B", min(20), "R 900", departureEpochMs = min(20), lat = 48.700, lon = 19.200)
        )
        val horseshoePoly = listOf(
            48.700 to 19.000,
            48.750 to 19.050,
            48.755 to 19.100, // ~6.1 km north of straight line!
            48.750 to 19.150,
            48.700 to 19.200
        )
        val gpsOnCurve = GpsSample(lat = 48.755, lon = 19.100, accuracyMeters = 20f, speedMps = 18f, ageMs = 2_000L)

        // Without curved polyline, train is ~6.1 km off straight chord -> confidence penalized (-65 -> 35%) -> null
        val straightOnly = SmartDelayEstimator.estimate(
            stops = curvedStops,
            targetStopIndex = 1,
            nowMs = min(20),
            currentAppliedDelayMinutes = 0,
            gps = gpsOnCurve,
            minConfidencePercent = 50
        )
        assertNull(straightOnly)

        // With curved OSM track polyline, perpendicular error is ~0 m -> high confidence & ~10 min delay
        val withCurve = SmartDelayEstimator.estimate(
            stops = curvedStops,
            targetStopIndex = 1,
            nowMs = min(20),
            currentAppliedDelayMinutes = 0,
            gps = gpsOnCurve,
            minConfidencePercent = 50,
            segmentPolylines = listOf(horseshoePoly)
        )
        assertNotNull(withCurve)
        assertEquals(100, withCurve!!.confidencePercent)
        assertTrue("Expected delay ~10 min, got ${withCurve.estimatedTotalDelayMinutes}", withCurve.estimatedTotalDelayMinutes in 9..11)
    }

    @Test
    fun rejectsReverseDirectionBearingOnParallelCorridor() {
        // Detva -> Zvolen os.st. runs roughly west-northwest (~279 deg)
        val reverseGps = GpsSample(
            lat = 48.545,
            lon = 19.402,
            accuracyMeters = 20f,
            speedMps = 22f,
            ageMs = 2_000L,
            bearingDegrees = 95f // heading east in opposite car/train!
        )
        val rejected = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = reverseGps
        )
        assertNull(rejected)

        val alignedGps = reverseGps.copy(bearingDegrees = 280f)
        val accepted = SmartDelayEstimator.estimate(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = alignedGps
        )
        assertNotNull(accepted)
    }

    @Test
    fun updatesLrvbAnchorEvenWhenTrainIsOnTime() {
        val onTimeAtZvolen = GpsSample(
            lat = 48.5702,
            lon = 19.1243,
            accuracyMeters = 18f,
            speedMps = 5f,
            ageMs = 2_000L
        )
        val outcome = SmartDelayEstimator.estimateDetailed(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(45),
            currentAppliedDelayMinutes = 0,
            gps = onTimeAtZvolen
        )
        assertNull(outcome.estimate)
        assertNotNull("LRVB anchor should update when on time at station", outcome.updatedAnchor)
        assertTrue(outcome.updatedAnchor!!.trackMeters > 40_000.0)
    }

    @Test
    fun lrvbExpectationWindowRejectsImpossibleBackwardJump() {
        // Suppose LRVB was already confirmed around Detva (~28 km along route) at min(26)
        val anchorAtDetva = TrackAnchor(segmentIndex = 0, trackMeters = 28_000.0, timestampMs = min(26))
        // Spurious stale/multipath fix jumping 26 km backward near Lučenec only 2 minutes later
        val jumpBackGps = GpsSample(
            lat = 48.350,
            lon = 19.650,
            accuracyMeters = 25f,
            speedMps = 15f,
            ageMs = 2_000L
        )
        val outcome = SmartDelayEstimator.estimateDetailed(
            stops = sampleStops,
            targetStopIndex = 3,
            nowMs = min(28),
            currentAppliedDelayMinutes = 0,
            gps = jumpBackGps,
            lastAnchor = anchorAtDetva
        )
        assertNull(outcome.estimate)
        assertNull(outcome.updatedAnchor)
    }

    @Test
    fun confidenceIntervalSuppressesFalseDelayWhenErrorCircleReachesTarget() {
        // 2 km hop taking 4 min scheduled: midpoint is min(2), check at min(6) gives raw delay 4 min.
        // Wide 900m accuracy spans ±0.45 of the hop toward B (min 3.8), so minSafeDelayMin = 2 < 3 -> suppressed!
        val shortStops = listOf(
            LiveStopEvent("A", min(0), "Os 100", departureEpochMs = min(0), lat = 48.500, lon = 19.000, isBoardStop = true),
            LiveStopEvent("B", min(4), "Os 100", departureEpochMs = min(4), lat = 48.518, lon = 19.000)
        )
        val midGps = GpsSample(
            lat = 48.509,
            lon = 19.000,
            accuracyMeters = 120f,
            speedMps = 10f,
            ageMs = 2_000L
        )
        val est = SmartDelayEstimator.estimate(
            stops = shortStops,
            targetStopIndex = 1,
            nowMs = min(6),
            currentAppliedDelayMinutes = 0,
            gps = midGps,
            minDelayMinutes = 4,
            minConfidencePercent = 20
        )
        assertNotNull(est)
        assertEquals(4, est!!.estimatedTotalDelayMinutes)
        assertTrue(est.minSafeDelayMinutes <= est.estimatedTotalDelayMinutes)
        assertTrue(est.maxSafeDelayMinutes >= est.estimatedTotalDelayMinutes)

        val suppressed = SmartDelayEstimator.estimate(
            stops = shortStops,
            targetStopIndex = 1,
            nowMs = min(6),
            currentAppliedDelayMinutes = 0,
            gps = midGps.copy(accuracyMeters = 900f),
            minDelayMinutes = 4,
            minConfidencePercent = 20
        )
        assertNull(suppressed)
    }

    @Test
    fun kinematicAccelDecelProfilePreservesSymmetryAndSlowEnds() {
        assertEquals(0.0, SmartDelayEstimator.trackFractionToScheduleFraction(0.0), 1e-6)
        assertEquals(0.5, SmartDelayEstimator.trackFractionToScheduleFraction(0.5), 1e-6)
        assertEquals(1.0, SmartDelayEstimator.trackFractionToScheduleFraction(1.0), 1e-6)

        // First 5% of track (slow startup from station) consumes MORE than 5% of scheduled time!
        val startSched = SmartDelayEstimator.trackFractionToScheduleFraction(0.05)
        assertTrue("Expected startSched > 0.05, got $startSched", startSched > 0.09)

        // Antisymmetry around midpoint: f(t) + f(1 - t) == 1
        val f20 = SmartDelayEstimator.trackFractionToScheduleFraction(0.20)
        val f80 = SmartDelayEstimator.trackFractionToScheduleFraction(0.80)
        assertEquals(1.0, f20 + f80, 1e-6)
    }

    @Test
    fun coarseFixRefinementThresholdsAndChoiceWorkProperly() {
        assertTrue(SmartDelayEstimator.shouldRefineFix(null))
        assertTrue(SmartDelayEstimator.shouldRefineFix(150f))
        assertTrue(SmartDelayEstimator.shouldRefineFix(101f))
        assertFalse(SmartDelayEstimator.shouldRefineFix(100f))
        assertFalse(SmartDelayEstimator.shouldRefineFix(25f))

        val coarse = GpsSample(48.5, 19.1, accuracyMeters = 180f, speedMps = 15f, ageMs = 2_000L)
        val refined = GpsSample(48.5, 19.1, accuracyMeters = 22f, speedMps = 15f, ageMs = 1_000L)
        val worse = GpsSample(48.5, 19.1, accuracyMeters = 250f, speedMps = 15f, ageMs = 1_000L)
        val fresherSameAcc = coarse.copy(ageMs = 500L)

        assertEquals(coarse, SmartDelayEstimator.chooseBetterFix(coarse, null))
        assertEquals(refined, SmartDelayEstimator.chooseBetterFix(coarse, refined))
        assertEquals(coarse, SmartDelayEstimator.chooseBetterFix(coarse, worse))
        assertEquals(fresherSameAcc, SmartDelayEstimator.chooseBetterFix(coarse, fresherSameAcc))
    }

    @Test
    fun powerSavePoliciesRespectBatterySaverOverrides() {
        assertFalse(
            SmartDelayEstimator.shouldRunGpsCheck(
                gpsEnabled = true,
                hasPermissions = true,
                isPowerSaveMode = true,
                allowGpsInPowerSave = false
            )
        )
        assertTrue(
            SmartDelayEstimator.shouldRunGpsCheck(
                gpsEnabled = true,
                hasPermissions = true,
                isPowerSaveMode = true,
                allowGpsInPowerSave = true
            )
        )
        assertFalse(
            SmartDelayEstimator.shouldRunGpsCheck(
                gpsEnabled = true,
                hasPermissions = false,
                isPowerSaveMode = false,
                allowGpsInPowerSave = true
            )
        )

        assertFalse(
            SmartDelayEstimator.shouldUseExactAlarm(
                exactAlarmsEnabled = true,
                canScheduleExactAlarms = true,
                isPowerSaveMode = true,
                allowExactInPowerSave = false
            )
        )
        assertTrue(
            SmartDelayEstimator.shouldUseExactAlarm(
                exactAlarmsEnabled = true,
                canScheduleExactAlarms = true,
                isPowerSaveMode = true,
                allowExactInPowerSave = true
            )
        )
        assertTrue(
            SmartDelayEstimator.shouldUseExactAlarm(
                exactAlarmsEnabled = true,
                canScheduleExactAlarms = true,
                isPowerSaveMode = false,
                allowExactInPowerSave = false
            )
        )
        assertFalse(
            SmartDelayEstimator.shouldUseExactAlarm(
                exactAlarmsEnabled = true,
                canScheduleExactAlarms = false,
                isPowerSaveMode = false,
                allowExactInPowerSave = true
            )
        )
    }
}
