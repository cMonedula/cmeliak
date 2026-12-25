package sk.cmeliak.app.tickets

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.util.Base64
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.aztec.decoder.Decoder
import com.google.zxing.aztec.detector.Detector
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.security.SecurityValidators
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.Inflater

enum class TicketBarcodeType(val id: String) {
    AZTEC("aztec"),
    QR_CODE("qr"),
    NONE("none");

    companion object {
        fun fromId(id: String?): TicketBarcodeType = when {
            id.equals("qr", ignoreCase = true) || id.equals("qr_code", ignoreCase = true) -> QR_CODE
            id.equals("none", ignoreCase = true) -> NONE
            else -> AZTEC
        }
    }
}

data class ParsedTicketLeg(
    val from: String,
    val to: String,
    val train: String,
    val info: String
)

data class ParsedTicketData(
    val documentNumber: String,
    val origin: String,
    val destination: String,
    val validFromDisplay: String,
    val validToDisplay: String,
    val departureEpochMillis: Long,
    val arrivalEpochMillis: Long,
    val trainsSummary: String,
    val travelClass: String,
    val priceDisplay: String,
    val passengerName: String,
    val customerCardId: String,
    val tariff: String,
    val legs: List<ParsedTicketLeg>,
    val carrierId: String = "zssk",
    val seatNote: String = "",
    val isSeatReservation: Boolean = false
) {
    val displayTitle: String
        get() = when {
            origin.isNotBlank() && destination.isNotBlank() -> "$origin → $destination"
            isSeatReservation && documentNumber.isNotBlank() -> "Miestenka $documentNumber"
            isSeatReservation -> "Miestenka"
            documentNumber.isNotBlank() -> if (carrierId == "zssk") "Lístok TČ $documentNumber" else "Lístok $documentNumber"
            else -> if (carrierId == "zssk") "Cestovný lístok ZSSK" else "Cestovný lístok"
        }
}

data class ExtractedAztecTicket(
    val data: ParsedTicketData,
    val matrixSize: Int,
    val matrixBitsBase64: String,
    val barcodeType: TicketBarcodeType = TicketBarcodeType.AZTEC
)

data class ExtractedRawAztec(
    val matrixSize: Int,
    val matrixBitsBase64: String,
    val decodedHintText: String = ""
)

object ZsskTicketParser {

    private val ZSSK_EPOCH = LocalDate.of(2009, 1, 1)
    private val DISPLAY_DT_FMT = SlovakDateFormat.DATE_TIME_FMT

    fun parseFromBitmap(sourceBitmap: Bitmap): ExtractedAztecTicket? =
        parseAllFromBitmap(sourceBitmap).firstOrNull()

    /**
     * Extracts ALL distinct ZSSK Aztec tickets present in a single bitmap:
     * - Handles tall vertically stacked PNGs (2, 3, 4+ mobile tickets in one image) via sliding windows.
     * - Handles standard A4 PDF pages and screenshots with 1 or 2 codes.
     */
    fun parseAllFromBitmap(
        sourceBitmap: Bitmap,
        pdfTextHint: String = ""
    ): List<ExtractedAztecTicket> {
        val w = sourceBitmap.width
        val h = sourceBitmap.height
        if (w < 40 || h < 40) return emptyList()

        val decoder = Decoder()
        val found = ArrayList<ExtractedAztecTicket>()
        val seenKeys = HashSet<String>()

        fun addIfNew(ticket: ExtractedAztecTicket?) {
            if (ticket == null) return
            val key = ticket.data.documentNumber.takeIf { it.isNotBlank() } ?: ticket.matrixBitsBase64
            if (seenKeys.add(key)) {
                found.add(ticket)
            }
        }

        if (h > (w * 2.2f).toInt()) {
            // Tall stacked multi-ticket PNG (e.g. 2+ ZSSK mobile tickets stacked vertically)
            val winH = (w * 1.45f).toInt().coerceIn(w, h)
            val stepY = (w * 0.65f).toInt().coerceAtLeast(48)
            var y = 0
            while (y < h) {
                val bottom = (y + winH).coerceAtMost(h)
                val top = (bottom - winH).coerceAtLeast(0)
                addIfNew(detectSingleInRect(sourceBitmap, Rect(0, top, w, bottom), decoder, pdfTextHint))
                if (bottom >= h) break
                y += stepY
            }
        } else {
            // Standard single-page A4 PDF or phone screenshot (may still contain 1–2 codes)
            val crops = listOf(
                Rect(0, (h * 0.04f).toInt(), w, (h * 0.56f).toInt()),
                Rect((w * 0.64f).toInt(), (h * 0.72f).toInt(), (w * 0.99f).toInt(), (h * 0.96f).toInt()),
                Rect((w * 0.52f).toInt(), (h * 0.58f).toInt(), w, (h * 0.96f).toInt()),
                Rect(0, (h * 0.46f).toInt(), w, h),
                Rect(0, 0, w, (h * 0.65f).toInt())
            )
            for (rect in crops) {
                addIfNew(detectSingleInRect(sourceBitmap, rect, decoder, pdfTextHint))
            }
            if (found.isEmpty()) {
                addIfNew(detectSingleInRect(sourceBitmap, Rect(0, 0, w, h), decoder, pdfTextHint))
            }
        }

        return found
    }

