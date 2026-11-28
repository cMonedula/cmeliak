package sk.cmeliak.app.trip

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import sk.cmeliak.app.ui.ItineraryModel
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

object CalendarExporter {
    const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
    private const val SAMSUNG_TRAIN_STICKER = "emoji.TravelAndPlacesEmoji/🚂/TypeEmoji"

    private val ICS_LOCAL_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val ICS_UTC_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    fun isSamsungCalendarInstalled(context: Context): Boolean {
        return context.packageManager.getLaunchIntentForPackage(SAMSUNG_CALENDAR_PACKAGE) != null
    }

    fun exportToCalendar(context: Context, model: ItineraryModel) {
        val description = model.legs.joinToString("\n") {
            "${it.trainCode}: ${it.fromName} (${it.depTime}) → ${it.toName} (${it.arrTime})"
        }
        val originLocation = model.legs.firstOrNull()?.fromName.orEmpty()

        if (isSamsungCalendarInstalled(context) && model.departureEpochMs > 0L) {
            val openedIcs = runCatching {
                val icsContent = buildSamsungIcs(
                    title = model.routeTitle,
                    description = description,
                    location = originLocation,
                    startEpochMs = model.departureEpochMs,
                    endEpochMs = if (model.arrivalEpochMs > model.departureEpochMs) {
                        model.arrivalEpochMs
                    } else {
                        model.departureEpochMs + 30 * 60_000L
                    }
                )
                val dir = File(context.cacheDir, "calendar").apply { mkdirs() }
                val file = File(dir, "cmeliak_trip.ics")
                file.writeText(icsContent, Charsets.UTF_8)

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/calendar")
                    setPackage(SAMSUNG_CALENDAR_PACKAGE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)

            if (openedIcs) return
        }

        // Standard Android Calendar fallback (no duplicate train emoji when Samsung Calendar is installed)
        val hasSamsung = isSamsungCalendarInstalled(context)
        val calIntent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(
                CalendarContract.Events.TITLE,
                if (hasSamsung) model.routeTitle else "🚂 ${model.routeTitle}"
            )
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (originLocation.isNotBlank()) {
                putExtra(CalendarContract.Events.EVENT_LOCATION, originLocation)
            }
            if (model.departureEpochMs > 0L) {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, model.departureEpochMs)
            }
            if (model.arrivalEpochMs > model.departureEpochMs) {
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, model.arrivalEpochMs)
            }
        }
        runCatching { context.startActivity(calIntent) }
    }

    private fun buildSamsungIcs(
        title: String,
        description: String,
        location: String,
        startEpochMs: Long,
        endEpochMs: Long
    ): String {
        val zone = ZoneId.of("Europe/Bratislava")
        val nowUtc = Instant.now().atOffset(ZoneOffset.UTC).format(ICS_UTC_FMT)
        val dtStart = Instant.ofEpochMilli(startEpochMs).atZone(zone).format(ICS_LOCAL_FMT)
        val dtEnd = Instant.ofEpochMilli(endEpochMs).atZone(zone).format(ICS_LOCAL_FMT)
        val uid = "$nowUtc-${UUID.randomUUID()}@cmeliak.sk"

        return buildString {
            appendLine("BEGIN:VCALENDAR")
            appendLine("PRODID:-//GALAXY CALENDAR//Calendar//EN")
            appendLine("VERSION:2.0")
            appendLine("CALSCALE:GREGORIAN")
            appendLine("BEGIN:VTIMEZONE")
            appendLine("TZID:Europe/Bratislava")
            appendLine("X-LIC-LOCATION:Europe/Bratislava")
            appendLine("BEGIN:DAYLIGHT")
            appendLine("TZOFFSETFROM:+0100")
            appendLine("TZOFFSETTO:+0200")
            appendLine("TZNAME:CEST")
            appendLine("DTSTART:19810329T020000")
            appendLine("RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU")
            appendLine("END:DAYLIGHT")
            appendLine("BEGIN:STANDARD")
            appendLine("TZOFFSETFROM:+0200")
            appendLine("TZOFFSETTO:+0100")
            appendLine("TZNAME:CET")
            appendLine("DTSTART:19961027T030000")
            appendLine("RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU")
            appendLine("END:STANDARD")
            appendLine("END:VTIMEZONE")
            appendLine("BEGIN:VEVENT")
            appendLine("DTSTAMP:$nowUtc")
            appendLine("UID:$uid")
            appendLine("CREATED:$nowUtc")
            appendLine("SUMMARY:${escapeIcs(title)}")
            if (description.isNotBlank()) {
                appendLine("DESCRIPTION:${escapeIcs(description)}")
            }
            if (location.isNotBlank()) {
                appendLine("LOCATION:${escapeIcs(location)}")
            }
            appendLine("STATUS:CONFIRMED")
            appendLine("TRANSP:OPAQUE")
            appendLine("DTSTART;TZID=Europe/Bratislava;VALUE=DATE-TIME:$dtStart")
            appendLine("DTEND;TZID=Europe/Bratislava;VALUE=DATE-TIME:$dtEnd")
            appendLine("X-GALAXY-LUNAR:0")
            appendLine("X-GALAXY-EXTRA-4:$SAMSUNG_TRAIN_STICKER")
            appendLine("BEGIN:VALARM")
            appendLine("TRIGGER:-PT15M")
            appendLine("ACTION:DISPLAY")
            appendLine("DESCRIPTION:Odchod vlaku")
            appendLine("END:VALARM")
            appendLine("END:VEVENT")
            appendLine("END:VCALENDAR")
        }.replace("\n", "\r\n")
    }

    private fun escapeIcs(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
    }
}
