package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Test

class SeatNoteFormatterTest {

    @Test
    fun formatHandlesBothFieldsSingleFieldAndEmpty() {
        assertEquals("Voz. 355, m. 42", SeatNoteFormatter.format("355", "42"))
        assertEquals("Voz. 355, m. 42", SeatNoteFormatter.format("  355 ", " 42  "))
        assertEquals("Voz. 355", SeatNoteFormatter.format("355", ""))
        assertEquals("m. 42", SeatNoteFormatter.format("", "42"))
        assertEquals("", SeatNoteFormatter.format("   ", " "))
    }

    @Test
    fun parseRoundTripsFormattedAndLegacySeatNotes() {
        assertEquals("355" to "42", SeatNoteFormatter.parse("Voz. 355, m. 42"))
        assertEquals("355" to "", SeatNoteFormatter.parse("Voz. 355"))
        assertEquals("" to "42", SeatNoteFormatter.parse("m. 42"))
        assertEquals("355" to "42", SeatNoteFormatter.parse("Vozeň 355, miesto 42"))
        assertEquals("12" to "64", SeatNoteFormatter.parse("12/64"))
        assertEquals("" to "okno 42", SeatNoteFormatter.parse("okno 42"))
        assertEquals("" to "", SeatNoteFormatter.parse("   "))
    }
}
