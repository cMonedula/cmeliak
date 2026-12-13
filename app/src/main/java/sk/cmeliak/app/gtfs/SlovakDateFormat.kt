package sk.cmeliak.app.gtfs

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Standard Slovak typographic date formatting: spaces after dots, no leading zeros
 * on day or month (e.g. "3. 12. 2026", "3. 12. 2026 08:15", "Štvrtok 3. 12. 2026").
 */
object SlovakDateFormat {

    val SK_LOCALE: Locale = Locale.forLanguageTag("sk-SK")

    val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d. M. yyyy", SK_LOCALE)
    val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d. M. yyyy HH:mm", SK_LOCALE)
    val WEEKDAY_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d. M. yyyy", SK_LOCALE)
    val SHORT_WEEKDAY_DAY_MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d. M.", SK_LOCALE)

    private val DISPLAY_DT_REGEX = Regex("""^(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{4})(?:\s+(\d{1,2}:\d{2}))?$""")
    private val TRAILING_TIME_REGEX = Regex("""\b(\d{1,2}:\d{2})\s*$""")
    private val LEADING_DAY_MONTH_REGEX = Regex("""^(\d{1,2})\.\s*(\d{1,2})\.""")

    fun formatDate(date: LocalDate): String = date.format(DATE_FMT)

    fun formatDateTime(dateTime: LocalDateTime): String = dateTime.format(DATE_TIME_FMT)

    fun formatWeekdayDate(date: LocalDate): String =
        formatWeekdayDate(date, SK_LOCALE)

    fun formatWeekdayDate(date: LocalDate, locale: Locale): String {
        val pattern = if (locale.language.equals("sk", ignoreCase = true) || locale.language.equals("cs", ignoreCase = true)) {
            "EEEE d. M. yyyy"
        } else {
            "EEEE, d MMM yyyy"
        }
        val fmt = if (pattern == "EEEE d. M. yyyy" && locale == SK_LOCALE) {
            WEEKDAY_DATE_FMT
        } else {
            DateTimeFormatter.ofPattern(pattern, locale)
        }
        return date.format(fmt).replaceFirstChar { it.uppercase(locale) }
    }

    fun formatShortWeekdayDayMonth(date: LocalDate, locale: Locale = Locale.getDefault()): String {
        val pattern = if (locale.language.equals("sk", ignoreCase = true) || locale.language.equals("cs", ignoreCase = true)) {
            "EEE d. M."
        } else {
            "EEE, d MMM"
        }
        return date.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun normalizeDisplayDateTime(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val match = DISPLAY_DT_REGEX.matchEntire(trimmed) ?: return trimmed
        val day = match.groupValues[1].toIntOrNull() ?: return trimmed
        val month = match.groupValues[2].toIntOrNull() ?: return trimmed
        val year = match.groupValues[3]
        val time = match.groupValues[4]
        return if (time.isNotEmpty()) "$day. $month. $year $time" else "$day. $month. $year"
    }

    fun extractTimePart(displayDateTime: String, fallback: String = ""): String {
        val match = TRAILING_TIME_REGEX.find(displayDateTime.trim()) ?: return fallback
        return match.groupValues[1]
    }

    fun extractDatePart(displayDateTime: String, fallback: String = ""): String {
        val stripped = TRAILING_TIME_REGEX.replace(displayDateTime.trim(), "").trim()
        if (stripped.isEmpty()) return fallback
        return normalizeDisplayDateTime(stripped)
    }

    fun extractShortDayMonth(displayDateOrDateTime: String): String {
        val trimmed = displayDateOrDateTime.trim()
        val match = LEADING_DAY_MONTH_REGEX.find(trimmed) ?: return trimmed
        val day = match.groupValues[1].toIntOrNull() ?: return trimmed
        val month = match.groupValues[2].toIntOrNull() ?: return trimmed
        return "$day. $month."
    }
}
