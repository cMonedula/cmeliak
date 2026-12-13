package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.ServiceCalendar
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.StopTimeEntry
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.trip.CommuterTrainHelper
import sk.cmeliak.app.trip.CommuterTrainSubscription
import sk.cmeliak.app.trip.DisruptionSeverity
import sk.cmeliak.app.trip.TrainDisruption
import java.time.LocalDate

class RailCardAndCommuterTest {

    @Test
    fun serializesAndEncodesCustomerRailCardsSafely() {
        val card = StoredRailCard(
            id = "card-1",
            type = RailCardType.ZSSK_FREE_100,
            label = "Študentský ZSSK preukaz",
            cardNumber = "900012345678",
            holderName = "Ján Test",
            validUntilDisplay = "31.12.2027",
            barcodeFormat = RailCardBarcodeFormat.CODE_128,
            addedAtMillis = 123456789L
        )
        val roundTrip = StoredRailCard.fromJson(card.toJson())
        assertNotNull(roundTrip)
        assertEquals(RailCardType.ZSSK_FREE_100, roundTrip!!.type)
        assertEquals("900012345678", roundTrip.cardNumber)
        assertEquals("31. 12. 2027", roundTrip.validUntilDisplay)

        val code128 = RailCardBarcodeEncoder.encode(roundTrip.cardNumber, RailCardBarcodeFormat.CODE_128)
        assertNotNull(code128)
        assertTrue(code128!!.is1D)

        val qr = RailCardBarcodeEncoder.encode(roundTrip.cardNumber, RailCardBarcodeFormat.QR_CODE)
        assertNotNull(qr)
        assertFalse(qr!!.is1D)

        val nonAsciiFallback = RailCardBarcodeEncoder.encode("Preukaz Žilina", RailCardBarcodeFormat.CODE_128)
        assertNotNull(nonAsciiFallback)

        assertNull(RailCardBarcodeEncoder.encode(roundTrip.cardNumber, RailCardBarcodeFormat.NONE))
        assertNull(RailCardBarcodeEncoder.encode("1000001", RailCardBarcodeFormat.IMPORTED_AZTEC))

        assertEquals(RailCardBarcodeFormat.IMPORTED_AZTEC, RailCardType.ZSSK_FREE_100.defaultCodeFormat)
        assertEquals(RailCardBarcodeFormat.CODE_128, RailCardType.ZSSK_ACCOUNT.defaultCodeFormat)
        val unimportedPass = StoredRailCard(
            id = "pass-no-aztec",
            type = RailCardType.ZSSK_FREE_100,
            label = "",
            cardNumber = "1000001"
        )
        assertNull(RailCardBarcodeEncoder.resolveMatrix(unimportedPass))

        val accountCard = StoredRailCard(
            id = "acct-1",
            type = RailCardType.ZSSK_ACCOUNT,
            label = "",
            cardNumber = "2000002"
        )
        val accountMatrix = RailCardBarcodeEncoder.resolveMatrix(accountCard)
        assertNotNull(accountMatrix)
        assertTrue(accountMatrix!!.is1D)

        val size = 23
        val rawBits = BooleanArray(size * size) { idx -> (idx / size + idx % size) % 2 == 0 }
        val packed = ZsskTicketParser.packBooleanArray(size, rawBits)
        val b64 = java.util.Base64.getEncoder().encodeToString(packed)
        val aztecCard = unimportedPass.copy(
            importedAztecSize = size,
            importedAztecBitsBase64 = b64,
            discountCategory = sk.cmeliak.app.webview.ZsskDiscountPreference.ISIC_BCK_SK
        )
        val aztecRoundTrip = StoredRailCard.fromJson(aztecCard.toJson())
        assertNotNull(aztecRoundTrip)
        assertEquals(size, aztecRoundTrip!!.importedAztecSize)
        assertEquals(b64, aztecRoundTrip.importedAztecBitsBase64)
        assertEquals(sk.cmeliak.app.webview.ZsskDiscountPreference.ISIC_BCK_SK, aztecRoundTrip.discountCategory)
        val resolvedAztec = RailCardBarcodeEncoder.resolveMatrix(aztecRoundTrip)
        assertNotNull(resolvedAztec)
        assertEquals(size, resolvedAztec!!.width)
        assertEquals(size, resolvedAztec.height)
        assertFalse(resolvedAztec.is1D)
        assertTrue(rawBits.contentEquals(resolvedAztec.bits))

        val legacyJson = org.json.JSONObject().apply {
            put("id", "legacy-1")
            put("type", "free_100")
            put("cardNumber", "1000001")
            put("barcodeFormat", "aztec")
        }
        val legacyCard = StoredRailCard.fromJson(legacyJson)
        assertNotNull(legacyCard)
        assertEquals(RailCardBarcodeFormat.IMPORTED_AZTEC, legacyCard!!.barcodeFormat)
        assertNull(RailCardBarcodeEncoder.resolveMatrix(legacyCard))
    }

