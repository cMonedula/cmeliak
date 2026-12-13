package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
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
}
