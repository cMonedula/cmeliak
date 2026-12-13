package sk.cmeliak.app.tickets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.StringRes
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.LocalVaultCipher
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.webview.ZsskDiscountPreference
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.Inflater

enum class RailCardBarcodeFormat(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String
) {
    CODE_128("code128", R.string.card_barcode_code128, "Čiarový kód (Code 128)"),
    QR_CODE("qr", R.string.card_barcode_qr, "QR kód"),
    IMPORTED_AZTEC("imported_aztec", R.string.card_barcode_imported_aztec, "Originálny Aztec (import)"),
    NONE("none", R.string.card_barcode_none, "Iba číslo");

    companion object {
        fun fromId(id: String?): RailCardBarcodeFormat = when (id) {
            "imported_aztec", "aztec" -> IMPORTED_AZTEC
            else -> entries.firstOrNull { it.id == id } ?: CODE_128
        }
    }
}

enum class RailCardType(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String,
    val defaultCodeFormat: RailCardBarcodeFormat,
    @StringRes val noteRes: Int? = null,
    val requiresPhysicalCardNote: String? = null
) {
    ZSSK_FREE_100(
        id = "free_100",
        labelRes = R.string.card_type_free_100,
        labelSk = "Preukaz 100 % ZSSK",
        defaultCodeFormat = RailCardBarcodeFormat.IMPORTED_AZTEC,
        noteRes = R.string.card_type_free_100_note,
        requiresPhysicalCardNote = "Ak máš zľavu nahratú na čipe ISIC alebo BČK, pri kontrole potrebuješ okrem sprievodnej kartičky ZSSK aj fyzický ISIC alebo BČK pre čítanie NFC čipu čítačkou POPka/Zebra."
    ),
    ZSSK_ACCOUNT(
        id = "zssk_account",
        labelRes = R.string.card_type_zssk_account,
        labelSk = "ZSSK konto (pokladňa)",
        defaultCodeFormat = RailCardBarcodeFormat.CODE_128
    ),
    REGIOJET_CREDIT(
        id = "regiojet_credit",
        labelRes = R.string.card_type_rj_credit,
        labelSk = "RegioJet Kreditový lístok",
        defaultCodeFormat = RailCardBarcodeFormat.QR_CODE
    ),
    ZSSK_KLASIK("klasik", R.string.card_type_klasik, "KLASIK / MAXI KLASIK", RailCardBarcodeFormat.IMPORTED_AZTEC),
    ZSSK_JUNIOR("junior", R.string.card_type_junior, "JUNIOR RAILPLUS", RailCardBarcodeFormat.IMPORTED_AZTEC),
    TZP(
        id = "tzp",
        labelRes = R.string.card_type_tzp,
        labelSk = "Preukaz ŤZP / ŤZP-S",
        defaultCodeFormat = RailCardBarcodeFormat.NONE,
        noteRes = R.string.card_type_tzp_note,
        requiresPhysicalCardNote = "Pri kontrole treba predložiť fyzický preukaz ŤZP alebo ŤZP-S."
    ),
    OTHER("other", R.string.card_type_other, "Iný preukaz", RailCardBarcodeFormat.QR_CODE);

    companion object {
        fun fromId(id: String?): RailCardType =
            entries.firstOrNull { it.id == id } ?: OTHER
    }
}

data class StoredRailCard(
    val id: String,
    val type: RailCardType,
    val label: String,
    val cardNumber: String,
    val holderName: String = "",
    val validUntilDisplay: String = "",
    val barcodeFormat: RailCardBarcodeFormat = type.defaultCodeFormat,
    val addedAtMillis: Long = System.currentTimeMillis(),
    val importedAztecSize: Int = 0,
    val importedAztecBitsBase64: String = "",
    val discountCategory: ZsskDiscountPreference? = null
) {
    val hasImportedAztec: Boolean
        get() = SecurityValidators.isValidBarcodeMatrixSize(importedAztecSize) &&
            importedAztecBitsBase64.isNotBlank() &&
            importedAztecBitsBase64.length <= SecurityValidators.MAX_QR_BASE64_LENGTH

    fun displayTitle(): String = label.trim().ifBlank { type.labelSk }

    fun displayTitle(context: Context): String = label.trim().ifBlank { context.getString(type.labelRes) }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.id)
        put("label", label)
        put("cardNumber", cardNumber)
        put("holderName", holderName)
        put("validUntilDisplay", validUntilDisplay)
        put("barcodeFormat", barcodeFormat.id)
        put("addedAtMillis", addedAtMillis)
        if (hasImportedAztec) {
            put("importedAztecSize", importedAztecSize)
            put("importedAztecBitsBase64", importedAztecBitsBase64)
        }
        val activeDisc = discountCategory?.takeIf { it != ZsskDiscountPreference.NONE }
        if (activeDisc != null) {
            put("discountCategoryId", activeDisc.id)
        }
    }

    companion object {
        fun fromJson(o: JSONObject?): StoredRailCard? {
            if (o == null) return null
            val id = o.optString("id", "").trim()
            val num = o.optString("cardNumber", "").trim()
            if (id.isBlank() || num.isBlank()) return null
            val type = RailCardType.fromId(o.optString("type"))
            val fmt = if (o.has("barcodeFormat")) {
                RailCardBarcodeFormat.fromId(o.optString("barcodeFormat"))
            } else {
                type.defaultCodeFormat
            }
            val aztecSize = o.optInt("importedAztecSize", 0)
            val aztecBits = o.optString("importedAztecBitsBase64", "").trim()
            val validAztec = SecurityValidators.isValidBarcodeMatrixSize(aztecSize) &&
                aztecBits.isNotBlank() &&
                aztecBits.length <= SecurityValidators.MAX_QR_BASE64_LENGTH
            val rawDiscId = o.optString("discountCategoryId", "").trim()
            val discCategory = if (rawDiscId.isNotBlank()) {
                ZsskDiscountPreference.fromId(rawDiscId).takeIf { it != ZsskDiscountPreference.NONE }
            } else {
                null
            }
            return StoredRailCard(
                id = id,
                type = type,
                label = o.optString("label", "").trim(),
                cardNumber = num,
                holderName = o.optString("holderName", "").trim(),
                validUntilDisplay = SlovakDateFormat.normalizeDisplayDateTime(o.optString("validUntilDisplay", "")),
                barcodeFormat = fmt,
                addedAtMillis = o.optLong("addedAtMillis", System.currentTimeMillis()),
                importedAztecSize = if (validAztec) aztecSize else 0,
                importedAztecBitsBase64 = if (validAztec) aztecBits else "",
                discountCategory = discCategory
            )
        }
    }
}

