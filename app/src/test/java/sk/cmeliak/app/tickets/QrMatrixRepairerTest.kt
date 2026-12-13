package sk.cmeliak.app.tickets

import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.EnumMap

class QrMatrixRepairerTest {

    private fun encode(payload: String, ec: ErrorCorrectionLevel = ErrorCorrectionLevel.M): BitMatrix {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
            put(EncodeHintType.ERROR_CORRECTION, ec)
        }
        val bm = Encoder.encode(payload, ec, hints).matrix
        val out = BitMatrix(bm.width)
        for (y in 0 until bm.height) for (x in 0 until bm.width) if (bm.get(x, y).toInt() == 1) out.set(x, y)
        return out
    }

    private fun toArray(m: BitMatrix): BooleanArray {
        val w = m.width
        return BooleanArray(w * w) { i -> m.get(i % w, i / w) }
    }

    private fun fromArray(size: Int, bits: BooleanArray): BitMatrix {
        val m = BitMatrix(size)
        for (y in 0 until size) for (x in 0 until size) if (bits[y * size + x]) m.set(x, y)
        return m
    }

    private fun hints() = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.TRY_HARDER, java.lang.Boolean.TRUE)
    }

    private fun corrupt(m: BitMatrix): BitMatrix {
        val c = m.clone()
        val s = c.width
        // Damage the top-left finder pattern.
        c.flip(1, 1); c.flip(2, 5); c.flip(5, 2)
        // Flip a few data modules in the lower-right area.
        c.flip(s - 3, s - 3); c.flip(s - 4, s - 6); c.flip(s - 6, s - 4); c.flip(s - 2, s - 9)
        return c
    }

    @Test
    fun repairsCorruptedRegioJetTextQr() {
        val text = "2;RJ_SEAT;1000000002"
        val clean = encode(text)
        val bad = corrupt(clean)
        val badDecoded = Decoder().decode(bad.clone(), hints())
        assertEquals(text, badDecoded.text)
        assertFalse(QrMatrixRepairer.hasValidFinderPatterns(bad))

        val fixed = QrMatrixRepairer.repairStoredBitsIfNeeded(bad.width, toArray(bad))
        assertNotNull(fixed)
        val rebuilt = fromArray(fixed!!.first, fixed.second)
        assertTrue(QrMatrixRepairer.hasValidFinderPatterns(rebuilt))
        val verify = Decoder().decode(rebuilt.clone(), hints())
        assertEquals(0, verify.errorsCorrected ?: 0)
        assertEquals(text, verify.text)
    }

    @Test
    fun repairsCorruptedBinaryCdQrBitExact() {
        val payload = ByteArray(180) { i ->
            when (i) {
                0 -> '#'.code.toByte()
                1 -> 'A'.code.toByte()
                2 -> '4'.code.toByte()
                3 -> 0x00
                else -> ((i * 37 + 0x80) and 0xFF).toByte()
            }
        }
        val clean = encode(String(payload, StandardCharsets.ISO_8859_1))
        val bad = corrupt(clean)
        val badDecoded = Decoder().decode(bad.clone(), hints())
        assertArrayEquals(payload, badDecoded.byteSegments!!.first())
        assertFalse(QrMatrixRepairer.hasValidFinderPatterns(bad))

        val fixed = QrMatrixRepairer.repairStoredBitsIfNeeded(bad.width, toArray(bad))
        assertNotNull(fixed)
        val rebuilt = fromArray(fixed!!.first, fixed.second)
        assertTrue(QrMatrixRepairer.hasValidFinderPatterns(rebuilt))
        val verify = Decoder().decode(rebuilt.clone(), hints())
        assertEquals(0, verify.errorsCorrected ?: 0)
        assertArrayEquals(payload, verify.byteSegments!!.first())
    }

    @Test
    fun recoversMatrixStoredAfterInPlaceUnmask() {
        val text = "2;RJ_SEAT;1000000002"
        val clean = encode(text)
        // Reproduce the old bug: Decoder.decode unmasks the matrix in place.
        val stored = clean.clone()
        Decoder().decode(stored, hints())
        assertFalse(QrMatrixRepairer.hasValidFinderPatterns(stored))

        val fixed = QrMatrixRepairer.repairStoredBitsIfNeeded(stored.width, toArray(stored))
        assertNotNull(fixed)
        val rebuilt = fromArray(fixed!!.first, fixed.second)
        assertTrue(QrMatrixRepairer.hasValidFinderPatterns(rebuilt))
        val verify = Decoder().decode(rebuilt.clone(), hints())
        assertEquals(0, verify.errorsCorrected ?: 0)
        assertEquals(text, verify.text)
    }

    @Test
    fun leavesCleanQrUntouched() {
        val clean = encode("2;RJ_SRO;1234567890")
        assertTrue(QrMatrixRepairer.hasValidFinderPatterns(clean))
        assertNull(QrMatrixRepairer.repairStoredBitsIfNeeded(clean.width, toArray(clean)))
    }
}
