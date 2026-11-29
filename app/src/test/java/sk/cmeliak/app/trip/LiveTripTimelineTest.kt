package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTripTimelineTest {

    private fun sampleMultiLegSpec(delays: Map<Int, Int> = emptyMap()): LiveTripSpec {
        // Train 1: 13:00 -> 14:00 (0..60m)
        // Transfer: 14:00 -> 14:20 (60..80m)
        // Train 2: 14:20 -> 15:00 (80..120m)
        val base = 1_700_000_000_000L
        val m = 60_000L
        return LiveTripSpec(
            originName = "Lučenec",
            destinationName = "Banská Bystrica",
            segments = listOf(
                LiveSegment("R 916", "Lučenec", "Zvolen os.st.", base, base + 60 * m, 0xFFE8540D.toInt(), false),
                LiveSegment("Prestup", "Zvolen os.st.", "Zvolen os.st.", base + 60 * m, base + 80 * m, 0xFF78909C.toInt(), true),
                LiveSegment("Os 7320", "Zvolen os.st.", "Banská Bystrica", base + 80 * m, base + 120 * m, 0xFF2E7D32.toInt(), false)
            ),
            stops = listOf(
                LiveStopEvent("Lučenec", base, "R 916", base, isBoardStop = true, segmentIndex = 0),
                LiveStopEvent("Detva", base + 30 * m, "R 916", base + 31 * m, segmentIndex = 0),
                LiveStopEvent("Zvolen os.st.", base + 60 * m, "R 916", base + 60 * m, segmentIndex = 0),
                LiveStopEvent("Zvolen os.st.", base + 80 * m, "Os 7320", base + 80 * m, isBoardStop = true, segmentIndex = 2),
                LiveStopEvent("Sliač", base + 95 * m, "Os 7320", base + 96 * m, segmentIndex = 2),
                LiveStopEvent("Banská Bystrica", base + 120 * m, "Os 7320", base + 120 * m, segmentIndex = 2)
            ),
            segmentDelays = delays
        )
    }

    @Test
    fun delayOnFirstTrainDoesNotCarryOverToTransferOrSecondTrain() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        val spec = sampleMultiLegSpec(delays = mapOf(0 to 12))

        // Mid-way through Train 1 (13:30)
        val duringTrain1 = LiveTripTimeline.resolve(spec, base + 30 * m)
        assertEquals(0, duringTrain1.activeSegmentIndex)
        assertEquals(12, duringTrain1.activeDisplayDelayMinutes)
        assertEquals("R 916", duringTrain1.delayTargetTrainLabel)
        // Train 1 ends at 14:12
        assertEquals(base + 72 * m, duringTrain1.segments[0].endEpochMs)
        // Transfer shrinks from 20m to 8m (14:12 -> 14:20)
        assertEquals(base + 72 * m, duringTrain1.segments[1].startEpochMs)
        assertEquals(base + 80 * m, duringTrain1.segments[1].endEpochMs)
        // Train 2 is STILL 14:20 -> 15:00 (0 min delay!)
        assertEquals(base + 80 * m, duringTrain1.segments[2].startEpochMs)
        assertEquals(base + 120 * m, duringTrain1.segments[2].endEpochMs)
        // Train 1's Detva stop shifted by +12m, Train 2's Sliač stop UNTOUCHED!
        assertEquals(base + 42 * m, duringTrain1.stops[1].epochMs)
        assertEquals(base + 95 * m, duringTrain1.stops[4].epochMs)

        // Exact arrival of Train 1 (14:12): Train 1 finishes -> Transfer starts with 0 delay!
        val atArrival = LiveTripTimeline.resolve(spec, base + 72 * m)
        assertEquals(1, atArrival.activeSegmentIndex)
        assertTrue(atArrival.activeSegment!!.isTransfer)
        assertEquals(0, atArrival.activeDisplayDelayMinutes)
        assertEquals(2, atArrival.delayTargetSegmentIndex)
        assertEquals("Os 7320", atArrival.delayTargetTrainLabel)

        // During Train 2 (14:30): active delay is 0!
        val duringTrain2 = LiveTripTimeline.resolve(spec, base + 90 * m)
        assertEquals(2, duringTrain2.activeSegmentIndex)
        assertFalse(duringTrain2.activeSegment!!.isTransfer)
        assertEquals(0, duringTrain2.activeDisplayDelayMinutes)
    }

    @Test
    fun settingDelayDuringTransferAppliesOnlyToUpcomingSecondTrain() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        val specWithTrain1Delay = sampleMultiLegSpec(delays = mapOf(0 to 10))

        // At 14:15 (inside Transfer after Train 1 arrived at 14:10), user adds +7 min for Train 2
        val (updated, displayed) = LiveTripTimeline.withDelayForCurrentOrTarget(
            spec = specWithTrain1Delay,
            nowMs = base + 75 * m,
            exactMinutes = 7
        )
        assertEquals(7, displayed)
        assertEquals(10, updated.segmentDelays[0]) // Train 1 unchanged
        assertEquals(7, updated.segmentDelays[2])  // Train 2 now +7m

        val resolved = LiveTripTimeline.resolve(updated, base + 75 * m)
        // Transfer now spans 14:10 -> 14:27
        assertEquals(base + 70 * m, resolved.segments[1].startEpochMs)
        assertEquals(base + 87 * m, resolved.segments[1].endEpochMs)
        // Train 2 runs 14:27 -> 15:07
        assertEquals(base + 87 * m, resolved.segments[2].startEpochMs)
        assertEquals(base + 127 * m, resolved.segments[2].endEpochMs)
    }

    @Test
    fun negativeDelayIncrementsClampCleanlyAtZero() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        val spec = sampleMultiLegSpec(delays = mapOf(0 to 4))

        val (afterMinus1, d1) = LiveTripTimeline.withShiftedDelay(spec, base + 10 * m, -1)
        assertEquals(3, d1)
        val (afterMinus10, d2) = LiveTripTimeline.withShiftedDelay(afterMinus1, base + 10 * m, -10)
        assertEquals(0, d2)
        assertTrue(afterMinus10.segmentDelays.isEmpty())
    }

    @Test
    fun detectsMissedConnectionWhenDelayOverlapsNextTrain() {
        val base = 1_700_000_000_000L
        val m = 60_000L

        // 15 min delay on 20 min transfer -> 5 min remaining -> NO alert
        val safeSpec = sampleMultiLegSpec(delays = mapOf(0 to 15))
        assertNull(LiveTripTimeline.resolve(safeSpec, base + 20 * m).missedConnection)

        // 25 min delay on 20 min transfer -> arrives 14:25, Train 2 leaves 14:20 -> ALERT!
        val missedSpec = sampleMultiLegSpec(delays = mapOf(0 to 25))
        val alert = LiveTripTimeline.resolve(missedSpec, base + 20 * m).missedConnection
        assertNotNull(alert)
        assertEquals("R 916", alert!!.delayedTrainLabel)
        assertEquals("Os 7320", alert.missedTrainLabel)
        assertEquals("Zvolen os.st.", alert.hubStationName)
        assertEquals("Banská Bystrica", alert.destinationName)
        assertEquals(5, alert.overlapMinutes)
    }
}