data class EncodedCardMatrix(
    val width: Int,
    val height: Int,
    val bits: BooleanArray
) {
    val is1D: Boolean get() = height == 1 || width > height * 2
}

object RailCardBarcodeEncoder {
    private val ASCII_ONLY_REGEX = Regex("""^[\x20-\x7E]+$""")

    fun resolveMatrix(card: StoredRailCard): EncodedCardMatrix? {
        return when {
            card.barcodeFormat == RailCardBarcodeFormat.IMPORTED_AZTEC ->
                decodeImportedAztec(card.importedAztecSize, card.importedAztecBitsBase64)
            card.barcodeFormat == RailCardBarcodeFormat.QR_CODE && card.hasImportedAztec ->
                decodeImportedAztec(card.importedAztecSize, card.importedAztecBitsBase64)
            else -> encode(card.cardNumber, card.barcodeFormat)
        }
    }

    fun decodeImportedAztec(size: Int, bitsBase64: String): EncodedCardMatrix? {
        val clean = bitsBase64.trim()
        if (!SecurityValidators.isValidBarcodeMatrixSize(size)) return null
        if (clean.isBlank() || clean.length > SecurityValidators.MAX_QR_BASE64_LENGTH) return null
        val packed = runCatching { Base64.getDecoder().decode(clean) }.getOrNull() ?: return null
        val bits = ZsskTicketParser.unpackBitMatrix(size, packed)
        if (bits.size != size * size) return null
        return EncodedCardMatrix(width = size, height = size, bits = bits)
    }

    fun encode(content: String, format: RailCardBarcodeFormat): EncodedCardMatrix? {
        val clean = content.trim()
        if (clean.isBlank() || format == RailCardBarcodeFormat.NONE || format == RailCardBarcodeFormat.IMPORTED_AZTEC) {
            return null
        }

        val effectiveFormat = if (format == RailCardBarcodeFormat.CODE_128 && !ASCII_ONLY_REGEX.matches(clean)) {
            BarcodeFormat.QR_CODE
        } else {
            when (format) {
                RailCardBarcodeFormat.CODE_128 -> BarcodeFormat.CODE_128
                RailCardBarcodeFormat.QR_CODE -> BarcodeFormat.QR_CODE
                RailCardBarcodeFormat.IMPORTED_AZTEC, RailCardBarcodeFormat.NONE -> return null
            }
        }
        val targetW = if (effectiveFormat == BarcodeFormat.CODE_128) 280 else 0
        val targetH = if (effectiveFormat == BarcodeFormat.CODE_128) 1 else 0
        val hints = if (effectiveFormat == BarcodeFormat.QR_CODE) {
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
        } else {
            null
        }
        return runCatching {
            val matrix = if (hints != null) {
                MultiFormatWriter().encode(clean, effectiveFormat, targetW, targetH, hints)
            } else {
                MultiFormatWriter().encode(clean, effectiveFormat, targetW, targetH)
            }
            val w = matrix.width
            val h = matrix.height
            val bits = BooleanArray(w * h)
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    bits[rowOff + x] = matrix[x, y]
                }
            }
            EncodedCardMatrix(width = w, height = h, bits = bits)
        }.getOrNull()
    }
}

data class RailCardImportMetadata(
    val cardNumber: String = "",
    val accountNumber: String = "",
    val holderName: String = "",
    val validUntilDisplay: String = "",
    val suggestedType: RailCardType? = null,
    val suggestedDiscount: ZsskDiscountPreference? = null
)

data class ExtractedRailCardImport(
    val aztec: ExtractedRawAztec,
    val metadata: RailCardImportMetadata = RailCardImportMetadata()
)

enum class RailCardExpiryState {
    VALID,
    EXPIRING_SOON,
    EXPIRED
}

