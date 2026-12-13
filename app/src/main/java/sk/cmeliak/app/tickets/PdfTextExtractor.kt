package sk.cmeliak.app.tickets

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class ExtractedPdfBitmap(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray
)

/**
 * Zero-dependency bounded PDF text extractor supporting uncompressed streams,
 * FlateDecode content streams, `/ToUnicode` CID CMaps (both `beginbfchar` and
 * `beginbfrange`), per-font resource selection, and standard V4/R4 empty-password
 * AES-128 decryption used by České dráhy eTiket PDFs.
 */
object PdfTextExtractor {

    private const val MAX_STREAM_INFLATED_BYTES = 512 * 1024
    private const val MAX_TOTAL_TEXT_BYTES = 2 * 1024 * 1024
    private const val MAX_BFRANGE_SPAN = 2048

    private val PDF_PASSWORD_PADDING = byteArrayOf(
        0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41,
        0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
        0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(),
        0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A
    )

    private val ENCRYPT_OBJ_REGEX = Regex("""/Encrypt\s+(\d+)\s+\d+\s+R""")
    private val P_VALUE_REGEX = Regex("""/P\s+(-?\d+)""")
    private val ID0_HEX_REGEX = Regex("""/ID\s*\[\s*<([0-9A-Fa-f]+)>""")
    private val OBJ_HEADER_REGEX = Regex("""(?<![0-9A-Za-z])(\d+)\s+(\d+)\s+obj\b""")
    private val FONT_RES_REGEX = Regex("""/(F\d+|TT\d+|C\d+[A-Za-z0-9_]*)\s+(\d+)\s+\d+\s+R""")
    private val TO_UNICODE_REGEX = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""")
    private val BFCHAR_BLOCK_REGEX = Regex("""beginbfchar(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL)
    private val BFRANGE_BLOCK_REGEX = Regex("""beginbfrange(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL)
    private val HEX_PAIR_REGEX = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val HEX_TRIPLE_REGEX = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val HEX_ONLY_REGEX = Regex("""[0-9A-Fa-f]+""")
    private val WIDTH_REGEX = Regex("""/Width\s+(\d+)\b""")
    private val HEIGHT_REGEX = Regex("""/Height\s+(\d+)\b""")
    private val BPC_REGEX = Regex("""/BitsPerComponent\s+(\d+)\b""")
    private val PREDICTOR_REGEX = Regex("""/Predictor\s+(\d+)\b""")

    fun extractSquareFlateBarcodeImages(pdfBytes: ByteArray): List<ExtractedPdfBitmap> {
        if (pdfBytes.size < 16) return emptyList()
        val latin = String(pdfBytes, StandardCharsets.ISO_8859_1)
        val fileKey = deriveV4EmptyPasswordKey(pdfBytes, latin)
        val out = ArrayList<ExtractedPdfBitmap>(4)

        for (om in OBJ_HEADER_REGEX.findAll(latin)) {
            if (out.size >= 4) break
            val objNum = om.groupValues[1].toIntOrNull() ?: continue
            val genNum = om.groupValues[2].toIntOrNull() ?: continue
            val bodyStart = om.range.last + 1
            val endObj = latin.indexOf("endobj", bodyStart).takeIf { it >= 0 } ?: continue
            val stRel = findStreamKeyword(latin, bodyStart, endObj) ?: continue
            val dict = latin.substring(bodyStart, stRel)

            if (!dict.contains("/Image")) continue
            if (!dict.contains("/FlateDecode") || dict.contains("/DCTDecode")) continue
            if (Regex("""/ImageMask\s+true\b""").containsMatchIn(dict)) continue

            val w = WIDTH_REGEX.find(dict)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
            val h = HEIGHT_REGEX.find(dict)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
            if (w != h || w !in 80..1024) continue

            val bpc = BPC_REGEX.find(dict)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 8
            if (bpc != 8) continue
            val predictor = PREDICTOR_REGEX.find(dict)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
            if (predictor != 1) continue

            val channels = when {
                dict.contains("/DeviceRGB") -> 3
                dict.contains("/DeviceGray") -> 1
                else -> continue
            }

            var dataStart = stRel + 6
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) {
                dataStart++
            } else {
                continue
            }
            val endStream = latin.indexOf("endstream", dataStart)
            if (endStream < 0 || endStream > endObj) continue

            var dataEnd = endStream
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\r'.code.toByte()) dataEnd--
            if (dataEnd <= dataStart) continue
            if (dataEnd - dataStart > MAX_STREAM_INFLATED_BYTES * 2) continue

            var streamData = pdfBytes.copyOfRange(dataStart, dataEnd)
            if (fileKey != null) {
                streamData = decryptAesV2OrNull(fileKey, objNum, genNum, streamData) ?: continue
            }
            val expectedBytes = w * h * channels
            val pixelsRaw = inflateBounded(streamData, expectedBytes + 64) ?: continue
            if (pixelsRaw.size < expectedBytes) continue

            val argb = IntArray(w * h)
            if (channels == 3) {
                var p = 0
                for (i in argb.indices) {
                    val r = pixelsRaw[p].toInt() and 0xFF
                    val g = pixelsRaw[p + 1].toInt() and 0xFF
                    val b = pixelsRaw[p + 2].toInt() and 0xFF
                    argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    p += 3
                }
            } else {
                for (i in argb.indices) {
                    val v = pixelsRaw[i].toInt() and 0xFF
                    argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            out.add(ExtractedPdfBitmap(width = w, height = h, argbPixels = argb))
        }
        return out
    }

    fun extractText(pdfBytes: ByteArray): String {
        if (pdfBytes.size < 16) return ""
        val latin = String(pdfBytes, StandardCharsets.ISO_8859_1)
        val fileKey = deriveV4EmptyPasswordKey(pdfBytes, latin)

        val fontResToObj = HashMap<String, Int>()
        FONT_RES_REGEX.findAll(latin).forEach { m ->
            val obj = m.groupValues[2].toIntOrNull()
            if (obj != null) fontResToObj[m.groupValues[1]] = obj
        }

        val fontObjToCmapObj = HashMap<Int, Int>()
        val decodedStreams = LinkedHashMap<Int, ByteArray>()
        var totalDecoded = 0

        for (om in OBJ_HEADER_REGEX.findAll(latin)) {
            if (totalDecoded >= MAX_TOTAL_TEXT_BYTES) break
            val objNum = om.groupValues[1].toIntOrNull() ?: continue
            val genNum = om.groupValues[2].toIntOrNull() ?: continue
            val bodyStart = om.range.last + 1
            val endObj = latin.indexOf("endobj", bodyStart).takeIf { it >= 0 } ?: continue
            val headerProbeEnd = minOf(endObj, bodyStart + 1500)
            val headerArea = latin.substring(bodyStart, headerProbeEnd)

            TO_UNICODE_REGEX.find(headerArea)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { cmapObj ->
                fontObjToCmapObj[objNum] = cmapObj
            }

            val stRel = findStreamKeyword(latin, bodyStart, endObj) ?: continue
            val dict = latin.substring(bodyStart, stRel)
            if (dict.contains("/Image") || dict.contains("/FontFile") || dict.contains("/Length1")) continue

            var dataStart = stRel + 6
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) {
                dataStart++
            } else {
                continue
            }
            val endStream = latin.indexOf("endstream", dataStart)
            if (endStream < 0 || endStream > endObj) continue

            var dataEnd = endStream
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\r'.code.toByte()) dataEnd--
            if (dataEnd <= dataStart) continue

            val rawLen = dataEnd - dataStart
            if (rawLen > MAX_STREAM_INFLATED_BYTES * 2) continue

            var streamData = pdfBytes.copyOfRange(dataStart, dataEnd)
            if (fileKey != null) {
                streamData = decryptAesV2OrNull(fileKey, objNum, genNum, streamData) ?: continue
            }
            val needsInflate = dict.contains("/FlateDecode") ||
                (streamData.isNotEmpty() && (streamData[0].toInt() and 0xFF) == 0x78 && !dict.contains("/DCTDecode"))
            if (needsInflate) {
                val budget = (MAX_TOTAL_TEXT_BYTES - totalDecoded).coerceAtMost(MAX_STREAM_INFLATED_BYTES)
                streamData = inflateBounded(streamData, budget) ?: continue
            } else if (streamData.size > MAX_STREAM_INFLATED_BYTES) {
                continue
            }
            totalDecoded += streamData.size
            decodedStreams[objNum] = streamData
        }

        val cmapsByObj = HashMap<Int, Map<Int, String>>()
        val fallbackCmap = HashMap<Int, String>()
        for ((objNum, stream) in decodedStreams) {
            val probe = String(stream, 0, minOf(stream.size, 4096), StandardCharsets.ISO_8859_1)
            if (probe.contains("beginbfchar") || probe.contains("beginbfrange")) {
                val full = String(stream, StandardCharsets.ISO_8859_1)
                val parsed = parseCMap(full)
                if (parsed.isNotEmpty()) {
                    cmapsByObj[objNum] = parsed
                    fallbackCmap.putAll(parsed)
                }
            }
        }

        val out = StringBuilder()
        for (stream in decodedStreams.values) {
            val probe = String(stream, 0, minOf(stream.size, 8192), StandardCharsets.ISO_8859_1)
            if (probe.contains("beginbfchar") || probe.contains("beginbfrange")) continue
            if (!probe.contains("Tj") && !probe.contains("TJ")) continue
            val text = decodeContentStream(stream, fontResToObj, fontObjToCmapObj, cmapsByObj, fallbackCmap)
            if (text.isNotBlank()) {
                if (out.isNotEmpty()) out.append('\n')
                out.append(text)
            }
        }
        return out.toString()
    }

    private fun decodeContentStream(
        stream: ByteArray,
        fontResToObj: Map<String, Int>,
        fontObjToCmapObj: Map<Int, Int>,
        cmapsByObj: Map<Int, Map<Int, String>>,
        fallbackCmap: Map<Int, String>
    ): String {
        var curCmap = fallbackCmap
        val out = StringBuilder()
        var i = 0
        while (i < stream.size) {
            val b = stream[i].toInt() and 0xFF
            if (b == '/'.code) {
                var j = i + 1
                while (j < stream.size && (stream[j].toInt().toChar().isLetterOrDigit() || stream[j] == '_'.code.toByte())) {
                    j++
                }
                val fname = String(stream, i + 1, j - i - 1, StandardCharsets.US_ASCII)
                val fObj = fontResToObj[fname]
                val cObj = fObj?.let { fontObjToCmapObj[it] }
                if (cObj != null && cmapsByObj.containsKey(cObj)) {
                    curCmap = cmapsByObj.getValue(cObj)
                }
                i = j
            } else if (b == '('.code) {
                val (lit, nextPos) = parsePdfLiteralBytes(stream, i)
                val piece = if (curCmap.isNotEmpty() && lit.size >= 2 && (lit.size % 2) == 0) {
                    decodeCidBytes(lit, curCmap)
                } else {
                    String(lit, StandardCharsets.ISO_8859_1)
                }
                if (piece.isNotEmpty()) {
                    out.append(piece).append('\n')
                }
                i = nextPos
            } else if (b == '<'.code && i + 1 < stream.size && stream[i + 1] != '<'.code.toByte()) {
                var j = i + 1
                while (j < stream.size && stream[j] != '>'.code.toByte()) j++
                val hex = String(stream, i + 1, j - i - 1, StandardCharsets.US_ASCII)
                    .replace(Regex("""\s+"""), "")
                if (curCmap.isNotEmpty() && hex.length >= 4 && (hex.length % 4) == 0 && HEX_ONLY_REGEX.matches(hex)) {
                    val piece = StringBuilder()
                    var k = 0
                    while (k + 4 <= hex.length) {
                        val cid = hex.substring(k, k + 4).toInt(16)
                        curCmap[cid]?.let { piece.append(it) }
                        k += 4
                    }
                    if (piece.isNotEmpty()) {
                        out.append(piece).append('\n')
                    }
                }
                i = (j + 1).coerceAtMost(stream.size)
            } else {
                i++
            }
        }
        return out.toString().trim()
    }

    private fun decodeCidBytes(lit: ByteArray, cmap: Map<Int, String>): String {
        val sb = StringBuilder(lit.size / 2)
        var k = 0
        while (k + 1 < lit.size) {
            val cid = ((lit[k].toInt() and 0xFF) shl 8) or (lit[k + 1].toInt() and 0xFF)
            cmap[cid]?.let { sb.append(it) }
            k += 2
        }
        return sb.toString()
    }

    private fun findStreamKeyword(latin: String, from: Int, limit: Int): Int? {
        var pos = from
        while (pos < limit) {
            val s = latin.indexOf("stream", pos)
            if (s < 0 || s >= limit) return null
            val prevOk = s == 0 || !latin[s - 1].isLetter()
            val after = s + 6
            val nextOk = after < latin.length && (latin[after] == '\r' || latin[after] == '\n')
            if (prevOk && nextOk) return s
            pos = s + 6
        }
        return null
    }

    private fun parsePdfLiteralBytes(buf: ByteArray, openParenIdx: Int): Pair<ByteArray, Int> {
        val out = ByteArrayOutputStream()
        var j = openParenIdx + 1
        var depth = 1
        while (j < buf.size && depth > 0) {
            val ch = buf[j].toInt() and 0xFF
            if (ch == '\\'.code && j + 1 < buf.size) {
                val nxt = buf[++j].toInt() and 0xFF
                when (nxt) {
                    'n'.code -> { out.write('\n'.code); j++ }
                    'r'.code -> { out.write('\r'.code); j++ }
                    't'.code -> { out.write('\t'.code); j++ }
                    'b'.code -> { out.write('\b'.code); j++ }
                    'f'.code -> { out.write(12); j++ }
                    '('.code, ')'.code, '\\'.code -> { out.write(nxt); j++ }
                    '\r'.code -> {
                        j++
                        if (j < buf.size && buf[j] == '\n'.code.toByte()) j++
                    }
                    '\n'.code -> j++
                    in '0'.code..'7'.code -> {
                        var oct = nxt - '0'.code
                        j++
                        repeat(2) {
                            if (j < buf.size) {
                                val d = buf[j].toInt() and 0xFF
                                if (d in '0'.code..'7'.code) {
                                    oct = (oct shl 3) or (d - '0'.code)
                                    j++
                                }
                            }
                        }
                        out.write(oct and 0xFF)
                    }
                    else -> { out.write(nxt); j++ }
                }
            } else if (ch == '('.code) {
                depth++
                out.write(ch)
                j++
            } else if (ch == ')'.code) {
                depth--
                if (depth > 0) out.write(ch)
                j++
            } else {
                out.write(ch)
                j++
            }
        }
        return out.toByteArray() to j
    }

    private fun parseCMap(text: String): Map<Int, String> {
        val map = HashMap<Int, String>()
        BFCHAR_BLOCK_REGEX.findAll(text).forEach { block ->
            HEX_PAIR_REGEX.findAll(block.groupValues[1]).forEach { kv ->
                val src = kv.groupValues[1].toIntOrNull(16) ?: return@forEach
                val dst = hexToUtf16String(kv.groupValues[2])
                if (dst.isNotEmpty()) map[src] = dst
            }
        }
        BFRANGE_BLOCK_REGEX.findAll(text).forEach { block ->
            HEX_TRIPLE_REGEX.findAll(block.groupValues[1]).forEach { rng ->
                val start = rng.groupValues[1].toIntOrNull(16) ?: return@forEach
                val end = rng.groupValues[2].toIntOrNull(16) ?: return@forEach
                val baseHex = rng.groupValues[3]
                val dstStart = baseHex.toIntOrNull(16) ?: return@forEach
                if (end < start || (end - start) > MAX_BFRANGE_SPAN) return@forEach
                for (code in start..end) {
                    val cp = dstStart + (code - start)
                    if (cp in 1..0x10FFFF) {
                        map[code] = String(Character.toChars(cp))
                    }
                }
            }
        }
        return map
    }

    private fun hexToUtf16String(hex: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 4 <= hex.length) {
            val unit = hex.substring(i, i + 4).toInt(16)
            sb.append(unit.toChar())
            i += 4
        }
        return sb.toString()
    }

    private fun deriveV4EmptyPasswordKey(pdfBytes: ByteArray, latin: String): ByteArray? {
        val encObj = ENCRYPT_OBJ_REGEX.find(latin)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        val objMarker = "$encObj 0 obj"
        val objStart = latin.indexOf(objMarker)
        if (objStart < 0) return null
        val objEnd = latin.indexOf("endobj", objStart)
        if (objEnd < 0) return null
        val dict = latin.substring(objStart, objEnd)
        if (!dict.contains("/AESV2")) return null

        val oTag = dict.indexOf("/O")
        if (oTag < 0) return null
        val oParen = dict.indexOf('(', oTag)
        if (oParen < 0) return null
        val (oVal, _) = parsePdfLiteralBytes(pdfBytes, objStart + oParen)
        if (oVal.size != 32) return null

        val pVal = P_VALUE_REGEX.find(dict)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        val idHex = ID0_HEX_REGEX.find(latin)?.groupValues?.getOrNull(1) ?: return null
        val idBytes = decodeHex(idHex) ?: return null

        return runCatching {
            val md = MessageDigest.getInstance("MD5")
            md.update(PDF_PASSWORD_PADDING)
            md.update(oVal)
            md.update(
                byteArrayOf(
                    (pVal and 0xFF).toByte(),
                    ((pVal ushr 8) and 0xFF).toByte(),
                    ((pVal ushr 16) and 0xFF).toByte(),
                    ((pVal ushr 24) and 0xFF).toByte()
                )
            )
            md.update(idBytes)
            var key = md.digest()
            repeat(50) {
                md.reset()
                key = md.digest(key.copyOf(16))
            }
            key.copyOf(16)
        }.getOrNull()
    }

    private fun decryptAesV2OrNull(fileKey: ByteArray, objNum: Int, genNum: Int, data: ByteArray): ByteArray? {
        if (data.size < 32 || (data.size % 16) != 0) return null
        return runCatching {
            val md = MessageDigest.getInstance("MD5")
            md.update(fileKey)
            md.update(
                byteArrayOf(
                    (objNum and 0xFF).toByte(),
                    ((objNum ushr 8) and 0xFF).toByte(),
                    ((objNum ushr 16) and 0xFF).toByte(),
                    (genNum and 0xFF).toByte(),
                    ((genNum ushr 8) and 0xFF).toByte(),
                    's'.code.toByte(),
                    'A'.code.toByte(),
                    'l'.code.toByte(),
                    'T'.code.toByte()
                )
            )
            val objKey = md.digest()
            val iv = data.copyOfRange(0, 16)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(objKey, "AES"), IvParameterSpec(iv))
            cipher.doFinal(data, 16, data.size - 16)
        }.getOrNull()
    }

    private fun inflateBounded(compressed: ByteArray, maxOutputBytes: Int): ByteArray? {
        if (maxOutputBytes <= 0) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (!inflater.finished() && total < maxOutputBytes) {
                val n = runCatching { inflater.inflate(buf) }.getOrNull() ?: return null
                if (n <= 0) break
                val take = minOf(n, maxOutputBytes - total)
                out.write(buf, 0, take)
                total += take
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun decodeHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }
}
