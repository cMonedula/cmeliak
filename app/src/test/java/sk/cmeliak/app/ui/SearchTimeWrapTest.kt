package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SearchTimeWrapTest {

    @Test
    fun forwardShiftAcrossMidnightRollsToNextDay() {
        val date = LocalDate.of(2026, 12, 1)
        val timeSec = 23 * 3600 + 39 * 60
        val (nextDate, nextSec) = shiftSearchDateTime(date, timeSec, 60)
        assertEquals(LocalDate.of(2026, 12, 2), nextDate)
        assertEquals(0 * 3600 + 39 * 60, nextSec)
    }

    @Test
    fun backwardShiftAcrossMidnightRollsToPreviousDay() {
        val date = LocalDate.of(2026, 12, 2)
        val (prevDate, prevSec) = shiftSearchDateTime(date, 0 * 3600 + 25 * 60, -60)
        assertEquals(LocalDate.of(2026, 12, 1), prevDate)
        assertEquals(23 * 3600 + 25 * 60, prevSec)

        val (midnightDate, midnightSec) = shiftSearchDateTime(date, 0, -60)
        assertEquals(LocalDate.of(2026, 12, 1), midnightDate)
        assertEquals(23 * 3600, midnightSec)
    }

    @Test
    fun yearBoundaryForwardShiftRollsIntoNewYear() {
        val date = LocalDate.of(2026, 12, 31)
        val (nextDate, nextSec) = shiftSearchDateTime(date, 23 * 3600 + 30 * 60, 60)
        assertEquals(LocalDate.of(2027, 1, 1), nextDate)
        assertEquals(0 * 3600 + 30 * 60, nextSec)
    }

    @Test
    fun sameDayShiftPreservesDate() {
        val date = LocalDate.of(2026, 12, 2)
        val (sameDate, shiftedSec) = shiftSearchDateTime(date, 14 * 3600 + 15 * 60, 60)
        assertEquals(date, sameDate)
        assertEquals(15 * 3600 + 15 * 60, shiftedSec)
    }
}
