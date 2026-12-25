package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.system.AppIconOption

class ActiveTripStopSyncTest {

    @Test
    fun markStoppedAndEmitIncrementsStopVersionEvenWhenSnapshotAlreadyNullAndSetsGraceWindow() {
        val baseTime = 1_796_250_000_000L
        ActiveTripService.clearRecentStopMarker()
        assertFalse(ActiveTripService.wasRecentlyStopped(baseTime))
        assertNull(ActiveTripService.activeTripSnapshot.value)

        val beforeVersion = ActiveTripService.stopVersion.value
        ActiveTripService.markStoppedAndEmit(baseTime)

        assertEquals(beforeVersion + 1L, ActiveTripService.stopVersion.value)
        assertFalse(ActiveTripService.isRunning)
        assertNull(ActiveTripService.activeTripSnapshot.value)
        assertEquals(0, ActiveTripService.liveDelayMinutes.value)
        assertNull(ActiveTripService.liveDelayTrainLabel.value)
        assertNull(ActiveTripService.missedConnectionAlert.value)

        // Second stop still increments stopVersion without StateFlow null->null conflation
        ActiveTripService.markStoppedAndEmit(baseTime + 100L)
        assertEquals(beforeVersion + 2L, ActiveTripService.stopVersion.value)

        // Grace window stays true during NotificationManager IPC removal delay, then expires
        assertTrue(ActiveTripService.wasRecentlyStopped(baseTime + 500L))
        assertTrue(ActiveTripService.wasRecentlyStopped(baseTime + 100L + ActiveTripService.RECENT_STOP_GRACE_MS))
        assertFalse(ActiveTripService.wasRecentlyStopped(baseTime + 100L + ActiveTripService.RECENT_STOP_GRACE_MS + 1L))

        // Pinning a new notification clears the recent-stop marker immediately
        ActiveTripService.clearRecentStopMarker()
        assertFalse(ActiveTripService.wasRecentlyStopped(baseTime + 500L))
    }

    @Test
    fun formatShortCriticalChipStaysWithinRecommendedLengthAndKeepsTimeToNextStationOnDelay() {
        val samples = listOf(
            ActiveTripService.formatShortCriticalChip(minutesLeft = 12L, delayMinutes = 0, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 120L, delayMinutes = 0, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 75L, delayMinutes = 0, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 125L, delayMinutes = 0, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 12L, delayMinutes = 30, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 5L, delayMinutes = 10, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 12L, delayMinutes = 125, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 125L, delayMinutes = 30, isArrived = false),
            ActiveTripService.formatShortCriticalChip(minutesLeft = 0L, delayMinutes = 0, isArrived = true)
        )
        samples.forEach { chip ->
            assertTrue("Expected non-blank short critical text", chip.isNotBlank())
            assertTrue(
                "Expected '$chip' length <= ${ActiveTripService.MAX_SHORT_CRITICAL_TEXT_LEN}",
                chip.length <= ActiveTripService.MAX_SHORT_CRITICAL_TEXT_LEN
            )
        }
        assertEquals("o 12m", samples[0])
        assertEquals("o 2h", samples[1])
        assertEquals("1h 15m", samples[2])
        assertEquals("12m+30m", samples[4])
        assertEquals("5m +10m", samples[5])
        assertEquals("12m+125", samples[6])
        assertEquals("2h +30m", samples[7])
        assertEquals("V cieli", samples[8])
    }

