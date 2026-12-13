package sk.cmeliak.app.tickets

import android.content.Context
import sk.cmeliak.app.R

/**
 * Formats and parses structured railway seat notes ("Vozeň" / "Miesto") stored in [StoredTicket.seatNote].
 */
object SeatNoteFormatter {

    private val WAGON_AND_SEAT_REGEX = Regex(
        """^(?:voz(?:eň|en|\.)?|car|coach)\s*([^,/·]+?)(?:\s*[,/·]\s*(?:m(?:iesto|\.)?|seat)\s*(.+))?$""",
        RegexOption.IGNORE_CASE
    )
    private val SEAT_ONLY_REGEX = Regex(
        """^(?:m(?:iesto|\.)?|seat)\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val LEGACY_SPLIT_REGEX = Regex("""[/,]""")

    fun format(wagon: String, seat: String): String {
        val w = wagon.trim()
        val s = seat.trim()
        return when {
            w.isNotEmpty() && s.isNotEmpty() -> "Voz. $w, m. $s"
            w.isNotEmpty() -> "Voz. $w"
            s.isNotEmpty() -> "m. $s"
            else -> ""
        }
    }

    fun formatLocalized(context: Context, wagon: String, seat: String): String {
        val w = wagon.trim()
        val s = seat.trim()
        return when {
            w.isNotEmpty() && s.isNotEmpty() -> context.getString(R.string.seat_note_both, w, s)
            w.isNotEmpty() -> context.getString(R.string.seat_note_wagon_only, w)
            s.isNotEmpty() -> context.getString(R.string.seat_note_seat_only, s)
            else -> ""
        }
    }

    fun parse(seatNote: String): Pair<String, String> {
        val trimmed = seatNote.trim()
        if (trimmed.isEmpty()) return "" to ""

        val wagonMatch = WAGON_AND_SEAT_REGEX.matchEntire(trimmed)
        if (wagonMatch != null) {
            val w = wagonMatch.groupValues[1].trim()
            val s = wagonMatch.groupValues[2].trim()
            return w to s
        }

        val seatMatch = SEAT_ONLY_REGEX.matchEntire(trimmed)
        if (seatMatch != null) {
            return "" to seatMatch.groupValues[1].trim()
        }

        val legacyParts = trimmed.split(LEGACY_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (legacyParts.size == 2) {
            return legacyParts[0] to legacyParts[1]
        }

        return "" to trimmed
    }
}
