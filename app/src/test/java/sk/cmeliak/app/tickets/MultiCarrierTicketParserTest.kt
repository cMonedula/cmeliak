package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.ItineraryBuilder
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater

class MultiCarrierTicketParserTest {

    @Test
    fun carrierLauncherPrioritizesVerifiedMujVlakAndRegioJetPackages() {
        assertEquals("cz.cd.mujvlak.an", Carrier.CD.packages.first())
        assertEquals("Můj vlak", Carrier.CD.appButtonLabel)
        assertEquals("cz.studio9.sa", Carrier.REGIOJET.packages.first())
        assertEquals("RegioJet", Carrier.REGIOJET.appButtonLabel)
        assertEquals("ZSSK", Carrier.ZSSK.appButtonLabel)
    }

    @Test
    fun detectsAndParsesRegioJetElectronicTicketPdfAndQr() {
        val sampleRjPdfText = """
            2/88
            Electronic ticket
            1000000001
            1 (Adult 18-64 years)
            Number of passengers (used tariffs):
            Route
            Date
            Station/Transfer
            Arrival
            Departure
            Platf.
            Connection
            Coach/Seats
            Fri 12/25/26
            Bratislava, MS
            12:40PM
            Bratislava → Prague (RJ, RJ 1048)
            Pardubice, MS
            3:51PM
            18.70 EUR
            Price:
            more than 15 minutes: 0 %, less than 15 minutes: not possible
            Cancellation terms:
            more than 15 minutes: by cancellation for 0 EUR, less than 15 minutes: rebook not possible
            Rebook terms:
            STANDARD
            Fare:
            RJ - RegioJet a.s., ID: 28333187, internet: www.regiojet.cz
        """.trimIndent()
        val qrText = "2;RJ_SEAT;1000000002"

        assertEquals(Carrier.REGIOJET, MultiCarrierTicketParser.detectCarrier(sampleRjPdfText, qrText, qrText.toByteArray()))
        assertEquals(Carrier.REGIOJET, MultiCarrierTicketParser.detectCarrier("", qrText, qrText.toByteArray()))

        val parsed = MultiCarrierTicketParser.parseRegioJetMetadata(sampleRjPdfText, qrText)
        assertEquals("regiojet", parsed.carrierId)
        assertEquals("1000000002", parsed.documentNumber)
        assertEquals("1000000001", parsed.customerCardId)
        assertEquals("Bratislava, MS", parsed.origin)
        assertEquals("Pardubice, MS", parsed.destination)
        assertEquals("25. 12. 2026 12:40", parsed.validFromDisplay)
        assertEquals("25. 12. 2026 15:51", parsed.validToDisplay)
        assertEquals("RJ 1048", parsed.trainsSummary)
        assertEquals("18.70 EUR", parsed.priceDisplay)
        assertEquals("STANDARD", parsed.tariff)
        assertEquals("Voz. 2, m. 88", parsed.seatNote)
        assertEquals(1, parsed.legs.size)
        assertEquals("RJ 1048", parsed.legs[0].train)
        assertTrue(parsed.legs[0].info.contains("12:40 → 15:51"))
        assertTrue(parsed.departureEpochMillis > 0L)
        assertTrue(parsed.arrivalEpochMillis > parsed.departureEpochMillis)
    }

