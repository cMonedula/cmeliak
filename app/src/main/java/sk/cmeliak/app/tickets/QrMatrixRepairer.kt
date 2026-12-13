package sk.cmeliak.app.tickets

import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.DecoderResult
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import sk.cmeliak.app.security.SecurityValidators
import java.nio.charset.StandardCharsets
import java.util.EnumMap

/**
 * Rebuilds pristine ISO 18004 QR matrices from decoded payloads.
 *
 * ZXing's Detector samples a scaled, anti-aliased bitmap and the sampled grid often has
 * broken finder patterns and flipped data modules. Reed-Solomon still lets the Decoder read
 * it, so the payload is fine, but storing the sampled grid produces an unscannable code.
 * Re-encoding the decoded payload yields a clean matrix that decodes with zero corrections.
 */
object QrMatrixRepairer {

    data class Result(val matrix: BitMatrix, val wasRebuilt: Boolean)

    fun hasValidFinderPatterns(m: BitMatrix): Boolean {
        val size = m.width
        if (size != m.height || size < 21) return false
        val corners = listOf(0 to 0, (size - 7) to 0, 0 to (size - 7))
        for ((ox, oy) in corners) {
            for (dy in 0 until 7) {
                for (dx in 0 until 7) {
                    val ring = maxOf(maxOf(3 - dx, dx - 3), maxOf(3 - dy, dy - 3))
                    val expected = ring != 2
                    if (m.get(ox + dx, oy + dy) != expected) return false
                }
            }
            // Separator: the 1-module light border on the inner sides of the finder.
            val sepX = if (ox == 0) 7 else ox - 1
            val sepY = if (oy == 0) 7 else oy - 1
            for (i in 0 until 8) {
                val yy = if (oy == 0) i else oy - 1 + i
                if (yy in 0 until size && m.get(sepX, yy)) return false
                val xx = if (ox == 0) i else ox - 1 + i
                if (xx in 0 until size && m.get(xx, sepY)) return false
            }
        }
        return true
    }

    fun rebuildClean(decoded: DecoderResult): BitMatrix? {
        val ec = runCatching { ErrorCorrectionLevel.valueOf(decoded.ecLevel.orEmpty()) }
            .getOrDefault(ErrorCorrectionLevel.M)
        val segments = decoded.byteSegments
        val originalBytes: ByteArray?
        val payload: String = when {
            segments == null || segments.isEmpty() -> {
                originalBytes = null
                decoded.text ?: return null
            }
            segments.size == 1 -> {
                originalBytes = segments[0]
                String(segments[0], StandardCharsets.ISO_8859_1)
            }
            else -> return null
        }
        if (payload.isEmpty()) return null

        val rebuilt = encodeOrNull(payload, ec) ?: return null
        if (!SecurityValidators.isValidQrMatrixSize(rebuilt.width)) return null

        // Decoder.decode unmasks the matrix in place, so always verify on a copy.
        val verify = runCatching { Decoder().decode(rebuilt.clone(), decodeHints()) }.getOrNull() ?: return null
        if ((verify.errorsCorrected ?: 0) != 0) return null
        if (verify.text != decoded.text) return null
        if (originalBytes != null) {
            val vb = verify.byteSegments?.firstOrNull() ?: return null
            if (!vb.contentEquals(originalBytes)) return null
        }
        return rebuilt
    }

    fun cleanFromSampled(bits: BitMatrix, decoded: DecoderResult): Result {
        if (hasValidFinderPatterns(bits) && (decoded.errorsCorrected ?: 0) == 0) {
            return Result(bits, false)
        }
        return rebuildClean(decoded)?.let { Result(it, true) } ?: Result(bits, false)
    }

    fun repairStoredBitsIfNeeded(size: Int, raw: BooleanArray): Pair<Int, BooleanArray>? {
        if (!SecurityValidators.isValidQrMatrixSize(size) || raw.size != size * size) return null
        val matrix = BitMatrix(size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (raw[y * size + x]) matrix.set(x, y)
            }
        }
        val decoded = runCatching { Decoder().decode(matrix.clone(), decodeHints()) }.getOrNull()
        if (decoded != null && hasValidFinderPatterns(matrix) && (decoded.errorsCorrected ?: 0) == 0) return null
        val rebuilt = decoded?.let { rebuildClean(it) }
            ?: recoverUnmaskedMatrix(matrix)
            ?: return null
        val w = rebuilt.width
        val out = BooleanArray(w * w)
        for (y in 0 until w) {
            for (x in 0 until w) {
                out[y * w + x] = rebuilt.get(x, y)
            }
        }
        return w to out
    }

    /**
     * Older builds stored the matrix after ZXing's Decoder had unmasked it in place, which
     * XORs a mask pattern over the whole grid, finder patterns included. Re-applying the same
     * mask restores the sampled grid; we try all 8 ISO 18004 masks and keep the one whose
     * finder patterns come back intact and whose payload decodes.
     */
    private fun recoverUnmaskedMatrix(stored: BitMatrix): BitMatrix? {
        val size = stored.width
        for (mask in 0 until 8) {
            val candidate = stored.clone()
            for (i in 0 until size) {
                for (j in 0 until size) {
                    if (isMasked(mask, i, j)) candidate.flip(j, i)
                }
            }
            if (!hasValidFinderPatterns(candidate)) continue
            val decoded = runCatching { Decoder().decode(candidate.clone(), decodeHints()) }.getOrNull() ?: continue
            rebuildClean(decoded)?.let { return it }
        }
        return null
    }

    internal fun isMasked(mask: Int, i: Int, j: Int): Boolean = when (mask) {
        0 -> ((i + j) and 1) == 0
        1 -> (i and 1) == 0
        2 -> j % 3 == 0
        3 -> (i + j) % 3 == 0
        4 -> (((i / 2) + (j / 3)) and 1) == 0
        5 -> (i * j) % 6 == 0
        6 -> (i * j) % 6 < 3
        else -> ((i + j + ((i * j) % 3)) and 1) == 0
    }

    private fun encodeOrNull(payload: String, ec: ErrorCorrectionLevel): BitMatrix? {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
            put(EncodeHintType.ERROR_CORRECTION, ec)
        }
        val qr = runCatching { Encoder.encode(payload, ec, hints) }.getOrNull() ?: return null
        val bm = qr.matrix ?: return null
        val w = bm.width
        if (w != bm.height) return null
        val out = BitMatrix(w)
        for (y in 0 until w) {
            for (x in 0 until w) {
                if (bm.get(x, y).toInt() == 1) out.set(x, y)
            }
        }
        return out
    }

    private fun decodeHints(): Map<DecodeHintType, Any> =
        EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.TRY_HARDER, java.lang.Boolean.TRUE)
        }
}
