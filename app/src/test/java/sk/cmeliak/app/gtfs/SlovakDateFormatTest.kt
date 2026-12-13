package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class SlovakDateFormatTest {

    @Test
    fun formatsDatesWithSpacesAfterDotsAndNoLeadingZeros() {
        val d = LocalDate.of(2026, 12, 3)
        val jan = LocalDate.of(2026, 1, 5)
        val dt = LocalDateTime.of(2026, 3, 9, 8, 5)

        assertEquals("3. 12. 2026", SlovakDateFormat.formatDate(d))
        assertEquals("5. 1. 2026", SlovakDateFormat.formatDate(jan))
        assertEquals("9. 3. 2026 08:05", SlovakDateFormat.formatDateTime(dt))
        assertEquals("3. 12. 2026", formatGtfsYmdSk("20261203"))

        val weekday = SlovakDateFormat.formatWeekdayDate(d)
        assertEquals("Štvrtok 3. 12. 2026", weekday)
    }

    @Test
    fun normalizesLegacyCompactDatesToSlovakSpacing() {
        assertEquals("3. 12. 2026 08:15", SlovakDateFormat.normalizeDisplayDateTime("03.12.2026 08:15"))
        assertEquals("29. 11. 2026 13:47", SlovakDateFormat.normalizeDisplayDateTime("29.11.2026 13:47"))
        assertEquals("12. 12. 2026", SlovakDateFormat.normalizeDisplayDateTime("12.12.2026"))
        assertEquals("3. 12. 2026 08:15", SlovakDateFormat.normalizeDisplayDateTime("3. 12. 2026 08:15"))
        assertEquals("", SlovakDateFormat.normalizeDisplayDateTime("   "))
    }

    @Test
    fun extractsDateTimeAndShortDayMonthSafelyWhenSpacesPresent() {
        val spaced = "3. 12. 2026 15:06"
        val legacy = "03.12.2026 15:06"

        assertEquals("15:06", SlovakDateFormat.extractTimePart(spaced))
        assertEquals("15:06", SlovakDateFormat.extractTimePart(legacy))
        assertEquals("3. 12. 2026", SlovakDateFormat.extractDatePart(spaced))
        assertEquals("3. 12. 2026", SlovakDateFormat.extractDatePart(legacy))
        assertEquals("3. 12.", SlovakDateFormat.extractShortDayMonth(spaced))
        assertEquals("3. 12.", SlovakDateFormat.extractShortDayMonth(legacy))
        assertEquals("--:--", SlovakDateFormat.extractTimePart("3. 12. 2026", "--:--"))
    }

    @Test
    fun formatsLocaleAwareEnglishWeekdayAndShortDayMonthDates() {
        val d = LocalDate.of(2026, 12, 3)
        assertEquals("Thursday, 3 Dec 2026", SlovakDateFormat.formatWeekdayDate(d, Locale.ENGLISH))
        assertEquals("Thu, 3 Dec", SlovakDateFormat.formatShortWeekdayDayMonth(d, Locale.ENGLISH))
    }
}
