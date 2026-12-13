package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
