package sk.cmeliak.app.tickets

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Base64
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.detector.Detector
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.trip.Carrier
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.EnumMap
import java.util.Locale

data class ExtractedRawQr(
    val matrixSize: Int,
    val matrixBitsBase64: String,
    val decodedText: String,
    val rawBytes: ByteArray? = null
)

/**
 * Extractor and metadata parser for non-ZSSK railway e-tickets backed by QR codes
 * (specifically RegioJet and České dráhy / ČD eTiket PDFs and screenshots).
 */
object MultiCarrierTicketParser {

    private val PRAGUE_OR_BA_ZONE = ZoneId.of("Europe/Bratislava")

    fun parseAllFromBitmap(
        sourceBitmap: Bitmap,
        pdfTextHint: String = "",
        deepFallback: Boolean = false
    ): List<ExtractedAztecTicket> {
        val qrCodes = extractQrCodesFromBitmap(sourceBitmap, deepFallback = deepFallback)
        if (qrCodes.isEmpty()) return emptyList()

        val out = ArrayList<ExtractedAztecTicket>(qrCodes.size)
        val seenKeys = HashSet<String>()
        for (qr in qrCodes) {
            val carrier = detectCarrier(
                pdfText = pdfTextHint,
                qrText = qr.decodedText,
                qrBytes = qr.rawBytes
            ) ?: continue
            val data = when (carrier) {
                Carrier.REGIOJET -> parseRegioJetMetadata(pdfTextHint, qr.decodedText)
                Carrier.CD -> parseCdMetadata(pdfTextHint, qr.decodedText)
                else -> continue
            }
            val key = data.documentNumber.takeIf { it.isNotBlank() } ?: qr.matrixBitsBase64
            if (seenKeys.add(key)) {
                out.add(
                    ExtractedAztecTicket(
                        data = data,
                        matrixSize = qr.matrixSize,
                        matrixBitsBase64 = qr.matrixBitsBase64,
                        barcodeType = TicketBarcodeType.QR_CODE
                    )
                )
            }
        }
        return out
    }

    fun extractQrCodesFromBitmap(
        sourceBitmap: Bitmap,
        deepFallback: Boolean = false
    ): List<ExtractedRawQr> {
        val w = sourceBitmap.width
        val h = sourceBitmap.height
        if (w < 48 || h < 48) return emptyList()

        val decoder = Decoder()
        val found = ArrayList<ExtractedRawQr>()
        val seenMatrices = HashSet<String>()

        fun addIfNew(qr: ExtractedRawQr?) {
            if (qr != null && seenMatrices.add(qr.matrixBitsBase64)) {
                found.add(qr)
            }
        }

        val fastRects = listOf(
            Rect(0, 0, (w * 0.56f).toInt(), (h * 0.50f).toInt()), // RegioJet top-left
            Rect((w * 0.44f).toInt(), (h * 0.48f).toInt(), w, h), // ČD eTiket bottom-right
            Rect(0, 0, w, (h * 0.55f).toInt()),
            Rect(0, (h * 0.45f).toInt(), w, h),
            Rect(0, 0, w, h)
        )
        for (rect in fastRects) {
            addIfNew(detectSingleQrInRect(sourceBitmap, rect, decoder))
        }
        if (found.isNotEmpty() || !deepFallback) return found

        val gridRects = ArrayList<Rect>(10)
        for (row in 0 until 3) {
            val top = (h * (row * 0.25f)).toInt()
            val bottom = (h * (row * 0.25f + 0.50f)).toInt().coerceAtMost(h)
            for (col in 0 until 3) {
                val left = (w * (col * 0.25f)).toInt()
                val right = (w * (col * 0.25f + 0.50f)).toInt().coerceAtMost(w)
                gridRects.add(Rect(left, top, right, bottom))
            }
        }
        gridRects.add(Rect(0, 0, w, h))
        for (rect in gridRects) {
            addIfNew(detectSingleQrInRect(sourceBitmap, rect, decoder))
        }
        if (found.isNotEmpty()) return found

        if (minOf(w, h) in 48 until 900 && maxOf(w, h) <= 2200) {
            val upscaled = Bitmap.createScaledBitmap(sourceBitmap, w * 2, h * 2, false)
            try {
                addIfNew(detectSingleQrInRect(upscaled, Rect(0, 0, upscaled.width, upscaled.height), decoder))
            } finally {
                if (upscaled !== sourceBitmap) upscaled.recycle()
            }
        }
        return found
    }