    @Test
    fun detectsAndParsesCdEticketPdfAndBuildsTwoLegItineraryForMujVlak() {
        val sampleCdPdfText = """
            Kód nepřehýbejte! / Do not fold the barcode!
            Údaje pro kontrolu
            Control data
            Doklad číslo / Document no.:
            *11-1111-111
            Jméno / Name:
            Peter Test
            Kód transakce / Transaction code:
            A B C D E F
            1154
            TICKET
            eTiket
            Peter Test
            Osob: 1
            Z/FROM/VON
            @
            @
            @
            DO/TO/NACH
            TŘÍDA/
            CL./KL.
            25/12
            *
            16:32
            *
            Pardubice hl.n.
            *
            Hronov
            *
            26/12
            *
            24:00
            *
            2
            *
            Přes: HradKrHl,Jarom,Starkoč,Václav
            Platí jen ve vlacích ČD.
            1 x Flexi základní jednosměrná
            Km: 74
            Cena
            168 Kč
            Datum vystavení/datum platby:
            Plátce DPH:
            Prodejce:
            9.12.2026 21:58
            České dráhy, a.s. 30003
            Jízdní řád
            Timetable
            Stanice
            Odj. / Příj.
            x
            w
            Místo / Seat
            Pardubice hl.n.
            Hradec Králové hl.n.
            25.12.
            25.12.
            16:32
            16:55
            Os 6246
            Hradec Králové hl.n.
            Hronov
            25.12.
            25.12.
            17:04
            18:08
            Sp 2090
            Jízdní řád má pouze informativní charakter.
        """.trimIndent()
        val fakeUicHead = "#A4    DP".toByteArray(StandardCharsets.ISO_8859_1)

        assertEquals(Carrier.CD, MultiCarrierTicketParser.detectCarrier(sampleCdPdfText, "", null))
        assertEquals(Carrier.CD, MultiCarrierTicketParser.detectCarrier("", "#A4   DP", fakeUicHead))

        val parsed = MultiCarrierTicketParser.parseCdMetadata(sampleCdPdfText, "")
        assertEquals("cd", parsed.carrierId)
        assertEquals("*11-1111-111", parsed.documentNumber)
        assertEquals("Peter Test", parsed.passengerName)
        assertEquals("Pardubice hl.n.", parsed.origin)
        assertEquals("Hronov", parsed.destination)
        assertEquals("25. 12. 2026 16:32", parsed.validFromDisplay)
        assertEquals("26. 12. 2026 24:00", parsed.validToDisplay)
        assertEquals("2. trieda", parsed.travelClass)
        assertEquals("168 Kč", parsed.priceDisplay)
        assertEquals("Os 6246, Sp 2090", parsed.trainsSummary)
        assertTrue(parsed.tariff.contains("Flexi základní jednosměrná"))
        assertEquals(2, parsed.legs.size)
        assertEquals("Os 6246", parsed.legs[0].train)
        assertEquals("16:32 → 16:55", parsed.legs[0].info)
        assertEquals("Sp 2090", parsed.legs[1].train)
        assertEquals("17:04 → 18:08", parsed.legs[1].info)

        // Verify itinerary builder preserves ČD carrier and transfer times even without Czech stops in GTFS
        val stored = StoredTicket(
            id = "cd-1",
            title = parsed.displayTitle,
            matrixSize = 65,
            matrixBitsBase64 = "AAAA",
            addedAtMillis = 1_796_850_000_000L,
            documentNumber = parsed.documentNumber,
            origin = parsed.origin,
            destination = parsed.destination,
            validFromDisplay = parsed.validFromDisplay,
            validToDisplay = parsed.validToDisplay,
            departureEpochMillis = parsed.departureEpochMillis,
            arrivalEpochMillis = parsed.arrivalEpochMillis,
            trainsSummary = parsed.trainsSummary,
            travelClass = parsed.travelClass,
            priceDisplay = parsed.priceDisplay,
            passengerName = parsed.passengerName,
            tariff = parsed.tariff,
            legs = parsed.legs,
            barcodeType = TicketBarcodeType.QR_CODE,
            carrierId = Carrier.CD.id
        )
        val itinerary = ItineraryBuilder.fromTickets(listOf(stored), graph = null)
        assertEquals(2, itinerary.legs.size)
        assertEquals(Carrier.CD, itinerary.legs[0].carrier)
        assertEquals(Carrier.CD, itinerary.legs[1].carrier)
        assertEquals("16:32", itinerary.legs[0].depTime)
        assertEquals("16:55", itinerary.legs[0].arrTime)
        assertEquals(9, itinerary.legs[0].transferWaitMinutesAfter)
        assertEquals("17:04", itinerary.legs[1].depTime)
        assertEquals("18:08", itinerary.legs[1].arrTime)
    }