    /**
     * Deep fallback extraction when standard crops fail: tries finer overlapping grid crops,
     * 2x upscaling for low-resolution screenshots, and 90°/180°/270° rotated scans.
     */
    fun parseAllFromBitmapDeep(
        sourceBitmap: Bitmap,
        pdfTextHint: String = ""
    ): List<ExtractedAztecTicket> {
        val fast = parseAllFromBitmap(sourceBitmap, pdfTextHint)
        if (fast.isNotEmpty()) return fast

        val w = sourceBitmap.width
        val h = sourceBitmap.height
        if (w < 40 || h < 40) return emptyList()

        val decoder = Decoder()
        val found = ArrayList<ExtractedAztecTicket>()
        val seenKeys = HashSet<String>()

        fun addIfNew(ticket: ExtractedAztecTicket?) {
            if (ticket == null) return
            val key = ticket.data.documentNumber.takeIf { it.isNotBlank() } ?: ticket.matrixBitsBase64
            if (seenKeys.add(key)) {
                found.add(ticket)
            }
        }

        // Overlapping 3x3 grid + half-page regions + full image
        val gridRects = ArrayList<Rect>()
        for (row in 0 until 3) {
            val top = (h * (row * 0.25f)).toInt()
            val bottom = (h * (row * 0.25f + 0.50f)).toInt().coerceAtMost(h)
            for (col in 0 until 3) {
                val left = (w * (col * 0.25f)).toInt()
                val right = (w * (col * 0.25f + 0.50f)).toInt().coerceAtMost(w)
                gridRects.add(Rect(left, top, right, bottom))
            }
        }
        gridRects.add(Rect((w * 0.62f).toInt(), (h * 0.70f).toInt(), w, (h * 0.98f).toInt()))
        gridRects.add(Rect((w * 0.60f).toInt(), 0, w, (h * 0.38f).toInt()))
        gridRects.add(Rect(0, 0, w / 2 + w / 8, h))
        gridRects.add(Rect((w * 0.375f).toInt(), 0, w, h))
        gridRects.add(Rect(0, 0, w, h))

        for (rect in gridRects) {
            addIfNew(detectSingleInRect(sourceBitmap, rect, decoder, pdfTextHint))
        }
        if (found.isNotEmpty()) return found

        // 2x nearest-neighbor upscale for low-resolution mobile screenshots / embedded thumbnails
        if (minOf(w, h) < 900 && maxOf(w, h) <= 2200) {
            val upscaled = Bitmap.createScaledBitmap(sourceBitmap, w * 2, h * 2, false)
            try {
                parseAllFromBitmap(upscaled, pdfTextHint).forEach(::addIfNew)
            } finally {
                if (upscaled !== sourceBitmap) upscaled.recycle()
            }
            if (found.isNotEmpty()) return found
        }

        // Rotated attempts (90, 180, 270 degrees) in case a screenshot or PDF scan is sideways/upside-down
        for (deg in listOf(90f, 180f, 270f)) {
            val m = Matrix().apply { postRotate(deg) }
            val rotated = Bitmap.createBitmap(sourceBitmap, 0, 0, w, h, m, true)
            try {
                parseAllFromBitmap(rotated, pdfTextHint).forEach(::addIfNew)
            } finally {
                if (rotated !== sourceBitmap) rotated.recycle()
            }
            if (found.isNotEmpty()) return found
        }

        return found
    }

