package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.ParsedTicketLeg
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.ItineraryBuilder
import java.time.LocalDate

class TripAlarmLogicTest {

    @Test
    fun arrivalAlarmAt0925With15MinLeadActivatesAt0910() {
        val targetMs = LocalDate.of(2026, 12, 11)
            .atTime(9, 25)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()

        val triggerMs = TripAlarmLogic.computeTriggerMillis(targetMs, 15)

        assertEquals("09:10", TripAlarmLogic.formatClockTime(triggerMs))
        assertEquals("11. 12. 2026 o 09:10", TripAlarmLogic.formatFullActivationDateTime(triggerMs))
    }

    @Test
    fun scheduledTripAlarmJsonRoundTripAndMalformedEntryRecovery() {
        val depTargetMs = LocalDate.of(2026, 12, 11)
            .atTime(7, 50)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        val arrTargetMs = LocalDate.of(2026, 12, 11)
            .atTime(9, 25)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()

        val alarms = listOf(
            ScheduledTripAlarm(
                id = "dep-1",
                requestCode = 24501,
                kind = TripAlarmKind.DEPARTURE_REMINDER,
                triggerAtMillis = TripAlarmLogic.computeTriggerMillis(depTargetMs, 15),
                targetEventMillis = depTargetMs,
                leadMinutes = 15,
                routeTitle = "Žilina – Banská Bystrica",
                stationName = "Žilina",
                trainCode = "R 933",
                title = "Odchod o 15 min: Žilina",
                body = "R 933 odchádza zo stanice Žilina o 07:50.",
                createdAtMillis = depTargetMs - 3_600_000L
            ),
            ScheduledTripAlarm(
                id = "arr-1",
                requestCode = 24502,
                kind = TripAlarmKind.ARRIVAL_WAKEUP,
                triggerAtMillis = TripAlarmLogic.computeTriggerMillis(arrTargetMs, 15),
                targetEventMillis = arrTargetMs,
                leadMinutes = 15,
                routeTitle = "Žilina – Banská Bystrica",
                stationName = "Banská Bystrica",
                trainCode = "R 933",
                title = "Výstupový budík: Banská Bystrica",
                body = "R 933 prichádza do Banská Bystrica o 09:25.",
                createdAtMillis = depTargetMs - 3_600_000L
            )
        )

        val raw = TripAlarmLogic.serializeList(alarms)
        val decoded = TripAlarmLogic.deserializeList(raw)
        assertEquals(alarms, decoded)

        // Inject malformed entries into a JSON array and confirm valid entries survive
        assertEquals(emptyList<ScheduledTripAlarm>(), TripAlarmLogic.deserializeList("not-json"))
        val withBrokenObj = """[{"id":"","requestCode":-5},${alarms[0].toJson()},{"kind":"INVALID"}]"""
        val recovered = TripAlarmLogic.deserializeList(withBrokenObj)
        assertEquals(listOf(alarms[0]), recovered)
    }

    @Test
    fun allocateRequestCodeAssignsUniqueCodesAndReusesExistingForSameId() {
        val t1 = 1_800_000_000_000L
        val t2 = 1_800_003_600_000L
        val id1 = TripAlarmLogic.buildAlarmId(TripAlarmKind.ARRIVAL_WAKEUP, t1, "Banská Bystrica", "Žilina – Banská Bystrica")
        val id2 = TripAlarmLogic.buildAlarmId(TripAlarmKind.DEPARTURE_REMINDER, t2, "Žilina", "Žilina – Banská Bystrica")

        val code1 = TripAlarmLogic.allocateRequestCode(id1, emptyList())
        val existing = listOf(
            ScheduledTripAlarm(
                id = id1,
                requestCode = code1,
                kind = TripAlarmKind.ARRIVAL_WAKEUP,
                triggerAtMillis = t1 - 15 * 60_000L,
                targetEventMillis = t1,
                leadMinutes = 15,
                routeTitle = "Žilina – Banská Bystrica",
                stationName = "Banská Bystrica",
                trainCode = "R 933",
                title = "t",
                body = "b",
                createdAtMillis = 1L
            )
        )
        val reused = TripAlarmLogic.allocateRequestCode(id1, existing)
        val code2 = TripAlarmLogic.allocateRequestCode(id2, existing)

        assertEquals(code1, reused)
        assertNotEquals(code1, code2)
        assertTrue(code1 >= 20_000)
        assertTrue(code2 >= 20_000)
    }

    @Test
    fun pruneExpiredDropsPastAlarmsAndSortsChronologically() {
        val nowMs = 1_800_000_000_000L
        val past = ScheduledTripAlarm(
            id = "past",
            requestCode = 20001,
            kind = TripAlarmKind.ARRIVAL_WAKEUP,
            triggerAtMillis = nowMs - 60_000L,
            targetEventMillis = nowMs + 60_000L,
            leadMinutes = 15,
            routeTitle = "A – B",
            stationName = "B",
            trainCode = "Os 1",
            title = "t",
            body = "b",
            createdAtMillis = 1L
        )
        val later = past.copy(id = "later", requestCode = 20002, triggerAtMillis = nowMs + 3_600_000L)
        val sooner = past.copy(id = "sooner", requestCode = 20003, triggerAtMillis = nowMs + 600_000L)

        val pruned = TripAlarmLogic.pruneExpired(listOf(past, later, sooner), nowMs)
        assertEquals(listOf("sooner", "later"), pruned.map { it.id })
    }

    @Test
    fun formatActivationSummaryUsesSlovakSpacingAndRelativeDayLabels() {
        val nowMs = LocalDate.of(2026, 12, 11)
            .atTime(7, 0)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        val todayMs = LocalDate.of(2026, 12, 11)
            .atTime(9, 10)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        val tomorrowMs = LocalDate.of(2026, 12, 12)
            .atTime(9, 10)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        val laterMs = LocalDate.of(2026, 12, 15)
            .atTime(9, 10)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()

        assertEquals("Dnes o 09:10", TripAlarmLogic.formatActivationSummary(todayMs, nowMs))
        assertEquals("Zajtra o 09:10", TripAlarmLogic.formatActivationSummary(tomorrowMs, nowMs))
        assertEquals("15. 12. 2026 o 09:10", TripAlarmLogic.formatActivationSummary(laterMs, nowMs))
    }

    @Test
    fun overnightTicketItineraryArrivalRollsIntoNextDay() {
        val depMs = LocalDate.of(2026, 12, 11)
            .atTime(23, 10)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        val ticket = StoredTicket(
            id = "night-1",
            title = "Košice → Bratislava hl.st.",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = depMs - 3_600_000L,
            origin = "Košice",
            destination = "Bratislava hl.st.",
            validFromDisplay = "11. 12. 2026 23:10",
            validToDisplay = "12. 12. 2026 01:15",
            departureEpochMillis = depMs,
            trainsSummary = "R 614",
            legs = listOf(
                ParsedTicketLeg(
                    from = "Košice",
                    to = "Bratislava hl.st.",
                    train = "R 614",
                    info = "23:10 → 01:15 • 2. tr."
                )
            )
        )

        val model = ItineraryBuilder.fromTickets(listOf(ticket), graph = null, nowMs = depMs - 60_000L)

        assertEquals(depMs, model.departureEpochMs)
        assertTrue(model.arrivalEpochMs > model.departureEpochMs)
        val expectedArrMs = LocalDate.of(2026, 12, 12)
            .atTime(1, 15)
            .atZone(TripAlarmLogic.BRATISLAVA_ZONE)
            .toInstant()
            .toEpochMilli()
        assertEquals(expectedArrMs, model.arrivalEpochMs)
    }
}
