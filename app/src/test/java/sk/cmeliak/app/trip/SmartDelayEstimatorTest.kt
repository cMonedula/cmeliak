package sk.cmeliak.app.trip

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
}
