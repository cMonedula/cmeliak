package sk.cmeliak.app.tickets

import com.google.zxing.aztec.AztecDetectorResult
import com.google.zxing.aztec.decoder.Decoder
import com.google.zxing.aztec.detector.Detector
import com.google.zxing.common.BitArray
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.DecoderResult
import com.google.zxing.common.reedsolomon.GenericGF
import com.google.zxing.common.reedsolomon.ReedSolomonDecoder
import com.google.zxing.common.reedsolomon.ReedSolomonEncoder

data class DecodedCleanAztec(
    val decoderResult: DecoderResult,
    val cleanBits: BitMatrix,
    val wasRepaired: Boolean
)

/**
 * Reconstructs a 100% error-free Aztec BitMatrix directly from ZXing's AztecDetectorResult
 * using Reed-Solomon codeword repair + deterministic finder / mode / reference-grid synthesis.
 *
 * Why this matters:
 * Android's PdfRenderer, WhatsApp/email image compression, and camera screenshots introduce slight
 * perspective or scaling blur, causing ZXing's Detector to sample dozens of bit errors near the
 * outer rim (still within RS tolerance for phone decoding, but leaving the displayed Aztec code
 * visibly "chewed up" and brittle on handheld conductor scanners). Repairing the matrix via RS
 * restores EVERY module (data + parity + grid) back to 0 errors.
 */
object AztecMatrixRepairer {

    fun decodeAndRepair(det: AztecDetectorResult, decoder: Decoder = Decoder()): DecodedCleanAztec? {
        val originalDecode = runCatching { decoder.decode(det) }.getOrNull() ?: return null
        val correctedCount = originalDecode.errorsCorrected ?: 0
        if (correctedCount == 0 && !det.bits.isEmptyCenterBroken(det.isCompact)) {
            return DecodedCleanAztec(originalDecode, det.bits, wasRepaired = false)
        }

        val repairedBits = runCatching { repairBitMatrix(det) }.getOrNull()
        if (repairedBits != null) {
            val verifyDet = AztecDetectorResult(
                repairedBits,
                det.points,
                det.isCompact,
                det.nbDatablocks,
                det.nbLayers
            )
            val verifyDecode = runCatching { decoder.decode(verifyDet) }.getOrNull()
            if (verifyDecode != null &&
                (verifyDecode.errorsCorrected ?: -1) == 0 &&
                verifyDecode.text == originalDecode.text
            ) {
                return DecodedCleanAztec(originalDecode, repairedBits, wasRepaired = true)
            }
        }
        return DecodedCleanAztec(originalDecode, det.bits, wasRepaired = false)
    }