    @Test
    fun swipeRestoreGuardRestoresSilentlyThrottlesRapidSwipesAndBreaksDismissLoops() {
        val t0 = 1_797_500_000_000L

        // Normal swipe on active trip restores quickly (250 ms)
        val first = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = emptyList(),
            nowMs = t0,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertTrue(first.shouldRestore)
        assertEquals(ActiveTripService.RESTORE_POST_DELAY_MS, first.delayMs)
        assertEquals(listOf(t0), first.prunedHistory)

        // Rapid second swipe within 1.5 s throttles to 800 ms
        val second = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = first.prunedHistory,
            nowMs = t0 + 500L,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertTrue(second.shouldRestore)
        assertEquals(ActiveTripService.RESTORE_THROTTLE_DELAY_MS, second.delayMs)

        // 3rd and 4th swipes within 15 s window still restore
        val third = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = second.prunedHistory,
            nowMs = t0 + 2_500L,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertTrue(third.shouldRestore)
        assertEquals(ActiveTripService.RESTORE_POST_DELAY_MS, third.delayMs)

        val fourth = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = third.prunedHistory,
            nowMs = t0 + 4_500L,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertTrue(fourth.shouldRestore)

        // 5th swipe inside 15 s window breaks potential system dismiss loop
        val fifthBlocked = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = fourth.prunedHistory,
            nowMs = t0 + 6_000L,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertFalse(fifthBlocked.shouldRestore)

        // Once 15 s window elapses, stale history prunes and restore works again
        val recoveredAfterWindow = ActiveTripService.evaluateSwipeRestore(
            recentDismissMs = fifthBlocked.prunedHistory,
            nowMs = t0 + ActiveTripService.RESTORE_WINDOW_MS + 5_000L,
            isTripActive = true,
            isTripExpired = false,
            wasRecentlyStopped = false,
            notificationsEnabled = true
        )
        assertTrue(recoveredAfterWindow.shouldRestore)
        assertEquals(ActiveTripService.RESTORE_POST_DELAY_MS, recoveredAfterWindow.delayMs)
        assertEquals(listOf(t0 + ActiveTripService.RESTORE_WINDOW_MS + 5_000L), recoveredAfterWindow.prunedHistory)

        // Never restores when trip is inactive, expired, recently stopped, or notifications disabled
        assertFalse(
            ActiveTripService.evaluateSwipeRestore(emptyList(), t0, false, false, false, true).shouldRestore
        )
        assertFalse(
            ActiveTripService.evaluateSwipeRestore(emptyList(), t0, true, true, false, true).shouldRestore
        )
        assertFalse(
            ActiveTripService.evaluateSwipeRestore(emptyList(), t0, true, false, true, true).shouldRestore
        )
        assertFalse(
            ActiveTripService.evaluateSwipeRestore(emptyList(), t0, true, false, false, false).shouldRestore
        )
    }

    @Test
    fun shouldRecordSegmentArrivalHandlesNormalAndEarlyManualStopWithDelays() {
        val start = 1_797_600_000_000L
        val end = start + 60 * 60_000L
        val trainSeg = LiveSegment(
            trainLabel = "R 933",
            fromName = "Žilina",
            toName = "Banská Bystrica",
            startEpochMs = start,
            endEpochMs = end,
            colorInt = 0xFFE05A00.toInt(),
            isTransfer = false
        )
        val transferSeg = trainSeg.copy(
            trainLabel = "Prestup",
            isTransfer = true
        )

        // Transfers never record arrivals
        assertFalse(ActiveTripService.shouldRecordSegmentArrival(transferSeg, end + 60_000L, 0, manualStop = false))
        assertFalse(ActiveTripService.shouldRecordSegmentArrival(transferSeg, end + 60_000L, 10, manualStop = true))

        // Normal arrival at or after endEpochMs always records
        assertTrue(ActiveTripService.shouldRecordSegmentArrival(trainSeg, end, 0, manualStop = false))
        assertTrue(ActiveTripService.shouldRecordSegmentArrival(trainSeg, end + 1_000L, 15, manualStop = false))

        // Before endEpochMs: automatic tick does NOT prematurely finalize arrival
        assertFalse(ActiveTripService.shouldRecordSegmentArrival(trainSeg, end - 3 * 60_000L, 0, manualStop = false))

        // Manual stop within 10 min of scheduled/delayed arrival DOES record
        assertTrue(
            ActiveTripService.shouldRecordSegmentArrival(
                seg = trainSeg,
                nowMs = end - ActiveTripService.MANUAL_STOP_ARRIVAL_GRACE_MS,
                delayMinutes = 0,
                manualStop = true
            )
        )
        assertTrue(
            ActiveTripService.shouldRecordSegmentArrival(
                seg = trainSeg,
                nowMs = end - 5 * 60_000L,
                delayMinutes = 20,
                manualStop = true
            )
        )

        // Manual stop past halfway with a confirmed delay > 0 records even if shifted end is > 10 min away
        assertTrue(
            ActiveTripService.shouldRecordSegmentArrival(
                seg = trainSeg,
                nowMs = start + 35 * 60_000L,
                delayMinutes = 15,
                manualStop = true
            )
        )

        // Manual stop > 10 min early without any delay (or before departure) does NOT record
        assertFalse(
            ActiveTripService.shouldRecordSegmentArrival(
                seg = trainSeg,
                nowMs = start + 35 * 60_000L,
                delayMinutes = 0,
                manualStop = true
            )
        )
        assertFalse(
            ActiveTripService.shouldRecordSegmentArrival(
                seg = trainSeg,
                nowMs = start - 5 * 60_000L,
                delayMinutes = 15,
                manualStop = true
            )
        )
    }

