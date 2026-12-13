package sk.cmeliak.app.gtfs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ZsrStationInfo(
    val stopId: String,
    val zsrStationId: String,
    val name: String,
    val address: String = "",
    val city: String = "",
    val platforms: List<String> = emptyList(),
    val stepFreeAccess: String = "",
    val wheelchairPlatformAccess: Boolean? = null,
    val boardingAid: String = "",
    val assistanceContact: String = "",
    val visualBoards: Boolean? = null,
    val audioAnnouncements: Boolean? = null,
    val accessibleWc: Boolean? = null,
    val euroKeyWc: Boolean? = null,
    val parkingSpaces: String = "",
    val accessNote: String = "",
    val zsrUrl: String = ""
)

object ZsrStationInfoParser {
    private val ROW_REGEX = Regex(
        """<th[^>]*>(.*?)</th>\s*<td[^>]*>(.*?)</td>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val PLATFORM_REGEX = Regex("""data-value="(Nástupište[^"]+)"""")
    private val TAG_REGEX = Regex("""<[^>]+>""")

    /**
     * Converts a 7-digit Slovak GTFS UIC stop_id (e.g. "5617915" for Žilina)
     * into ŽSR's 6-digit station portal ID ("179150") using 5-digit Luhn check digit.
     */
    fun computeZsrStationId(stopId: String): String? {
        val clean = stopId.trim()
        if (!clean.startsWith("56") || clean.length != 7 || !clean.all { it.isDigit() }) return null
        val core = clean.substring(2) // 5 digits
        var total = 0
        for (i in core.indices) {
            var d = core[core.length - 1 - i].digitToInt()
            if (i % 2 == 0) {
                d *= 2
                if (d > 9) d -= 9
            }
            total += d
        }
        val check = (10 - (total % 10)) % 10
        return "$core$check"
    }

    fun buildZsrUrl(zsrStationId: String): String =
        "https://www.zsr.sk/sluzby-verejnosti/pre-cestujucich/zoznam-stanic?id=$zsrStationId"

    fun parseHtml(stopId: String, zsrStationId: String, fallbackName: String, html: String): ZsrStationInfo {
        val pairs = ArrayList<Pair<String, String>>()
        for (m in ROW_REGEX.findAll(html)) {
            val k = cleanHtml(m.groupValues[1])
            val v = cleanHtml(m.groupValues[2])
            if (k.isNotBlank()) pairs.add(k to v)
        }

        val platforms = PLATFORM_REGEX.findAll(html)
            .map { it.groupValues[1].replace("Nástupište číslo ", "Nástupište ").trim() }
            .distinct()
            .toList()

        fun firstValue(vararg keyContains: String): String {
            return pairs.firstOrNull { (k, v) ->
                v.isNotBlank() && v != "-" && keyContains.any { k.contains(it, ignoreCase = true) }
            }?.second.orEmpty()
        }

        fun anyYes(vararg keyContains: String): Boolean? {
            val matching = pairs.filter { (k, _) ->
                keyContains.any { k.contains(it, ignoreCase = true) }
            }
            if (matching.isEmpty()) return null
            if (matching.any { (_, v) -> v.contains("✅") || v.startsWith("Áno", ignoreCase = true) }) return true
            if (matching.any { (_, v) -> v.contains("❌") || v.startsWith("Nie", ignoreCase = true) }) return false
            return null
        }

        val stepFreeValues = pairs
            .filter { (k, v) -> k.contains("Prístup bez schodov", ignoreCase = true) && v.isNotBlank() && v != "-" }
            .map { it.second }
            .distinct()
        val stepFree = stepFreeValues.firstOrNull { it.startsWith("Áno", ignoreCase = true) }
            ?: stepFreeValues.firstOrNull().orEmpty()

        val accessNote = pairs
            .filter { (k, v) ->
                k.contains("Doplňujúce informácie o prístupnosti", ignoreCase = true) &&
                    v.length > 8 && v != "-"
            }
            .map { it.second }
            .distinct()
            .firstOrNull()
            .orEmpty()

        return ZsrStationInfo(
            stopId = stopId,
            zsrStationId = zsrStationId,
            name = firstValue("Názov ŽST").ifBlank { fallbackName },
            address = firstValue("Adresa ŽST"),
            city = firstValue("Názov mesta"),
            platforms = platforms,
            stepFreeAccess = stepFree,
            wheelchairPlatformAccess = anyYes("Úrovňový prístup pre používateľov invalidných vozíkov"),
            boardingAid = firstValue("Pomocné zariadenia pri nástupe"),
            assistanceContact = firstValue("Podmienky pomoci"),
            visualBoards = anyYes("Dynamický vizuálny informačný systém"),
            audioAnnouncements = anyYes("Dynamický hlasový informačný systém"),
            accessibleWc = anyYes("Toalety prístupné pre invalidné vozíky"),
            euroKeyWc = anyYes("Vložka na Eurokľúč"),
            parkingSpaces = firstValue("Parkovacie miesta").takeIf { it.any { c -> c.isDigit() } && it != "0" }.orEmpty(),
            accessNote = accessNote,
            zsrUrl = buildZsrUrl(zsrStationId)
        )
    }

    private fun cleanHtml(raw: String): String {
        return TAG_REGEX.replace(raw, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}

object StationInfoCachePruner {
    const val CACHE_TTL_MS: Long = 30L * 24 * 3600_000L
    const val MAX_CACHED_FILES: Int = 120

    fun pruneCacheDir(
        dir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = CACHE_TTL_MS,
        maxFiles: Int = MAX_CACHED_FILES
    ): Int {
        if (!dir.isDirectory) return 0
        val jsonFiles = dir.listFiles { file ->
            file.isFile && file.name.endsWith(".json", ignoreCase = true)
        } ?: return 0

        var deleted = 0
        val fresh = ArrayList<File>(jsonFiles.size)
        for (file in jsonFiles) {
            val age = nowMs - file.lastModified()
            if (age > maxAgeMs) {
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            } else {
                fresh.add(file)
            }
        }

        if (fresh.size > maxFiles.coerceAtLeast(0)) {
            val keepCount = maxFiles.coerceAtLeast(0)
            fresh.sortBy { it.lastModified() }
            val excessCount = fresh.size - keepCount
            for (i in 0 until excessCount) {
                if (runCatching { fresh[i].delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
        }
        return deleted
    }
}

class StationInfoRepository(private val appContext: Context) {

    private val legacyCleanedUp = AtomicBoolean(false)

    private val cacheDir: File
        get() = File(appContext.cacheDir, "station_info_cache").apply { mkdirs() }

    private fun cleanupLegacyFilesDirIfNeeded() {
        if (!legacyCleanedUp.compareAndSet(false, true)) return
        val legacyDir = File(appContext.filesDir, "station_info_cache")
        if (legacyDir.exists()) {
            runCatching { legacyDir.deleteRecursively() }
        }
        StationInfoCachePruner.pruneCacheDir(cacheDir)
    }

    suspend fun loadForStop(stop: Stop): ZsrStationInfo? = withContext(Dispatchers.IO) {
        cleanupLegacyFilesDirIfNeeded()
        val zsrId = ZsrStationInfoParser.computeZsrStationId(stop.id) ?: return@withContext null
        val cacheFile = File(cacheDir, "$zsrId.json")

        // Use local disk cache if fresh (< 30 days)
        if (cacheFile.exists() && System.currentTimeMillis() - cacheFile.lastModified() < StationInfoCachePruner.CACHE_TTL_MS) {
            readFromJson(cacheFile)?.let { return@withContext it }
        }

        val url = ZsrStationInfoParser.buildZsrUrl(zsrId)
        val fetched = runCatching {
            val conn = BoundedIo.openValidatedHttpsConnection(
                initialUrl = url,
                connectTimeoutMs = 10_000,
                readTimeoutMs = 12_000,
                urlValidator = SecurityValidators::isValidPublicHttpsUrl
            ) { c, _ ->
                c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
            }
            val html = try {
                if (conn.responseCode !in 200..299) return@runCatching null
                BoundedIo.readTextLimited(conn.inputStream, MAX_HTML_BYTES)
            } finally {
                conn.disconnect()
            }
            ZsrStationInfoParser.parseHtml(stop.id, zsrId, stop.name, html)
        }.getOrNull()

        if (fetched != null) {
            writeToJson(cacheFile, fetched)
            StationInfoCachePruner.pruneCacheDir(cacheDir)
            return@withContext fetched
        }
        // Fallback to stale cache when offline
        if (cacheFile.exists()) readFromJson(cacheFile) else null
    }

    private fun writeToJson(file: File, info: ZsrStationInfo) {
        runCatching {
            val o = JSONObject().apply {
                put("stopId", info.stopId)
                put("zsrStationId", info.zsrStationId)
                put("name", info.name)
                put("address", info.address)
                put("city", info.city)
                put("platforms", JSONArray(info.platforms))
                put("stepFreeAccess", info.stepFreeAccess)
                info.wheelchairPlatformAccess?.let { put("wheelchairPlatformAccess", it) }
                put("boardingAid", info.boardingAid)
                put("assistanceContact", info.assistanceContact)
                info.visualBoards?.let { put("visualBoards", it) }
                info.audioAnnouncements?.let { put("audioAnnouncements", it) }
                info.accessibleWc?.let { put("accessibleWc", it) }
                info.euroKeyWc?.let { put("euroKeyWc", it) }
                put("parkingSpaces", info.parkingSpaces)
                put("accessNote", info.accessNote)
                put("zsrUrl", info.zsrUrl)
            }
            file.writeText(o.toString())
        }
    }

    private fun readFromJson(file: File): ZsrStationInfo? = runCatching {
        val o = JSONObject(file.readText())
        val pArr = o.optJSONArray("platforms") ?: JSONArray()
        val platforms = (0 until pArr.length()).mapNotNull { pArr.optString(it).takeIf { s -> s.isNotBlank() } }
        fun optBool(k: String): Boolean? = if (o.has(k) && !o.isNull(k)) o.getBoolean(k) else null
        ZsrStationInfo(
            stopId = o.getString("stopId"),
            zsrStationId = o.getString("zsrStationId"),
            name = o.getString("name"),
            address = o.optString("address"),
            city = o.optString("city"),
            platforms = platforms,
            stepFreeAccess = o.optString("stepFreeAccess"),
            wheelchairPlatformAccess = optBool("wheelchairPlatformAccess"),
            boardingAid = o.optString("boardingAid"),
            assistanceContact = o.optString("assistanceContact"),
            visualBoards = optBool("visualBoards"),
            audioAnnouncements = optBool("audioAnnouncements"),
            accessibleWc = optBool("accessibleWc"),
            euroKeyWc = optBool("euroKeyWc"),
            parkingSpaces = o.optString("parkingSpaces"),
            accessNote = o.optString("accessNote"),
            zsrUrl = o.optString("zsrUrl")
        )
    }.getOrNull()

    companion object {
        private const val MAX_HTML_BYTES = 2 * 1024 * 1024
    }
}
