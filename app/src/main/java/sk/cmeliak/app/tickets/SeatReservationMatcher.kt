package sk.cmeliak.app.tickets

import sk.cmeliak.app.gtfs.normalizeSk
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pairs standalone seat reservations ("miestenka" / "místenka") with stored travel tickets
 * and identifies orphaned seat reservations that lack a valid travel ticket.
 */
object SeatReservationMatcher {

    private val ZONE_SK_CZ = ZoneId.of("Europe/Bratislava")
    private val TRAIN_NUMBER_REGEX = Regex("""\b(\d{2,5})\b""")
    private val DATE_DMY_REGEX = Regex("""\b(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{4})\b""")
    private val STATION_NOISE_REGEX = Regex(
        """\b(?:hl\.?\s*n\.?|os\.?\s*st\.?|hl\.?\s*st\.?|zst\.?|ms|nadr\.?)\b""",
        RegexOption.IGNORE_CASE
    )

    fun findReservationsForTicket(
        ticket: StoredTicket,
        allTickets: List<StoredTicket>,
        groups: List<TicketTripGroup> = emptyList()
    ): List<StoredTicket> {
        if (ticket.isSeatReservation) return emptyList()
        return allTickets.asSequence()
            .filter { it.id != ticket.id && it.isSeatReservation && isPaired(ticket, it, groups) }
            .distinctBy { it.id }
            .toList()
    }

    fun findPairedTicketsForReservation(
        reservation: StoredTicket,
        allTickets: List<StoredTicket>,
        groups: List<TicketTripGroup> = emptyList()
    ): List<StoredTicket> {
        if (!reservation.isSeatReservation) return emptyList()
        return allTickets.asSequence()
            .filter { it.id != reservation.id && !it.isSeatReservation && isPaired(it, reservation, groups) }
            .distinctBy { it.id }
            .toList()
    }

    fun isUnpairedSeatReservation(
        ticket: StoredTicket,
        allTickets: List<StoredTicket>,
        groups: List<TicketTripGroup> = emptyList()
    ): Boolean {
        return ticket.isSeatReservation && findPairedTicketsForReservation(ticket, allTickets, groups).isEmpty()
    }

    fun isPaired(
        travelTicket: StoredTicket,
        reservation: StoredTicket,
        groups: List<TicketTripGroup> = emptyList()
    ): Boolean {
        if (travelTicket.isSeatReservation || !reservation.isSeatReservation) return false
        if (travelTicket.id == reservation.id) return false

        // 1. Explicit user-created trip group overrides automated heuristics
        val groupedTogether = groups.any { g ->
            travelTicket.id in g.ticketIds && reservation.id in g.ticketIds
        }
        if (groupedTogether) return true

        // 2. Date compatibility gate (reservation travel date must fall inside ticket validity)
        val ticketWindow = extractDateRange(travelTicket)
        val resWindow = extractDateRange(reservation)
        if (ticketWindow != null && resWindow != null) {
            val resDate = resWindow.first
            val (ticketStart, ticketEnd) = ticketWindow
            if (resDate.isBefore(ticketStart) || resDate.isAfter(ticketEnd)) {
                return false
            }
        }

        // 3. Matching train number (e.g. RJ 1018 <-> RJ 1018)
        val ticketTrains = extractTrainNumbers(travelTicket)
        val resTrains = extractTrainNumbers(reservation)
        if (ticketTrains.isNotEmpty() && resTrains.isNotEmpty()) {
            if (ticketTrains.any { it in resTrains }) {
                return true
            }
        }

        // 4. Same carrier + matching non-blank document/order number (on compatible dates)
        if (travelTicket.carrierId == reservation.carrierId) {
            val tDoc = travelTicket.documentNumber.trim()
            val rDoc = reservation.documentNumber.trim()
            if (tDoc.isNotBlank() && tDoc.equals(rDoc, ignoreCase = true)) {
                return true
            }
        }

        // 5. Same carrier + matching origin/destination city pair (e.g. Flexi open-train ticket + miestenka)
        if (travelTicket.carrierId == reservation.carrierId) {
            val tOrig = normalizeStationCity(travelTicket.origin)
            val tDest = normalizeStationCity(travelTicket.destination)
            val rOrig = normalizeStationCity(reservation.origin)
            val rDest = normalizeStationCity(reservation.destination)
            if (tOrig.isNotBlank() && tDest.isNotBlank() && rOrig.isNotBlank() && rDest.isNotBlank()) {
                val origMatch = tOrig == rOrig || tOrig.startsWith(rOrig) || rOrig.startsWith(tOrig)
                val destMatch = tDest == rDest || tDest.startsWith(rDest) || rDest.startsWith(tDest)
                if (origMatch && destMatch) {
                    return true
                }
            }
        }

        return false
    }

    private fun extractDateRange(ticket: StoredTicket): Pair<LocalDate, LocalDate>? {
        val startDate = if (ticket.departureEpochMillis > 0L) {
            Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(ZONE_SK_CZ).toLocalDate()
        } else {
            parseDisplayDate(ticket.validFromDisplay)
        } ?: return null

        val rawEndDate = if (ticket.arrivalEpochMillis > 0L) {
            // Note: ČD "26. 12. 2026 24:00" maps to 27. 12. 00:00 Instant; subtract 1 ms so 26. 12. stays end date
            val adjMs = if (ticket.arrivalEpochMillis > ticket.departureEpochMillis) {
                ticket.arrivalEpochMillis - 1L
            } else {
                ticket.arrivalEpochMillis
            }
            Instant.ofEpochMilli(adjMs).atZone(ZONE_SK_CZ).toLocalDate()
        } else {
            parseDisplayDate(ticket.validToDisplay)
        } ?: startDate

        val endDate = if (rawEndDate.isBefore(startDate)) startDate else rawEndDate
        return startDate to endDate
    }

    private fun parseDisplayDate(display: String): LocalDate? {
        val m = DATE_DMY_REGEX.find(display) ?: return null
        val d = m.groupValues[1].toIntOrNull() ?: return null
        val mo = m.groupValues[2].toIntOrNull() ?: return null
        val y = m.groupValues[3].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(y, mo, d) }.getOrNull()
    }

    private fun extractTrainNumbers(ticket: StoredTicket): Set<String> {
        val sources = sequence {
            yield(ticket.trainsSummary)
            for (leg in ticket.legs) yield(leg.train)
        }
        return buildSet {
            for (src in sources) {
                TRAIN_NUMBER_REGEX.findAll(src).forEach { m ->
                    add(m.groupValues[1])
                }
            }
        }
    }

    private fun normalizeStationCity(raw: String): String {
        val norm = normalizeSk(raw)
        if (norm.isBlank()) return ""
        return norm
            .replace(',', ' ')
            .replace(STATION_NOISE_REGEX, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