    @Test
    fun pdfTextExtractorDecodesFlateContentStreamWithToUnicodeCMap() {
        fun deflate(raw: ByteArray): ByteArray {
            val d = Deflater()
            d.setInput(raw)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(256)
            while (!d.finished()) {
                val n = d.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            d.end()
            return out.toByteArray()
        }

        val cmapStream = deflate(
            """
            begincmap
            1 begincodespacerange
            <0000><FFFF>
            endcodespacerange
            3 beginbfchar
            <0001><0052>
            <0002><004A>
            <0003><010C>
            endbfchar
            endcmap
            """.trimIndent().toByteArray(StandardCharsets.US_ASCII)
        )
        val pageStream = deflate("BT /F0 12 Tf <000100020003> Tj ET".toByteArray(StandardCharsets.US_ASCII))

        val pdf = ByteArrayOutputStream().apply {
            write("%PDF-1.4\n1 0 obj\n<< /Type /Font /ToUnicode 2 0 R >>\nendobj\n2 0 obj\n<< /Filter /FlateDecode >>\nstream\n".toByteArray(StandardCharsets.US_ASCII))
            write(cmapStream)
            write("\nendstream\nendobj\n3 0 obj\n<< /Resources << /Font << /F0 1 0 R >> >> >>\nendobj\n4 0 obj\n<< /Filter /FlateDecode >>\nstream\n".toByteArray(StandardCharsets.US_ASCII))
            write(pageStream)
            write("\nendstream\nendobj\n%%EOF".toByteArray(StandardCharsets.US_ASCII))
        }.toByteArray()

        val extracted = PdfTextExtractor.extractText(pdf)
        assertTrue("Expected decoded CMap text RJČ, got: $extracted", extracted.contains("RJČ"))
        assertNull(MultiCarrierTicketParser.detectCarrier("unrelated receipt", "", null))
        assertNotNull(MultiCarrierTicketParser.detectCarrier("RegioJet", "", null))
    }

    @Test
    fun parsesSlovakRegioJetTicketAndBottomUpSeatReservationAndPairsCorrectly() {
        val skRjTicketPdf = """
            6/43
            Elektronický lístok
            1000000003
            1 (Študent do 25 rokov)
            Počet cestujúcich (použité tarify):
            Cesta
            Dátum
            Zastávka/Prestup
            Príchod
            Odchod
            Nást.
            Spoj
            Vozeň/Sedadlá
            so 23. 11. 2024
            Žilina, žst.
            7:03
            Košice → Praha (RJ, RJ 1008)
            Olomouc, žst.
            9:48
            5,70 EUR
            Cena:
            STANDARD
            Tarifa:
            RJ - RegioJet a.s., IČO: 28333187
        """.trimIndent()
        val parsedSkTicket = MultiCarrierTicketParser.parseRegioJetMetadata(skRjTicketPdf, "2;RJ_SEAT;1000000004")
        assertEquals(false, parsedSkTicket.isSeatReservation)
        assertEquals("1000000004", parsedSkTicket.documentNumber)
        assertEquals("1000000003", parsedSkTicket.customerCardId)
        assertEquals("Žilina, žst.", parsedSkTicket.origin)
        assertEquals("Olomouc, žst.", parsedSkTicket.destination)
        assertEquals("23. 11. 2024 07:03", parsedSkTicket.validFromDisplay)
        assertEquals("23. 11. 2024 09:48", parsedSkTicket.validToDisplay)
        assertEquals("RJ 1008", parsedSkTicket.trainsSummary)
        assertEquals("5,70 EUR", parsedSkTicket.priceDisplay)
        assertEquals("Voz. 6, m. 43", parsedSkTicket.seatNote)

        val rjMistenkaPdf = """
            RJ_T - RegioJet a.s., IČO: 28333187, DIČ: CZ28333187, Internet: www.regiojet.cz
            Havířov → Prague (RJ_T, RJ 1018)
            Spoj:
            Standard (2. tr.)
            Třída:
            Nást.:
            2/91
            Vůz:
            Prague, hl.n.
            22:07
            Olomouc, žst.
            19:50
            utorok 20. 8. 2024
            Místenka č. 1000000003
            Doklad slouží pouze k rezervaci místa, bez platného jízdního dokladu nebude cestující přepraven.
            1
            Počet cestujících:
            Cesta
            Cena s DPH:
            2 EUR
        """.trimIndent()
        val rjMistenkaQr = "2;RJ_SRO;1000000005"
        assertEquals(Carrier.REGIOJET, MultiCarrierTicketParser.detectCarrier("", rjMistenkaQr, rjMistenkaQr.toByteArray()))
        assertNull(
            MultiCarrierTicketParser.detectCarrier(
                "",
                "2;RJ_ACCOUNT;1000000003;Jana;Testová;CZECH_STUDENT_PASS_26;EUR"
            )
        )
        val parsedMistenka = MultiCarrierTicketParser.parseRegioJetMetadata(rjMistenkaPdf, rjMistenkaQr)
        assertEquals(true, parsedMistenka.isSeatReservation)
        assertEquals("1000000005", parsedMistenka.documentNumber)
        assertEquals("1000000003", parsedMistenka.customerCardId)
        assertEquals("Olomouc, žst.", parsedMistenka.origin)
        assertEquals("Prague, hl.n.", parsedMistenka.destination)
        assertEquals("20. 8. 2024 19:50", parsedMistenka.validFromDisplay)
        assertEquals("20. 8. 2024 22:07", parsedMistenka.validToDisplay)
        assertEquals("RJ 1018", parsedMistenka.trainsSummary)
        assertEquals("Voz. 2, m. 91", parsedMistenka.seatNote)
        assertEquals("2 EUR", parsedMistenka.priceDisplay)

        fun toStored(id: String, d: ParsedTicketData) = StoredTicket(
            id = id,
            title = d.displayTitle,
            matrixSize = 25,
            matrixBitsBase64 = "AAAA",
            addedAtMillis = 1_700_000_000_000L,
            documentNumber = d.documentNumber,
            origin = d.origin,
            destination = d.destination,
            validFromDisplay = d.validFromDisplay,
            validToDisplay = d.validToDisplay,
            departureEpochMillis = d.departureEpochMillis,
            arrivalEpochMillis = d.arrivalEpochMillis,
            trainsSummary = d.trainsSummary,
            travelClass = d.travelClass,
            priceDisplay = d.priceDisplay,
            tariff = d.tariff,
            legs = d.legs,
            seatNote = d.seatNote,
            barcodeType = TicketBarcodeType.QR_CODE,
            carrierId = d.carrierId,
            isSeatReservation = d.isSeatReservation
        )

        val novTicket = toStored("t-nov", parsedSkTicket)
        val augReservation = toStored("r-aug", parsedMistenka)
        val augMatchingTicket = toStored(
            "t-aug",
            parsedSkTicket.copy(
                documentNumber = "888000111",
                origin = "Žilina, žst.",
                destination = "Praha hl.n.",
                validFromDisplay = "20. 8. 2024 17:00",
                validToDisplay = "20. 8. 2024 22:07",
                departureEpochMillis = augReservation.departureEpochMillis - 3 * 3600_000L,
                arrivalEpochMillis = augReservation.arrivalEpochMillis,
                trainsSummary = "RJ 1018",
                legs = listOf(ParsedTicketLeg("Žilina, žst.", "Praha hl.n.", "RJ 1018", "17:00 → 22:07"))
            )
        )

        // Different travel dates (Nov 23 vs Aug 20) must NOT falsely pair even with identical documentNumber
        assertTrue(SeatReservationMatcher.findReservationsForTicket(novTicket, listOf(novTicket, augReservation)).isEmpty())
        assertTrue(SeatReservationMatcher.isUnpairedSeatReservation(augReservation, listOf(novTicket, augReservation)))

        // Matching train RJ 1018 + Aug 20 date pairs automatically
        val foundRes = SeatReservationMatcher.findReservationsForTicket(augMatchingTicket, listOf(augMatchingTicket, augReservation))
        assertEquals(listOf("r-aug"), foundRes.map { it.id })
        assertEquals(listOf("t-aug"), SeatReservationMatcher.findPairedTicketsForReservation(augReservation, listOf(augMatchingTicket, augReservation)).map { it.id })

        // Explicit TicketTripGroup also pairs unrelated date/train if user grouped them
        val manualGroup = TicketTripGroup(id = "grp-1", ticketIds = listOf("t-nov", "r-aug"), createdAtMillis = 1L)
        assertEquals(listOf("r-aug"), SeatReservationMatcher.findReservationsForTicket(novTicket, listOf(novTicket, augReservation), listOf(manualGroup)).map { it.id })
    }

    private fun buildSyntheticCdUicRawBytes(): ByteArray {
        val header = "#UT011154000030".toByteArray(StandardCharsets.ISO_8859_1)
        val dummySig = ByteArray(53)
        fun rctField(row: String, col: String, h: String, w: String, fmt: String, text: String): String {
            val len = text.toByteArray(StandardCharsets.UTF_8).size.toString().padStart(4, '0')
            return "$row$col$h$w$fmt$len$text"
        }
        val fields = listOf(
            rctField("02", "05", "01", "04", "0", "1154"),
            rctField("00", "12", "04", "39", "0", "JIZDENKA\nFAHRSCHEIN\n\nPlati/Gultig: 18.12.2025-19.12.2025"),
            rctField("00", "52", "04", "19", "0", "Jana Testova\n01 DOSPELY/ERW."),
            rctField("06", "12", "01", "19", "0", "ZILINA"),
            rctField("06", "34", "01", "19", "0", "OLOMOUC"),
            rctField("06", "66", "01", "05", "0", "2"),
            rctField("08", "01", "03", "70", "0", "VIA <1156>HORNI LID.GR<1154>VALMEZ*PREROV*****\n\nRezervace (misto)"),
            rctField("12", "01", "03", "50", "0", "1 x VCASNA J. EVROPA/FIRST MIN. EUROPE student-26\nPovinny vlak/Zugbindung EC 220 odj./Ab. 18.12."),
            rctField("13", "52", "02", "19", "0", "Cena 185 Kc\nPrice 7,50 EUR")
        )
        val rctBody = "RCT20009" + fields.joinToString("")
        val tlayLen = (12 + rctBody.toByteArray(StandardCharsets.UTF_8).size).toString().padStart(4, '0')
        fun tlv(tag: String, value: String): String {
            val len = value.toByteArray(StandardCharsets.UTF_8).size.toString().padStart(3, '0')
            return "$tag$len$value"
        }
        val utBody = tlv("KJ", "Jana Testová") +
            tlv("OD", "18.12.2025 00:00") +
            tlv("DO", "19.12.2025 23:59") +
            tlv("KK", "X9Y8Z7") +
            tlv("RT", "220|365|22")
        val utLen = (12 + utBody.toByteArray(StandardCharsets.UTF_8).size).toString().padStart(4, '0')
        val uicPlain = "U_HEAD0100531154*22-2222-222        1812202506511CSDE" +
            "U_TLAY01$tlayLen$rctBody" +
            "1154UT01$utLen$utBody"

        val deflater = Deflater()
        deflater.setInput(uicPlain.toByteArray(StandardCharsets.UTF_8))
        deflater.finish()
        val deflated = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) deflated.write(buf, 0, n)
        }
        deflater.end()