data class RailCardExpiryInfo(
    val state: RailCardExpiryState,
    val expiryDate: LocalDate,
    val daysRemaining: Long
) {
    fun shortLabelSk(): String = when (state) {
        RailCardExpiryState.EXPIRED -> "Neplatný"
        RailCardExpiryState.EXPIRING_SOON -> if (daysRemaining == 0L) "Končí dnes" else "Končí o $daysRemaining d."
        RailCardExpiryState.VALID -> formattedDateSk()
    }

    fun shortLabel(context: Context): String = when (state) {
        RailCardExpiryState.EXPIRED -> context.getString(R.string.card_expiry_short_expired)
        RailCardExpiryState.EXPIRING_SOON -> if (daysRemaining == 0L) {
            context.getString(R.string.card_expiry_short_today)
        } else {
            context.getString(R.string.card_expiry_short_days, daysRemaining.toInt())
        }
        RailCardExpiryState.VALID -> formattedDateSk()
    }

    fun bannerLabelSk(cardTitle: String): String {
        val dateStr = formattedDateSk()
        return when (state) {
            RailCardExpiryState.EXPIRED ->
                "Platnosť preukazu $cardTitle sa skončila ($dateStr)."
            RailCardExpiryState.EXPIRING_SOON -> when (daysRemaining) {
                0L -> "Preukazu $cardTitle sa dnes ($dateStr) končí platnosť."
                1L -> "Preukazu $cardTitle sa zajtra ($dateStr) končí platnosť."
                else -> "Preukazu $cardTitle sa končí platnosť o $daysRemaining dní ($dateStr)."
            }
            RailCardExpiryState.VALID ->
                "Preukaz $cardTitle platí do $dateStr."
        }
    }

    fun bannerLabel(context: Context, cardTitle: String): String {
        val dateStr = formattedDateSk()
        return when (state) {
            RailCardExpiryState.EXPIRED ->
                context.getString(R.string.card_expiry_banner_expired, cardTitle, dateStr)
            RailCardExpiryState.EXPIRING_SOON -> when (daysRemaining) {
                0L -> context.getString(R.string.card_expiry_banner_today, cardTitle, dateStr)
                1L -> context.getString(R.string.card_expiry_banner_tomorrow, cardTitle, dateStr)
                else -> context.getString(R.string.card_expiry_banner_days, cardTitle, daysRemaining.toInt(), dateStr)
            }
            RailCardExpiryState.VALID ->
                context.getString(R.string.card_expiry_banner_valid, cardTitle, dateStr)
        }
    }

    private fun formattedDateSk(): String =
        "${expiryDate.dayOfMonth}. ${expiryDate.monthValue}. ${expiryDate.year}"
}

object RailCardExpiryEvaluator {
    const val WARNING_DAYS_THRESHOLD: Long = 30L
    private val DATE_DMY_REGEX = Regex("""\b(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{4})\b""")

    fun evaluate(validUntilDisplay: String, today: LocalDate = LocalDate.now()): RailCardExpiryInfo? {
        val clean = validUntilDisplay.trim()
        if (clean.isBlank()) return null
        val match = DATE_DMY_REGEX.findAll(clean).lastOrNull() ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val year = match.groupValues[3].toIntOrNull() ?: return null
        val expiryDate = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
        val daysRemaining = ChronoUnit.DAYS.between(today, expiryDate)
        val state = when {
            daysRemaining < 0L -> RailCardExpiryState.EXPIRED
            daysRemaining <= WARNING_DAYS_THRESHOLD -> RailCardExpiryState.EXPIRING_SOON
            else -> RailCardExpiryState.VALID
        }
        return RailCardExpiryInfo(state = state, expiryDate = expiryDate, daysRemaining = daysRemaining)
    }

    fun findExpiringOrExpiredCards(
        cards: List<StoredRailCard>,
        today: LocalDate = LocalDate.now()
    ): List<Pair<StoredRailCard, RailCardExpiryInfo>> {
        return cards.asSequence()
            .filter { it.type != RailCardType.ZSSK_ACCOUNT }
            .mapNotNull { card ->
                val info = evaluate(card.validUntilDisplay, today) ?: return@mapNotNull null
                if (info.state == RailCardExpiryState.VALID) null else card to info
            }
            .sortedBy { it.second.daysRemaining }
            .toList()
    }
}

object RailCardMatcher {
    fun findMatchingCardForTicket(customerCardId: String, cards: List<StoredRailCard>): StoredRailCard? {
        val needle = customerCardId.trim()
        if (needle.isBlank() || cards.isEmpty()) return null
        val matches = cards.filter { it.cardNumber.trim().equals(needle, ignoreCase = true) }
        return matches.firstOrNull { it.type != RailCardType.ZSSK_ACCOUNT } ?: matches.firstOrNull()
    }
}

data class ImportedRailCardBatch(
    val passCard: StoredRailCard,
    val passUpdated: Boolean,
    val accountCard: StoredRailCard? = null,
    val accountUpdated: Boolean = false
)

object RailCardPdfMetadataParser {

    private const val MAX_STREAM_INFLATED_BYTES = 512 * 1024
    private const val MAX_TOTAL_PDF_TEXT_BYTES = 2 * 1024 * 1024
    private val LABEL_WORDS_NORM = setOf(
        "meno", "priezvisko", "cislo", "preukazu", "zakaznickeho", "konta",
        "zssk", "preukaz", "zakaznika", "ziak", "student", "platnost", "do"
    )
    private val DATE_REGEX = Regex("""\b(\d{1,2}\.\s*\d{1,2}\.\s*\d{4})\b""")
    private val CARD_NUM_INLINE_REGEX = Regex("""cislo\s+preukazu\s*:?\s*(\d{5,12})\b""")
    private val ACCOUNT_NUM_INLINE_REGEX = Regex("""(?:zakaznickeho\s+konta|konto)(?:\s+zssk)?\s*:?\s*(\d{5,12})\b""")
    private val NUMBER_TOKEN_REGEX = Regex("""\b(\d{5,12})\b""")