    @Test
    fun parsesZsskExportedPdfCardMetadataAndCompressedStreams() {
        val groupedText = """
            Meno:
            Priezvisko:
            Číslo preukazu
            Číslo zákazníckeho konta ZSSK
            JANA
            TESTOVÁ
            1000001
            2000002
            PREUKAZ ZÁKAZNÍKA ŽIAK/ŠTUDENT
        """.trimIndent()
        val parsed = RailCardPdfMetadataParser.parseMetadataFromText(groupedText)
        assertEquals("1000001", parsed.cardNumber)
        assertEquals("2000002", parsed.accountNumber)
        assertEquals("Jana Testová", parsed.holderName)
        assertEquals(RailCardType.ZSSK_FREE_100, parsed.suggestedType)
        assertEquals(sk.cmeliak.app.webview.ZsskDiscountPreference.FREE_100, parsed.suggestedDiscount)

        val contentStream = "BT (PREUKAZ ZAKAZNIKA) Tj (Cislo preukazu) Tj (1000001) Tj (ZSSK) Tj (2000002) Tj ET"
            .toByteArray(Charsets.ISO_8859_1)
        val deflater = java.util.zip.Deflater()
        deflater.setInput(contentStream)
        deflater.finish()
        val compressedOut = java.io.ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) compressedOut.write(buf, 0, n)
        }
        deflater.end()

        val pdfPrefix = "%PDF-1.4\n1 0 obj\n<< /Length ${compressedOut.size()} /Filter /FlateDecode >>\nstream\n"
            .toByteArray(Charsets.US_ASCII)
        val pdfSuffix = "\nendstream\nendobj\n%%EOF".toByteArray(Charsets.US_ASCII)
        val syntheticPdf = pdfPrefix + compressedOut.toByteArray() + pdfSuffix

        val extractedText = RailCardPdfMetadataParser.extractPlainTextFromPdfBytes(syntheticPdf)
        assertTrue(extractedText.contains("PREUKAZ ZAKAZNIKA"))
        val pdfMeta = RailCardPdfMetadataParser.parseMetadataFromText(extractedText)
        assertEquals("1000001", pdfMeta.cardNumber)
        assertEquals("2000002", pdfMeta.accountNumber)
    }

    @Test
    fun commuterSubscriptionEvaluatesDaysDisruptionsAndTodayJourney() {
        val sub = CommuterTrainSubscription(
            id = "sub-937",
            trainCode = "R 937",
            fromStopName = "Žilina",
            toStopName = "Zvolen os.st.",
            daysMask = CommuterTrainHelper.WEEKDAYS_MASK,
            depTimeHint = "11:50"
        )
        assertEquals("Po–Pi", CommuterTrainHelper.formatDaysSk(sub.daysMask))
        assertTrue(CommuterTrainHelper.isActiveOn(sub, LocalDate.of(2026, 12, 9))) // Wednesday
        assertFalse(CommuterTrainHelper.isActiveOn(sub, LocalDate.of(2026, 12, 12))) // Saturday

        val now = 1_796_800_000_000L
        val activeDelay = TrainDisruption(
            id = "d1",
            text = "R 937 predpoklad meškania 20 min",
            publishedEpochMs = now - 300_000L,
            trainNumbers = setOf("937"),
            trainLabels = listOf("R 937"),
            delayMinutes = 20,
            severity = DisruptionSeverity.DELAY
        )
        val unrelated = activeDelay.copy(
            id = "d2",
            text = "Os 3515 meškanie 10 min",
            trainNumbers = setOf("3515"),
            trainLabels = listOf("Os 3515")
        )
        val matches = CommuterTrainHelper.matchingDisruptions(sub, listOf(activeDelay, unrelated), now)
        assertEquals(1, matches.size)
        assertEquals("d1", matches.first().id)

        val stops = listOf(
            Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.22, 18.74),
            Stop(1, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.57, 19.12)
        )
        val route = RouteInfo("R937", "0", "ZSSK", "R 937", "Fatran", "", "E05A00", "FFFFFF")
        val trip = TripInfo(0, "T937", route, "S1", "Zvolen os.st.", "937")
        val graph = GtfsGraph(
            feedVersion = "20261113",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(listOf(StopTimeEntry(0, 42600, 42600, 1), StopTimeEntry(1, 50040, 50040, 2))),
            calendars = mapOf("S1" to ServiceCalendar("S1", 0b1111111, 20251214, 20261212)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(2) { emptyList() },
            loadDurationMs = 2L,
            feedStartDate = "20251214"
        )
        val builtJourney = CommuterTrainHelper.buildTodayJourney(sub, graph, LocalDate.of(2026, 12, 9))
        assertNotNull(builtJourney)
        assertEquals(42600, builtJourney!!.depSec)
        assertEquals("Zvolen os.st.", builtJourney.destination.name)
    }

    @Test
    fun evaluatesRailCardExpiryMatchesTicketsAndDetectsCustomerCardPdfText() {
        val today = LocalDate.of(2026, 12, 9)

        val expired = RailCardExpiryEvaluator.evaluate("8. 12. 2026", today)
        assertNotNull(expired)
        assertEquals(RailCardExpiryState.EXPIRED, expired!!.state)
        assertEquals(-1L, expired.daysRemaining)
        assertEquals("Neplatný", expired.shortLabelSk())

        val todayInfo = RailCardExpiryEvaluator.evaluate("9. 12. 2026", today)
        assertNotNull(todayInfo)
        assertEquals(RailCardExpiryState.EXPIRING_SOON, todayInfo!!.state)
        assertEquals(0L, todayInfo.daysRemaining)
        assertEquals("Končí dnes", todayInfo.shortLabelSk())

        val soonBoundary = RailCardExpiryEvaluator.evaluate("8. 1. 2027", today)
        assertNotNull(soonBoundary)
        assertEquals(RailCardExpiryState.EXPIRING_SOON, soonBoundary!!.state)
        assertEquals(30L, soonBoundary.daysRemaining)

        val validBoundary = RailCardExpiryEvaluator.evaluate("9. 1. 2027", today)
        assertNotNull(validBoundary)
        assertEquals(RailCardExpiryState.VALID, validBoundary!!.state)
        assertEquals(31L, validBoundary.daysRemaining)

        val rangeCard = RailCardExpiryEvaluator.evaluate("21.05.2025 - 09.11.2030", today)
        assertNotNull(rangeCard)
        assertEquals(RailCardExpiryState.VALID, rangeCard!!.state)
        assertEquals(LocalDate.of(2030, 11, 9), rangeCard.expiryDate)

        val passExpired = StoredRailCard(
            id = "p-exp",
            type = RailCardType.ZSSK_FREE_100,
            label = "",
            cardNumber = "1000001",
            validUntilDisplay = "8. 12. 2026"
        )
        val passSoon = StoredRailCard(
            id = "p-soon",
            type = RailCardType.ZSSK_KLASIK,
            label = "Klasik",
            cardNumber = "7770011",
            validUntilDisplay = "20. 12. 2026"
        )
        val accountIgnored = StoredRailCard(
            id = "acct",
            type = RailCardType.ZSSK_ACCOUNT,
            label = "",
            cardNumber = "1000001",
            validUntilDisplay = "1. 12. 2026"
        )
        val flagged = RailCardExpiryEvaluator.findExpiringOrExpiredCards(
            listOf(passSoon, accountIgnored, passExpired),
            today
        )
        assertEquals(2, flagged.size)
        assertEquals("p-exp", flagged[0].first.id)
        assertEquals("p-soon", flagged[1].first.id)

        // Matcher prefers non-account pass when numbers match, trims whitespace
        val matched = RailCardMatcher.findMatchingCardForTicket(
            " 1000001 ",
            listOf(accountIgnored, passExpired)
        )
        assertEquals("p-exp", matched?.id)
        assertNull(RailCardMatcher.findMatchingCardForTicket("   ", listOf(passExpired)))
        assertNull(RailCardMatcher.findMatchingCardForTicket("9999999", listOf(passExpired)))

        // RegioJet Kreditový lístok QR (2;RJ_ACCOUNT;...) parses and pairs with RJ customerCardId
        val rjAccountMeta = RailCardPdfMetadataParser.parseRegioJetAccountQr(
            "2;RJ_ACCOUNT;1000000003;Jana;Testová;CZECH_STUDENT_PASS_26;EUR"
        )
        assertNotNull(rjAccountMeta)
        assertEquals("1000000003", rjAccountMeta!!.cardNumber)
        assertEquals("Jana Testová", rjAccountMeta.holderName)
        assertEquals(RailCardType.REGIOJET_CREDIT, rjAccountMeta.suggestedType)
        assertNull(RailCardPdfMetadataParser.parseRegioJetAccountQr("2;RJ_SEAT;1000000004"))

        val rjCreditCard = StoredRailCard(
            id = "rj-credit-1",
            type = RailCardType.REGIOJET_CREDIT,
            label = "",
            cardNumber = rjAccountMeta.cardNumber,
            holderName = rjAccountMeta.holderName
        )
        val matchedRj = RailCardMatcher.findMatchingCardForTicket("1000000003", listOf(passExpired, rjCreditCard))
        assertEquals("rj-credit-1", matchedRj?.id)
        assertNotNull(RailCardBarcodeEncoder.resolveMatrix(rjCreditCard))

        // PDF type classifier distinguishes ZSSK customer cards from regular ticket PDFs
        assertTrue(RailCardPdfMetadataParser.isZsskCustomerCardPdfText("PREUKAZ ZÁKAZNÍKA ŽIAK/ŠTUDENT\n1000001"))
        assertTrue(
            RailCardPdfMetadataParser.isZsskCustomerCardPdfText(
                "Číslo preukazu: 1000001\nČíslo zákazníckeho konta ZSSK: 2000002"
            )
        )
        assertFalse(
            RailCardPdfMetadataParser.isZsskCustomerCardPdfText(
                "Cestovný lístok Žilina -> Zvolen\nČíslo preukazu: 1000001\nČíslo zákazníckeho konta: 2000002"
            )
        )
        assertFalse(
            RailCardPdfMetadataParser.isZsskCustomerCardPdfText(
                "PREUKAZ ZÁKAZNÍKA\nDoklad TČ 123456789"
            )
        )
    }
}