        return ByteArrayOutputStream().apply {
            write(header)
            write(dummySig)
            write(deflated.toByteArray())
        }.toByteArray()
    }

    @Test
    fun parsesCdInternationalCiv1154AztecAndPdfText() {
        val pdfText = """
            Kód nepřehýbejte! / Do not fold the barcode!
            Údaje pro kontrolu
            Control data
            Doklad číslo / Document no.:
            *22-2222-222
            Jméno / Name:
            Jana Testová
            Kód transakce / Transaction code:
            X 9 Y 8 Z 7
            CIV 1154
            JÍZDENKA
            FAHRSCHEIN
            Platí/Gültig: 18.12.2025-19.12.2025
            Z/FROM/VON
            DO/TO/NACH
            TŘÍDA/
            CL./KL.
            *
            *
            ZILINA
            *
            OLOMOUC
            *
            2
            *
            VIA <1156>HORNI LID.GR<1154>VALMEZ*PREROV*****
            Rezervace (místo)
            1 x VČASNÁ J. EVROPA/FIRST MIN. EUROPE student-26
            Povinný vlak/Zugbindung EC 220 odj./Ab. 18.12.
            Cena
            185 Kč
            Datum vystavení/datum platby:
            18.12.2025 06:51
            Jízdní řád a rezervace
            Timetable and Reservations
            Stanice
            Odj. / Příj.
            Místo / Seat
            Žilina
            Olomouc hl.n.
            18.12.
            18.12.
            07:21
            10:03
            EC 220
            365
            22
            Ref: 100000000001
            Jízdní doklad zakoupený u obchodníka
        """.trimIndent()
        val rawBytes = buildSyntheticCdUicRawBytes()

        val parsed = ZsskTicketParser.parseAztecPayloadBytes(rawBytes, pdfText)
        assertEquals(Carrier.CD.id, parsed.carrierId)
        assertEquals("*22-2222-222", parsed.documentNumber)
        assertEquals("Žilina", parsed.origin)
        assertEquals("Olomouc hl.n.", parsed.destination)
        assertEquals("18. 12. 2025 07:21", parsed.validFromDisplay)
        assertEquals("18. 12. 2025 10:03", parsed.validToDisplay)
        assertEquals("EC 220", parsed.trainsSummary)
        assertEquals("2. trieda", parsed.travelClass)
        assertEquals("185 Kč", parsed.priceDisplay)
        assertEquals("Jana Testová", parsed.passengerName)
        assertEquals("Voz. 365, m. 22", parsed.seatNote)
        assertFalse(parsed.isSeatReservation)
        assertEquals(1, parsed.legs.size)
        assertEquals("Žilina", parsed.legs[0].from)
        assertEquals("Olomouc hl.n.", parsed.legs[0].to)
        assertEquals("EC 220", parsed.legs[0].train)
        assertEquals("07:21 → 10:03", parsed.legs[0].info)
    }

    @Test
    fun parsesCdInternationalAztecScreenshotWithoutPdfTextFallback() {
        val rawBytes = buildSyntheticCdUicRawBytes()
        val parsed = ZsskTicketParser.parseAztecPayloadBytes(rawBytes, "")
        assertEquals(Carrier.CD.id, parsed.carrierId)
        assertEquals("*22-2222-222", parsed.documentNumber)
        assertEquals("ZILINA", parsed.origin)
        assertEquals("OLOMOUC", parsed.destination)
        assertEquals("EC 220", parsed.trainsSummary)
        assertEquals("2. trieda", parsed.travelClass)
        assertEquals("185 Kč", parsed.priceDisplay)
        assertEquals("Jana Testová", parsed.passengerName)
        assertEquals("Voz. 365, m. 22", parsed.seatNote)
        assertTrue(parsed.tariff.contains("X9Y8Z7"))
        assertFalse(parsed.isSeatReservation)
    }

    @Test
    fun pdfTextExtractorExtractsSquareFlateDecodeRgbImage() {
        val w = 80
        val rawRgb = ByteArray(w * w * 3) { 0xFF.toByte() }
        // Paint top-left pixel black to verify RGB->ARGB extraction
        rawRgb[0] = 0
        rawRgb[1] = 0
        rawRgb[2] = 0

        val deflater = Deflater()
        deflater.setInput(rawRgb)
        deflater.finish()
        val deflated = ByteArrayOutputStream()
        val buf = ByteArray(512)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) deflated.write(buf, 0, n)
        }
        deflater.end()

        val compressed = deflated.toByteArray()
        val pdf = ByteArrayOutputStream().apply {
            write(
                "%PDF-1.4\n1 0 obj\n<< /Type /XObject /Subtype /Image /Width 80 /Height 80 /BitsPerComponent 8 /ColorSpace /DeviceRGB /Filter /FlateDecode /Length ${compressed.size} >>\nstream\n"
                    .toByteArray(StandardCharsets.US_ASCII)
            )
            write(compressed)
            write("\nendstream\nendobj\n%%EOF".toByteArray(StandardCharsets.US_ASCII))
        }.toByteArray()

        val images = PdfTextExtractor.extractSquareFlateBarcodeImages(pdf)
        assertEquals(1, images.size)
        assertEquals(80, images[0].width)
        assertEquals(80, images[0].height)
        assertEquals(0xFF000000.toInt(), images[0].argbPixels[0])
        assertEquals(0xFFFFFFFF.toInt(), images[0].argbPixels[1])
    }
}
