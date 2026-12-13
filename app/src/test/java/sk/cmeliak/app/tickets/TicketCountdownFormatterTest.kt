package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TicketCountdownFormatterTest {

    private val baseNow = 1_800_000_000_000L

    @Test
    fun formatsSensibleUpcomingAndInProgressCountdownsOnlyWithinWindow() {
        val depSoon = baseNow + 40_000L
        val nowBadge = TicketCountdownFormatter.format(depSoon, depSoon + 3_600_000L, baseNow)
        assertNotNull(nowBadge)
        assertEquals("Odchádza teraz", nowBadge!!.text)
        assertEquals(TicketCountdownKind.IMMINENT, nowBadge.kind)

        val dep24m = baseNow + 24 * 60_000L
        val badge24m = TicketCountdownFormatter.format(dep24m, dep24m + 3_600_000L, baseNow)
        assertNotNull(badge24m)
        assertEquals("Odchod o 24 min", badge24m!!.text)
        assertEquals(TicketCountdownKind.IMMINENT, badge24m.kind)

        val dep135m = baseNow + 135 * 60_000L
        val badge135m = TicketCountdownFormatter.format(dep135m, dep135m + 3_600_000L, baseNow)
        assertNotNull(badge135m)
        assertEquals("Odchod o 2 h 15 min", badge135m!!.text)
        assertEquals(TicketCountdownKind.UPCOMING, badge135m.kind)

        val dep6h = baseNow + 360 * 60_000L
        val badge6h = TicketCountdownFormatter.format(dep6h, dep6h + 3_600_000L, baseNow)
        assertNotNull(badge6h)
        assertEquals("Odchod o 6 h", badge6h!!.text)

        // Never show absurd countdowns like "o 2400 min"
        assertNull(TicketCountdownFormatter.format(baseNow + 361 * 60_000L, 0L, baseNow))
        assertNull(TicketCountdownFormatter.format(baseNow + 2400 * 60_000L, 0L, baseNow))

        // In progress with 45 min remaining
        val inProg = TicketCountdownFormatter.format(
            departureEpochMillis = baseNow - 30 * 60_000L,
            arrivalEpochMillis = baseNow + 45 * 60_000L,
            nowMs = baseNow
        )
        assertNotNull(inProg)
        assertEquals("Príchod o 45 min", inProg!!.text)
        assertEquals(TicketCountdownKind.IN_PROGRESS, inProg.kind)
    }

    @Test
    fun accountsForDelayAndSuppressesArchivedOrExpiredTickets() {
        val dep10m = baseNow + 10 * 60_000L
        val delayed = TicketCountdownFormatter.format(
            departureEpochMillis = dep10m,
            arrivalEpochMillis = dep10m + 60 * 60_000L,
            nowMs = baseNow,
            activeDelayMinutes = 15
        )
        assertNotNull(delayed)
        assertEquals("Odchod o 25 min", delayed!!.text)
        assertEquals("+15 min", delayed.delayNote)

        assertNull(
            TicketCountdownFormatter.format(
                departureEpochMillis = dep10m,
                arrivalEpochMillis = dep10m + 60 * 60_000L,
                nowMs = baseNow,
                isArchived = true
            )
        )
        assertNull(
            TicketCountdownFormatter.format(
                departureEpochMillis = baseNow - 120 * 60_000L,
                arrivalEpochMillis = baseNow - 10 * 60_000L,
                nowMs = baseNow
            )
        )
    }

    @Test
    fun formatsEnglishCountdownWhenEnglishStringsProvided() {
        val enStrings = TicketCountdownStrings(
            departingNow = "Departing now",
            departingInMin = { m -> "Departing in $m min" },
            departingInHours = { h -> "Departing in $h h" },
            departingInHoursMin = { h, m -> "Departing in $h h $m min" },
            arrivingNow = "Arriving now",
            arrivingInMin = { m -> "Arriving in $m min" },
            arrivingInHours = { h -> "Arriving in $h h" },
            arrivingInHoursMin = { h, m -> "Arriving in $h h $m min" },
            onBoardNow = "On board now"
        )
        val depSoon = baseNow + 40_000L
        val badgeNow = TicketCountdownFormatter.format(depSoon, depSoon + 3_600_000L, baseNow, strings = enStrings)
        assertEquals("Departing now", badgeNow?.text)

        val dep25m = baseNow + 25 * 60_000L
        val badge25m = TicketCountdownFormatter.format(dep25m, dep25m + 3_600_000L, baseNow, strings = enStrings)
        assertEquals("Departing in 25 min", badge25m?.text)

        val inProg = TicketCountdownFormatter.format(
            departureEpochMillis = baseNow - 30 * 60_000L,
            arrivalEpochMillis = baseNow + 40 * 60_000L,
            nowMs = baseNow,
            strings = enStrings
        )
        assertEquals("Arriving in 40 min", inProg?.text)
    }
}