    @Test
    fun nowBarAccentPaletteResolvesSystemCarrierAndActiveIconSwatches() {
        assertEquals(NowBarAccentMode.SYSTEM_PRIMARY, NowBarAccentMode.fromId(null))
        assertEquals(NowBarAccentMode.SYSTEM_PRIMARY, NowBarAccentMode.fromId("unknown"))
        assertEquals(NowBarAccentMode.SYSTEM_SECONDARY, NowBarAccentMode.fromId("system_secondary"))
        assertEquals(NowBarAccentMode.CARRIER, NowBarAccentMode.fromId("CARRIER"))
        assertEquals(NowBarAccentMode.CMELIAK_ICON, NowBarAccentMode.fromId("cmeliak_icon"))

        // Every launcher icon exposes 3 distinct opaque swatches
        AppIconOption.entries.forEach { icon ->
            val swatches = NowBarAccentPalette.swatchesForIcon(icon)
            assertEquals("Expected 3 swatches for $icon", 3, swatches.size)
            assertEquals(3, swatches.map { it.colorInt }.toSet().size)
            swatches.forEach { swatch ->
                assertEquals("Expected opaque ARGB for $icon", 0xFF, (swatch.colorInt ushr 24) and 0xFF)
            }
        }

        // Default Čmeliak 770 palette matches green, red, and cream
        val classic = NowBarAccentPalette.swatchesForIcon(AppIconOption.CMELIAK_770_CLASSIC)
        assertEquals(listOf(0xFF178E57.toInt(), 0xFFD8321E.toInt(), 0xFFD4BE78.toInt()), classic.map { it.colorInt })

        val sysPrimary = 0xFF112233.toInt()
        val sysSecondary = 0xFF445566.toInt()
        val carrier = 0xFFFF671F.toInt()

        assertEquals(
            sysPrimary,
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.SYSTEM_PRIMARY, 0, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
        assertEquals(
            sysSecondary,
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.SYSTEM_SECONDARY, 0, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
        assertEquals(
            carrier,
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.CARRIER, 0, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
        assertEquals(
            0xFFD8321E.toInt(),
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.CMELIAK_ICON, 1, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
        // Out-of-bounds swatch index clamps safely
        assertEquals(
            0xFF178E57.toInt(),
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.CMELIAK_ICON, -5, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
        assertEquals(
            0xFFD4BE78.toInt(),
            NowBarAccentPalette.resolveColorInt(
                NowBarAccentMode.CMELIAK_ICON, 99, AppIconOption.CMELIAK_770_CLASSIC, carrier, sysPrimary, sysSecondary
            )
        )
    }

    @Test
    fun isPersistedTripRestorableHandlesActiveUpcomingDelayedExpiredDemoAndEmptyTrips() {
        val t0 = 1_800_000_000_000L
        val seg = LiveSegment(
            trainLabel = "R 916",
            fromName = "Lučenec",
            toName = "Zvolen os.st.",
            startEpochMs = t0,
            endEpochMs = t0 + 60 * 60_000L,
            colorInt = 0xFFE05A00.toInt(),
            isTransfer = false
        )
        val spec = LiveTripSpec(
            originName = "Lučenec",
            destinationName = "Zvolen os.st.",
            segments = listOf(seg),
            stops = emptyList()
        )

        // Upcoming before departure
        assertTrue(ActiveTripService.isPersistedTripRestorable(spec, t0 - 30 * 60_000L))
        // Active ongoing trip
        assertTrue(ActiveTripService.isPersistedTripRestorable(spec, t0 + 30 * 60_000L))
        // Within auto-stop grace window after scheduled arrival
        assertTrue(
            ActiveTripService.isPersistedTripRestorable(
                spec,
                seg.endEpochMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS
            )
        )
        // Expired past grace window
        assertFalse(
            ActiveTripService.isPersistedTripRestorable(
                spec,
                seg.endEpochMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS + 1L
            )
        )
        // Delayed trip whose scheduled end passed > grace window ago, but delayed arrival is still ahead
        val delayedSpec = spec.copy(segmentDelays = mapOf(0 to 30))
        assertTrue(
            ActiveTripService.isPersistedTripRestorable(
                delayedSpec,
                seg.endEpochMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS + 10 * 60_000L
            )
        )
        // Demo trip must never be restored after update/reboot
        assertFalse(ActiveTripService.isPersistedTripRestorable(spec.copy(isDemo = true), t0 + 10 * 60_000L))
        // Empty segments must never be restored
        assertFalse(ActiveTripService.isPersistedTripRestorable(spec.copy(segments = emptyList()), t0 + 10 * 60_000L))
    }
}
