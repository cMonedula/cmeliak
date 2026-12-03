package sk.cmeliak.app.gtfs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate

data class GtfsUpdateResult(
    val timetableSet: GtfsTimetableSet,
    val downloadedGraph: GtfsGraph,
    val stagedAsUpcoming: Boolean
)

class GtfsRepository(private val appContext: Context) {
    private val mutex = Mutex()
    @Volatile
    private var cachedSet: GtfsTimetableSet? = null
    @Volatile
    private var cachedLoadedDate: LocalDate? = null

    private val currentGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_current.zip")

    private val legacyGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_latest.zip")

    private val upcomingGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_upcoming.zip")

    suspend fun ensureLoadedSet(today: LocalDate = LocalDate.now()): GtfsTimetableSet {
        val fast = cachedSet
        if (fast != null) {
            val upcoming = fast.upcoming
            val needsPromotion = upcoming != null &&
                cachedLoadedDate != today &&
                GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(fast.active.graph, upcoming.graph, today)
            if (!needsPromotion) {
                return fast
            }
        }
        return mutex.withLock {
            val locked = cachedSet
            if (locked != null) {
                val upcoming = locked.upcoming
                val needsPromotion = upcoming != null &&
                    cachedLoadedDate != today &&
                    GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(locked.active.graph, upcoming.graph, today)
                if (!needsPromotion) {
                    return@withLock locked
                }
            }
            withContext(Dispatchers.IO) {
                val loaded = loadTimetableSet(today)
                cachedSet = loaded
                cachedLoadedDate = today
                loaded
            }
        }
    }

    suspend fun ensureLoaded(): Pair<GtfsGraph, CsaRouter> {
        val tt = ensureLoadedSet().forDate(LocalDate.now())
        return tt.graph to tt.router
    }

    /**
     * Resolves the current official ŽSR GTFS download URL from Slovakia's National Open Data Catalog
     * (data.slovensko.sk SPARQL API), downloads & validates the ZIP archive, and either updates the
     * active slot or stages it as an upcoming timetable if its validity period has not started yet.
     */
    suspend fun updateFromZsrOfficial(today: LocalDate = LocalDate.now()): Result<GtfsUpdateResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolvedUrl = resolveLatestZsrGtfsUrl() ?: FALLBACK_DATA_SLOVENSKO_ZIP_URL
                val bytes = downloadBytes(resolvedUrl)

