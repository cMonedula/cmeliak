package sk.cmeliak.app.gtfs

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.security.BoundedInputStream
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.tickets.TicketRepository
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class GtfsUpdateResult(
    val timetableSet: GtfsTimetableSet,
    val downloadedGraph: GtfsGraph,
    val stagedAsUpcoming: Boolean
)

enum class GtfsUpdateOrigin {
    AUTO,
    MANUAL
}

class GtfsRepository(
    private val appContext: Context,
    private val onBeforeGraphEvicted: (GtfsGraph) -> Unit = { oldGraph ->
        runCatching {
            TicketRepository(appContext).freezeTicketsWithGraphSync(oldGraph)
        }
    },
    private val hasUnfrozenTickets: () -> Boolean = {
        runCatching { TicketRepository(appContext).hasUnfrozenTicketsSync() }.getOrDefault(true)
    }
) {
    private val mutex = Mutex()
    @Volatile
    private var cachedSet: GtfsTimetableSet? = null
    @Volatile
    private var cachedLoadedDate: LocalDate? = null

    private val prefs
        get() = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val currentGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_current.zip")

    private val legacyGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_latest.zip")

    private val upcomingGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_upcoming.zip")

    private val currentCzGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_cz_current.zip")

    private val upcomingCzGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_cz_upcoming.zip")

    fun isCzechRailEnabled(): Boolean = prefs.getBoolean(KEY_CZ_RAIL_ENABLED, false)

    fun setCzechRailEnabledPref(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CZ_RAIL_ENABLED, enabled).apply()
    }

    fun isBlockAutoUpdateOnMobileData(): Boolean = Companion.isBlockAutoUpdateOnMobileData(appContext)

    fun setBlockAutoUpdateOnMobileData(enabled: Boolean) {
        Companion.setBlockAutoUpdateOnMobileData(appContext, enabled)
    }

    fun isMeteredOrMobileNetwork(): Boolean = Companion.isMeteredOrMobileNetwork(appContext)

    fun hasDownloadedCzechRail(): Boolean =
        currentCzGtfsFile.exists() && currentCzGtfsFile.length() > 50_000L

    private fun shouldPromoteOnDateChange(set: GtfsTimetableSet, today: LocalDate): Boolean {
        val upcoming = set.upcoming ?: return false
        if (cachedLoadedDate == today) return false
        val switchDate = set.upcomingSwitchDate
        if (switchDate != null && !today.isBefore(switchDate)) return true
        return GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(set.active.graph, upcoming.graph, today)
    }

    suspend fun ensureLoadedSkOnly(today: LocalDate = LocalDate.now()): GtfsTimetableSet {
        cachedSet?.let { existing ->
            if (!shouldPromoteOnDateChange(existing, today)) return existing
        }
        return mutex.withLock {
            cachedSet?.let { existing ->
                if (!shouldPromoteOnDateChange(existing, today)) return@withLock existing
            }
            withContext(Dispatchers.IO) {
                loadTimetableSet(today, includeCzech = false)
            }
        }
    }

    suspend fun ensureLoadedSet(today: LocalDate = LocalDate.now()): GtfsTimetableSet {
        val fast = cachedSet
        if (fast != null && !shouldPromoteOnDateChange(fast, today)) {
            return fast
        }
        return mutex.withLock {
            val locked = cachedSet
            if (locked != null && !shouldPromoteOnDateChange(locked, today)) {
                return@withLock locked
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
    suspend fun updateFromZsrOfficial(
        today: LocalDate = LocalDate.now(),
        origin: GtfsUpdateOrigin = GtfsUpdateOrigin.MANUAL
    ): Result<GtfsUpdateResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (shouldBlockUpdateForNetwork(origin, isBlockAutoUpdateOnMobileData(), isMeteredOrMobileNetwork())) {
                    error(appContext.getString(R.string.gtfs_error_mobile_blocked))
                }
                val resolvedUrl = resolveLatestZsrGtfsUrl() ?: FALLBACK_DATA_SLOVENSKO_ZIP_URL
                val bytes = downloadBytes(resolvedUrl, SecurityValidators::isTrustedGtfsDownloadUrl, "ŽSR (data.slovensko.sk)")

                if (bytes.size < 50_000 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                    error(appContext.getString(R.string.gtfs_error_invalid_zip))
                }
                val temp = File.createTempFile("gtfs_new_", ".zip", appContext.cacheDir)
                try {
                    temp.writeBytes(bytes)
                    val parsed = temp.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                    if (parsed.stops.size < 400 || parsed.trips.size < 500) {
                        error(appContext.getString(R.string.gtfs_error_invalid_feed))
                    }

                    mutex.withLock {
                        val baseSet = cachedSet ?: loadTimetableSet(today)
                        val skBaseActive = tryParseZipFile(currentGtfsFile)
                            ?: appContext.assets.open("gtfs.zip").use { GtfsLoader.loadFromZipStream(it) }
                        val skBaseUpcoming = tryParseZipFile(upcomingGtfsFile)

                        val action = GtfsDualSlotPlanner.planUpdate(
                            currentActive = skBaseActive,
                            currentUpcoming = skBaseUpcoming,
                            downloaded = parsed,
                            today = today
                        )
                        val staged: Boolean
                        val bundledHeader = runCatching {
                            appContext.assets.open("gtfs.zip").use(::readFeedHeaderFromZipStream)
                        }.getOrNull()
                        val downloadedMatchesBundled = bundledHeader != null &&
                            parsed.toFeedHeader().isSameFeedAs(bundledHeader)

                        when (action) {
                            DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING -> {
                                temp.copyTo(upcomingGtfsFile, overwrite = true)
                                staged = true
                            }
                            DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING -> {
                                onBeforeGraphEvicted(baseSet.active.graph)
                                if (downloadedMatchesBundled) {
                                    runCatching { currentGtfsFile.delete() }
                                } else {
                                    temp.copyTo(currentGtfsFile, overwrite = true)
                                }
                                runCatching { legacyGtfsFile.delete() }
                                staged = false
                            }
                            DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING -> {
                                onBeforeGraphEvicted(baseSet.active.graph)
                                if (downloadedMatchesBundled) {
                                    runCatching { currentGtfsFile.delete() }
                                } else {
                                    temp.copyTo(currentGtfsFile, overwrite = true)
                                }
                                runCatching { legacyGtfsFile.delete() }
                                runCatching { upcomingGtfsFile.delete() }
                                staged = false
                            }
                        }

                        val nextSet = if (isCzechRailEnabled()) {
                            loadTimetableSet(today)
                        } else {
                            val downloadedLoaded = LoadedTimetable(parsed, parsed.sharedRouter)
                            when (action) {
                                DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING -> GtfsTimetableSet(
                                    active = baseSet.active,
                                    upcoming = downloadedLoaded,
                                    skActiveHeader = baseSet.active.graph.toFeedHeader(),
                                    skUpcomingHeader = parsed.toFeedHeader()
                                )
                                DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING -> GtfsTimetableSet(
                                    active = downloadedLoaded,
                                    upcoming = baseSet.upcoming,
                                    skActiveHeader = parsed.toFeedHeader(),
                                    skUpcomingHeader = baseSet.upcoming?.graph?.toFeedHeader()
                                )
                                DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING -> GtfsTimetableSet(
                                    active = downloadedLoaded,
                                    upcoming = null,
                                    skActiveHeader = parsed.toFeedHeader(),
                                    skUpcomingHeader = null
                                )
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

    /**
     * Downloads the pre-built rail-only Czech GTFS archive generated from official Správa železnic
     * (CIS JŘ) data, falling back to the tangero stream filter only if the release asset is absent (404).
     */
    suspend fun updateCzechRail(
        today: LocalDate = LocalDate.now(),
        origin: GtfsUpdateOrigin = GtfsUpdateOrigin.MANUAL
    ): Result<GtfsUpdateResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (shouldBlockUpdateForNetwork(origin, isBlockAutoUpdateOnMobileData(), isMeteredOrMobileNetwork())) {
                    error(appContext.getString(R.string.gtfs_error_mobile_blocked))
                }
                val tempOutZip = File.createTempFile("gtfs_cz_sz_", ".zip", appContext.cacheDir)
                val tempUpcomingZip = File.createTempFile("gtfs_cz_sz_up_", ".zip", appContext.cacheDir)
                try {
                    val downloadedPrimary = downloadCzechZipIfAvailable(CMELIAK_CZ_GTFS_URL, tempOutZip)
                    if (!downloadedPrimary) {
                        return@runCatching updateCzechRailFromTangero(today = today, origin = origin).getOrThrow()
                    }
                    val parsed = tempOutZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                    if (parsed.stops.size < 500 || parsed.trips.size < 1000) {
                        error(appContext.getString(R.string.gtfs_error_cz_incomplete))
                    }

                    val upcomingParsed = runCatching {
                        if (downloadCzechZipIfAvailable(CMELIAK_CZ_UPCOMING_GTFS_URL, tempUpcomingZip)) {
                            tempUpcomingZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                                .takeIf { it.stops.size >= 500 && it.trips.size >= 1000 && it.isFutureOnly(today) }
                        } else {
                            null
                        }
                    }.getOrNull()

                    commitCzechRailArchive(
                        tempZip = tempOutZip,
                        parsed = parsed,
                        upcomingZip = tempUpcomingZip.takeIf { upcomingParsed != null },
                        upcomingParsed = upcomingParsed,
                        today = today
                    )
                } finally {
                    runCatching { tempOutZip.delete() }
                    runCatching { tempUpcomingZip.delete() }
                }
            }
        }

    /**
     * Fallback downloader for the regional dataset from tangero/jizdni-rady-czech-republic:
     * streams and filters it strictly to railways (excluding buses, MHD, and capacity offers),
     * and stores it in the Czech dual-slot cache (active + optional staged upcoming).
     */
    suspend fun updateCzechRailFromTangero(
        today: LocalDate = LocalDate.now(),
        origin: GtfsUpdateOrigin = GtfsUpdateOrigin.MANUAL
    ): Result<GtfsUpdateResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (shouldBlockUpdateForNetwork(origin, isBlockAutoUpdateOnMobileData(), isMeteredOrMobileNetwork())) {
                    error(appContext.getString(R.string.gtfs_error_mobile_blocked))
                }
                val feedVersion = resolveLatestCzechCommitDate() ?: today.toYmd().toString()
                val workDir = File(appContext.cacheDir, "cz_gtfs_dl_${System.currentTimeMillis()}").apply {
                    mkdirs()
                }
                val tempOutZip = File.createTempFile("gtfs_cz_rail_", ".zip", appContext.cacheDir)
                try {
                    val fileNames = listOf(
                        "agency.txt",
                        "routes.txt",
                        "trips.txt",
                        "stop_times.txt.gz",
                        "stops.txt",
                        "calendar.txt",
                        "calendar_dates.txt"
                    )
                    for (name in fileNames) {
                        downloadFileToTarget(
                            urlStr = "$TANGERO_REGIONAL_RAW_BASE/$name",
                            dest = File(workDir, name),
                            urlValidator = SecurityValidators::isTrustedCzechGtfsDownloadUrl,
                            maxBytes = MAX_CZ_SINGLE_FILE_BYTES
                        )
                    }

                    FileOutputStream(tempOutZip).use { out ->
                        CzechRailGtfsFilter.filterToRailOnlyZip(
                            openAgency = { File(workDir, "agency.txt").inputStream() },
                            openRoutes = { File(workDir, "routes.txt").inputStream() },
                            openTrips = { File(workDir, "trips.txt").inputStream() },
                            openStopTimes = {
                                GZIPInputStream(BufferedInputStream(File(workDir, "stop_times.txt.gz").inputStream()))
                            },
                            openStops = { File(workDir, "stops.txt").inputStream() },
                            openCalendar = { File(workDir, "calendar.txt").inputStream() },
                            openCalendarDates = { File(workDir, "calendar_dates.txt").inputStream() },
                            feedVersion = feedVersion,
                            outputZip = out
                        )
                    }

                    val parsed = tempOutZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                    if (parsed.stops.size < 500 || parsed.trips.size < 1000) {
                        error(appContext.getString(R.string.gtfs_error_cz_incomplete))
                    }

                    commitCzechRailArchive(
                        tempZip = tempOutZip,
                        parsed = parsed,
                        upcomingZip = null,
                        upcomingParsed = null,
                        today = today
                    )
                } finally {
                    runCatching { tempOutZip.delete() }
                    runCatching { workDir.deleteRecursively() }
                }
            }
        }

    private suspend fun commitCzechRailArchive(
        tempZip: File,
        parsed: GtfsGraph,
        upcomingZip: File?,
        upcomingParsed: GtfsGraph?,
        today: LocalDate
    ): GtfsUpdateResult = mutex.withLock {
        val existingCzActive = tryParseCzZipFile(currentCzGtfsFile)
        val existingCzUpcoming = tryParseCzZipFile(upcomingCzGtfsFile)
        var staged = false
        var preActive: GtfsGraph?
        var preUpcoming: GtfsGraph?

        if (existingCzActive != null) {
            val action = GtfsDualSlotPlanner.planUpdate(
                currentActive = existingCzActive,
                currentUpcoming = existingCzUpcoming,
                downloaded = parsed,
                today = today
            )
            when (action) {
                DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING -> {
                    tempZip.copyTo(upcomingCzGtfsFile, overwrite = true)
                    staged = true
                    preActive = existingCzActive
                    preUpcoming = parsed
                }
                DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING -> {
                    cachedSet?.active?.graph?.let { onBeforeGraphEvicted(it) }
                    tempZip.copyTo(currentCzGtfsFile, overwrite = true)
                    preActive = parsed
                    preUpcoming = existingCzUpcoming
                }
                DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING -> {
                    cachedSet?.active?.graph?.let { onBeforeGraphEvicted(it) }
                    tempZip.copyTo(currentCzGtfsFile, overwrite = true)
                    runCatching { upcomingCzGtfsFile.delete() }
                    preActive = parsed
                    preUpcoming = null
                }
            }
        } else {
            tempZip.copyTo(currentCzGtfsFile, overwrite = true)
            runCatching { upcomingCzGtfsFile.delete() }
            preActive = parsed
            preUpcoming = null
        }

        if (upcomingZip != null && upcomingParsed != null) {
            upcomingZip.copyTo(upcomingCzGtfsFile, overwrite = true)
            preUpcoming = upcomingParsed
        }

        setCzechRailEnabledPref(true)
        val nextSet = loadTimetableSet(
            today = today,
            includeCzech = true,
            preloadedCzActive = preActive,
            preloadedCzUpcoming = preUpcoming
        )
        cachedSet = nextSet
        cachedLoadedDate = today
        GtfsUpdateResult(
            timetableSet = nextSet,
            downloadedGraph = parsed,
            stagedAsUpcoming = staged
        )
    }

    private fun downloadCzechZipIfAvailable(urlStr: String, dest: File): Boolean {
        if (!SecurityValidators.isTrustedCzechGtfsDownloadUrl(urlStr)) {
            error(appContext.getString(R.string.gtfs_error_cz_untrusted_url))
        }
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = urlStr,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 45_000,
            urlValidator = SecurityValidators::isTrustedCzechGtfsDownloadUrl
        ) { c, _ ->
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        try {
            val code = conn.responseCode
            if (code == 404) return false
            if (code !in 200..299) {
                error(appContext.getString(R.string.gtfs_error_github_http, code, dest.name))
            }
            BufferedInputStream(conn.inputStream).use { input ->
                val bounded = BoundedInputStream(input, MAX_GTFS_ZIP_BYTES.toLong(), closeDelegate = false)
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = bounded.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (dest.length() < 50_000L) return false
            val sig = ByteArray(2)
            dest.inputStream().use { if (it.read(sig) < 2) return false }
            if (sig[0] != 0x50.toByte() || sig[1] != 0x4B.toByte()) {
                error(appContext.getString(R.string.gtfs_error_cz_incomplete))
            }
            return true
        } finally {
            conn.disconnect()
        }
    }

    suspend fun disableAndClearCzechRail(today: LocalDate = LocalDate.now()): GtfsTimetableSet =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                setCzechRailEnabledPref(false)
                cachedSet?.active?.graph?.let { activeGraph ->
                    if (hasUnfrozenTickets()) {
                        onBeforeGraphEvicted(activeGraph)
                    }
                }
                runCatching { currentCzGtfsFile.delete() }
                runCatching { upcomingCzGtfsFile.delete() }
                val nextSet = loadTimetableSet(today)
                cachedSet = nextSet
                cachedLoadedDate = today
                nextSet
            }
        }

    private fun resolveLatestCzechCommitDate(): String? = runCatching {
        val url = "$GITHUB_TANGERO_API_BASE/commits?path=data/regional&per_page=1"
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = url,
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            urlValidator = SecurityValidators::isTrustedCzechGtfsDownloadUrl
        ) { c, _ ->
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        val body = try {
            if (conn.responseCode !in 200..299) return@runCatching null
            BoundedIo.readTextLimited(conn.inputStream, MAX_GITHUB_META_BYTES)
        } finally {
            conn.disconnect()
        }
        val arr = JSONArray(body)
        val iso = arr.optJSONObject(0)
            ?.optJSONObject("commit")
            ?.optJSONObject("committer")
            ?.optString("date")
            .orEmpty()
        val ymd = iso.take(10).replace("-", "")
        ymd.takeIf { it.length == 8 && it.all(Char::isDigit) }
    }.getOrNull()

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

    private fun downloadBytes(
        urlStr: String,
        urlValidator: (String?) -> Boolean,
        serverLabel: String
    ): ByteArray {
        if (!urlValidator(urlStr)) {
            error(appContext.getString(R.string.gtfs_error_untrusted_url, serverLabel))
        }
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = urlStr,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 30_000,
            urlValidator = urlValidator
        ) { c, _ ->
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                error(appContext.getString(R.string.gtfs_error_http, serverLabel, conn.responseCode))
            }
            BoundedIo.readBytesLimited(conn.inputStream, MAX_GTFS_ZIP_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFileToTarget(
        urlStr: String,
        dest: File,
        urlValidator: (String?) -> Boolean,
        maxBytes: Int
    ) {
        if (!urlValidator(urlStr)) {
            error(appContext.getString(R.string.gtfs_error_cz_untrusted_url))
        }
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = urlStr,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 45_000,
            urlValidator = urlValidator
        ) { c, _ ->
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) {
                error(appContext.getString(R.string.gtfs_error_github_http, conn.responseCode, dest.name))
            }
            BufferedInputStream(conn.inputStream).use { input ->
                val bounded = BoundedInputStream(input, maxBytes.toLong(), closeDelegate = false)
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = bounded.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun loadTimetableSet(
        today: LocalDate,
        includeCzech: Boolean = isCzechRailEnabled(),
        preloadedCzActive: GtfsGraph? = null,
        preloadedCzUpcoming: GtfsGraph? = null
    ): GtfsTimetableSet {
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

        val bundledHeader = runCatching {
            appContext.assets.open("gtfs.zip").use(::readFeedHeaderFromZipStream)
        }.getOrNull()

        // Deduplicate downloaded GTFS against app-bundled assets/gtfs.zip,
        // freezing archived ticket snapshots first whenever replacing a different feed.
        if (currentGtfsFile.exists() && currentGtfsFile.length() > 50_000L && bundledHeader != null) {
            val downloadedHeader = runCatching {
                currentGtfsFile.inputStream().use(::readFeedHeaderFromZipStream)
            }.getOrNull()
            if (downloadedHeader != null &&
                GtfsDualSlotPlanner.decideDownloadedVsBundled(downloadedHeader, bundledHeader, today) ==
                BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED
            ) {
                if (!downloadedHeader.isSameFeedAs(bundledHeader) && hasUnfrozenTickets()) {
                    tryParseZipFile(currentGtfsFile)?.let { onBeforeGraphEvicted(it) }
                }
                runCatching { currentGtfsFile.delete() }
            }
        }

        var skActive = tryParseZipFile(currentGtfsFile) ?: loadBundled()
        var skUpcoming = tryParseZipFile(upcomingGtfsFile)
        if (upcomingGtfsFile.exists() && skUpcoming == null) {
            runCatching { upcomingGtfsFile.delete() }
        }

        if (skUpcoming != null) {
            if (GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(skActive, skUpcoming, today)) {
                onBeforeGraphEvicted(skActive)
                val upcomingMatchesBundled = bundledHeader != null &&
                    skUpcoming.toFeedHeader().isSameFeedAs(bundledHeader)
                if (upcomingMatchesBundled) {
                    runCatching { currentGtfsFile.delete() }
                } else {
                    runCatching { upcomingGtfsFile.copyTo(currentGtfsFile, overwrite = true) }
                }
                runCatching { upcomingGtfsFile.delete() }
                skActive = skUpcoming
                skUpcoming = null
            } else if (skUpcoming.isExpiredBefore(today)) {
                if (hasUnfrozenTickets()) {
                    onBeforeGraphEvicted(skUpcoming)
                }
                runCatching { upcomingGtfsFile.delete() }
                skUpcoming = null
            }
        }

        if (!includeCzech) {
            val activeLoaded = LoadedTimetable(skActive, skActive.sharedRouter)
            val upcomingLoaded = skUpcoming?.let { LoadedTimetable(it, it.sharedRouter) }
            return GtfsTimetableSet(
                active = activeLoaded,
                upcoming = upcomingLoaded,
                skActiveHeader = skActive.toFeedHeader(),
                skUpcomingHeader = skUpcoming?.toFeedHeader()
            )
        }

        var czActive = preloadedCzActive ?: tryParseCzZipFile(currentCzGtfsFile)
        var czUpcoming = preloadedCzUpcoming ?: tryParseCzZipFile(upcomingCzGtfsFile)
        if (upcomingCzGtfsFile.exists() && czUpcoming == null) {
            runCatching { upcomingCzGtfsFile.delete() }
        }
        if (czActive == null && czUpcoming != null) {
            runCatching { upcomingCzGtfsFile.copyTo(currentCzGtfsFile, overwrite = true) }
            runCatching { upcomingCzGtfsFile.delete() }
            czActive = czUpcoming
            czUpcoming = null
        } else if (czActive != null && czUpcoming != null) {
            if (GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(czActive, czUpcoming, today)) {
                onBeforeGraphEvicted(GtfsGraphMerger.merge(skActive, czActive))
                runCatching { upcomingCzGtfsFile.copyTo(currentCzGtfsFile, overwrite = true) }
                runCatching { upcomingCzGtfsFile.delete() }
                czActive = czUpcoming
                czUpcoming = null
            } else if (czUpcoming.isExpiredBefore(today)) {
                if (hasUnfrozenTickets()) {
                    onBeforeGraphEvicted(GtfsGraphMerger.merge(skActive, czUpcoming))
                }
                runCatching { upcomingCzGtfsFile.delete() }
                czUpcoming = null
            }
        }

        val mergedActive = if (czActive != null) GtfsGraphMerger.merge(skActive, czActive) else skActive
        val hasUpcoming = skUpcoming != null || czUpcoming != null
        val mergedUpcoming = if (hasUpcoming) {
            val upSk = skUpcoming ?: skActive
            val upCz = czUpcoming ?: czActive
            if (upCz != null) GtfsGraphMerger.merge(upSk, upCz) else upSk
        } else null
        val switchDate = listOfNotNull(skUpcoming?.effectiveStartDate, czUpcoming?.effectiveStartDate).minOrNull()

        return GtfsTimetableSet(
            active = LoadedTimetable(mergedActive, mergedActive.sharedRouter),
            upcoming = mergedUpcoming?.let { LoadedTimetable(it, it.sharedRouter) },
            skActiveHeader = skActive.toFeedHeader(),
            skUpcomingHeader = skUpcoming?.toFeedHeader(),
            czActiveHeader = czActive?.toFeedHeader(),
            czUpcomingHeader = czUpcoming?.toFeedHeader(),
            upcomingSwitchDate = switchDate,
            czStopCount = czActive?.stops?.size
        )
    }

    private fun readFeedHeaderFromZipStream(inputStream: InputStream): GtfsFeedHeader? {
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            var entryCount = 0
            while (entry != null && entryCount < MAX_HEADER_ZIP_ENTRIES) {
                if (!entry.isDirectory) {
                    entryCount++
                    val fileName = entry.name.substringAfterLast('/')
                    if (fileName == "feed_info.txt") {
                        val bounded = BoundedInputStream(zis, MAX_FEED_INFO_BYTES, closeDelegate = false)
                        val reader = BufferedReader(InputStreamReader(bounded, StandardCharsets.UTF_8))
                        val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return null
                        val headers = GtfsLoader.parseCsvLine(headerLine)
                        val col = headers.withIndex().associate { it.value.trim() to it.index }
                        val verIdx = col["feed_version"] ?: -1
                        val startIdx = col["feed_start_date"] ?: -1
                        val endIdx = col["feed_end_date"] ?: -1
                        var line = reader.readLine()
                        while (line != null && line.isBlank()) {
                            line = reader.readLine()
                        }
                        if (line == null) return null
                        val row = GtfsLoader.parseCsvLine(line)
                        val version = if (verIdx in row.indices) row[verIdx].trim() else ""
                        val startDate = if (startIdx in row.indices) row[startIdx].trim() else ""
                        val endDate = if (endIdx in row.indices) row[endIdx].trim() else ""
                        return GtfsFeedHeader(
                            feedVersion = version,
                            feedStartDate = startDate,
                            feedEndDate = endDate
                        )
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return null
    }

    private fun tryParseZipFile(file: File): GtfsGraph? {
        if (!file.exists() || file.length() <= 50_000L) return null
        val parsed = runCatching {
            file.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        }.getOrNull() ?: return null
        return parsed.takeIf { it.stops.size > 400 }
    }

    private fun tryParseCzZipFile(file: File): GtfsGraph? {
        if (!file.exists() || file.length() <= 50_000L) return null
        val parsed = runCatching {
            file.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        }.getOrNull() ?: return null
        return parsed.takeIf { it.stops.size >= 500 && it.trips.size >= 1000 }
    }

    companion object {
        private const val PREFS_NAME = "cmeliak_gtfs_prefs"
        private const val KEY_CZ_RAIL_ENABLED = "cz_rail_enabled"
        private const val KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA = "block_auto_update_on_mobile_data"

        fun isBlockAutoUpdateOnMobileData(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA, true)

        fun setBlockAutoUpdateOnMobileData(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA, enabled)
                .apply()
        }

        fun isMeteredOrMobileNetwork(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            if (cm.isActiveNetworkMetered) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return true
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return true
            }
            return false
        }

        fun shouldBlockUpdateForNetwork(
            origin: GtfsUpdateOrigin,
            blockAutoOnMobileData: Boolean,
            isMeteredOrMobile: Boolean
        ): Boolean = origin == GtfsUpdateOrigin.AUTO && blockAutoOnMobileData && isMeteredOrMobile

        private const val DATA_SLOVENSKO_SPARQL = "https://data.slovensko.sk/api/sparql"
        private const val ZSR_DATASET_URI = "https://data.gov.sk/set/ebeeedf1-aca2-451a-bdc0-35d536714888"
        private const val FALLBACK_DATA_SLOVENSKO_ZIP_URL =
            "https://data.slovensko.sk/download?id=9f1751af-dd3d-4720-b558-12f15248ca3d"

        private const val CMELIAK_CZ_GTFS_URL =
            "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs.zip"
        private const val CMELIAK_CZ_UPCOMING_GTFS_URL =
            "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs_upcoming.zip"

        private const val GITHUB_TANGERO_API_BASE =
            "https://api.github.com/repos/tangero/jizdni-rady-czech-republic"
        private const val TANGERO_REGIONAL_RAW_BASE =
            "https://raw.githubusercontent.com/tangero/jizdni-rady-czech-republic/main/data/regional"

        private const val MAX_SPARQL_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_GITHUB_META_BYTES = 512 * 1024
        private const val MAX_GTFS_ZIP_BYTES = 25 * 1024 * 1024
        private const val MAX_CZ_SINGLE_FILE_BYTES = 20 * 1024 * 1024
        private const val MAX_HEADER_ZIP_ENTRIES = 50
        private const val MAX_FEED_INFO_BYTES = 64L * 1024
    }
}
