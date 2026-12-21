package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.ServiceCalendar
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.StopTimeEntry
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class CommuterTrainScheduleTest {

    @Test
    fun jsonRoundTripPreservesAndDefaultsReminderLeadMinutes() {
        val sub = CommuterTrainSubscription(
            id = "sub-1",
            trainCode = "Os 3307",
            fromStopName = "Žilina",
            toStopName = "Vrútky",
            daysMask = CommuterTrainHelper.WEEKDAYS_MASK,
            depTimeHint = "07:12",
            reminderLeadMinutes = 15,
            createdAtMillis = 1_700_000_000_000L
        )
        val restored = CommuterTrainSubscription.fromJson(sub.toJson())
        assertNotNull(restored)
        assertEquals(15, restored!!.reminderLeadMinutes)

        val legacyJson = sub.toJson().apply { remove("reminderLeadMinutes") }
        val legacyRestored = CommuterTrainSubscription.fromJson(legacyJson)
        assertNotNull(legacyRestored)
        assertNull(legacyRestored!!.reminderLeadMinutes)
    }

    @Test
    fun computeNextTriggerSchedulesTodayAndSkipsInactiveWeekend() {
        val zone = TripAlarmLogic.BRATISLAVA_ZONE
        val sub = CommuterTrainSubscription(
            id = "sub-2",
            trainCode = "R 933",
            fromStopName = "Žilina",
            toStopName = "Martin",
            daysMask = CommuterTrainHelper.WEEKDAYS_MASK,
            depTimeHint = "07:30",
            reminderLeadMinutes = 15
        )

        // Friday 2026-12-18 at 07:00 -> trigger is same Friday at 07:15
        val fridayMorningMs = LocalDateTime.of(2026, 12, 18, 7, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val sameDay = CommuterTrainHelper.computeNextTrigger(sub, fridayMorningMs, zone)
        assertNotNull(sameDay)
        assertEquals(LocalDate.of(2026, 12, 18), sameDay!!.date)
        assertEquals("07:15", TripAlarmLogic.formatClockTime(sameDay.triggerAtMillis, zone))

        // Friday 2026-12-18 at 07:20 (past 07:15 trigger) with WEEKDAYS_MASK -> skips Sat/Sun to Mon 2026-12-21
        val fridayAfterTriggerMs = LocalDateTime.of(2026, 12, 18, 7, 20)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val nextWeek = CommuterTrainHelper.computeNextTrigger(sub, fridayAfterTriggerMs, zone)
        assertNotNull(nextWeek)
        assertEquals(DayOfWeek.MONDAY, nextWeek!!.date.dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 21), nextWeek.date)
        assertEquals("07:15", TripAlarmLogic.formatClockTime(nextWeek.triggerAtMillis, zone))
    }

    @Test
    fun computeNextTriggerReturnsNullWhenDisabledOrMissingDepTime() {
        val disabled = CommuterTrainSubscription(
            id = "sub-3",
            trainCode = "Os 3307",
            fromStopName = "Žilina",
            toStopName = "Vrútky",
            depTimeHint = "07:12",
            reminderLeadMinutes = null
        )
        assertNull(CommuterTrainHelper.computeNextTrigger(disabled))

        val missingDep = disabled.copy(depTimeHint = "", reminderLeadMinutes = 15)
        assertNull(CommuterTrainHelper.computeNextTrigger(missingDep))
    }

    @Test
    fun findDirectTrainsBetweenOrdersChronologicallyRejectsReverseAndMergesDays() {
        val stops = listOf(
            Stop(0, "s0", "Žilina", normalizeSk("Žilina"), 49.22, 18.74),
            Stop(1, "s1", "Vrútky", normalizeSk("Vrútky"), 49.11, 18.92),
            Stop(2, "s2", "Zvolen osob.st.", normalizeSk("Zvolen osob.st."), 48.57, 19.12)
        )
        val r916 = RouteInfo("r916", "0", "ZSSK", "R 916", "R 916", "", "E05A00", "FFFFFF")
        val r918 = RouteInfo("r918", "0", "ZSSK", "R 918", "R 918", "", "E05A00", "FFFFFF")
        val r917 = RouteInfo("r917", "0", "ZSSK", "R 917", "R 917", "", "E05A00", "FFFFFF")
        val trips = listOf(
            // Later train listed first to verify chronological sorting
            TripInfo(0, "t918", r918, "S_ALL", "Zvolen osob.st.", "918"),
            // Same train R 916 in two service variants (weekdays + weekends) -> merged to ALL_DAYS_MASK
            TripInfo(1, "t916_wd", r916, "S_WD", "Zvolen osob.st.", "916"),
            TripInfo(2, "t916_we", r916, "S_WE", "Zvolen osob.st.", "916"),
            // Reverse direction Zvolen -> Žilina must be ignored
            TripInfo(3, "t917_rev", r917, "S_ALL", "Žilina", "917")
        )
        val tripStops = listOf(
            listOf(StopTimeEntry(0, 36000, 36000, 1), StopTimeEntry(1, 37200, 37260, 2), StopTimeEntry(2, 41400, 41400, 3)),
            listOf(StopTimeEntry(0, 28800, 28800, 1), StopTimeEntry(1, 30000, 30060, 2), StopTimeEntry(2, 34200, 34200, 3)),
            listOf(StopTimeEntry(0, 28800, 28800, 1), StopTimeEntry(1, 30000, 30060, 2), StopTimeEntry(2, 34200, 34200, 3)),
            listOf(StopTimeEntry(2, 25000, 25000, 1), StopTimeEntry(1, 29000, 29060, 2), StopTimeEntry(0, 30200, 30200, 3))
        )
        val graph = GtfsGraph(
            feedVersion = "test",
            feedEndDate = "20261231",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = mapOf(
                "S_ALL" to ServiceCalendar("S_ALL", CommuterTrainHelper.ALL_DAYS_MASK, 20260101, 20261231),
                "S_WD" to ServiceCalendar("S_WD", CommuterTrainHelper.WEEKDAYS_MASK, 20260101, 20261231),
                "S_WE" to ServiceCalendar("S_WE", CommuterTrainHelper.WEEKENDS_MASK, 20260101, 20261231)
            ),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(3) { emptyList() },
            loadDurationMs = 1L
        )

        val direct = CommuterTrainHelper.findDirectTrainsBetween(graph, 0, 2)
        assertEquals(2, direct.size)
        assertEquals("R 916", direct[0].trainCode)
        assertEquals(28800, direct[0].depSec)
        assertEquals(CommuterTrainHelper.ALL_DAYS_MASK, direct[0].daysMask)
        assertEquals("R 918", direct[1].trainCode)
        assertEquals(36000, direct[1].depSec)
    }

    @Test
    fun searchTrainsByCodeMatchesNumericAndLabelAndDeduplicates() {
        val stops = listOf(
            Stop(0, "s0", "Žilina", normalizeSk("Žilina"), 49.22, 18.74),
            Stop(1, "s1", "Vrútky", normalizeSk("Vrútky"), 49.11, 18.92),
            Stop(2, "s2", "Zvolen osob.st.", normalizeSk("Zvolen osob.st."), 48.57, 19.12)
        )
        val r916 = RouteInfo("r916", "0", "ZSSK", "R 916", "R 916", "", "E05A00", "FFFFFF")
        val os3307 = RouteInfo("os3307", "0", "ZSSK", "Os 3307", "Os 3307", "", "2E7D32", "FFFFFF")
        val trips = listOf(
            TripInfo(0, "t916_wd", r916, "S_WD", "Zvolen osob.st.", "916"),
            TripInfo(1, "t916_we", r916, "S_WE", "Zvolen osob.st.", "916"),
            TripInfo(2, "t3307", os3307, "S_ALL", "Vrútky", "3307")
        )
        val tripStops = listOf(
            listOf(StopTimeEntry(0, 28800, 28800, 1), StopTimeEntry(1, 30000, 30060, 2), StopTimeEntry(2, 34200, 34200, 3)),
            listOf(StopTimeEntry(0, 28800, 28800, 1), StopTimeEntry(1, 30000, 30060, 2), StopTimeEntry(2, 34200, 34200, 3)),
            listOf(StopTimeEntry(0, 25920, 25920, 1), StopTimeEntry(1, 27120, 27120, 2))
        )
        val graph = GtfsGraph(
            feedVersion = "test",
            feedEndDate = "20261231",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = mapOf(
                "S_ALL" to ServiceCalendar("S_ALL", CommuterTrainHelper.ALL_DAYS_MASK, 20260101, 20261231),
                "S_WD" to ServiceCalendar("S_WD", CommuterTrainHelper.WEEKDAYS_MASK, 20260101, 20261231),
                "S_WE" to ServiceCalendar("S_WE", CommuterTrainHelper.WEEKENDS_MASK, 20260101, 20261231)
            ),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(3) { emptyList() },
            loadDurationMs = 1L
        )

        val byDigits = CommuterTrainHelper.searchTrainsByCode(graph, "916")
        assertEquals(1, byDigits.size)
        assertEquals("R 916", byDigits[0].trainCode)
        assertEquals(CommuterTrainHelper.ALL_DAYS_MASK, byDigits[0].daysMask)
        assertEquals(listOf("Žilina", "Vrútky", "Zvolen osob.st."), byDigits[0].stopNames)
        assertEquals(listOf(28800, 30060, 34200), byDigits[0].stopDepSecs)

        val byLabel = CommuterTrainHelper.searchTrainsByCode(graph, "R 916")
        assertEquals(1, byLabel.size)
        assertEquals("R 916", byLabel[0].trainCode)

        assertEquals(0, CommuterTrainHelper.searchTrainsByCode(graph, "9").size)
    }
}