    fun isZsskCustomerCardPdfText(rawText: String): Boolean {
        val norm = normalizeSk(rawText)
        if (norm.isBlank()) return false
        if (norm.contains("cestovny listok") || norm.contains("doklad tc") || norm.contains("cislo dokladu")) {
            return false
        }
        return norm.contains("preukaz zakaznika") ||
            (norm.contains("cislo preukazu") && norm.contains("zakaznickeho konta"))
    }

    fun parseRegioJetAccountQr(qrText: String): RailCardImportMetadata? {
        val parts = qrText.trim().split(';')
        if (parts.size < 3 || !parts[1].trim().equals("RJ_ACCOUNT", ignoreCase = true)) {
            return null
        }
        val cardNum = parts[2].trim()
        if (!cardNum.matches(Regex("""\d{6,14}"""))) return null
        val firstName = parts.getOrNull(3)?.trim().orEmpty()
        val lastName = parts.getOrNull(4)?.trim().orEmpty()
        val holder = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
        return RailCardImportMetadata(
            cardNumber = cardNum,
            holderName = holder,
            suggestedType = RailCardType.REGIOJET_CREDIT
        )
    }

    fun merge(primary: RailCardImportMetadata, secondary: RailCardImportMetadata): RailCardImportMetadata {
        return RailCardImportMetadata(
            cardNumber = primary.cardNumber.ifBlank { secondary.cardNumber },
            accountNumber = primary.accountNumber.ifBlank { secondary.accountNumber },
            holderName = primary.holderName.ifBlank { secondary.holderName },
            validUntilDisplay = primary.validUntilDisplay.ifBlank { secondary.validUntilDisplay },
            suggestedType = primary.suggestedType ?: secondary.suggestedType,
            suggestedDiscount = primary.suggestedDiscount ?: secondary.suggestedDiscount
        )
    }

