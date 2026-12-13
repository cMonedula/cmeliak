package sk.cmeliak.app.tickets

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object TicketSelectionHelper {

    private val legTimeRangeRegex = Regex("""(\d{1,2}:\d{2})\s*(?:→|->|-)\s*(\d{1,2}:\d{2})""")
    private val exactTimeRegex = Regex("""^(\d{1,2}):(\d{2})$""")

    private data class TicketWindow(
        val index: Int,
        val startMs: Long,
        val rawEndMs: Long,
        val isSeatReservation: Boolean
    )

    private fun parseHourMinute(raw: String?): Pair<Int, Int>? {
        val trimmed = raw?.trim().orEmpty()
        val m = exactTimeRegex.matchEntire(trimmed) ?: return null
        val hh = m.groupValues[1].toIntOrNull() ?: return null
        val mm = m.groupValues[2].toIntOrNull() ?: return null
        if (hh !in 0..23 || mm !in 0..59) return null
        return hh to mm
    }

    private fun resolveExplicitArrivalMs(
        ticket: StoredTicket,
        startMs: Long,
        zoneId: ZoneId
    ): Long? {
        if (startMs <= 0L) return null
        val arrHm = parseHourMinute(ticket.frozenRoute?.legs?.lastOrNull()?.arrTime)
            ?: ticket.legs.lastOrNull()?.info?.let { info ->
                legTimeRangeRegex.find(info)?.groupValues?.getOrNull(2)?.let(::parseHourMinute)
            }
            ?: return null

        val startZdt = Instant.ofEpochMilli(startMs).atZone(zoneId)
        var arrZdt: ZonedDateTime = startZdt
            .with(LocalTime.of(arrHm.first, arrHm.second))
        if (arrZdt.toInstant().toEpochMilli() < startMs) {
            arrZdt = arrZdt.plusDays(1)
        }
        return arrZdt.toInstant().toEpochMilli()
    }

    /**
     * Picks the ticket index matching the currently active leg of a merged multi-ticket journey
     * (or the next upcoming leg when waiting at a transfer).
     */
    fun selectInitialTicketIndex(
        tickets: List<StoredTicket>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        if (tickets.size <= 1) return 0

        val windows = tickets.mapIndexed { idx, ticket ->
            val startMs = ticket.departureEpochMillis
            val rawEndMs = resolveExplicitArrivalMs(ticket, startMs, zoneId)
                ?: when {
                    ticket.arrivalEpochMillis > startMs && startMs > 0L -> ticket.arrivalEpochMillis
                    startMs > 0L -> startMs + 2 * 3_600_000L
                    else -> ticket.arrivalEpochMillis
                }
            TicketWindow(
                index = idx,
                startMs = startMs,
                rawEndMs = rawEndMs,
                isSeatReservation = ticket.isSeatReservation
            )
        }

        val effectiveEnds = LongArray(windows.size) { i ->
            val current = windows[i]
            if (current.startMs <= 0L) {
                current.rawEndMs
            } else {
                val nextTravelDeparture = windows
                    .asSequence()
                    .drop(i + 1)
                    .filter { !it.isSeatReservation && it.startMs > current.startMs }
                    .minOfOrNull { it.startMs }
                if (nextTravelDeparture != null && current.rawEndMs >= nextTravelDeparture) {
                    (nextTravelDeparture - 1L).coerceAtLeast(current.startMs)
                } else {
                    current.rawEndMs
                }
            }
        }

        // Pass 1: ticket currently riding (latest startMs whose effective window covers nowMs)
        val activeIdx = windows.indices
            .filter { i ->
                val w = windows[i]
                w.startMs > 0L && nowMs >= w.startMs && nowMs <= effectiveEnds[i]
            }
            .sortedWith(
                compareByDescending<Int> { windows[it].startMs }
                    .thenBy { windows[it].isSeatReservation }
                    .thenBy { it }
            )
            .firstOrNull()
        if (activeIdx != null) return activeIdx

        // Pass 2: upcoming ticket (earliest departure after nowMs — covers transfers & pre-trip)
        val upcomingIdx = windows.indices
            .filter { i -> windows[i].startMs > nowMs }
            .sortedWith(
                compareBy<Int> { windows[it].startMs }
                    .thenBy { windows[it].isSeatReservation }
                    .thenBy { it }
            )
            .firstOrNull()
        if (upcomingIdx != null) return upcomingIdx

        // Pass 3: fallback to first non-expired ticket (or 0)
        return tickets.indexOfFirst { !it.isExpired(nowMs) }.takeIf { it >= 0 } ?: 0
    }
}