    /**
     * Repairs a 1:1 stored BitMatrix (already unpacked as BooleanArray[size * size]) if it contains
     * sampled bit errors from an earlier import. Returns packed Base64 or null if already clean/unrepairable.
     */
    fun repairStoredBitsIfNeeded(size: Int, bits: BooleanArray): BooleanArray? {
        if (size < 15 || bits.size < size * size) return null
        // Scale 1:1 BitMatrix 4x into a crisp pixel BitMatrix with a 4-module quiet zone so ZXing Detector's finder stays away from matrix borders
        val scale = 4
        val marginModules = 4
        val paddedPx = (size + marginModules * 2) * scale
        val offsetPx = marginModules * scale
        val upscaled = BitMatrix(paddedPx, paddedPx)
        for (y in 0 until size) {
            val rowOff = y * size
            for (x in 0 until size) {
                if (bits[rowOff + x]) {
                    upscaled.setRegion(offsetPx + x * scale, offsetPx + y * scale, scale, scale)
                }
            }
        }
        val det = runCatching { Detector(upscaled).detect(false) }.getOrNull() ?: return null
        val decoder = Decoder()
        val orig = runCatching { decoder.decode(det) }.getOrNull() ?: return null
        val errors = orig.errorsCorrected ?: 0
        val centerBroken = det.bits.isEmptyCenterBroken(det.isCompact)
        if (errors == 0 && !centerBroken) return null

        val repaired = runCatching { repairBitMatrix(det) }.getOrNull() ?: return null
        if (repaired.width != size) return null
        val verify = runCatching {
            decoder.decode(AztecDetectorResult(repaired, det.points, det.isCompact, det.nbDatablocks, det.nbLayers))
        }.getOrNull() ?: return null
        if ((verify.errorsCorrected ?: -1) != 0 || verify.text != orig.text) return null

        val out = BooleanArray(size * size)
        var idx = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                out[idx++] = repaired.get(x, y)
            }
        }
        return out
    }

    fun repairBitMatrix(det: AztecDetectorResult): BitMatrix? {
        val compact = det.isCompact
        val nbLayers = det.nbLayers
        val nbDatablocks = det.nbDatablocks
        val src = det.bits
        if (nbLayers <= 0 || nbDatablocks <= 0) return null

        val baseMatrixSize = (if (compact) 11 else 14) + nbLayers * 4
        val alignmentMap = IntArray(baseMatrixSize)
        val matrixSize: Int
        if (compact) {
            matrixSize = baseMatrixSize
            for (i in alignmentMap.indices) alignmentMap[i] = i
        } else {
            matrixSize = baseMatrixSize + 1 + 2 * ((baseMatrixSize / 2 - 1) / 15)
            val origCenter = baseMatrixSize / 2
            val center = matrixSize / 2
            for (i in 0 until origCenter) {
                val newOffset = i + i / 15
                alignmentMap[origCenter - i - 1] = center - newOffset - 1
                alignmentMap[origCenter + i] = center + newOffset + 1
            }
        }
        if (src.width != matrixSize || src.height != matrixSize) return null

        // 1. Extract spiral raw bits identically to ZXing Decoder.extractBits
        val totalBits = totalBitsInLayer(nbLayers, compact)
        val rawBits = BooleanArray(totalBits)
        var rowOffset = 0
        for (i in 0 until nbLayers) {
            val rowSize = (nbLayers - i) * 4 + (if (compact) 9 else 12)
            val low = i * 2
            val high = baseMatrixSize - 1 - low
            for (j in 0 until rowSize) {
                val colOff = j * 2
                for (k in 0 until 2) {
                    rawBits[rowOffset + colOff + k] = src.get(alignmentMap[low + k], alignmentMap[low + j])
                    rawBits[rowOffset + 2 * rowSize + colOff + k] = src.get(alignmentMap[low + j], alignmentMap[high - k])
                    rawBits[rowOffset + 4 * rowSize + colOff + k] = src.get(alignmentMap[high - k], alignmentMap[high - j])
                    rawBits[rowOffset + 6 * rowSize + colOff + k] = src.get(alignmentMap[high - j], alignmentMap[low + k])
                }
            }
            rowOffset += rowSize * 8
        }

        // 2. Run Reed-Solomon error correction over ALL codewords (data + parity) in-place
        val (wordSize, gf) = when {
            nbLayers <= 2 -> 6 to GenericGF.AZTEC_DATA_6
            nbLayers <= 8 -> 8 to GenericGF.AZTEC_DATA_8
            nbLayers <= 22 -> 10 to GenericGF.AZTEC_DATA_10
            else -> 12 to GenericGF.AZTEC_DATA_12
        }
        val numWords = rawBits.size / wordSize
        if (numWords < nbDatablocks) return null
        val offset = rawBits.size % wordSize
        val rsWords = IntArray(numWords)
        var pos = offset
        for (i in 0 until numWords) {
            var v = 0
            for (b in 0 until wordSize) {
                v = (v shl 1) or (if (rawBits[pos + b]) 1 else 0)
            }
            rsWords[i] = v
            pos += wordSize
        }

        ReedSolomonDecoder(gf).decodeWithECCount(rsWords, numWords - nbDatablocks)

        val cleanBits = BooleanArray(totalBits)
        pos = offset
        for (i in 0 until numWords) {
            val v = rsWords[i]
            for (b in 0 until wordSize) {
                cleanBits[pos + b] = ((v ushr (wordSize - 1 - b)) and 1) != 0
            }
            pos += wordSize
        }

        // 3. Reconstruct clean BitMatrix with corrected spiral bits
        val out = BitMatrix(matrixSize, matrixSize)
        rowOffset = 0
        for (i in 0 until nbLayers) {
            val rowSize = (nbLayers - i) * 4 + (if (compact) 9 else 12)
            val low = i * 2
            val high = baseMatrixSize - 1 - low
            for (j in 0 until rowSize) {
                val colOff = j * 2
                for (k in 0 until 2) {
                    if (cleanBits[rowOffset + colOff + k]) out.set(alignmentMap[low + k], alignmentMap[low + j])
                    if (cleanBits[rowOffset + 2 * rowSize + colOff + k]) out.set(alignmentMap[low + j], alignmentMap[high - k])
                    if (cleanBits[rowOffset + 4 * rowSize + colOff + k]) out.set(alignmentMap[high - k], alignmentMap[high - j])
                    if (cleanBits[rowOffset + 6 * rowSize + colOff + k]) out.set(alignmentMap[high - j], alignmentMap[low + k])
                }
            }
            rowOffset += rowSize * 8
        }

        // 4. Draw exact Mode Message
        val modeMsg = generateModeMessage(compact, nbLayers, nbDatablocks)
        val center = matrixSize / 2
        if (compact) {
            for (i in 0 until 7) {
                val o = center - 3 + i
                if (modeMsg.get(i)) out.set(o, center - 5)
                if (modeMsg.get(i + 7)) out.set(center + 5, o)
                if (modeMsg.get(20 - i)) out.set(o, center + 5)
                if (modeMsg.get(27 - i)) out.set(center - 5, o)
            }
        } else {
            for (i in 0 until 10) {
                val o = center - 5 + i + i / 5
                if (modeMsg.get(i)) out.set(o, center - 7)
                if (modeMsg.get(i + 10)) out.set(center + 7, o)
                if (modeMsg.get(29 - i)) out.set(o, center + 7)
                if (modeMsg.get(39 - i)) out.set(center - 7, o)
            }
        }

        // 5. Draw exact Bull's Eye + orientation markers + reference grid
        val rings = if (compact) 5 else 7
        var r = 0
        while (r < rings) {
            for (j in (center - r)..(center + r)) {
                out.set(j, center - r)
                out.set(j, center + r)
                out.set(center - r, j)
                out.set(center + r, j)
            }
            r += 2
        }
        out.set(center - rings, center - rings)
        out.set(center - rings + 1, center - rings)
        out.set(center - rings, center - rings + 1)
        out.set(center + rings, center - rings)
        out.set(center + rings, center - rings + 1)
        out.set(center + rings, center + rings - 1)

        if (!compact) {
            var i = 0
            var j = 0
            while (i < baseMatrixSize / 2 - 1) {
                var k = (matrixSize / 2) and 1
                while (k < matrixSize) {
                    out.set(center - j, k)
                    out.set(center + j, k)
                    out.set(k, center - j)
                    out.set(k, center + j)
                    k += 2
                }
                i += 15
                j += 16
            }
        }

        return out
    }

    private fun totalBitsInLayer(layers: Int, compact: Boolean): Int =
        ((if (compact) 88 else 112) + 16 * layers) * layers

    private fun generateModeMessage(compact: Boolean, layers: Int, messageSizeInWords: Int): BitArray {
        val modeMessage = BitArray()
        return if (compact) {
            modeMessage.appendBits(layers - 1, 2)
            modeMessage.appendBits(messageSizeInWords - 1, 6)
            generateModeCheckWords(modeMessage, 28, 4)
        } else {
            modeMessage.appendBits(layers - 1, 5)
            modeMessage.appendBits(messageSizeInWords - 1, 11)
            generateModeCheckWords(modeMessage, 40, 4)
        }
    }

    private fun generateModeCheckWords(bitArray: BitArray, totalBits: Int, wordSize: Int): BitArray {
        val messageSizeInWords = bitArray.size / wordSize
        val totalWords = totalBits / wordSize
        val messageWords = IntArray(totalWords)
        for (i in 0 until messageSizeInWords) {
            var value = 0
            for (j in 0 until wordSize) {
                if (bitArray.get(i * wordSize + j)) {
                    value = value or (1 shl (wordSize - j - 1))
                }
            }
            messageWords[i] = value
        }
        ReedSolomonEncoder(GenericGF.AZTEC_PARAM).encode(messageWords, totalWords - messageSizeInWords)
        val startPad = totalBits % wordSize
        val out = BitArray()
        out.appendBits(0, startPad)
        for (mw in messageWords) {
            out.appendBits(mw, wordSize)
        }
        return out
    }

    private fun BitMatrix.isEmptyCenterBroken(compact: Boolean): Boolean {
        val c = width / 2
        if (c < 7 || c >= width - 7) return true
        // Quick sanity check on center pixel & one reference line pixel
        return !get(c, c) || (!compact && !get(c, 0) && !get(c, 1))
    }
}
