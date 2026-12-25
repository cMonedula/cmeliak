package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun allZsskTrainsUseUniformOrangeBrandColorWhileForeignCarriersKeepBrandColors() {
        val zsskCodes = listOf("Os 7320", "R 916", "REX 1742", "Ex 605", "EC 274", "IC 521")
        zsskCodes.forEach { code ->
            assertEquals(
                ActiveTripService.COLOR_ZSSK_INT,
                ActiveTripService.colorForTrain(code, carrier = Carrier.ZSSK)
            )
        }
        assertEquals(
            Carrier.REGIOJET.brandBgColorInt,
            ActiveTripService.colorForTrain("RJ 1041", carrier = Carrier.REGIOJET)
        )
        assertEquals(
            Carrier.CD.brandBgColorInt,
            ActiveTripService.colorForTrain("EC 145", carrier = Carrier.CD)
        )
        assertEquals(
            Carrier.OEBB.brandBgColorInt,
            ActiveTripService.colorForTrain("REX 2512", carrier = Carrier.OEBB)
        )
        assertEquals(
            Carrier.ARRIVA.brandBgColorInt,
            ActiveTripService.colorForTrain("R 1071", carrier = Carrier.ARRIVA)
        )
        assertNotEquals(
            Carrier.CD.brandBgColorInt,
            ActiveTripService.colorForTrain("R 1071", carrier = Carrier.ARRIVA)
        )
    }

    @Test
    fun longTransferRendersAsBarSegmentWithoutPointDot() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        // 60m train + 20m transfer (16.7% of 120m) + 40m train
        val resolved = LiveTripTimeline.resolve(sampleMultiLegSpec(), base + 70 * m)
        val layout = LiveTripTimeline.buildProgressBarLayout(resolved, base + 70 * m)

        assertEquals(3, layout.segments.size)
        assertFalse(layout.segments[0].isTransfer)
        assertEquals(60, layout.segments[0].length)
        assertTrue(layout.segments[1].isTransfer)
        assertEquals(20, layout.segments[1].length)
        assertFalse(layout.segments[2].isTransfer)
        assertEquals(40, layout.segments[2].length)
        assertTrue(layout.pointPositions.isEmpty())
        assertEquals(120, layout.totalUnits)
        assertEquals(70, layout.currentProgressUnits)
    }

    @Test
    fun shortTransferRendersOnlyAsPointDotWithoutTransferBar() {
        val base = 1_700_000_000_000L
        val m = 60_000L

        // Case A: 5-min transfer (<= 5 min threshold even though 5/105 = 4.8% > 3%) -> Point only
        val fiveMinSpec = LiveTripSpec(
            originName = "A",
            destinationName = "C",
            segments = listOf(
                LiveSegment("R 916", "A", "B", base, base + 60 * m, ActiveTripService.COLOR_ZSSK_INT, false),
                LiveSegment("Prestup", "B", "B", base + 60 * m, base + 65 * m, ActiveTripService.COLOR_TRANSFER_INT, true),
                LiveSegment("Os 7320", "B", "C", base + 65 * m, base + 105 * m, ActiveTripService.COLOR_ZSSK_INT, false)
            ),
            stops = emptyList()
        )
        val resolved5m = LiveTripTimeline.resolve(fiveMinSpec, base + 62 * m)
        val layout5m = LiveTripTimeline.buildProgressBarLayout(resolved5m, base + 62 * m)

        assertEquals(2, layout5m.segments.size)
        assertTrue(layout5m.segments.none { it.isTransfer })
        assertEquals(listOf(60), layout5m.pointPositions)
        assertEquals(100, layout5m.totalUnits)
        assertEquals(60, layout5m.currentProgressUnits)

        // 6-min transfer (> 5 min and 6/106 = 5.7% >= 3%) renders as a transfer bar segment without Point
        val sixMinSpec = fiveMinSpec.copy(
            segments = listOf(
                LiveSegment("R 916", "A", "B", base, base + 60 * m, ActiveTripService.COLOR_ZSSK_INT, false),
                LiveSegment("Prestup", "B", "B", base + 60 * m, base + 66 * m, ActiveTripService.COLOR_TRANSFER_INT, true),
                LiveSegment("Os 7320", "B", "C", base + 66 * m, base + 106 * m, ActiveTripService.COLOR_ZSSK_INT, false)
            )
        )
        val resolved6m = LiveTripTimeline.resolve(sixMinSpec, base + 63 * m)
        val layout6m = LiveTripTimeline.buildProgressBarLayout(resolved6m, base + 63 * m)

        assertEquals(3, layout6m.segments.size)
        assertTrue(layout6m.segments[1].isTransfer)
        assertEquals(6, layout6m.segments[1].length)
        assertTrue(layout6m.pointPositions.isEmpty())
        assertEquals(106, layout6m.totalUnits)

        // Case B: 6-min transfer on 306-min trip (6/306 = 1.96% < 3% proportional threshold) -> Point only
        val longTripShortTransferSpec = LiveTripSpec(
            originName = "Kosice",
            destinationName = "Bratislava",
            segments = listOf(
                LiveSegment("Ex 604", "Kosice", "Zilina", base, base + 180 * m, ActiveTripService.COLOR_ZSSK_INT, false),
                LiveSegment("Prestup", "Zilina", "Zilina", base + 180 * m, base + 186 * m, ActiveTripService.COLOR_TRANSFER_INT, true),
                LiveSegment("R 708", "Zilina", "Bratislava", base + 186 * m, base + 306 * m, ActiveTripService.COLOR_ZSSK_INT, false)
            ),
            stops = emptyList()
        )
        val resolvedLong = LiveTripTimeline.resolve(longTripShortTransferSpec, base + 100 * m)
        val layoutLong = LiveTripTimeline.buildProgressBarLayout(resolvedLong, base + 100 * m)

        assertEquals(2, layoutLong.segments.size)
        assertTrue(layoutLong.segments.none { it.isTransfer })
        assertEquals(listOf(180), layoutLong.pointPositions)
        assertEquals(300, layoutLong.totalUnits)

        // Case C: 20m transfer shrunk to 1m due to +19m delay collapses dynamically into a Point
        val delayedSpec = sampleMultiLegSpec(delays = mapOf(0 to 19))
        val resolvedDelayed = LiveTripTimeline.resolve(delayedSpec, base + 79 * m + 30_000L)
        val layoutDelayed = LiveTripTimeline.buildProgressBarLayout(resolvedDelayed, base + 79 * m + 30_000L)

        assertEquals(2, layoutDelayed.segments.size)
        assertEquals(listOf(60), layoutDelayed.pointPositions)
        assertEquals(100, layoutDelayed.totalUnits)
    }

    @Test
    fun delayControlsHideAtOrAboveSixtyMinutesBeforeFirstTrainAndCapAt480Minutes() {
        val base = 1_700_000_000_000L
        val min = 60_000L

        assertFalse(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base + 90 * min, nowMs = base))
        assertFalse(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base + 60 * min, nowMs = base))
        assertTrue(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base + 59 * min, nowMs = base))
        assertTrue(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base, nowMs = base))
        assertTrue(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base - 15 * min, nowMs = base))
        assertTrue(LiveTripTimeline.shouldShowDelayControls(firstTrainStartEpochMs = base + 120 * min, nowMs = base, isDemo = true))

        assertEquals(480, LiveTripTimeline.MAX_DELAY_MINUTES)
        val spec = sampleMultiLegSpec()
        val (updated472, displayed472) = LiveTripTimeline.withDelayForCurrentOrTarget(spec, base + 10 * min, 472)
        assertEquals(472, displayed472)
        assertEquals(472, updated472.segmentDelays[0])

        val (updatedMax, displayedMax) = LiveTripTimeline.withDelayForCurrentOrTarget(spec, base + 10 * min, 600)
        assertEquals(480, displayedMax)
        assertEquals(480, updatedMax.segmentDelays[0])
    }

    @Test
    fun tripMatchKeysAndSnapshotMatchingDistinguishActiveFromInactiveTrips() {
        val base = 1_700_000_000_000L
        val keyA = LiveTripTimeline.buildTripMatchKey(
            originName = "Zvolen os.st.",
            destinationName = "Bratislava hl.st.",
            firstTrainStartEpochMs = base,
            trainLabels = listOf("R 834", "Os 3010")
        )
        val snap = ActiveTripSnapshot(
            label = "Zvolen → Bratislava",
            firstTrainStartEpochMs = base,
            delayMinutes = 0,
            delayTrainLabel = "R 834",
            isDemo = false,
            canAdjustDelay = true,
            ticketIds = setOf("t1", "t2"),
            tripKey = keyA
        )

        assertTrue(snap.matchesTickets(listOf("t2", "t1")))
        assertFalse(snap.matchesTickets(listOf("t1")))
        assertFalse(snap.matchesTickets(emptyList()))
        assertTrue(snap.matchesTripKey(keyA))

        val otherTrainKey = LiveTripTimeline.buildTripMatchKey(
            originName = "Zvolen os.st.",
            destinationName = "Bratislava hl.st.",
            firstTrainStartEpochMs = base,
            trainLabels = listOf("R 836")
        )
        assertFalse(snap.matchesTripKey(otherTrainKey))

        val demoSnap = snap.copy(isDemo = true)
        assertFalse(demoSnap.matchesTickets(listOf("t1", "t2")))
        assertFalse(demoSnap.matchesTripKey(keyA))
    }
}