    private fun detectSingleInRect(
        sourceBitmap: Bitmap,
        rect: Rect,
        decoder: Decoder,
        pdfTextHint: String = ""
    ): ExtractedAztecTicket? {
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
        var bestCandidate: ExtractedAztecTicket? = null
        var bestErrors = Int.MAX_VALUE
        for (bin in binarizers) {
            val bb = BinaryBitmap(bin)
            val blackMatrix = runCatching { bb.blackMatrix }.getOrNull() ?: continue

            for (mirror in listOf(false, true)) {
                val detectorResult = runCatching { Detector(blackMatrix).detect(mirror) }.getOrNull()
                    ?: continue
                val repaired = AztecMatrixRepairer.decodeAndRepair(detectorResult, decoder)
                    ?: continue

                val decoderResult = repaired.decoderResult
                val bits = repaired.cleanBits
                if (!SecurityValidators.isValidAztecMatrixSize(bits.width)) continue
                val rawBytes = decoderResult.text.toByteArray(StandardCharsets.ISO_8859_1)
                val parsed = parseAztecPayloadBytes(rawBytes, pdfTextHint)
                val packed = packBitMatrix(bits)
                val ticket = ExtractedAztecTicket(
                    data = parsed,
                    matrixSize = bits.width,
                    matrixBitsBase64 = Base64.encodeToString(packed, Base64.NO_WRAP)
                )
                // If zero errors (either originally or after Reed-Solomon repair), return immediately!
                if (repaired.wasRepaired || (decoderResult.errorsCorrected ?: 0) == 0) {
                    return ticket
                }
                val errCount = decoderResult.errorsCorrected ?: Int.MAX_VALUE
                if (errCount < bestErrors) {
                    bestErrors = errCount
                    bestCandidate = ticket
                }
            }
        }
        return bestCandidate
    }

    /**
     * Extracts a raw vector Aztec BitMatrix from any screenshot (e.g. ZSSK IDeme vlakom customer card)
     * or document image, repairing any sampling errors via Reed-Solomon via AztecMatrixRepairer.
     */
    fun extractAnyAztecFromBitmap(sourceBitmap: Bitmap): ExtractedRawAztec? {
        val decoder = Decoder()
        fun tryScan(bmp: Bitmap): ExtractedRawAztec? {
            val w = bmp.width
            val h = bmp.height
            if (w < 48 || h < 48) return null
            val rightInsetRect = Rect((w * 0.50f).toInt(), (h * 0.05f).toInt(), (w * 0.99f).toInt(), (h * 0.95f).toInt())
            val rightWideRect = Rect((w * 0.42f).toInt(), 0, w, h)
            val insetFullRect = Rect((w * 0.04f).toInt(), (h * 0.04f).toInt(), (w * 0.96f).toInt(), (h * 0.96f).toInt())
            val fullRect = Rect(0, 0, w, h)
            val centerVerticalRect = Rect(0, (h * 0.12f).toInt(), w, (h * 0.88f).toInt())
            val topHalfRect = Rect(0, 0, w, (h * 0.65f).toInt())
            val bottomHalfRect = Rect(0, (h * 0.35f).toInt(), w, h)
            val isLandscape = w > h
            val rects = if (isLandscape) {
                listOf(
                    rightInsetRect,
                    rightWideRect,
                    insetFullRect,
                    fullRect,
                    centerVerticalRect,
                    topHalfRect,
                    bottomHalfRect
                )
            } else {
                listOf(
                    fullRect,
                    insetFullRect,
                    centerVerticalRect,
                    rightInsetRect,
                    rightWideRect,
                    topHalfRect,
                    bottomHalfRect
                )
            }
            var best: ExtractedRawAztec? = null
            var bestErrors = Int.MAX_VALUE
            for (rect in rects) {
                val cand = detectRawAztecInRect(bmp, rect, decoder) ?: continue
                if (cand.second == 0) return cand.first
                if (cand.second < bestErrors) {
                    bestErrors = cand.second
                    best = cand.first
                }
            }
            return best
        }

        tryScan(sourceBitmap)?.let { return it }

        val w = sourceBitmap.width
        val h = sourceBitmap.height
        if (minOf(w, h) in 48 until 900 && maxOf(w, h) <= 2200) {
            val upscaled = Bitmap.createScaledBitmap(sourceBitmap, w * 2, h * 2, false)
            return try {
                tryScan(upscaled)
            } finally {
                if (upscaled !== sourceBitmap) upscaled.recycle()
            }
        }
        return null
    }

