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
}
