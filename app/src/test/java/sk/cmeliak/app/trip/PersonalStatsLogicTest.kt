package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class PersonalStatsLogicTest {

    @Test
    fun deduplicatesArrivalDelayByKeyAndKeepsHigherConfirmedValue() {
        var events = emptyList<PersonalStatEvent>()
        val first = PersonalStatEvent(
            key = "delay:tripA:seg:0",
            kind = PersonalStatEventKind.ARRIVAL_DELAY,
            dateYmd = 20260515,
            value = 12
        )
        events = PersonalStatsLogic.upsertEvent(events, first)
        assertEquals(1, events.size)

        // Same key with lower or equal delay does not duplicate
        events = PersonalStatsLogic.upsertEvent(events, first.copy(value = 10))
        events = PersonalStatsLogic.upsertEvent(events, first.copy(value = 12))
        assertEquals(1, events.size)
        assertEquals(12, events.first().value)

        // Confirmed higher delay at arrival updates value in place
        events = PersonalStatsLogic.upsertEvent(events, first.copy(value = 18))
        assertEquals(1, events.size)
        assertEquals(18, events.first().value)
    }

    @Test
    fun countsAlarmsAndFiltersByWrappedPeriod() {
        val zone = PersonalStatsLogic.BRATISLAVA_ZONE
        val inPeriodMs = ZonedDateTime.of(2026, 4, 10, 14, 20, 0, 0, zone).toInstant().toEpochMilli()
        val afterPeriodMs = ZonedDateTime.of(2026, 12, 13, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

        var events = emptyList<PersonalStatEvent>()
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("delay:1", PersonalStatEventKind.ARRIVAL_DELAY, PersonalStatsLogic.toDateYmd(inPeriodMs), 25)
        )
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("alarm:a1", PersonalStatEventKind.ARRIVAL_ALARM, PersonalStatsLogic.toDateYmd(inPeriodMs), 1)
        )
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("alarm:d1", PersonalStatEventKind.DEPARTURE_REMINDER, PersonalStatsLogic.toDateYmd(inPeriodMs), 1)
        )
        // Duplicate alarm fire key should not double-count
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("alarm:d1", PersonalStatEventKind.DEPARTURE_REMINDER, PersonalStatsLogic.toDateYmd(inPeriodMs), 1)
        )
        // Event outside GVD 2025/2026
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("delay:2", PersonalStatEventKind.ARRIVAL_DELAY, PersonalStatsLogic.toDateYmd(afterPeriodMs), 40)
        )

        val roundtrip = PersonalStatsLogic.deserialize(PersonalStatsLogic.serialize(events))
        assertEquals(4, roundtrip.size)

        val summary = PersonalStatsLogic.summarize(
            events = roundtrip,
            startDate = LocalDate.of(2025, 12, 14),
            endDate = LocalDate.of(2026, 12, 12)
        )
        assertEquals(25, summary.totalDelayMinutes)
        assertEquals(1, summary.delayedArrivalsCount)
        assertEquals(1, summary.arrivalAlarmsCount)
        assertEquals(1, summary.departureRemindersCount)

        val futureSummary = PersonalStatsLogic.summarize(
            events = roundtrip,
            startDate = LocalDate.of(2026, 12, 13),
            endDate = LocalDate.of(2027, 12, 11)
        )
        assertEquals(40, futureSummary.totalDelayMinutes)
        assertTrue(futureSummary.arrivalAlarmsCount == 0)
    }

    @Test
    fun tracksOnTimeArrivalsUpgradesToDelayedAndMissedConnections() {
        var events = emptyList<PersonalStatEvent>()
        // First leg recorded on time, then updated to +15 min delayed
        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip1:seg0", 20260610, 0)
        assertEquals(1, events.size)
        assertEquals(PersonalStatEventKind.ARRIVAL_ON_TIME, events.first().kind)

        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip1:seg0", 20260610, 15)
        assertEquals(1, events.size)
        assertEquals(PersonalStatEventKind.ARRIVAL_DELAY, events.first().kind)
        assertEquals(15, events.first().value)

        // Additional on-time arrivals + one +25 min delay + missed connection alert
        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip2:seg0", 20260611, 0)
        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip3:seg0", 20260612, 0)
        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip4:seg0", 20260613, 0)
        events = PersonalStatsLogic.recordArrivalOutcome(events, "trip5:seg0", 20260614, 25)
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("missed:trip2:0", PersonalStatEventKind.MISSED_CONNECTION_ALERT, 20260611, 1)
        )

        val summary = PersonalStatsLogic.summarize(
            events = events,
            startDate = LocalDate.of(2025, 12, 14),
            endDate = LocalDate.of(2026, 12, 12)
        )
        assertEquals(2, summary.delayedArrivalsCount)
        assertEquals(3, summary.onTimeArrivalsCount)
        assertEquals(5, summary.totalRecordedArrivals)
        assertEquals(60, summary.onTimePercent)
        assertEquals(25, summary.maxSingleDelayMinutes)
        assertEquals(20, summary.avgDelayMinutes)
        assertEquals(1, summary.missedConnectionAlertsCount)
    }

    @Test
    fun summaryExcludesNewTimetableEventsFromPreviousWrappedButIncludesInAllAndCurrentTimetable() {
        var events = emptyList<PersonalStatEvent>()
        events = PersonalStatsLogic.recordArrivalOutcome(events, "dec18:seg0", 20261218, 22)
        events = PersonalStatsLogic.recordArrivalOutcome(events, "dec18b:seg0", 20261218, 0)
        events = PersonalStatsLogic.upsertEvent(
            events,
            PersonalStatEvent("alarm:dec18", PersonalStatEventKind.ARRIVAL_ALARM, 20261218, 1)
        )

        // GVD 2025/2026 window (still visible in Wrapped during 1 month post-end) excludes 2026-12-18
        val gvd2025Summary = PersonalStatsLogic.summarize(
            events = events,
            startDate = LocalDate.of(2025, 12, 14),
            endDate = LocalDate.of(2026, 12, 12)
        )
        assertFalse(gvd2025Summary.hasAnyData)
        assertEquals(0, gvd2025Summary.totalDelayMinutes)
        assertEquals(0, gvd2025Summary.totalRecordedArrivals)

        // GVD 2026/2027 window and unbounded "All recorded" summary include 2026-12-18 events
        val gvd2026Summary = PersonalStatsLogic.summarize(
            events = events,
            startDate = LocalDate.of(2026, 12, 13),
            endDate = LocalDate.of(2027, 12, 11)
        )
        assertTrue(gvd2026Summary.hasAnyData)
        assertEquals(22, gvd2026Summary.totalDelayMinutes)
        assertEquals(2, gvd2026Summary.totalRecordedArrivals)
        assertEquals(50, gvd2026Summary.onTimePercent)
        assertEquals(1, gvd2026Summary.arrivalAlarmsCount)

        val allRecorded = PersonalStatsLogic.summarize(events = events)
        assertEquals(gvd2026Summary, allRecorded)
    }
}
