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
}
