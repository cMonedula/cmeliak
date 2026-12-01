package sk.cmeliak.app.tickets

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TicketImportFallbackHelperTest {

    private fun baseStoredTicket() = StoredTicket(
        id = "existing-uuid-123",
        title = "Zvolen → Zvolen mesto",
        matrixSize = 87,
        matrixBitsBase64 = "OLD_BAD_AZTEC_BASE64",
        addedAtMillis = 1_700_000_000_000L,
        documentNumber = "1133129094051645",
        origin = "Zvolen",
        destination = "Zvolen mesto",
        validFromDisplay = "29.11.2026 15:06",
        validToDisplay = "30.11.2026 04:00",
        departureEpochMillis = 1_795_961_160_000L,
        arrivalEpochMillis = 1_795_961_520_000L,
        trainsSummary = "R 837",
        travelClass = "2.tr.",
        priceDisplay = "0,00 €",
        passengerName = "Zuzana Miadoková",
        customerCardId = "4912197",
        tariff = "100 % ZĽAVA",
        legs = listOf(ParsedTicketLeg("Zvolen", "Zvolen mesto", "R 837", "")),
        seatNote = "Vozeň 2, miesto 42"
    )

    private fun baseParsedData() = ParsedTicketData(
        documentNumber = "1133129094051645",
        origin = "Zvolen",
        destination = "Zvolen mesto",
        validFromDisplay = "29.11.2026 15:06",
        validToDisplay = "30.11.2026 04:00",
        departureEpochMillis = 1_795_961_160_000L,
        arrivalEpochMillis = 1_795_961_520_000L,
        trainsSummary = "R 837",
        travelClass = "2.tr.",
        priceDisplay = "0,00 €",
        passengerName = "Zuzana Miadoková",
        customerCardId = "4912197",
        tariff = "100 % ZĽAVA",
        legs = listOf(ParsedTicketLeg("Zvolen", "Zvolen mesto", "R 837", ""))
    )

    @Test
    fun mergeWithExistingPreservesIdentityAndRegeneratesAztecOnlyWhenMatrixChanges() {
        val existing = baseStoredTicket()
        val extracted = ExtractedAztecTicket(
            data = baseParsedData(),
            matrixSize = 87,
            matrixBitsBase64 = "CLEAN_REPAIRED_AZTEC_BASE64"
        )

        val outcome = TicketImportFallbackHelper.mergeWithExistingByDocNumber(existing, extracted)
        assertEquals(TicketImportAction.AZTEC_REGENERATED, outcome.action)
        assertEquals(listOf("Aztec kód"), outcome.changedFields)
        assertEquals(existing.id, outcome.ticket.id)
        assertEquals(existing.addedAtMillis, outcome.ticket.addedAtMillis)
        assertEquals(existing.seatNote, outcome.ticket.seatNote)
        assertEquals("CLEAN_REPAIRED_AZTEC_BASE64", outcome.ticket.matrixBitsBase64)
    }

    @Test
    fun mergeWithExistingDetectsDiffsAndNeverOverwritesWithBlankFields() {
        val existing = baseStoredTicket()
        val updatedData = baseParsedData().copy(
            trainsSummary = "R 839",
            priceDisplay = "1,40 €",
            passengerName = "",
            customerCardId = "",
            legs = emptyList()
        )
        val extracted = ExtractedAztecTicket(
            data = updatedData,
            matrixSize = 87,
            matrixBitsBase64 = "CLEAN_REPAIRED_AZTEC_BASE64"
        )

        val outcome = TicketImportFallbackHelper.mergeWithExistingByDocNumber(existing, extracted)
        assertEquals(TicketImportAction.UPDATED_WITH_DIFFS, outcome.action)
        assertEquals(listOf("Aztec kód", "vlaky", "cena"), outcome.changedFields)
        assertEquals("R 839", outcome.ticket.trainsSummary)
        assertEquals("1,40 €", outcome.ticket.priceDisplay)
        // Blank incoming fields preserve previously parsed values
        assertEquals("Zuzana Miadoková", outcome.ticket.passengerName)
        assertEquals("4912197", outcome.ticket.customerCardId)
        assertEquals(existing.legs, outcome.ticket.legs)
    }

    @Test
    fun mergeWithExistingReportsUnchangedWhenAllFieldsMatch() {
        val existing = baseStoredTicket()
        val extracted = ExtractedAztecTicket(
            data = baseParsedData(),
            matrixSize = existing.matrixSize,
            matrixBitsBase64 = existing.matrixBitsBase64
        )

        val outcome = TicketImportFallbackHelper.mergeWithExistingByDocNumber(existing, extracted)
        assertEquals(TicketImportAction.UNCHANGED_VERIFIED, outcome.action)
        assertEquals(emptyList<String>(), outcome.changedFields)
        assertEquals(existing, outcome.ticket)
    }

    @Test
    fun detectSupportedFileKindRecognizesBinariesAndRejectsHtmlOrTinyPayloads() {
        val pdf = "%PDF-1.4\n".toByteArray() + ByteArray(64)
        assertEquals("pdf" to "application/pdf", TicketImportFallbackHelper.detectSupportedFileKind(pdf))

        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(64)
        assertEquals("zip" to "application/zip", TicketImportFallbackHelper.detectSupportedFileKind(zip))

        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        ) + ByteArray(64)
        assertEquals("png" to "image/png", TicketImportFallbackHelper.detectSupportedFileKind(png))

        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64)
        assertEquals("jpg" to "image/jpeg", TicketImportFallbackHelper.detectSupportedFileKind(jpg))

        val webp = "RIFF1234WEBP".toByteArray() + ByteArray(64)
        assertEquals("webp" to "image/webp", TicketImportFallbackHelper.detectSupportedFileKind(webp))

        val html = "<!DOCTYPE html><html><body>Error</body></html>".toByteArray()
        assertNull(TicketImportFallbackHelper.detectSupportedFileKind(html))
        assertNull(TicketImportFallbackHelper.detectSupportedFileKind(byteArrayOf(0x25, 0x50, 0x44, 0x46)))
    }

    @Test
    fun extractEmbeddedJpegsFromPdfSlicesExactJpegStreamWithStuffedFfBytes() {
        // Construct a synthetic JPEG containing APP0 (FFE0, len 16), SOS (FFDA, len 8),
        // entropy data with 0xFF 0x00 byte stuffing and padding > 1024 bytes, and EOI (FFD9)
        val jpeg = buildList<Byte> {
            // SOI
            add(0xFF.toByte()); add(0xD8.toByte())
            // APP0 marker + length 16 (2 bytes length + 14 payload bytes)
            add(0xFF.toByte()); add(0xE0.toByte())
            add(0x00); add(0x10)
            repeat(14) { add(0x41) }
            // SOS marker + length 8 (2 bytes length + 6 payload bytes)
            add(0xFF.toByte()); add(0xDA.toByte())
            add(0x00); add(0x08)
            repeat(6) { add(0x11) }
            // Stuffed 0xFF 0x00 + RST0 0xFF 0xD0 inside entropy stream + >1100 payload bytes
            add(0xFF.toByte()); add(0x00)
            add(0xFF.toByte()); add(0xD0.toByte())
            repeat(1100) { idx -> add((idx % 200 + 1).toByte()) }
            // EOI
            add(0xFF.toByte()); add(0xD9.toByte())
        }.toByteArray()

        val pdfPrefix = "%PDF-1.4\n1 0 obj\n<< /Filter /DCTDecode >>\nstream\n".toByteArray()
        val pdfSuffix = "\nendstream\nendobj\n%%EOF".toByteArray()
        val fakePdf = pdfPrefix + jpeg + pdfSuffix

        val extracted = TicketImportFallbackHelper.extractEmbeddedJpegsFromPdf(fakePdf)
        assertEquals(1, extracted.size)
        assertNotNull(extracted.firstOrNull())
        assertArrayEquals(jpeg, extracted.first())
    }
}