    fun extractPlainTextFromPdfBytes(pdfBytes: ByteArray): String {
        if (pdfBytes.size < 16) return ""
        val out = StringBuilder()
        var totalInflated = 0
        val streamMarker = "stream".toByteArray(StandardCharsets.US_ASCII)
        val endStreamMarker = "endstream".toByteArray(StandardCharsets.US_ASCII)

        var pos = 0
        while (pos < pdfBytes.size && totalInflated < MAX_TOTAL_PDF_TEXT_BYTES) {
            val sIdx = indexOfBytes(pdfBytes, streamMarker, pos)
            if (sIdx < 0) break
            // Verify word boundary before 'stream'
            if (sIdx > 0 && pdfBytes[sIdx - 1].toInt().let { it in 'a'.code..'z'.code || it in 'A'.code..'Z'.code }) {
                pos = sIdx + streamMarker.size
                continue
            }
            var dataStart = sIdx + streamMarker.size
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) {
                dataStart++
            } else {
                pos = sIdx + streamMarker.size
                continue
            }
            val eIdx = indexOfBytes(pdfBytes, endStreamMarker, dataStart)
            if (eIdx < 0) break

            var dataEnd = eIdx
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\r'.code.toByte()) dataEnd--
            val len = dataEnd - dataStart
            if (len > 0) {
                val streamData = if ((pdfBytes[dataStart].toInt() and 0xFF) == 0x78) {
                    inflateBounded(pdfBytes, dataStart, len, minOf(MAX_STREAM_INFLATED_BYTES, MAX_TOTAL_PDF_TEXT_BYTES - totalInflated))
                } else if (len <= MAX_STREAM_INFLATED_BYTES) {
                    pdfBytes.copyOfRange(dataStart, dataEnd)
                } else null

                if (streamData != null && streamData.isNotEmpty()) {
                    totalInflated += streamData.size
                    val decoded = extractTextLiteralsFromContentStream(streamData)
                    if (decoded.isNotBlank()) {
                        if (out.isNotEmpty()) out.append('\n')
                        out.append(decoded)
                    }
                }
            }
            pos = eIdx + endStreamMarker.size
        }
        return out.toString()
    }

    fun parseMetadataFromText(rawText: String): RailCardImportMetadata {
        val cleaned = rawText.replace('\r', '\n').trim()
        if (cleaned.isBlank()) return RailCardImportMetadata()
        val flat = cleaned.replace(Regex("""\s+"""), " ").trim()
        val normFlat = normalizeSk(flat)

        var cardNumber = CARD_NUM_INLINE_REGEX.find(normFlat)?.groupValues?.getOrNull(1).orEmpty()
        var accountNumber = ACCOUNT_NUM_INLINE_REGEX.find(normFlat)?.groupValues?.getOrNull(1).orEmpty()

        // Mask out dd.MM.yyyy dates before fallback number extraction
        val flatNoDates = DATE_REGEX.replace(flat, " ")
        val digitTokens = NUMBER_TOKEN_REGEX.findAll(flatNoDates)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

        val hasCardAndAccountLabels = normFlat.contains("cislo preukazu") &&
            (normFlat.contains("konta") || normFlat.contains("zssk"))
        if (cardNumber.isBlank()) {
            cardNumber = digitTokens.firstOrNull().orEmpty()
        }
        if (accountNumber.isBlank() && hasCardAndAccountLabels && digitTokens.size >= 2) {
            accountNumber = digitTokens.firstOrNull { it != cardNumber }.orEmpty()
        }

        val holderName = extractHolderName(cleaned)
        val validUntilDisplay = DATE_REGEX.findAll(flat)
            .map { SlovakDateFormat.normalizeDisplayDateTime(it.groupValues[1]) }
            .lastOrNull { it.isNotBlank() }
            .orEmpty()

        val suggestedType = when {
            normFlat.contains("ziak") || normFlat.contains("student") || normFlat.contains("dochodca") || normFlat.contains("100%") -> RailCardType.ZSSK_FREE_100
            normFlat.contains("klasik") -> RailCardType.ZSSK_KLASIK
            normFlat.contains("junior") -> RailCardType.ZSSK_JUNIOR
            normFlat.contains("tzp") -> RailCardType.TZP
            else -> null
        }

        val suggestedDiscount = when {
            normFlat.contains("ziak") || normFlat.contains("student") || normFlat.contains("dochodca") || normFlat.contains("100%") -> ZsskDiscountPreference.FREE_100
            normFlat.contains("maxi klasik") -> ZsskDiscountPreference.MAXI_KLASIK
            normFlat.contains("klasik") -> ZsskDiscountPreference.KLASIK
            normFlat.contains("junior") -> ZsskDiscountPreference.JUNIOR
            normFlat.contains("tzp-s") -> ZsskDiscountPreference.TZP_S
            normFlat.contains("tzp") -> ZsskDiscountPreference.TZP
            else -> null
        }

        return RailCardImportMetadata(
            cardNumber = cardNumber,
            accountNumber = accountNumber,
            holderName = holderName,
            validUntilDisplay = validUntilDisplay,
            suggestedType = suggestedType,
            suggestedDiscount = suggestedDiscount
        )
    }

    private fun extractHolderName(cleanedText: String): String {
        val firstInline = Regex("""(?i)\bMeno\s*:\s*([^\n:]{2,40})""").find(cleanedText)
            ?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val lastInline = Regex("""(?i)\bPriezvisko\s*:\s*([^\n:]{2,40})""").find(cleanedText)
            ?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val firstIsLabel = normalizeSk(firstInline).let { it.isBlank() || it in LABEL_WORDS_NORM || it.contains("priezvisko") }
        val lastIsLabel = normalizeSk(lastInline).let { it.isBlank() || it in LABEL_WORDS_NORM || it.contains("cislo") }
        if (!firstIsLabel && !lastIsLabel) {
            return formatPersonName("$firstInline $lastInline")
        }

        // Grouped-labels layout (ZSSK exported PDF): find 2-3 consecutive alphabetic words between labels and card number
        val tokens = cleanedText.split(Regex("""\s+""")).map { it.trim(',', ';', ':') }.filter { it.isNotBlank() }
        val nameParts = ArrayList<String>()
        for (tok in tokens) {
            if (tok.any { it.isDigit() }) {
                if (nameParts.size >= 2) break
                nameParts.clear()
                continue
            }
            val normTok = normalizeSk(tok)
            if (normTok in LABEL_WORDS_NORM || normTok.length < 2 || !tok.all { it.isLetter() || it == '-' }) {
                if (nameParts.size >= 2) break
                nameParts.clear()
                continue
            }
            nameParts.add(tok)
            if (nameParts.size == 3) break
        }
        return if (nameParts.size >= 2) formatPersonName(nameParts.joinToString(" ")) else ""
    }

    private fun formatPersonName(raw: String): String {
        val parts = raw.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (parts.isEmpty()) return ""
        val localeSk = Locale.forLanguageTag("sk")
        return parts.joinToString(" ") { word ->
            val lower = word.lowercase(localeSk)
            lower.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(localeSk) else ch.toString()
            }
        }
    }

    private fun extractTextLiteralsFromContentStream(streamBytes: ByteArray): String {
        val s = String(streamBytes, StandardCharsets.ISO_8859_1)
        if (!s.contains('(') || (!s.contains("Tj") && !s.contains("TJ") && !s.contains("BT"))) {
            return ""
        }
        val cp1250 = runCatching { Charset.forName("windows-1250") }.getOrDefault(StandardCharsets.ISO_8859_1)
        val out = StringBuilder()
        var i = 0
        val n = s.length
        while (i < n) {
            if (s[i] == '(') {
                i++
                val rawBytes = ByteArrayOutputStream()
                var depth = 1
                while (i < n && depth > 0) {
                    val c = s[i]
                    when (c) {
                        '(' -> {
                            depth++
                            rawBytes.write(c.code)
                            i++
                        }
                        ')' -> {
                            depth--
                            if (depth > 0) rawBytes.write(c.code)
                            i++
                        }
                        '\\' -> {
                            i++
                            if (i >= n) break
                            val esc = s[i]
                            when (esc) {
                                'n' -> { rawBytes.write('\n'.code); i++ }
                                'r' -> { rawBytes.write('\r'.code); i++ }
                                't' -> { rawBytes.write('\t'.code); i++ }
                                'b' -> { i++ }
                                'f' -> { rawBytes.write('\n'.code); i++ }
                                '\\', '(', ')' -> { rawBytes.write(esc.code); i++ }
                                '\r' -> {
                                    i++
                                    if (i < n && s[i] == '\n') i++
                                }
                                '\n' -> { i++ }
                                in '0'..'7' -> {
                                    var oct = esc - '0'
                                    var count = 1
                                    while (count < 3 && i + count < n && s[i + count] in '0'..'7') {
                                        oct = (oct shl 3) or (s[i + count] - '0')
                                        count++
                                    }
                                    rawBytes.write(oct and 0xFF)
                                    i += count
                                }
                                else -> { rawBytes.write(esc.code); i++ }
                            }
                        }
                        else -> {
                            rawBytes.write(c.code and 0xFF)
                            i++
                        }
                    }
                }
                val bytes = rawBytes.toByteArray()
                val decoded = decodePdfLiteralBytes(bytes, cp1250).trim()
                if (decoded.isNotEmpty()) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(decoded)
                }
            } else {
                i++
            }
        }
        return out.toString()
    }

    private fun decodePdfLiteralBytes(bytes: ByteArray, fallbackCharset: Charset): String {
        if (bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFE && (bytes[1].toInt() and 0xFF) == 0xFF) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }
        val utf8 = String(bytes, StandardCharsets.UTF_8)
        return if (!utf8.contains('\uFFFD')) utf8 else String(bytes, fallbackCharset)
    }

    private fun inflateBounded(src: ByteArray, offset: Int, length: Int, maxOutputBytes: Int): ByteArray? {
        if (maxOutputBytes <= 0) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(src, offset, length)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    val allowed = (maxOutputBytes - out.size()).coerceAtMost(n)
                    if (allowed <= 0) break
                    out.write(buf, 0, allowed)
                    if (out.size() >= maxOutputBytes) break
                }
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        if (needle.isEmpty() || fromIndex < 0) return -1
        val limit = haystack.size - needle.size
        for (i in fromIndex..limit) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
        }
        return -1
    }
}