                if (bytes.size < 50_000 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                    error("Server nevrátil platný ZIP archív grafikonu ŽSR.")
                }
                val temp = File.createTempFile("gtfs_new_", ".zip", appContext.cacheDir)
                try {
                    temp.writeBytes(bytes)
                    val parsed = temp.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                    if (parsed.stops.size < 400 || parsed.trips.size < 500) {
                        error("Stiahnutý archív neobsahuje platný grafikon ŽSR.")
                    }

                    mutex.withLock {
                        val baseSet = cachedSet ?: loadTimetableSet(today)
                        val action = GtfsDualSlotPlanner.planUpdate(
                            currentActive = baseSet.active.graph,
                            currentUpcoming = baseSet.upcoming?.graph,
                            downloaded = parsed,
                            today = today
                        )
                        val downloadedLoaded = LoadedTimetable(parsed, CsaRouter(parsed))
                        val nextSet: GtfsTimetableSet
                        val staged: Boolean

                        when (action) {
                            DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING -> {
                                temp.copyTo(upcomingGtfsFile, overwrite = true)
                                nextSet = GtfsTimetableSet(
                                    active = baseSet.active,
                                    upcoming = downloadedLoaded
                                )
                                staged = true
                            }
                            DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING -> {
                                temp.copyTo(currentGtfsFile, overwrite = true)
                                runCatching { legacyGtfsFile.delete() }
                                nextSet = GtfsTimetableSet(
                                    active = downloadedLoaded,
                                    upcoming = baseSet.upcoming
                                )
                                staged = false
                            }
                            DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING -> {
                                temp.copyTo(currentGtfsFile, overwrite = true)
                                runCatching { legacyGtfsFile.delete() }
                                runCatching { upcomingGtfsFile.delete() }
                                nextSet = GtfsTimetableSet(
                                    active = downloadedLoaded,
                                    upcoming = null
                                )
                                staged = false
                            }
                        }

                        cachedSet = nextSet
                        cachedLoadedDate = today
                        GtfsUpdateResult(
                            timetableSet = nextSet,
                            downloadedGraph = parsed,
                            stagedAsUpcoming = staged
                        )
                    }
                } finally {
                    runCatching { temp.delete() }
                }
            }
        }

    private fun resolveLatestZsrGtfsUrl(): String? = runCatching {
        val sparql = """
            PREFIX dcat: <http://www.w3.org/ns/dcat#>
            PREFIX dct: <http://purl.org/dc/terms/>
            SELECT ?url ?modified WHERE {
              { <$ZSR_DATASET_URI> dcat:distribution ?dist . }
              UNION
              { <$ZSR_DATASET_URI> dct:hasPart ?ds . ?ds dcat:distribution ?dist . }
              ?dist dcat:downloadURL ?url .
              OPTIONAL { ?dist dct:modified ?modified . }
            }
            ORDER BY DESC(?modified)
            LIMIT 5
        """.trimIndent()
        val encoded = URLEncoder.encode(sparql, "UTF-8")
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = "$DATA_SLOVENSKO_SPARQL?query=$encoded",
            connectTimeoutMs = 12_000,
            readTimeoutMs = 15_000,
            urlValidator = SecurityValidators::isTrustedGtfsDownloadUrl
        ) { c, _ ->
            c.setRequestProperty("Accept", "application/sparql-results+json")
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        val body = try {
            if (conn.responseCode !in 200..299) return@runCatching null
            BoundedIo.readTextLimited(conn.inputStream, MAX_SPARQL_RESPONSE_BYTES)
        } finally {
            conn.disconnect()
        }
        val bindings = JSONObject(body).optJSONObject("results")?.optJSONArray("bindings") ?: return@runCatching null
        for (i in 0 until bindings.length()) {
            val url = bindings.optJSONObject(i)?.optJSONObject("url")?.optString("value").orEmpty()
            if (SecurityValidators.isTrustedGtfsDownloadUrl(url)) return@runCatching url
        }
        null
    }.getOrNull()

    private fun downloadBytes(urlStr: String): ByteArray {
        if (!SecurityValidators.isTrustedGtfsDownloadUrl(urlStr)) {
            error("Nedôveryhodná adresa pre stiahnutie grafikonu ŽSR.")
        }
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = urlStr,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 30_000,
            urlValidator = SecurityValidators::isTrustedGtfsDownloadUrl
        ) { c, _ ->
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                error("Server data.slovensko.sk vrátil HTTP ${conn.responseCode}")
            }
            BoundedIo.readBytesLimited(conn.inputStream, MAX_GTFS_ZIP_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun loadTimetableSet(today: LocalDate): GtfsTimetableSet {
        var preloadedBundled: GtfsGraph? = null
        fun loadBundled(): GtfsGraph {
            preloadedBundled?.let { return it }
            val loaded = appContext.assets.open("gtfs.zip").use { stream ->
                GtfsLoader.loadFromZipStream(stream)
            }
            preloadedBundled = loaded
            return loaded
        }

        // Migrate single-file legacy installation cleanly without hiding current timetable if legacy was future-only
        if (legacyGtfsFile.exists() && legacyGtfsFile.length() > 50_000L && !currentGtfsFile.exists()) {
            val legacyGraph = tryParseZipFile(legacyGtfsFile)
            if (legacyGraph != null) {
                val bundled = runCatching { loadBundled() }.getOrNull()
                if (legacyGraph.isFutureOnly(today) && bundled != null && !bundled.isFutureOnly(today)) {
                    runCatching { legacyGtfsFile.copyTo(upcomingGtfsFile, overwrite = true) }
                } else {
                    runCatching { legacyGtfsFile.copyTo(currentGtfsFile, overwrite = true) }
                }
            }
            runCatching { legacyGtfsFile.delete() }
        }

        val activeGraph = tryParseZipFile(currentGtfsFile) ?: loadBundled()
        var upcomingGraph = tryParseZipFile(upcomingGtfsFile)
        if (upcomingGtfsFile.exists() && upcomingGraph == null) {
            runCatching { upcomingGtfsFile.delete() }
        }

        if (upcomingGraph != null) {
            if (GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(activeGraph, upcomingGraph, today)) {
                runCatching { upcomingGtfsFile.copyTo(currentGtfsFile, overwrite = true) }
                runCatching { upcomingGtfsFile.delete() }
                return GtfsTimetableSet(
                    active = LoadedTimetable(upcomingGraph, CsaRouter(upcomingGraph)),
                    upcoming = null
                )
            }
            if (upcomingGraph.isExpiredBefore(today)) {
                runCatching { upcomingGtfsFile.delete() }
                upcomingGraph = null
            }
        }

        val activeLoaded = LoadedTimetable(activeGraph, CsaRouter(activeGraph))
        val upcomingLoaded = upcomingGraph?.let { LoadedTimetable(it, CsaRouter(it)) }
        return GtfsTimetableSet(active = activeLoaded, upcoming = upcomingLoaded)
    }

    private fun tryParseZipFile(file: File): GtfsGraph? {
        if (!file.exists() || file.length() <= 50_000L) return null
        val parsed = runCatching {
            file.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        }.getOrNull() ?: return null
        return parsed.takeIf { it.stops.size > 400 }
    }

    companion object {
        private const val DATA_SLOVENSKO_SPARQL = "https://data.slovensko.sk/api/sparql"
        private const val ZSR_DATASET_URI = "https://data.gov.sk/set/ebeeedf1-aca2-451a-bdc0-35d536714888"
        private const val FALLBACK_DATA_SLOVENSKO_ZIP_URL =
            "https://data.slovensko.sk/download?id=556da5af-9e8a-4674-95f8-d0005299fe90"
        private const val MAX_SPARQL_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_GTFS_ZIP_BYTES = 25 * 1024 * 1024
    }
}
