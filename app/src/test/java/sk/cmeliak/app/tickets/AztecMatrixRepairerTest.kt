package sk.cmeliak.app.tickets

import com.google.zxing.aztec.AztecDetectorResult
import com.google.zxing.aztec.decoder.Decoder
import com.google.zxing.aztec.detector.Detector
import com.google.zxing.aztec.encoder.Encoder
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class AztecMatrixRepairerTest {

    @Test
    fun repairsFull87x87ZsskSizedMatrixWithEdgeAndReferenceGridCorruption() {
        val rawXml = "<UIC><T>1133129094051645</T><From>Zvolen</From><To>Zvolen mesto</To>" +
            "<Train>R 837</Train><Date>2026-11-29T15:06:00</Date>" +
            "<Signature>" + "A".repeat(420) + "</Signature></UIC>"
        val deflated = ByteArrayOutputStream().use { baos ->
            val deflater = Deflater()
            deflater.setInput(rawXml.toByteArray(Charsets.UTF_8))
            deflater.finish()
            val buf = ByteArray(256)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                baos.write(buf, 0, n)
            }
            deflater.end()
            baos.toByteArray()
        }
        val payload = ("#UT010030SK" + "X".repeat(120)).toByteArray(Charsets.ISO_8859_1) + deflated
        val code = Encoder.encode(payload, 23, 17)
        assertEquals(false, code.isCompact)
        assertEquals(17, code.layers)

        val clean = code.matrix
        val size = clean.width
        assertEquals(87, size)

        // Clone and corrupt right-edge + bottom-edge data modules plus reference grid / mode ring modules
        val corrupted = BitMatrix(size, size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (clean.get(x, y)) corrupted.set(x, y)
            }
        }
        var injectedFlips = 0
        for (y in 8 until size - 8 step 2) {
            for (x in (size - 4) until size) {
                corrupted.flip(x, y)
                injectedFlips++
            }
        }
        // Also flip a reference grid pixel and mode-ring pixels (RS-protected)
        corrupted.flip(size / 2 + 16, 10)
        corrupted.flip(size / 2 + 1, size / 2 - 7)
        assertTrue(injectedFlips > 40)

        val padded = upscaleWithMargin(corrupted, scale = 4, marginModules = 4)
        val det = Detector(padded).detect(false)
        val res = AztecMatrixRepairer.decodeAndRepair(det)
        assertNotNull("Expected damaged Aztec code to still decode and repair", res)
        assertTrue("Expected repair flag to trigger", res!!.wasRepaired)
        assertEquals("Expected exact 0 bit diffs vs clean matrix", 0, countDiffs(clean, res.cleanBits))

        val verifyDecode = Decoder().decode(
            AztecDetectorResult(res.cleanBits, det.points, det.isCompact, det.nbDatablocks, det.nbLayers)
        )
        assertEquals(0, verifyDecode.errorsCorrected ?: -1)

        // Also test stored 1:1 BooleanArray self-healing path
        val corruptedArr = toBooleanArray(corrupted)
        val repairedArr = AztecMatrixRepairer.repairStoredBitsIfNeeded(size, corruptedArr)
        assertNotNull("Expected stored corrupted bits to be auto-repaired", repairedArr)
        assertArrayEquals(toBooleanArray(clean), repairedArr)

        // Already-clean stored matrix should return null (no-op)
        assertNull(AztecMatrixRepairer.repairStoredBitsIfNeeded(size, toBooleanArray(clean)))
    }

    @Test
    fun repairsCompactAztecMatrixWithEdgeCorruption() {
        val payload = "CMELIAK-COMPACT-TEST-1234567890".toByteArray(Charsets.ISO_8859_1)
        val code = Encoder.encode(payload, 33, -3)
        assertTrue(code.isCompact)
        val clean = code.matrix
        val size = clean.width

        val corrupted = BitMatrix(size, size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (clean.get(x, y)) corrupted.set(x, y)
            }
        }
        for (x in 1 until size - 1 step 3) {
            corrupted.flip(x, size - 1)
        }
        corrupted.flip(size / 2 + 1, size / 2 - 5)

        val padded = upscaleWithMargin(corrupted, scale = 4, marginModules = 4)
        val det = Detector(padded).detect(false)
        val res = AztecMatrixRepairer.decodeAndRepair(det)
        assertNotNull(res)
        assertTrue(res!!.wasRepaired)
        assertEquals(0, countDiffs(clean, res.cleanBits))

        val repairedArr = AztecMatrixRepairer.repairStoredBitsIfNeeded(size, toBooleanArray(corrupted))
        assertNotNull(repairedArr)
        assertArrayEquals(toBooleanArray(clean), repairedArr)
    }

    @Test
    fun packBooleanArrayMatchesPackBitMatrix() {
        val code = Encoder.encode("ROUNDTRIP-PACK-CHECK".toByteArray(), 23, Encoder.DEFAULT_AZTEC_LAYERS)
        val matrix = code.matrix
        val packedFromMatrix = ZsskTicketParser.packBitMatrix(matrix)
        val packedFromArray = ZsskTicketParser.packBooleanArray(matrix.width, toBooleanArray(matrix))
        assertArrayEquals(packedFromMatrix, packedFromArray)
        assertArrayEquals(
            toBooleanArray(matrix),
            ZsskTicketParser.unpackBitMatrix(matrix.width, packedFromArray)
        )
    }

    private fun upscaleWithMargin(src: BitMatrix, scale: Int, marginModules: Int): BitMatrix {
        val size = src.width
        val padded = BitMatrix((size + marginModules * 2) * scale, (size + marginModules * 2) * scale)
        val offset = marginModules * scale
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (src.get(x, y)) {
                    padded.setRegion(offset + x * scale, offset + y * scale, scale, scale)
                }
            }
        }
        return padded
    }

    private fun toBooleanArray(matrix: BitMatrix): BooleanArray {
        val size = matrix.width
        val out = BooleanArray(size * size)
        var i = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                out[i++] = matrix.get(x, y)
            }
        }
        return out
    }

    private fun countDiffs(a: BitMatrix, b: BitMatrix): Int {
        var diffs = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                if (a.get(x, y) != b.get(x, y)) diffs++
            }
        }
        return diffs
    }
}