class RailCardRepository(private val appContext: Context) {
    private val cardsFile: File
        get() = File(File(appContext.filesDir, "tickets_vec").apply { mkdirs() }, "rail_cards.json")

    suspend fun listCards(): List<StoredRailCard> = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val loaded = readCardsLocked()
            var repairedAny = false
            val healed = loaded.map { card ->
                if (card.barcodeFormat != RailCardBarcodeFormat.QR_CODE || !card.hasImportedAztec) {
                    card
                } else {
                    runCatching {
                        val packed = Base64.getDecoder().decode(card.importedAztecBitsBase64.trim())
                        val raw = ZsskTicketParser.unpackBitMatrix(card.importedAztecSize, packed)
                        val fixed = QrMatrixRepairer.repairStoredBitsIfNeeded(card.importedAztecSize, raw)
                        if (fixed != null) {
                            val (newSize, newBits) = fixed
                            val b64 = Base64.getEncoder()
                                .encodeToString(ZsskTicketParser.packBooleanArray(newSize, newBits))
                            if (b64.length <= SecurityValidators.MAX_QR_BASE64_LENGTH) {
                                repairedAny = true
                                card.copy(importedAztecSize = newSize, importedAztecBitsBase64 = b64)
                            } else {
                                card
                            }
                        } else {
                            card
                        }
                    }.getOrDefault(card)
                }
            }
            if (repairedAny) {
                runCatching { writeCardsLocked(healed) }
            }
            healed.sortedByDescending { it.addedAtMillis }
        }
    }

    suspend fun saveCard(card: StoredRailCard): StoredRailCard = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            upsertCardLocked(card, preserveExistingNonBlank = false).first
        }
    }

    private fun upsertCardLocked(
        card: StoredRailCard,
        preserveExistingNonBlank: Boolean
    ): Pair<StoredRailCard, Boolean> {
        val validAztec = card.hasImportedAztec
        val cleanNumber = card.cardNumber.trim().take(64)
        val cleanLabel = card.label.trim().take(60)
        val cleanHolder = card.holderName.trim().take(80)
        val cleanValidUntil = SlovakDateFormat.normalizeDisplayDateTime(card.validUntilDisplay.trim().take(24))
        val cleanDiscount = if (card.type == RailCardType.ZSSK_ACCOUNT || card.type == RailCardType.REGIOJET_CREDIT) {
            null
        } else {
            card.discountCategory?.takeIf { it != ZsskDiscountPreference.NONE }
        }

        val current = readCardsLocked().toMutableList()
        val idx = if (card.id.isNotBlank()) {
            current.indexOfFirst { it.id == card.id }
        } else {
            current.indexOfFirst { existing ->
                existing.cardNumber.trim().equals(cleanNumber, ignoreCase = true) &&
                    (existing.type == card.type ||
                        (existing.type != RailCardType.ZSSK_ACCOUNT && card.type != RailCardType.ZSSK_ACCOUNT))
            }
        }

        return if (idx >= 0) {
            val existing = current[idx]
            val useIncomingAztec = validAztec
            val keepExistingAztec = !useIncomingAztec && preserveExistingNonBlank && existing.hasImportedAztec
            val resolvedFormat = when {
                useIncomingAztec -> card.barcodeFormat
                keepExistingAztec -> existing.barcodeFormat
                else -> card.barcodeFormat
            }
            val merged = StoredRailCard(
                id = existing.id,
                type = if (card.id.isBlank() && preserveExistingNonBlank && existing.type != RailCardType.OTHER && card.type == RailCardType.OTHER) {
                    existing.type
                } else {
                    card.type
                },
                label = if (preserveExistingNonBlank && cleanLabel.isBlank()) existing.label else cleanLabel,
                cardNumber = cleanNumber,
                holderName = if (preserveExistingNonBlank && cleanHolder.isBlank()) existing.holderName else cleanHolder,
                validUntilDisplay = if (preserveExistingNonBlank && cleanValidUntil.isBlank()) {
                    existing.validUntilDisplay
                } else {
                    cleanValidUntil
                },
                barcodeFormat = resolvedFormat,
                addedAtMillis = existing.addedAtMillis,
                importedAztecSize = when {
                    useIncomingAztec -> card.importedAztecSize
                    keepExistingAztec -> existing.importedAztecSize
                    else -> 0
                },
                importedAztecBitsBase64 = when {
                    useIncomingAztec -> card.importedAztecBitsBase64.trim()
                    keepExistingAztec -> existing.importedAztecBitsBase64
                    else -> ""
                },
                discountCategory = if (card.type == RailCardType.ZSSK_ACCOUNT) {
                    null
                } else if (preserveExistingNonBlank && cleanDiscount == null) {
                    existing.discountCategory
                } else {
                    cleanDiscount
                }
            )
            current[idx] = merged
            writeCardsLocked(current)
            merged to true
        } else {
            val created = card.copy(
                id = card.id.ifBlank { UUID.randomUUID().toString() },
                cardNumber = cleanNumber,
                label = cleanLabel,
                holderName = cleanHolder,
                validUntilDisplay = cleanValidUntil,
                importedAztecSize = if (validAztec) card.importedAztecSize else 0,
                importedAztecBitsBase64 = if (validAztec) card.importedAztecBitsBase64.trim() else "",
                discountCategory = if (card.type == RailCardType.ZSSK_ACCOUNT) null else cleanDiscount
            )
            current.add(0, created)
            writeCardsLocked(current)
            created to false
        }
    }

    suspend fun tryImportCustomerCardPdfFromUri(uri: Uri): ImportedRailCardBatch? = withContext(Dispatchers.IO) {
        if (!SecurityValidators.isSafeExternalImportUri(uri.scheme, uri.authority, appContext.packageName)) {
            return@withContext null
        }
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use {
                BoundedIo.readBytesLimited(it, MAX_CARD_IMPORT_BYTES)
            }
        }.getOrNull() ?: return@withContext null
        if (bytes.size < 16) return@withContext null
        val isPdf = bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        if (!isPdf) {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            val matchedQr = try {
                val qrs = MultiCarrierTicketParser.extractQrCodesFromBitmap(bmp, deepFallback = false)
                qrs.firstNotNullOfOrNull { qr ->
                    RailCardPdfMetadataParser.parseRegioJetAccountQr(qr.decodedText)?.let { qr to it }
                }
            } finally {
                bmp.recycle()
            } ?: return@withContext null
            val (qr, meta) = matchedQr
            return@withContext synchronized(ioLock) {
                val (saved, updated) = upsertCardLocked(
                    card = StoredRailCard(
                        id = "",
                        type = RailCardType.REGIOJET_CREDIT,
                        label = "",
                        cardNumber = meta.cardNumber,
                        holderName = meta.holderName,
                        barcodeFormat = RailCardBarcodeFormat.QR_CODE,
                        importedAztecSize = qr.matrixSize,
                        importedAztecBitsBase64 = qr.matrixBitsBase64
                    ),
                    preserveExistingNonBlank = true
                )
                ImportedRailCardBatch(passCard = saved, passUpdated = updated)
            }
        }

        val pdfText = RailCardPdfMetadataParser.extractPlainTextFromPdfBytes(bytes)
        if (!RailCardPdfMetadataParser.isZsskCustomerCardPdfText(pdfText)) {
            return@withContext null
        }
        val pdfMeta = RailCardPdfMetadataParser.parseMetadataFromText(pdfText)
        val tempPdf = File.createTempFile("railcard_auto_", ".pdf", appContext.cacheDir)
        val aztec = try {
            tempPdf.writeBytes(bytes)
            extractAztecFromPdfFile(tempPdf, rawPdfBytes = bytes)
        } finally {
            runCatching { tempPdf.delete() }
        }
        val aztecMeta = aztec?.decodedHintText
            ?.let { RailCardPdfMetadataParser.parseMetadataFromText(it) }
            ?: RailCardImportMetadata()
        val meta = RailCardPdfMetadataParser.merge(pdfMeta, aztecMeta)
        if (meta.cardNumber.isBlank()) return@withContext null

        synchronized(ioLock) {
            val resolvedType = meta.suggestedType ?: RailCardType.ZSSK_FREE_100
            val (savedPass, passUpdated) = upsertCardLocked(
                card = StoredRailCard(
                    id = "",
                    type = resolvedType,
                    label = "",
                    cardNumber = meta.cardNumber,
                    holderName = meta.holderName,
                    validUntilDisplay = meta.validUntilDisplay,
                    barcodeFormat = if (aztec != null) {
                        RailCardBarcodeFormat.IMPORTED_AZTEC
                    } else {
                        resolvedType.defaultCodeFormat
                    },
                    importedAztecSize = aztec?.matrixSize ?: 0,
                    importedAztecBitsBase64 = aztec?.matrixBitsBase64.orEmpty(),
                    discountCategory = meta.suggestedDiscount
                ),
                preserveExistingNonBlank = true
            )
            var savedAccount: StoredRailCard? = null
            var accountUpdated = false
            if (meta.accountNumber.isNotBlank()) {
                val accountRes = upsertCardLocked(
                    card = StoredRailCard(
                        id = "",
                        type = RailCardType.ZSSK_ACCOUNT,
                        label = "",
                        cardNumber = meta.accountNumber,
                        holderName = meta.holderName,
                        barcodeFormat = RailCardBarcodeFormat.CODE_128
                    ),
                    preserveExistingNonBlank = true
                )
                savedAccount = accountRes.first
                accountUpdated = accountRes.second
            }
            ImportedRailCardBatch(
                passCard = savedPass,
                passUpdated = passUpdated,
                accountCard = savedAccount,
                accountUpdated = accountUpdated
            )
        }
    }

    suspend fun extractAztecFromUri(uri: Uri): ExtractedRailCardImport? = withContext(Dispatchers.IO) {
        if (!SecurityValidators.isSafeExternalImportUri(uri.scheme, uri.authority, appContext.packageName)) {
            return@withContext null
        }
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use {
                BoundedIo.readBytesLimited(it, MAX_CARD_IMPORT_BYTES)
            }
        }.getOrNull() ?: return@withContext null
        if (bytes.size < 16) return@withContext null

        val isPdf = bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        if (isPdf) {
            val pdfText = RailCardPdfMetadataParser.extractPlainTextFromPdfBytes(bytes)
            val pdfMeta = RailCardPdfMetadataParser.parseMetadataFromText(pdfText)
            val tempPdf = File.createTempFile("railcard_aztec_", ".pdf", appContext.cacheDir)
            val aztec = try {
                tempPdf.writeBytes(bytes)
                extractAztecFromPdfFile(tempPdf, rawPdfBytes = bytes)
            } finally {
                runCatching { tempPdf.delete() }
            } ?: return@withContext null
            val aztecMeta = RailCardPdfMetadataParser.parseMetadataFromText(aztec.decodedHintText)
            return@withContext ExtractedRailCardImport(
                aztec = aztec,
                metadata = RailCardPdfMetadataParser.merge(pdfMeta, aztecMeta)
            )
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
        return@withContext try {
            val aztec = ZsskTicketParser.extractAnyAztecFromBitmap(bitmap)
            if (aztec != null) {
                val aztecMeta = RailCardPdfMetadataParser.parseMetadataFromText(aztec.decodedHintText)
                ExtractedRailCardImport(aztec = aztec, metadata = aztecMeta)
            } else {
                val qrMatch = MultiCarrierTicketParser.extractQrCodesFromBitmap(bitmap, deepFallback = false)
                    .firstNotNullOfOrNull { qr ->
                        RailCardPdfMetadataParser.parseRegioJetAccountQr(qr.decodedText)?.let { qr to it }
                    }
                qrMatch?.let { (qr, meta) ->
                    ExtractedRailCardImport(
                        aztec = ExtractedRawAztec(
                            matrixSize = qr.matrixSize,
                            matrixBitsBase64 = qr.matrixBitsBase64,
                            decodedHintText = qr.decodedText
                        ),
                        metadata = meta
                    )
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun extractAztecFromPdfFile(file: File, rawPdfBytes: ByteArray): ExtractedRawAztec? {
        val modes = listOf(
            PdfRenderer.Page.RENDER_MODE_FOR_PRINT,
            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        )
        for (renderMode in modes) {
            val found = runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (renderer.pageCount <= 0) return@use null
                        val bmp = renderer.openPage(0).use { page ->
                            val scale = (2600f / page.width.coerceAtLeast(1)).coerceIn(2.0f, 6.0f)
                            val w = (page.width * scale).toInt().coerceAtMost(2600)
                            val h = (page.height * scale).toInt().coerceAtMost(3600)
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { canvasBmp ->
                                Canvas(canvasBmp).drawColor(Color.WHITE)
                                page.render(canvasBmp, null, null, renderMode)
                            }
                        }
                        try {
                            ZsskTicketParser.extractAnyAztecFromBitmap(bmp)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }.getOrNull()
            if (found != null) return found
        }

        val embeddedJpegs = TicketImportFallbackHelper.extractEmbeddedJpegsFromPdf(rawPdfBytes)
        for (jpeg in embeddedJpegs) {
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
            val found = try {
                ZsskTicketParser.extractAnyAztecFromBitmap(bmp)
            } finally {
                bmp.recycle()
            }
            if (found != null) return found
        }
        return null
    }

    suspend fun deleteCard(cardId: String) = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val updated = readCardsLocked().filterNot { it.id == cardId }
            writeCardsLocked(updated)
        }
    }

    suspend fun exportRawJsonArray(): JSONArray = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val arr = JSONArray()
            readCardsLocked().forEach { arr.put(it.toJson()) }
            arr
        }
    }

    suspend fun importFromBackupArray(cardsArr: JSONArray?): Int = withContext(Dispatchers.IO) {
        if (cardsArr == null || cardsArr.length() == 0) return@withContext 0
        synchronized(ioLock) {
            val current = readCardsLocked().toMutableList()
            val existingIds = current.map { it.id }.toHashSet()
            val existingKeys = current.map { it.type to it.cardNumber }.toHashSet()
            var added = 0
            for (i in 0 until cardsArr.length()) {
                val card = StoredRailCard.fromJson(cardsArr.optJSONObject(i)) ?: continue
                if (card.id !in existingIds && (card.type to card.cardNumber) !in existingKeys) {
                    current.add(card)
                    existingIds.add(card.id)
                    existingKeys.add(card.type to card.cardNumber)
                    added++
                }
            }
            if (added > 0) {
                writeCardsLocked(current)
            }
            added
        }
    }

    private fun readCardsLocked(): List<StoredRailCard> {
        val f = cardsFile
        if (!f.exists()) return emptyList()
        return runCatching {
            val (plain, needsMigration) = LocalVaultCipher.decryptTextOrLegacy(f.readText())
            if (needsMigration && plain.isNotBlank()) {
                runCatching { f.writeText(LocalVaultCipher.encryptText(plain)) }
            }
            val arr = JSONArray(plain)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    StoredRailCard.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeCardsLocked(cards: List<StoredRailCard>) {
        val arr = JSONArray()
        cards.forEach { arr.put(it.toJson()) }
        val plain = arr.toString()
        val encrypted = runCatching { LocalVaultCipher.encryptText(plain) }.getOrElse { plain }
        cardsFile.writeText(encrypted)
    }

    companion object {
        private val ioLock = Any()
        private const val MAX_CARD_IMPORT_BYTES = 15 * 1024 * 1024
    }
}
