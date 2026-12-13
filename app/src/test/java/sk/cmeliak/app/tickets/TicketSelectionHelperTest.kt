package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TicketSelectionHelperTest {

    private val zone = ZoneId.of("Europe/Bratislava")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun ticket(
        id: String,
        depMs: Long,
        arrMs: Long,
        info: String = "",
        frozenArrTime: String? = null,
        isSeatReservation: Boolean = false
    ): StoredTicket {
        val frozen = frozenArrTime?.let {
            FrozenTicketRouteSnapshot(
                feedVersion = "test",
                frozenAtMillis = depMs,
                estimatedKm = 50,
                legs = listOf(
                    FrozenTicketLeg(
                        trainCode = "R 1",
                        trainName = "",
                        agencyName = "ZSSK",
                        fromName = "A",
                        toName = "B",
                        depTime = "00:00",
                        arrTime = it,
                        durationMinutes = 60,
                        subtitleInfo = "",
                        finalTerminal = "B",
                        stops = emptyList()
                    )
                )
            )
        }
        return StoredTicket(
            id = id,
            title = id,
            matrixSize = 23,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 1L,
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            legs = if (info.isNotBlank()) listOf(ParsedTicketLeg("A", "B", "R 1", info)) else emptyList(),
            frozenRoute = frozen,
            isSeatReservation = isSeatReservation
        )
    }

    @Test
    fun singleTicketReturnsZero() {
        val t0 = ticket("single", epoch(2026, 12, 25, 10, 0), epoch(2026, 12, 25, 12, 0))
        assertEquals(0, TicketSelectionHelper.selectInitialTicketIndex(listOf(t0), epoch(2026, 12, 25, 11, 0), zone))
    }

    @Test
    fun selectsFirstLegBeforeTripAndDuringFirstRide() {
        val leg1 = ticket("leg1", epoch(2026, 12, 25, 12, 40), epoch(2026, 12, 25, 23, 59), frozenArrTime = "15:51")
        val leg2 = ticket("leg2", epoch(2026, 12, 25, 16, 32), epoch(2026, 12, 25, 18, 8))
        val tickets = listOf(leg1, leg2)

        assertEquals(0, TicketSelectionHelper.selectInitialTicketIndex(tickets, epoch(2026, 12, 25, 10, 0), zone))
        assertEquals(0, TicketSelectionHelper.selectInitialTicketIndex(tickets, epoch(2026, 12, 25, 13, 30), zone))
    }

    @Test
    fun switchesToSecondTicketDuringTransferDespiteBroadZsskValidity() {
        // Simulates ZSSK broad validTo (23:59) while real arrival (via leg info or frozen route) is 15:51
        val leg1WithFrozen = ticket(
            "leg1",
            epoch(2026, 12, 25, 12, 40),
            epoch(2026, 12, 26, 0, 0),
            frozenArrTime = "15:51"
        )
        val leg2 = ticket("leg2", epoch(2026, 12, 25, 16, 32), epoch(2026, 12, 25, 18, 8))

        // At 16:05 (waiting at Pardubice transfer), second ticket is upcoming
        assertEquals(1, TicketSelectionHelper.selectInitialTicketIndex(listOf(leg1WithFrozen, leg2), epoch(2026, 12, 25, 16, 5), zone))

        // Also works when arrival comes from ParsedTicketLeg.info ("12:40 → 15:51") without frozenRoute
        val leg1WithInfo = ticket(
            "leg1",
            epoch(2026, 12, 25, 12, 40),
            epoch(2026, 12, 26, 0, 0),
            info = "12:40 → 15:51"
        )
        assertEquals(1, TicketSelectionHelper.selectInitialTicketIndex(listOf(leg1WithInfo, leg2), epoch(2026, 12, 25, 16, 5), zone))
    }

    @Test
    fun switchesToSecondTicketDuringSecondRideEvenWhenFirstArrivalOverlaps() {
        val leg1NoExplicitEnd = ticket("leg1", epoch(2026, 12, 25, 12, 40), epoch(2026, 12, 26, 0, 0))
        val leg2 = ticket("leg2", epoch(2026, 12, 25, 16, 32), epoch(2026, 12, 25, 18, 8))

        assertEquals(1, TicketSelectionHelper.selectInitialTicketIndex(listOf(leg1NoExplicitEnd, leg2), epoch(2026, 12, 25, 17, 0), zone))
    }

    @Test
    fun handlesOvernightFirstLegAndSeatReservationTieBreak() {
        val nightLeg = ticket(
            "night",
            epoch(2026, 12, 25, 23, 30),
            epoch(2026, 12, 26, 6, 0),
            frozenArrTime = "01:15"
        )
        val morningLeg = ticket("morning", epoch(2026, 12, 26, 2, 0), epoch(2026, 12, 26, 4, 0))
        // At 00:40 on Dec 26, nightLeg is still riding (before 01:15)
        assertEquals(0, TicketSelectionHelper.selectInitialTicketIndex(listOf(nightLeg, morningLeg), epoch(2026, 12, 26, 0, 40), zone))

        // Tie-break prefers travel ticket over seat reservation sharing departure timestamp
        val dep = epoch(2026, 12, 25, 10, 0)
        val arr = epoch(2026, 12, 25, 12, 0)
        val seat = ticket("seat", dep, arr, isSeatReservation = true)
        val travel = ticket("travel", dep, arr, isSeatReservation = false)
        assertEquals(1, TicketSelectionHelper.selectInitialTicketIndex(listOf(seat, travel), epoch(2026, 12, 25, 10, 30), zone))
    }

    @Test
    fun expiredTicketsFallbackToZero() {
        val leg1 = ticket("leg1", epoch(2026, 12, 20, 8, 0), epoch(2026, 12, 20, 10, 0))
        val leg2 = ticket("leg2", epoch(2026, 12, 20, 10, 30), epoch(2026, 12, 20, 12, 0))
        assertEquals(0, TicketSelectionHelper.selectInitialTicketIndex(listOf(leg1, leg2), epoch(2026, 12, 21, 9, 0), zone))
    }
}