    private fun detectSingleQrInRect(
        sourceBitmap: Bitmap,
        rect: Rect,
        decoder: Decoder
    ): ExtractedRawQr? {
        val w = sourceBitmap.width
        val h = sourceBitmap.height
        val left = rect.left.coerceIn(0, w - 1)
        val top = rect.top.coerceIn(0, h - 1)
        val cw = (rect.right.coerceIn(left + 1, w)) - left
        val ch = (rect.bottom.coerceIn(top + 1, h)) - top
        if (cw < 48 || ch < 48) return null

        val pixels = IntArray(cw * ch)
        sourceBitmap.getPixels(pixels, 0, cw, left, top, cw, ch)
        val rgbSource = RGBLuminanceSource(cw, ch, pixels)
        val binarizers: List<Binarizer> = listOf(
            HybridBinarizer(rgbSource),
            GlobalHistogramBinarizer(rgbSource)
        )
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.TRY_HARDER, java.lang.Boolean.TRUE)
        }
        for (bin in binarizers) {
            val blackMatrix = runCatching { BinaryBitmap(bin).blackMatrix }.getOrNull() ?: continue
            val det = runCatching { Detector(blackMatrix).detect(hints) }.getOrNull() ?: continue
            val bits = det.bits ?: continue
            if (bits.width != bits.height || !SecurityValidators.isValidQrMatrixSize(bits.width)) continue
            // Decoder.decode unmasks the BitMatrix in place; decode a copy so `bits` stays intact.
            val decoded = runCatching { decoder.decode(bits.clone(), hints) }.getOrNull() ?: continue
            val clean = QrMatrixRepairer.cleanFromSampled(bits, decoded).matrix
            if (clean.width != clean.height || !SecurityValidators.isValidQrMatrixSize(clean.width)) continue
            val packed = ZsskTicketParser.packBitMatrix(clean)
            val b64 = Base64.encodeToString(packed, Base64.NO_WRAP)
            if (b64.length > SecurityValidators.MAX_QR_BASE64_LENGTH) continue
            return ExtractedRawQr(
                matrixSize = clean.width,
                matrixBitsBase64 = b64,
                decodedText = decoded.text.orEmpty(),
                rawBytes = decoded.byteSegments?.firstOrNull() ?: decoded.rawBytes
            )
        }
        return null
    }

    fun detectCarrier(
        pdfText: String,
        qrText: String,
        qrBytes: ByteArray? = null
    ): Carrier? {
        val normPdf = normalizeSk(pdfText)
        val normQr = qrText.trim()
        val rawHead = qrBytes?.let { bytes ->
            String(bytes, 0, minOf(bytes.size, 32), Charsets.ISO_8859_1)
        }.orEmpty()

        if (normQr.contains("RJ_ACCOUNT", ignoreCase = true)) {
            return null
        }
        if (normQr.contains("RJ_SEAT", ignoreCase = true) ||
            normQr.contains("RJ_SRO", ignoreCase = true) ||
            normPdf.contains("regiojet") ||
            normPdf.contains("student agency")
        ) {
            return Carrier.REGIOJET
        }
        if (normQr.startsWith("#A4") ||
            rawHead.startsWith("#A4") ||
            rawHead.startsWith("#UT011154") ||
            rawHead.startsWith("#UT021154") ||
            normPdf.contains("ceske drahy") ||
            normPdf.contains("plati jen ve vlacich cd") ||
            (normPdf.contains("etiket") && normPdf.contains("1154"))
        ) {
            return Carrier.CD
        }
        return null
    }

    fun parseRegioJetMetadata(pdfText: String, qrText: String): ParsedTicketData {
        val cleaned = normalizePdfLines(pdfText)
        val normAll = normalizeSk(cleaned)
        val lines = cleaned.split('\n').map { it.trim() }.filter { it.isNotBlank() }

        val isSeatReservation = qrText.contains("RJ_SRO", ignoreCase = true) ||
            normAll.contains("mistenka") ||
            normAll.contains("miestenka") ||
            normAll.contains("pouze k rezervaci mista") ||
            normAll.contains("iba na rezervaciu miesta") ||
            normAll.contains("bez platne jizdenky") ||
            normAll.contains("bez platneho listka") ||
            normAll.contains("seat reservation")

        val headerCreditTicketNum = Regex(
            """(?:M[íi]stenka\s*(?:č\.?)?|Miestenka\s*(?:č\.?)?|Seat\s+reservation|Electronic\s+ticket|Elektronick[áý]\s+(?:j[íi]zdenka|l[íi]stok))\s*:?\s*(\d{7,14})""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(cleaned)?.groupValues?.getOrNull(1).orEmpty()
        val qrUniqueId = Regex("""RJ_(?:SEAT|SRO);(\d{6,14})""", RegexOption.IGNORE_CASE)
            .find(qrText)?.groupValues?.getOrNull(1).orEmpty()
        val docNum = qrUniqueId
            .ifBlank { headerCreditTicketNum }
            .ifBlank { Regex("""\b(\d{8,14})\b""").find(cleaned)?.groupValues?.getOrNull(1).orEmpty() }

        var seatNote = ""
        for (ln in lines) {
            val sm = Regex("""^\b(\d{1,3})/(\d{1,3}[A-Za-z]?)\b$""").find(ln)
                ?: Regex("""(?i)(?:Coach/Seats?|V[oů]z[^:\d]{0,12})\s*:?\s*(\d{1,3})/(\d{1,3}[A-Za-z]?)\b""").find(ln)
            if (sm != null) {
                seatNote = SeatNoteFormatter.format(sm.groupValues[1], sm.groupValues[2])
                break
            }
        }

        val priceMatch = findValueAdjacentToLabel(lines, setOf("cena s dph:", "price:", "cena:"))
            ?.takeIf { it.any(Char::isDigit) }
            ?.replace('\u00A0', ' ')
            ?.trim()
            ?.takeIf { it.contains("EUR", true) || it.contains("Kč", true) || it.contains("CZK", true) || it.contains("€") }
            ?: Regex("""(\d+(?:[.,]\d{2})?\s*(?:EUR|Kč|CZK|€))""", RegexOption.IGNORE_CASE)
                .find(cleaned)?.groupValues?.getOrNull(1)?.replace('\u00A0', ' ')?.trim().orEmpty()

        val tariffValue = findValueAdjacentToLabel(lines, setOf("fare:", "tarif:", "tarifa:", "trida:", "trieda:"))
            ?.takeIf { it.length <= 40 && !it.contains("minutes", ignoreCase = true) && !it.contains("minut", ignoreCase = true) }
        val tariff = tariffValue
            ?: Regex("""\b(STANDARD|RELAX|BUSINESS|ASTRA|LOW\s+COST)\b""", RegexOption.IGNORE_CASE)
                .find(cleaned)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT).orEmpty()

        val routeStartIdx = lines.indexOfFirst {
            val n = normalizeSk(it)
            n == "route" || n.contains("coach/seats") || n.contains("vozen/sedadla")
        }
        val priceEndIdx = lines.indexOfFirst {
            val n = normalizeSk(it)
            n.startsWith("cena s dph") || n.startsWith("price:") || n.startsWith("cena:") ||
                n.contains("cancellation") || n.contains("storno")
        }.let { if (it > 0) it else lines.size }

        val routeLines = if (routeStartIdx in 0 until priceEndIdx) {
            lines.subList(routeStartIdx + 1, priceEndIdx)
        } else {
            lines.subList(0, priceEndIdx)
        }

        val routeText = routeLines.joinToString("\n")
        val travelDate = parseRegioJetDate(routeText) ?: parseRegioJetDate(cleaned)

        val trainCode = Regex("""\b(RJ|R|EC|IC)\s+(\d{1,5})\b""")
            .find(routeText)?.let { "${it.groupValues[1]} ${it.groupValues[2]}" }
            ?: Regex("""\b(RJ)\s+(\d{1,5})\b""").find(cleaned)?.let { "${it.groupValues[1]} ${it.groupValues[2]}" }
            ?: "RJ"

        val (origin, dest, depTime, arrTime) = extractRegioJetRouteAndTimes(
            routeLines = routeLines,
            routeText = routeText,
            docNum = docNum,
            creditTicketNum = headerCreditTicketNum,
            tariffValue = tariffValue.orEmpty()
        )

        val depDt = if (travelDate != null && depTime != null) LocalDateTime.of(travelDate, depTime) else null
        val arrDt = if (travelDate != null && arrTime != null) {
            val arrDate = if (depTime != null && arrTime.isBefore(depTime)) travelDate.plusDays(1) else travelDate
            LocalDateTime.of(arrDate, arrTime)
        } else {
            null
        }

        val depStr = depTime?.let { String.format(Locale.US, "%d:%02d", it.hour, it.minute) }.orEmpty()
        val arrStr = arrTime?.let { String.format(Locale.US, "%d:%02d", it.hour, it.minute) }.orEmpty()
        val timeSpanInfo = listOfNotNull(
            if (depStr.isNotBlank() && arrStr.isNotBlank()) "$depStr → $arrStr" else depStr.takeIf { it.isNotBlank() },
            tariff.takeIf { it.isNotBlank() }
        ).joinToString(" • ")
        val legs = if (origin.isNotBlank() && dest.isNotBlank()) {
            listOf(ParsedTicketLeg(origin, dest, trainCode, timeSpanInfo))
        } else {
            emptyList()
        }

        return ParsedTicketData(
            documentNumber = docNum,
            origin = origin,
            destination = dest,
            validFromDisplay = depDt?.format(SlovakDateFormat.DATE_TIME_FMT)
                ?: travelDate?.let { SlovakDateFormat.formatDate(it) }.orEmpty(),
            validToDisplay = arrDt?.format(SlovakDateFormat.DATE_TIME_FMT).orEmpty(),
            departureEpochMillis = depDt?.atZone(PRAGUE_OR_BA_ZONE)?.toInstant()?.toEpochMilli() ?: 0L,
            arrivalEpochMillis = arrDt?.atZone(PRAGUE_OR_BA_ZONE)?.toInstant()?.toEpochMilli() ?: 0L,
            trainsSummary = trainCode,
            travelClass = tariff.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) },
            priceDisplay = priceMatch,
            passengerName = "",
            customerCardId = headerCreditTicketNum,
            tariff = tariff,
            legs = legs,
            carrierId = Carrier.REGIOJET.id,
            seatNote = seatNote,
            isSeatReservation = isSeatReservation
        )
    }

    fun parseCdMetadata(pdfText: String, qrText: String): ParsedTicketData {
        val cleaned = normalizePdfLines(pdfText)
        val lines = cleaned.split('\n').map { it.trim() }.filter { it.isNotBlank() }

        val docNum = Regex("""(\*\d{2}-\d{4}-\d{3,6})""").find(cleaned)?.groupValues?.getOrNull(1)
            ?: findValueAfterHeader(lines, setOf("doklad cislo", "document no"))
                ?.takeIf { it.any(Char::isDigit) }
            ?: ""

        val transactionCode = findValueAfterHeader(lines, setOf("kod transakce", "transaction code"))
            ?.replace(" ", "")
            ?.takeIf { it.matches(Regex("""[A-Z0-9]{5,10}""")) }
            .orEmpty()

        val passengerName = extractCdPassengerName(lines)

        val issueDate = Regex("""(\d{1,2})\.\s*(\d{1,2})\.\s*(20\d{2})\b""")
            .find(cleaned)
            ?.let { m ->
                runCatching {
                    LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                }.getOrNull()
            }
        val baseYear = issueDate?.year ?: LocalDate.now(PRAGUE_OR_BA_ZONE).year

        val legs = parseCdTimetableLegs(lines)
        val headerBlockEnd = lines.indexOfFirst { normalizeSk(it).startsWith("pres:") || normalizeSk(it).contains("plati jen") }
            .let { if (it > 0) it else lines.size }
        val headerStart = lines.indexOfFirst {
            val n = normalizeSk(it)
            n.contains("from/von") || n.contains("do/to/nach") || n.contains("trida") || n.contains("cl./kl.")
        }
        val headerLines = if (headerStart in 0 until headerBlockEnd) {
            lines.subList(headerStart + 1, headerBlockEnd)
        } else {
            emptyList()
        }

        val headerDates = headerLines.mapNotNull { ln ->
            Regex("""^(\d{1,2})/(\d{1,2})$""").matchEntire(ln)?.let { m ->
                resolveCdDayMonth(m.groupValues[1].toInt(), m.groupValues[2].toInt(), baseYear, issueDate)
            }
        }
        val headerTimes = headerLines.mapNotNull { ln ->
            Regex("""^(\d{1,2}:\d{2})$""").matchEntire(ln)?.groupValues?.getOrNull(1)
        }
        val headerStations = headerLines.filter { ln ->
            ln != "*" &&
                ln != "@" &&
                !ln.matches(Regex("""^\d{1,2}/\d{1,2}$""")) &&
                !ln.matches(Regex("""^\d{1,2}:\d{2}$""")) &&
                !ln.matches(Regex("""^[12]$""")) &&
                !normalizeSk(ln).contains("from/") &&
                !normalizeSk(ln).contains("to/nach") &&
                !normalizeSk(ln).contains("trida") &&
                !normalizeSk(ln).contains("cl./kl")
        }

        val origin = headerStations.getOrNull(0) ?: legs.firstOrNull()?.from.orEmpty()
        val destination = headerStations.getOrNull(1) ?: legs.lastOrNull()?.to.orEmpty()

        val fromDate = headerDates.firstOrNull()
            ?: parseCdDotDateInLines(lines, baseYear, issueDate)
        val toDate = headerDates.getOrNull(1) ?: fromDate
        val fromTimeStr = headerTimes.firstOrNull()
            ?: legs.firstOrNull()?.info?.substringBefore("→")?.trim().orEmpty()
        val toTimeStr = headerTimes.getOrNull(1)
            ?: legs.lastOrNull()?.info?.substringAfter("→")?.trim().orEmpty()

        val validFromDisplay = formatCdValidityDisplay(fromDate, fromTimeStr)
        val validToDisplay = formatCdValidityDisplay(toDate, toTimeStr)
        val depEpoch = toCdEpochMillis(fromDate, fromTimeStr) ?: 0L
        val arrEpoch = toCdEpochMillis(toDate, toTimeStr) ?: 0L

        val classDigit = headerLines.lastOrNull { it == "1" || it == "2" }
        val travelClass = classDigit?.let { "$it. trieda" }.orEmpty()

        val priceDisplay = Regex("""\b([1-9]\d*(?:[.,]\d{1,2})?\s*(?:Kč|CZK|EUR|€))\b""", RegexOption.IGNORE_CASE)
            .find(cleaned)?.groupValues?.getOrNull(1)?.replace('\u00A0', ' ')?.trim().orEmpty()

        val rawTariff = lines.firstOrNull { ln ->
            Regex("""^\d+\s*x\s+.{3,}""", RegexOption.IGNORE_CASE).matches(ln)
        }.orEmpty()
        val tariff = listOfNotNull(
            rawTariff.takeIf { it.isNotBlank() },
            transactionCode.takeIf { it.isNotBlank() }?.let { "Kód: $it" }
        ).joinToString(" • ")

        val trainsSummary = legs.joinToString(", ") { it.train }.ifBlank {
            Regex("""\b(Os|Sp|R|Ex|IC|EC|SC|EN|RJ|rj)\s+\d{1,5}\b""")
                .findAll(cleaned)
                .map { it.value }
                .distinct()
                .joinToString(", ")
        }
        val normCd = normalizeSk(cleaned)
        val isSeatReservation = (normCd.contains("mistenka") ||
            normCd.contains("rezervace mista") ||
            normCd.contains("pouze k rezervaci")) &&
            (normCd.contains("neopravnuje k jizde") ||
                normCd.contains("pouze k rezervaci") ||
                !normCd.contains("jizdenka"))

        return ParsedTicketData(
            documentNumber = docNum.ifBlank { transactionCode },
            origin = origin,
            destination = destination,
            validFromDisplay = validFromDisplay,
            validToDisplay = validToDisplay,
            departureEpochMillis = depEpoch,
            arrivalEpochMillis = arrEpoch,
            trainsSummary = trainsSummary,
            travelClass = travelClass,
            priceDisplay = priceDisplay,
            passengerName = passengerName,
            customerCardId = "",
            tariff = tariff,
            legs = legs,
            carrierId = Carrier.CD.id,
            isSeatReservation = isSeatReservation
        )
    }

    private fun extractCdPassengerName(lines: List<String>): String {
        for (i in lines.indices) {
            val n = normalizeSk(lines[i])
            if (n.contains("jmeno / name") || n == "jmeno" || n == "name") {
                val next = lines.getOrNull(i + 1).orEmpty()
                if (next.isNotBlank() && !normalizeSk(next).contains("kod transakce") && !next.any(Char::isDigit)) {
                    return next
                }
            }
        }
        val etiketIdx = lines.indexOfFirst { it.equals("eTiket", ignoreCase = true) }
        if (etiketIdx >= 0) {
            val cand = lines.getOrNull(etiketIdx + 1).orEmpty()
            if (cand.isNotBlank() && !normalizeSk(cand).startsWith("osob:") && !cand.any(Char::isDigit)) {
                return cand
            }
        }
        return ""
    }

    private fun parseCdTimetableLegs(lines: List<String>): List<ParsedTicketLeg> {
        val ttStart = lines.indexOfFirst {
            val n = normalizeSk(it)
            n == "jizdni rad" || n == "timetable"
        }
        if (ttStart < 0) return emptyList()
        val ttEnd = lines.indexOfFirst {
            val n = normalizeSk(it)
            n.contains("pouze informativni") || n == "reklama"
        }.let { if (it > ttStart) it else lines.size }

        val slice = lines.subList(ttStart + 1, ttEnd).dropWhile { ln ->
            val n = normalizeSk(ln)
            n == "timetable" || n == "stanice" || n.startsWith("odj.") ||
                n == "x" || n == "w" || n.contains("misto / seat")
        }

        val trainLineRegex = Regex("""^(Os|Sp|R|Ex|IC|EC|SC|EN|rj|RJ|LE|Zr|REX)\s+\d{1,5}(?:\b.*)?$""")
        val dateDotRegex = Regex("""^\d{1,2}\.\d{1,2}\.$""")
        val timeColonRegex = Regex("""^\d{1,2}:\d{2}$""")

        val out = ArrayList<ParsedTicketLeg>()
        val block = ArrayList<String>()
        for (ln in slice) {
            val m = trainLineRegex.find(ln)
            if (m != null) {
                val trainName = m.value.trim()
                val stations = block.filter { s ->
                    !dateDotRegex.matches(s) && !timeColonRegex.matches(s) && s.length >= 2 && s != "*"
                }
                val times = block.filter { timeColonRegex.matches(it) }
                if (stations.size >= 2) {
                    val depT = times.getOrNull(0).orEmpty()
                    val arrT = times.getOrNull(1).orEmpty()
                    val info = when {
                        depT.isNotBlank() && arrT.isNotBlank() -> "$depT → $arrT"
                        depT.isNotBlank() -> depT
                        else -> ""
                    }
                    out.add(
                        ParsedTicketLeg(
                            from = stations[0],
                            to = stations[1],
                            train = trainName,
                            info = info
                        )
                    )
                }
                block.clear()
            } else {
                block.add(ln)
            }
        }
        return out
    }

    private fun parseRegioJetDate(text: String): LocalDate? {
        Regex("""\b(\d{1,2})/(\d{1,2})/(\d{2,4})\b""").find(text)?.let { m ->
            val p1 = m.groupValues[1].toInt()
            val p2 = m.groupValues[2].toInt()
            val yRaw = m.groupValues[3].toInt()
            val year = if (yRaw < 100) 2000 + yRaw else yRaw
            // RegioJet English template outputs MM/DD/YY (e.g. Fri 12/25/26)
            val month = if (p1 in 1..12) p1 else p2
            val day = if (p1 in 1..12) p2 else p1
            runCatching { return LocalDate.of(year, month, day) }
        }
        Regex("""\b(\d{1,2})\.\s*(\d{1,2})\.\s*(20\d{2}|\d{2})\b""").find(text)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val yRaw = m.groupValues[3].toInt()
            val year = if (yRaw < 100) 2000 + yRaw else yRaw
            runCatching { return LocalDate.of(year, month, day) }
        }
        return null
    }

    private fun extractTimesInOrder(text: String): List<LocalTime> {
        val out = ArrayList<LocalTime>()
        val timeRegex = Regex("""\b(\d{1,2}):(\d{2})\s*(AM|PM)?\b""", RegexOption.IGNORE_CASE)
        for (m in timeRegex.findAll(text)) {
            val rawHour = m.groupValues[1].toIntOrNull() ?: continue
            val min = m.groupValues[2].toIntOrNull() ?: continue
            val ampm = m.groupValues[3].uppercase(Locale.ROOT)
            if (min !in 0..59) continue
            val hour = when (ampm) {
                "AM" -> if (rawHour == 12) 0 else rawHour
                "PM" -> if (rawHour < 12) rawHour + 12 else rawHour
                else -> rawHour
            }
            if (hour in 0..23) {
                out.add(LocalTime.of(hour, min))
            }
        }
        return out
    }

    private data class RegioJetRouteExtract(
        val origin: String,
        val destination: String,
        val depTime: LocalTime?,
        val arrTime: LocalTime?
    )

    private fun extractRegioJetRouteAndTimes(
        routeLines: List<String>,
        routeText: String,
        docNum: String,
        creditTicketNum: String,
        tariffValue: String
    ): RegioJetRouteExtract {
        val paired = ArrayList<Pair<String, LocalTime?>>()
        var pendingTimeBefore: LocalTime? = null
        val weekdayRegex = Regex(
            """^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun|Pondelok|Utorok|Streda|Štvrtok|Piatok|Sobota|Nedeľa|Pondělí|Úterý|Středa|Čtvrtek|Pátek|Neděle|Po|Ut|St|Št|Pi|So|Ne|Pá|Čt)\s+""",
            RegexOption.IGNORE_CASE
        )

        for (raw in routeLines) {
            val normRaw = normalizeSk(raw)
            if (raw.contains("→") || raw.contains("->")) continue
            if (normRaw.contains("regiojet a.s") ||
                normRaw.contains("ico:") ||
                normRaw.contains("dic:") ||
                normRaw.contains("doklad slouzi") ||
                normRaw.contains("mistenka") ||
                normRaw.contains("miestenka") ||
                normRaw.contains("electronic ticket") ||
                normRaw.contains("elektronicky listok") ||
                normRaw.contains("pocet cestuj") ||
                normRaw.contains("number of passengers")
            ) {
                continue
            }

            val lineTimes = extractTimesInOrder(raw)
            val s = raw
                .replace(weekdayRegex, "")
                .replace(Regex("""\b\d{1,2}/\d{1,2}/\d{2,4}\b"""), "")
                .replace(Regex("""\b\d{1,2}\.\s*\d{1,2}\.\s*(?:\d{2,4})?"""), "")
                .replace(Regex("""\b\d{1,2}:\d{2}\s*(?:AM|PM)?\b""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\b\d{1,3}/\d{1,3}[A-Za-z]?\b"""), "")
                .trim()
            val n = normalizeSk(s)
            val isHeaderOrLabel = s.length < 2 ||
                s == docNum ||
                (creditTicketNum.isNotBlank() && s == creditTicketNum) ||
                (tariffValue.isNotBlank() && s.equals(tariffValue, ignoreCase = true)) ||
                s.endsWith(":") ||
                s.all { it.isDigit() } ||
                n in setOf(
                    "date", "datum", "station/transfer", "zastavka/prestup",
                    "arrival", "prichod", "departure", "odchod", "platf.", "nast.",
                    "connection", "spoj", "coach/seats", "vozen/sedadla", "vuz",
                    "trida", "trieda", "cesta", "route", "dopravcovia", "dopravci"
                )

            if (isHeaderOrLabel) {
                if (lineTimes.size == 1 && paired.isNotEmpty() && paired.last().second == null) {
                    val last = paired.removeAt(paired.lastIndex)
                    paired.add(last.first to lineTimes.first())
                } else if (lineTimes.size == 1 && paired.isEmpty()) {
                    pendingTimeBefore = lineTimes.first()
                }
                continue
            }
            if (s.any(Char::isLetter)) {
                val t = lineTimes.firstOrNull() ?: pendingTimeBefore
                pendingTimeBefore = null
                paired.add(s to t)
            }
        }

        val resolvedTimes = extractTimesInOrder(routeText)
        if (paired.size >= 2) {
            val first = paired[0]
            val second = paired[1]
            val t1 = first.second
            val t2 = second.second
            // RegioJet "Místenka" PDFs emit the timetable bottom-up (arrival destination above departure origin)
            val isReverseOrder = t1 != null && t2 != null &&
                t1.isAfter(t2) &&
                (t1.toSecondOfDay() - t2.toSecondOfDay()) < 12 * 3600
            return if (isReverseOrder) {
                RegioJetRouteExtract(second.first, first.first, t2, t1)
            } else {
                RegioJetRouteExtract(
                    first.first,
                    second.first,
                    t1 ?: resolvedTimes.getOrNull(0),
                    t2 ?: resolvedTimes.getOrNull(1)
                )
            }
        }

        return RegioJetRouteExtract(
            origin = paired.getOrNull(0)?.first.orEmpty(),
            destination = "",
            depTime = paired.getOrNull(0)?.second ?: resolvedTimes.getOrNull(0),
            arrTime = resolvedTimes.getOrNull(1)
        )
    }

    private fun findValueAdjacentToLabel(lines: List<String>, normalizedPrefixes: Set<String>): String? {
        for (i in lines.indices) {
            val ln = lines[i]
            val norm = normalizeSk(ln)
            val matched = normalizedPrefixes.firstOrNull { norm.startsWith(it) || norm == it.trimEnd(':') }
                ?: continue
            val inlineVal = ln.substringAfter(':', "").trim()
            if (inlineVal.isNotBlank()) return inlineVal
            // Table layouts sometimes emit the value immediately before or after the label
            val prev = lines.getOrNull(i - 1)?.trim().orEmpty()
            if (prev.isNotBlank() && prev.length <= 40 && !prev.endsWith(':')) return prev
            val next = lines.getOrNull(i + 1)?.trim().orEmpty()
            if (next.isNotBlank() && next.length <= 40 && !next.endsWith(':')) return next
        }
        return null
    }

    private fun findValueAfterHeader(lines: List<String>, headerSubstrings: Set<String>): String? {
        for (i in lines.indices) {
            val norm = normalizeSk(lines[i])
            if (headerSubstrings.any { norm.contains(it) }) {
                val inline = lines[i].substringAfter(':', "").trim()
                if (inline.isNotBlank()) return inline
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isNotBlank()) return next
            }
        }
        return null
    }

    private fun resolveCdDayMonth(day: Int, month: Int, baseYear: Int, issueDate: LocalDate?): LocalDate? {
        val year = if (issueDate != null && issueDate.monthValue >= 11 && month <= 2) baseYear + 1 else baseYear
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseCdDotDateInLines(lines: List<String>, baseYear: Int, issueDate: LocalDate?): LocalDate? {
        for (ln in lines) {
            val m = Regex("""^(\d{1,2})\.(\d{1,2})\.$""").matchEntire(ln) ?: continue
            resolveCdDayMonth(m.groupValues[1].toInt(), m.groupValues[2].toInt(), baseYear, issueDate)?.let { return it }
        }
        return null
    }

    private fun formatCdValidityDisplay(date: LocalDate?, timeStr: String): String {
        val d = date?.let { SlovakDateFormat.formatDate(it) }.orEmpty()
        val t = timeStr.trim()
        return when {
            d.isNotBlank() && t.isNotBlank() -> "$d $t"
            d.isNotBlank() -> d
            else -> t
        }
    }

    private fun toCdEpochMillis(date: LocalDate?, timeStr: String): Long? {
        if (date == null) return null
        val t = timeStr.trim()
        val dt = if (t == "24:00") {
            date.plusDays(1).atStartOfDay()
        } else {
            val parts = t.split(':')
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
            val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
            LocalDateTime.of(date, LocalTime.of(h, m))
        }
        return dt.atZone(PRAGUE_OR_BA_ZONE).toInstant().toEpochMilli()
    }

    private fun normalizePdfLines(raw: String): String =
        raw.replace('\u00A0', ' ')
            .replace("\r\n", "\n")
            .replace('\r', '\n')
}