    private fun detectRawAztecInRect(
        sourceBitmap: Bitmap,
        rect: Rect,
        decoder: Decoder
    ): Pair<ExtractedRawAztec, Int>? {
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
        var best: Pair<ExtractedRawAztec, Int>? = null
        for (bin in binarizers) {
            val bb = BinaryBitmap(bin)
            val blackMatrix = runCatching { bb.blackMatrix }.getOrNull() ?: continue
            for (mirror in listOf(false, true)) {
                val detectorResult = runCatching { Detector(blackMatrix).detect(mirror) }.getOrNull()
                    ?: continue
                val repaired = AztecMatrixRepairer.decodeAndRepair(detectorResult, decoder)
                    ?: continue
                val bits = repaired.cleanBits
                if (!SecurityValidators.isValidAztecMatrixSize(bits.width)) continue
                val packed = packBitMatrix(bits)
                val b64 = Base64.encodeToString(packed, Base64.NO_WRAP)
                if (b64.length > SecurityValidators.MAX_AZTEC_BASE64_LENGTH) continue
                val errCount = if (repaired.wasRepaired) 0 else (repaired.decoderResult.errorsCorrected ?: 0)
                val raw = ExtractedRawAztec(
                    matrixSize = bits.width,
                    matrixBitsBase64 = b64,
                    decodedHintText = repaired.decoderResult.text.orEmpty()
                )
                if (errCount == 0) return raw to 0
                if (best == null || errCount < best.second) {
                    best = raw to errCount
                }
            }
        }
        return best
    }

    fun packBooleanArray(size: Int, bits: BooleanArray): ByteArray {
        val totalBits = size * size
        val bytes = ByteArray((totalBits + 7) / 8)
        for (i in 0 until minOf(totalBits, bits.size)) {
            if (bits[i]) {
                bytes[i ushr 3] = (bytes[i ushr 3].toInt() or (1 shl (i and 7))).toByte()
            }
        }
        return bytes
    }

    fun packBitMatrix(matrix: BitMatrix): ByteArray {
        val size = matrix.width
        val totalBits = size * size
        val bytes = ByteArray((totalBits + 7) / 8)
        var bitIdx = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (matrix.get(x, y)) {
                    bytes[bitIdx ushr 3] = (bytes[bitIdx ushr 3].toInt() or (1 shl (bitIdx and 7))).toByte()
                }
                bitIdx++
            }
        }
        return bytes
    }

    fun unpackBitMatrix(size: Int, packed: ByteArray): BooleanArray {
        if (!SecurityValidators.isValidBarcodeMatrixSize(size)) return BooleanArray(0)
        val totalBits = size * size
        val out = BooleanArray(totalBits)
        for (i in 0 until totalBits) {
            val byteIdx = i ushr 3
            if (byteIdx < packed.size) {
                out[i] = ((packed[byteIdx].toInt() ushr (i and 7)) and 1) == 1
            }
        }
        return out
    }

    fun parseAztecPayloadBytes(rawBytes: ByteArray, pdfTextHint: String = ""): ParsedTicketData {
        val text = inflateZlibIfPresent(rawBytes) ?: String(rawBytes, StandardCharsets.UTF_8)
        val firstLine = text.replace("\r\n", "\n").replace('\r', '\n').substringBefore('\n').trim()
        val rawHead = String(rawBytes, 0, minOf(rawBytes.size, 16), StandardCharsets.ISO_8859_1)
        val isZsskPayload = firstLine == "P" ||
            rawHead.startsWith("#UT011156") ||
            rawHead.startsWith("#UT021156")
        if (!isZsskPayload) {
            when (MultiCarrierTicketParser.detectCarrier(pdfTextHint, text, rawBytes)) {
                sk.cmeliak.app.trip.Carrier.CD ->
                    return MultiCarrierTicketParser.parseCdMetadata(pdfTextHint, text)
                sk.cmeliak.app.trip.Carrier.REGIOJET ->
                    return MultiCarrierTicketParser.parseRegioJetMetadata(pdfTextHint, text)
                else -> Unit
            }
        }
        return parseZsskDecompressedText(text)
    }

    internal fun inflateZlibIfPresent(rawBytes: ByteArray): String? {
        val zlibIdx = (0 until rawBytes.size - 2).firstOrNull { i ->
            val b0 = rawBytes[i].toInt() and 0xFF
            val b1 = rawBytes[i + 1].toInt() and 0xFF
            b0 == 0x78 && (b1 == 0x9C || b1 == 0xDA || b1 == 0x01 || b1 == 0x5E)
        } ?: return null

        return runCatching {
            val inf = Inflater()
            try {
                inf.setInput(rawBytes, zlibIdx, rawBytes.size - zlibIdx)
                val out = ByteArray(16384)
                val n = inf.inflate(out)
                if (n <= 0) return null
                // ZSSK Aztec zlib payload is UTF-8
                String(out, 0, n, StandardCharsets.UTF_8)
            } finally {
                inf.end()
            }
        }.getOrNull()
    }

    fun parseZsskDecompressedText(text: String): ParsedTicketData {
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")

        if (lines.size >= 12 && lines[0].trim() == "P") {
            val docNum = lines.getOrElse(1) { "" }.trim()
            val priceRaw = lines.getOrElse(3) { "" }.trim()
            val origin = cleanStationField(lines.getOrElse(6) { "" })
            val dest = cleanStationField(lines.getOrElse(7) { "" })
            val trainsRaw = lines.getOrElse(8) { "" }.trim()
            val fromCode = lines.getOrElse(9) { "" }.trim()
            val toCode = lines.getOrElse(10) { "" }.trim()
            val passenger = lines.getOrElse(11) { "" }.trim()

            // Find "text" marker; customer card ID sits two lines above ("<cardId>\nN\ntext")
            val textIdx = lines.indexOfFirst { it.trim().equals("text", ignoreCase = true) }
            val cardId = if (textIdx >= 2) {
                lines[textIdx - 2].trim()
            } else {
                lines.getOrElse(20) { "" }.trim()
            }

            val fromDt = decodeZsskDateTimeCode(fromCode)
            val toDt = decodeZsskDateTimeCode(toCode)
            val zone = ZoneId.of("Europe/Bratislava")

            val travelClass = Regex("""\[([^\]]+)]""").find(trainsRaw)?.groupValues?.getOrNull(1) ?: "2.tr."
            val priceDisplay = when {
                priceRaw == "0.00" || priceRaw == "0,00" -> "Bezplatne (0,00 €)"
                priceRaw.isNotBlank() -> "$priceRaw €"
                else -> ""
            }

            val extraLines = if (textIdx >= 0) lines.drop(textIdx + 1) else emptyList()
            val tariff = extraLines.firstOrNull { it.isNotBlank() }?.replace(Regex("""\s{2,}"""), " • ") ?: ""

            val legs = ArrayList<ParsedTicketLeg>()
            var curFrom = ""
            var curTo = ""
            var curInfo = ""
            for (l in extraLines) {
                val trimmed = l.trim()
                when {
                    trimmed.startsWith("Z:", ignoreCase = true) -> {
                        curFrom = cleanStationField(trimmed.substringAfter(":"))
                        curTo = ""
                        curInfo = ""
                    }
                    trimmed.startsWith("Do:", ignoreCase = true) -> {
                        curTo = cleanStationField(trimmed.substringAfter(":"))
                    }
                    trimmed.startsWith("Km:", ignoreCase = true) -> {
                        curInfo = trimmed
                    }
                    trimmed.startsWith("Vlak:", ignoreCase = true) -> {
                        val trainNo = trimmed.substringAfter(":").trim()
                        val catMatch = Regex("""-([A-Za-z]+)-""").find(curInfo)?.groupValues?.getOrNull(1)
                        val fullTrain = if (catMatch != null) "$catMatch $trainNo" else "Vlak $trainNo"
                        legs.add(ParsedTicketLeg(curFrom, curTo, fullTrain, curInfo))
                    }
                }
            }

            val trainsSummary = if (legs.isNotEmpty()) {
                legs.joinToString(", ") { it.train }
            } else {
                trainsRaw.replace(Regex("""\[[^\]]+]"""), "").split(",").filter { it.isNotBlank() }.joinToString(", ")
            }

            return ParsedTicketData(
                documentNumber = docNum,
                origin = origin,
                destination = dest,
                validFromDisplay = fromDt?.format(DISPLAY_DT_FMT) ?: "",
                validToDisplay = toDt?.format(DISPLAY_DT_FMT) ?: "",
                departureEpochMillis = fromDt?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0L,
                arrivalEpochMillis = toDt?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0L,
                trainsSummary = trainsSummary,
                travelClass = travelClass,
                priceDisplay = priceDisplay,
                passengerName = passenger,
                customerCardId = cardId,
                tariff = tariff,
                legs = legs,
                isSeatReservation = isZsskStandaloneSeatReservation(text, tariff)
            )
        }

        val docFallback = Regex("""\b\d{12,18}\b""").find(text)?.value ?: ""
        return ParsedTicketData(
            documentNumber = docFallback,
            origin = "",
            destination = "",
            validFromDisplay = "",
            validToDisplay = "",
            departureEpochMillis = 0L,
            arrivalEpochMillis = 0L,
            trainsSummary = "",
            travelClass = "",
            priceDisplay = "",
            passengerName = "",
            customerCardId = "",
            tariff = "",
            legs = emptyList()
        )
    }

    fun isZsskStandaloneSeatReservation(text: String, tariff: String): Boolean {
        val norm = normalizeSk("$text\n$tariff")
        val hasReservationHint = norm.contains("miestenka") ||
            norm.contains("rezervacia miesta") ||
            norm.contains("lozko") ||
            norm.contains("lezadlo")
        if (!hasReservationHint) return false
        val hasTravelTicketMarker = norm.contains("cestovny listok") ||
            norm.contains("jednosmerny") ||
            norm.contains("spiatocny") ||
            norm.contains("bezplatna preprava") ||
            norm.contains("100%")
        return !hasTravelTicketMarker
    }

    private fun cleanStationField(raw: String): String =
        StationNameMatcher.sanitizeStationInput(raw)

    fun decodeZsskDateTimeCode(code: String): LocalDateTime? {
        if (code.length != 8 || !code.all { it.isDigit() }) return null
        val days = code.substring(0, 4).toLongOrNull() ?: return null
        val hh = code.substring(4, 6).toIntOrNull() ?: return null
        val mm = code.substring(6, 8).toIntOrNull() ?: return null
        if (hh !in 0..23 || mm !in 0..59) return null
        return LocalDateTime.of(ZSSK_EPOCH.plusDays(days), LocalTime.of(hh, mm))
    }
}
