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
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class GtfsUpdateResult(
    val timetableSet: GtfsTimetableSet,
    val downloadedGraph: GtfsGraph,
    val stagedAsUpcoming: Boolean
)

data class GtfsAvailabilityCheckResult(
    val skUpdateAvailable: Boolean,
    val czUpdateAvailable: Boolean,
    val skExpired: Boolean,
    val czExpired: Boolean,
    val checkedNetwork: Boolean,
    val historicUpdateAvailable: Boolean = false,
    val historicExpired: Boolean = false
)

sealed interface GtfsAutoCheckOutcome {
    data object None : GtfsAutoCheckOutcome
    data class UpdatesAvailable(val result: GtfsAvailabilityCheckResult) : GtfsAutoCheckOutcome
    data class AutoUpdated(
        val timetableSet: GtfsTimetableSet,
        val skUpdated: Boolean,
        val czUpdated: Boolean,
        val stagedAsUpcoming: Boolean,
        val historicUpdated: Boolean = false
    ) : GtfsAutoCheckOutcome
}

enum class GtfsUpdateOrigin {
    AUTO,
    MANUAL
}

enum class TimetableFeedKind {
    SLOVAK,
    CZECH,
    HISTORIC
}

data class SingleFeedFreshnessResult(
    val feed: TimetableFeedKind,
    val checkedNetwork: Boolean,
    val updateAvailable: Boolean,
    val expired: Boolean
)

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
    private val sharedCache: SharedCacheState = sharedCacheFor(appContext)
    private val mutex: Mutex
        get() = sharedCache.mutex
    private var cachedSet: GtfsTimetableSet?
        get() = sharedCache.cachedSet
        set(value) {
            sharedCache.cachedSet = value
        }
    private var cachedLoadedDate: LocalDate?
        get() = sharedCache.cachedLoadedDate
        set(value) {
            sharedCache.cachedLoadedDate = value
        }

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

    private val currentHistoricGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_historic_current.zip")

    fun isSlovakRailEnabled(): Boolean = prefs.getBoolean(KEY_SK_RAIL_ENABLED, true)

    fun setSlovakRailEnabledPref(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SK_RAIL_ENABLED, enabled).apply()
    }

    fun isCzechRailEnabled(): Boolean = prefs.getBoolean(KEY_CZ_RAIL_ENABLED, false)

    fun setCzechRailEnabledPref(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CZ_RAIL_ENABLED, enabled).apply()
    }

    fun isHistoricRailEnabled(): Boolean = prefs.getBoolean(KEY_HISTORIC_RAIL_ENABLED, false)

    fun setHistoricRailEnabledPref(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HISTORIC_RAIL_ENABLED, enabled).apply()
    }

    fun getHistoricCarrierScope(): HistoricCarrierScope =
        HistoricCarrierScope.fromPref(prefs.getString(KEY_HISTORIC_CARRIER_SCOPE, null))

    fun setHistoricCarrierScopePref(scope: HistoricCarrierScope) {
        prefs.edit().putString(KEY_HISTORIC_CARRIER_SCOPE, scope.name).apply()
    }

    fun hasDownloadedHistoricRail(): Boolean =
        currentHistoricGtfsFile.exists() && currentHistoricGtfsFile.length() > 500L

    fun hasDownloadedSlovakRail(): Boolean =
        (currentGtfsFile.exists() && currentGtfsFile.length() > 10_000L) ||
            (upcomingGtfsFile.exists() && upcomingGtfsFile.length() > 10_000L) ||
            (legacyGtfsFile.exists() && legacyGtfsFile.length() > 10_000L)

    fun slovakCachedSizeBytes(): Long =
        listOf(currentGtfsFile, upcomingGtfsFile, legacyGtfsFile)
            .filter { it.exists() }
            .sumOf { it.length() }

    fun czechCachedSizeBytes(): Long =
        listOf(currentCzGtfsFile, upcomingCzGtfsFile)
            .filter { it.exists() }
            .sumOf { it.length() }

    fun historicCachedSizeBytes(): Long =
        if (currentHistoricGtfsFile.exists()) currentHistoricGtfsFile.length() else 0L

    fun isMeteredNetwork(): Boolean = isMeteredOrMobileNetwork()

    fun isBlockAutoUpdateOnMobileData(): Boolean = Companion.isBlockAutoUpdateOnMobileData(appContext)

    fun setBlockAutoUpdateOnMobileData(enabled: Boolean) {
        Companion.setBlockAutoUpdateOnMobileData(appContext, enabled)
    }

    fun getAutoCheckPolicy(): GtfsAutoCheckPolicy = Companion.getAutoCheckPolicy(appContext)

    fun setAutoCheckPolicy(policy: GtfsAutoCheckPolicy) {
        Companion.setAutoCheckPolicy(appContext, policy)
    }

    fun isMeteredOrMobileNetwork(): Boolean = Companion.isMeteredOrMobileNetwork(appContext)

    fun hasDownloadedCzechRail(): Boolean =
        currentCzGtfsFile.exists() && currentCzGtfsFile.length() > 50_000L

    private fun shouldPromoteOnDateChange(set: GtfsTimetableSet, today: LocalDate): Boolean {
        if (cachedLoadedDate != today && set.active.graph.isExpiredBefore(today)) return true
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
                if (shouldBlockUpdateForNetwork(origin, getAutoCheckPolicy(), isMeteredOrMobileNetwork())) {
                    error(appContext.getString(R.string.gtfs_error_mobile_blocked))
                }
                val resolvedUrl = resolveLatestZsrGtfsUrl() ?: FALLBACK_DATA_SLOVENSKO_ZIP_URL
                val bytes = downloadBytes(resolvedUrl, SecurityValidators::isTrustedGtfsDownloadUrl, "ŽSR (data.slovensko.sk)")
                val remoteSig = probeRemoteSignature(resolvedUrl, SecurityValidators::isTrustedGtfsDownloadUrl).orEmpty()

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

                        setSlovakRailEnabledPref(true)
                        val nextSet = if (isCzechRailEnabled() || isHistoricRailEnabled()) {
                            loadTimetableSet(
                                today,
                                includeSlovak = true,
                                includeCzech = isCzechRailEnabled(),
                                includeHistoric = isHistoricRailEnabled()
                            )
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
                        prefs.edit()
                            .putString(KEY_LAST_SK_REMOTE_URL, resolvedUrl)
                            .putString(KEY_LAST_SK_REMOTE_SIGNATURE, remoteSig)
                            .putLong(KEY_LAST_CHECK_EPOCH_MS, System.currentTimeMillis())
                            .apply()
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
                if (shouldBlockUpdateForNetwork(origin, getAutoCheckPolicy(), isMeteredOrMobileNetwork())) {
                    error(appContext.getString(R.string.gtfs_error_mobile_blocked))
                }
                val tempOutZip = File.createTempFile("gtfs_cz_sz_", ".zip", appContext.cacheDir)
                val tempUpcomingZip = File.createTempFile("gtfs_cz_sz_up_", ".zip", appContext.cacheDir)
                try {
                    val downloadedPrimary = downloadCzechZipIfAvailable(CMELIAK_CZ_GTFS_URL, tempOutZip)
                    if (!downloadedPrimary) {
                        return@runCatching updateCzechRailFromTangero(today = today, origin = origin).getOrThrow()
                    }
                    val remoteSig = probeRemoteSignature(CMELIAK_CZ_GTFS_URL, SecurityValidators::isTrustedCzechGtfsDownloadUrl).orEmpty()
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

                    val result = commitCzechRailArchive(
                        tempZip = tempOutZip,
                        parsed = parsed,
                        upcomingZip = tempUpcomingZip.takeIf { upcomingParsed != null },
                        upcomingParsed = upcomingParsed,
                        today = today
                    )
                    prefs.edit()
                        .putString(KEY_LAST_CZ_REMOTE_SIGNATURE, remoteSig)
                        .putLong(KEY_LAST_CHECK_EPOCH_MS, System.currentTimeMillis())
                        .apply()
                    result
                } finally {
                    runCatching { tempOutZip.delete() }
                    runCatching { tempUpcomingZip.delete() }
                }
            }
        }

    suspend fun checkTimetableFreshness(
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false
    ): GtfsAvailabilityCheckResult = withContext(Dispatchers.IO) {
        val policy = getAutoCheckPolicy()
        val isMetered = isMeteredOrMobileNetwork()
        val currentSet = cachedSet ?: loadTimetableSet(today)
        val skEnabled = isSlovakRailEnabled()
        val skHeader = if (skEnabled) (currentSet.skActiveHeader ?: currentSet.active.graph.toEffectiveFeedHeader()) else null
        val czHeader = currentSet.czActiveHeader
        val skExpired = skEnabled && skHeader?.isExpiredBefore(today) == true
        val czEnabled = isCzechRailEnabled() && hasDownloadedCzechRail()
        val czExpired = czEnabled && czHeader?.isExpiredBefore(today) == true
        val histEnabled = isHistoricRailEnabled() && hasDownloadedHistoricRail()
        val histHeader = currentSet.historicActiveHeader
        val histExpired = histEnabled && histHeader?.isExpiredBefore(today) == true
        val lastCheckMs = prefs.getLong(KEY_LAST_CHECK_EPOCH_MS, 0L)

        if (!force && !policy.shouldCheckNow(
                isMeteredOrMobile = isMetered,
                lastCheckEpochMs = lastCheckMs,
                nowMs = nowMs,
                isActiveExpired = skExpired || czExpired || histExpired
            )
        ) {
            return@withContext GtfsAvailabilityCheckResult(
                skUpdateAvailable = false,
                czUpdateAvailable = false,
                skExpired = skExpired,
                czExpired = czExpired,
                checkedNetwork = false,
                historicUpdateAvailable = false,
                historicExpired = histExpired
            )
        }

        var checkedAny = false
        var skUpdateAvailable = skExpired
        var czUpdateAvailable = czExpired
        var historicUpdateAvailable = histExpired
        val editor = prefs.edit()

        val resolvedSkUrl = if (skEnabled) resolveLatestZsrGtfsUrl() else null
        if (resolvedSkUrl != null) {
            checkedAny = true
            val savedSkUrl = prefs.getString(KEY_LAST_SK_REMOTE_URL, "").orEmpty()
            val savedSkSig = prefs.getString(KEY_LAST_SK_REMOTE_SIGNATURE, "").orEmpty()
            val remoteSig = probeRemoteSignature(resolvedSkUrl, SecurityValidators::isTrustedGtfsDownloadUrl)
            if (savedSkUrl.isNotBlank() && resolvedSkUrl != savedSkUrl) {
                skUpdateAvailable = true
            } else if (savedSkUrl.isBlank() && resolvedSkUrl != FALLBACK_DATA_SLOVENSKO_ZIP_URL) {
                // App is running bundled feed; if catalog now points to a newer distribution ID, flag update.
                skUpdateAvailable = true
            } else if (savedSkSig.isNotBlank() && remoteSig != null && remoteSig != savedSkSig) {
                skUpdateAvailable = true
            } else if (savedSkUrl.isBlank() && savedSkSig.isBlank() && remoteSig != null && !skExpired) {
                editor.putString(KEY_LAST_SK_REMOTE_URL, resolvedSkUrl)
                editor.putString(KEY_LAST_SK_REMOTE_SIGNATURE, remoteSig)
            }
        }

        if (czEnabled) {
            val czSig = probeRemoteSignature(CMELIAK_CZ_GTFS_URL, SecurityValidators::isTrustedCzechGtfsDownloadUrl)
            if (czSig != null) {
                checkedAny = true
                val savedCzSig = prefs.getString(KEY_LAST_CZ_REMOTE_SIGNATURE, "").orEmpty()
                if (savedCzSig.isBlank() && !czExpired) {
                    editor.putString(KEY_LAST_CZ_REMOTE_SIGNATURE, czSig)
                } else if (savedCzSig.isNotBlank() && czSig != savedCzSig) {
                    czUpdateAvailable = true
                }
            }
        }

        if (histEnabled) {
            val histSig = probeRemoteSignature(HISTORIC_GTFS_ZIP_URL, SecurityValidators::isTrustedHistoricGtfsDownloadUrl)
            if (histSig != null) {
                checkedAny = true
                val savedHistSig = prefs.getString(KEY_HISTORIC_LAST_REMOTE_SIG, "").orEmpty()
                if (savedHistSig.isBlank() && !histExpired) {
                    editor.putString(KEY_HISTORIC_LAST_REMOTE_SIG, histSig)
                } else if (savedHistSig.isNotBlank() && histSig != savedHistSig) {
                    historicUpdateAvailable = true
                }
            }
        }

        if (checkedAny) {
            editor.putLong(KEY_LAST_CHECK_EPOCH_MS, nowMs)
            editor.apply()
        }

        GtfsAvailabilityCheckResult(
            skUpdateAvailable = skUpdateAvailable,
            czUpdateAvailable = czUpdateAvailable,
            skExpired = skExpired,
            czExpired = czExpired,
            checkedNetwork = checkedAny,
            historicUpdateAvailable = historicUpdateAvailable,
            historicExpired = histExpired
        )
    }

    suspend fun checkSingleFeedFreshness(
        feed: TimetableFeedKind,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis()
    ): SingleFeedFreshnessResult = withContext(Dispatchers.IO) {
        val currentSet = cachedSet ?: loadTimetableSet(today)
        var checkedAny = false
        var updateAvailable = false
        var expired = false
        val editor = prefs.edit()

        when (feed) {
            TimetableFeedKind.SLOVAK -> {
                val skHeader = currentSet.skActiveHeader ?: currentSet.active.graph.toEffectiveFeedHeader()
                expired = skHeader.isExpiredBefore(today)
                updateAvailable = expired
                val resolvedSkUrl = resolveLatestZsrGtfsUrl()
                if (resolvedSkUrl != null) {
                    checkedAny = true
                    val savedSkUrl = prefs.getString(KEY_LAST_SK_REMOTE_URL, "").orEmpty()
                    val savedSkSig = prefs.getString(KEY_LAST_SK_REMOTE_SIGNATURE, "").orEmpty()
                    val remoteSig = probeRemoteSignature(resolvedSkUrl, SecurityValidators::isTrustedGtfsDownloadUrl)
                    if (savedSkUrl.isNotBlank() && resolvedSkUrl != savedSkUrl) {
                        updateAvailable = true
                    } else if (savedSkUrl.isBlank() && resolvedSkUrl != FALLBACK_DATA_SLOVENSKO_ZIP_URL) {
                        updateAvailable = true
                    } else if (savedSkSig.isNotBlank() && remoteSig != null && remoteSig != savedSkSig) {
                        updateAvailable = true
                    } else if (savedSkUrl.isBlank() && savedSkSig.isBlank() && remoteSig != null && !expired) {
                        editor.putString(KEY_LAST_SK_REMOTE_URL, resolvedSkUrl)
                        editor.putString(KEY_LAST_SK_REMOTE_SIGNATURE, remoteSig)
                    }
                }
            }
            TimetableFeedKind.CZECH -> {
                expired = currentSet.czActiveHeader?.isExpiredBefore(today) == true
                updateAvailable = expired
                val czSig = probeRemoteSignature(CMELIAK_CZ_GTFS_URL, SecurityValidators::isTrustedCzechGtfsDownloadUrl)
                if (czSig != null) {
                    checkedAny = true
                    val savedCzSig = prefs.getString(KEY_LAST_CZ_REMOTE_SIGNATURE, "").orEmpty()
                    if (savedCzSig.isBlank() && !expired) {
                        editor.putString(KEY_LAST_CZ_REMOTE_SIGNATURE, czSig)
                    } else if (savedCzSig.isNotBlank() && czSig != savedCzSig) {
                        updateAvailable = true
                    }
                }
            }
            TimetableFeedKind.HISTORIC -> {
                expired = currentSet.historicActiveHeader?.isExpiredBefore(today) == true
                updateAvailable = expired
                val histSig = probeRemoteSignature(HISTORIC_GTFS_ZIP_URL, SecurityValidators::isTrustedHistoricGtfsDownloadUrl)
                if (histSig != null) {
                    checkedAny = true
                    val savedHistSig = prefs.getString(KEY_HISTORIC_LAST_REMOTE_SIG, "").orEmpty()
                    if (savedHistSig.isBlank() && !expired) {
                        editor.putString(KEY_HISTORIC_LAST_REMOTE_SIG, histSig)
                    } else if (savedHistSig.isNotBlank() && histSig != savedHistSig) {
                        updateAvailable = true
                    }
                }
            }
        }

        if (checkedAny) {
            editor.putLong(KEY_LAST_CHECK_EPOCH_MS, nowMs)
            editor.apply()
        }

        SingleFeedFreshnessResult(
            feed = feed,
            checkedNetwork = checkedAny,
            updateAvailable = updateAvailable,
            expired = expired
        )
    }

    suspend fun runAutoCheckOrUpdate(
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis()
    ): GtfsAutoCheckOutcome = withContext(Dispatchers.IO) {
        val policy = getAutoCheckPolicy()
        if (!policy.checksForUpdates) return@withContext GtfsAutoCheckOutcome.None
        val check = checkTimetableFreshness(today = today, nowMs = nowMs)
        if (!check.checkedNetwork || (!check.skUpdateAvailable && !check.czUpdateAvailable && !check.historicUpdateAvailable)) {
            return@withContext GtfsAutoCheckOutcome.None
        }
        if (!policy.permitsAutoDownloadOnNetwork(isMeteredOrMobileNetwork())) {
            return@withContext GtfsAutoCheckOutcome.UpdatesAvailable(check)
        }
        var skUpdated = false
        var czUpdated = false
        var histUpdated = false
        var stagedAny = false
        var latestSet: GtfsTimetableSet? = null

        if (check.skUpdateAvailable && isSlovakRailEnabled()) {
            updateFromZsrOfficial(today = today, origin = GtfsUpdateOrigin.AUTO).onSuccess { res ->
                skUpdated = true
                stagedAny = stagedAny || res.stagedAsUpcoming
                latestSet = res.timetableSet
            }
        }
        if (check.czUpdateAvailable && isCzechRailEnabled()) {
            updateCzechRail(today = today, origin = GtfsUpdateOrigin.AUTO).onSuccess { res ->
                czUpdated = true
                stagedAny = stagedAny || res.stagedAsUpcoming
                latestSet = res.timetableSet
            }
        }
        if (check.historicUpdateAvailable && isHistoricRailEnabled()) {
            updateFromHistoricRailOfficial(today = today, origin = GtfsUpdateOrigin.AUTO).onSuccess { res ->
                histUpdated = true
                latestSet = res.timetableSet
            }
        }

        val finalSet = latestSet
        if (finalSet != null && (skUpdated || czUpdated || histUpdated)) {
            GtfsAutoCheckOutcome.AutoUpdated(
                timetableSet = finalSet,
                skUpdated = skUpdated,
                czUpdated = czUpdated,
                stagedAsUpcoming = stagedAny,
                historicUpdated = histUpdated
            )
        } else {
            GtfsAutoCheckOutcome.UpdatesAvailable(check)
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
                if (shouldBlockUpdateForNetwork(origin, getAutoCheckPolicy(), isMeteredOrMobileNetwork())) {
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

    suspend fun updateFromHistoricRailOfficial(
        today: LocalDate = LocalDate.now(),
        origin: GtfsUpdateOrigin = GtfsUpdateOrigin.MANUAL
    ): Result<GtfsUpdateResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (shouldBlockUpdateForNetwork(origin, getAutoCheckPolicy(), isMeteredOrMobileNetwork())) {
                error(appContext.getString(R.string.gtfs_error_mobile_blocked))
            }
            val bytes = downloadBytes(
                HISTORIC_GTFS_ZIP_URL,
                SecurityValidators::isTrustedHistoricGtfsDownloadUrl,
                "Historic Rail GTFS"
            )
            val remoteSig = probeRemoteSignature(
                HISTORIC_GTFS_ZIP_URL,
                SecurityValidators::isTrustedHistoricGtfsDownloadUrl
            ).orEmpty()
            if (bytes.size < 500 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                error(appContext.getString(R.string.gtfs_error_historic_invalid_zip))
            }
            val temp = File.createTempFile("gtfs_hist_", ".zip", appContext.cacheDir)
            try {
                temp.writeBytes(bytes)
                val parsed = temp.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                val events = temp.inputStream().use { GtfsLoader.loadHistoricEventsFromZipStream(it) }
                if (parsed.trips.isEmpty() && events.isEmpty()) {
                    error(appContext.getString(R.string.gtfs_error_historic_empty))
                }
                mutex.withLock {
                    cachedSet?.active?.graph?.let { oldGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(oldGraph)
                    }
                    temp.copyTo(currentHistoricGtfsFile, overwrite = true)
                    setHistoricRailEnabledPref(true)
                    if (remoteSig.isNotBlank()) {
                        prefs.edit().putString(KEY_HISTORIC_LAST_REMOTE_SIG, remoteSig).apply()
                    }
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = true,
                        preloadedHistoric = parsed,
                        preloadedHistoricEvents = events
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    GtfsUpdateResult(
                        timetableSet = nextSet,
                        downloadedGraph = parsed,
                        stagedAsUpcoming = false
                    )
                }
            } finally {
                runCatching { temp.delete() }
            }
        }
    }

    suspend fun setHistoricRailEnabled(
        enabled: Boolean,
        today: LocalDate = LocalDate.now()
    ): Result<GtfsTimetableSet> = withContext(Dispatchers.IO) {
        runCatching {
            mutex.withLock {
                if (enabled) {
                    if (!hasDownloadedHistoricRail()) {
                        error("Historic GTFS not cached")
                    }
                    setHistoricRailEnabledPref(true)
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = true
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(activeGraph)
                    }
                    setHistoricRailEnabledPref(false)
                    if (!isSlovakRailEnabled() && !(isCzechRailEnabled() && hasDownloadedCzechRail())) {
                        setSlovakRailEnabledPref(true)
                    }
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = false
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                }
            }
        }
    }

    suspend fun deleteCachedHistoricRail(today: LocalDate = LocalDate.now()): GtfsTimetableSet? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val wasEnabled = isHistoricRailEnabled()
                if (wasEnabled) {
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(activeGraph)
                    }
                    setHistoricRailEnabledPref(false)
                    if (!isSlovakRailEnabled() && !(isCzechRailEnabled() && hasDownloadedCzechRail())) {
                        setSlovakRailEnabledPref(true)
                    }
                }
                runCatching { currentHistoricGtfsFile.delete() }
                prefs.edit().remove(KEY_HISTORIC_LAST_REMOTE_SIG).apply()
                if (wasEnabled) {
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = false
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    cachedSet
                }
            }
        }

    suspend fun setHistoricCarrierScope(
        scope: HistoricCarrierScope,
        today: LocalDate = LocalDate.now()
    ): GtfsTimetableSet = withContext(Dispatchers.IO) {
        mutex.withLock {
            setHistoricCarrierScopePref(scope)
            val nextSet = loadTimetableSet(
                today = today,
                includeSlovak = isSlovakRailEnabled(),
                includeCzech = isCzechRailEnabled(),
                includeHistoric = isHistoricRailEnabled()
            )
            cachedSet = nextSet
            cachedLoadedDate = today
            nextSet
        }
    }

    suspend fun setCzechRailEnabled(
        enabled: Boolean,
        today: LocalDate = LocalDate.now()
    ): Result<GtfsTimetableSet> = withContext(Dispatchers.IO) {
        runCatching {
            mutex.withLock {
                if (enabled) {
                    if (!hasDownloadedCzechRail()) {
                        error("CZ GTFS not cached")
                    }
                    setCzechRailEnabledPref(true)
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = true,
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(activeGraph)
                    }
                    setCzechRailEnabledPref(false)
                    if (!isSlovakRailEnabled() && !(isHistoricRailEnabled() && hasDownloadedHistoricRail())) {
                        setSlovakRailEnabledPref(true)
                    }
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = false,
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                }
            }
        }
    }

    suspend fun deleteCachedCzechRail(today: LocalDate = LocalDate.now()): GtfsTimetableSet? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val wasEnabled = isCzechRailEnabled()
                if (wasEnabled) {
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(activeGraph)
                    }
                    setCzechRailEnabledPref(false)
                    if (!isSlovakRailEnabled() && !(isHistoricRailEnabled() && hasDownloadedHistoricRail())) {
                        setSlovakRailEnabledPref(true)
                    }
                }
                runCatching { currentCzGtfsFile.delete() }
                runCatching { upcomingCzGtfsFile.delete() }
                prefs.edit().remove(KEY_LAST_CZ_REMOTE_SIGNATURE).apply()
                if (wasEnabled) {
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = isSlovakRailEnabled(),
                        includeCzech = false,
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    cachedSet
                }
            }
        }

    suspend fun deleteDownloadedSlovakRail(today: LocalDate = LocalDate.now()): GtfsTimetableSet? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val wasEnabled = isSlovakRailEnabled()
                if (wasEnabled) {
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) onBeforeGraphEvicted(activeGraph)
                    }
                }
                runCatching { currentGtfsFile.delete() }
                runCatching { upcomingGtfsFile.delete() }
                runCatching { legacyGtfsFile.delete() }
                prefs.edit()
                    .remove(KEY_LAST_SK_REMOTE_URL)
                    .remove(KEY_LAST_SK_REMOTE_SIGNATURE)
                    .apply()
                if (wasEnabled) {
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = true,
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    cachedSet
                }
            }
        }

    suspend fun setSlovakRailEnabled(
        enabled: Boolean,
        today: LocalDate = LocalDate.now()
    ): Result<GtfsTimetableSet> = withContext(Dispatchers.IO) {
        runCatching {
            mutex.withLock {
                if (!enabled) {
                    val hasOther = (isCzechRailEnabled() && hasDownloadedCzechRail()) ||
                        (isHistoricRailEnabled() && hasDownloadedHistoricRail())
                    if (!hasOther) {
                        error(appContext.getString(R.string.gtfs_error_need_cz_before_disable_sk))
                    }
                    cachedSet?.active?.graph?.let { activeGraph ->
                        if (hasUnfrozenTickets()) {
                            onBeforeGraphEvicted(activeGraph)
                        }
                    }
                    setSlovakRailEnabledPref(false)
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = false,
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                } else {
                    setSlovakRailEnabledPref(true)
                    val nextSet = loadTimetableSet(
                        today = today,
                        includeSlovak = true,
                        includeCzech = isCzechRailEnabled(),
                        includeHistoric = isHistoricRailEnabled()
                    )
                    cachedSet = nextSet
                    cachedLoadedDate = today
                    nextSet
                }
            }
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

    private fun probeRemoteSignature(
        urlStr: String,
        urlValidator: (String?) -> Boolean
    ): String? = runCatching {
        if (!urlValidator(urlStr)) return@runCatching null
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = urlStr,
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            urlValidator = urlValidator
        ) { c, _ ->
            c.requestMethod = "HEAD"
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val etag = conn.getHeaderField("ETag")?.trim().orEmpty()
            val lastMod = conn.getHeaderField("Last-Modified")?.trim().orEmpty()
            val length = conn.getHeaderField("Content-Length")?.trim().orEmpty()
            listOf(etag, lastMod, length).joinToString("|").takeIf { etag.isNotEmpty() || lastMod.isNotEmpty() || length.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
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

    private fun tryParseHistoricZipFile(file: File): Pair<GtfsGraph, List<HistoricCatalogEvent>>? {
        if (!file.exists() || file.length() < 500L) return null
        return runCatching {
            val graph = file.inputStream().use { GtfsLoader.loadFromZipStream(it) }
            val events = file.inputStream().use { GtfsLoader.loadHistoricEventsFromZipStream(it) }
            if (graph.trips.isEmpty() && events.isEmpty()) null else (graph to events)
        }.getOrNull()
    }

    private fun loadTimetableSet(
        today: LocalDate,
        includeSlovak: Boolean = isSlovakRailEnabled(),
        includeCzech: Boolean = isCzechRailEnabled(),
        includeHistoric: Boolean = isHistoricRailEnabled(),
        historicScope: HistoricCarrierScope = getHistoricCarrierScope(),
        preloadedCzActive: GtfsGraph? = null,
        preloadedCzUpcoming: GtfsGraph? = null,
        preloadedHistoric: GtfsGraph? = null,
        preloadedHistoricEvents: List<HistoricCatalogEvent>? = null
    ): GtfsTimetableSet {
        val loadedHistPair = if (includeHistoric) {
            if (preloadedHistoric != null) {
                preloadedHistoric to (preloadedHistoricEvents ?: emptyList())
            } else {
                tryParseHistoricZipFile(currentHistoricGtfsFile)
            }
        } else null
        val histRaw = loadedHistPair?.first
        val histFiltered = histRaw?.let { GtfsGraphMerger.filterHistoricByScope(it, historicScope) }
        val histEventsFiltered = (loadedHistPair?.second ?: emptyList()).filter { ev ->
            when (historicScope) {
                HistoricCarrierScope.BOTH -> true
                HistoricCarrierScope.SK_ONLY -> ev.country.equals("SK", ignoreCase = true)
                HistoricCarrierScope.CZ_ONLY -> ev.country.equals("CZ", ignoreCase = true)
            }
        }
        val histHeader = histRaw?.toFeedHeader()
        val histTripsCount = histFiltered?.trips?.size

        if (!includeSlovak && !includeCzech && histFiltered != null) {
            val normHist = GtfsGraphMerger.normalizeStandaloneHistoric(histFiltered)
            return GtfsTimetableSet(
                active = LoadedTimetable(normHist, normHist.sharedRouter),
                upcoming = null,
                skActiveHeader = null,
                skUpcomingHeader = null,
                czActiveHeader = null,
                czUpcomingHeader = null,
                upcomingSwitchDate = null,
                czStopCount = null,
                historicActiveHeader = histHeader,
                historicTripCount = histTripsCount,
                historicEvents = histEventsFiltered
            )
        }

        if (!includeSlovak && includeCzech) {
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
                    onBeforeGraphEvicted(GtfsGraphMerger.normalizeStandaloneCzech(czActive))
                    runCatching { upcomingCzGtfsFile.copyTo(currentCzGtfsFile, overwrite = true) }
                    runCatching { upcomingCzGtfsFile.delete() }
                    czActive = czUpcoming
                    czUpcoming = null
                } else if (czUpcoming.isExpiredBefore(today)) {
                    if (hasUnfrozenTickets()) {
                        onBeforeGraphEvicted(GtfsGraphMerger.normalizeStandaloneCzech(czUpcoming))
                    }
                    runCatching { upcomingCzGtfsFile.delete() }
                    czUpcoming = null
                }
            }
            if (czActive != null) {
                val baseActive = GtfsGraphMerger.normalizeStandaloneCzech(czActive)
                val finalActive = if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
                    GtfsGraphMerger.mergeHistoric(baseActive, histFiltered)
                } else baseActive
                val baseUpcoming = czUpcoming?.let { GtfsGraphMerger.normalizeStandaloneCzech(it) }
                val finalUpcoming = baseUpcoming?.let { up ->
                    if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
                        GtfsGraphMerger.mergeHistoric(up, histFiltered)
                    } else up
                }
                return GtfsTimetableSet(
                    active = LoadedTimetable(finalActive, finalActive.sharedRouter),
                    upcoming = finalUpcoming?.let { LoadedTimetable(it, it.sharedRouter) },
                    skActiveHeader = null,
                    skUpcomingHeader = null,
                    czActiveHeader = czActive.toFeedHeader(),
                    czUpcomingHeader = czUpcoming?.toFeedHeader(),
                    upcomingSwitchDate = czUpcoming?.effectiveStartDate,
                    czStopCount = czActive.stops.size,
                    historicActiveHeader = histHeader,
                    historicTripCount = histTripsCount,
                    historicEvents = histEventsFiltered
                )
            }
            // Safety fallback if local Czech ZIP is missing or corrupted
            setSlovakRailEnabledPref(true)
        } else if (!includeSlovak && !includeCzech) {
            setSlovakRailEnabledPref(true)
        }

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
            val rawDownloadedHeader = runCatching {
                currentGtfsFile.inputStream().use(::readFeedHeaderFromZipStream)
            }.getOrNull()
            val downloadedHeader = if (rawDownloadedHeader?.endDate != null) {
                rawDownloadedHeader
            } else {
                tryParseZipFile(currentGtfsFile)?.toEffectiveFeedHeader() ?: rawDownloadedHeader
            }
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
        if (currentGtfsFile.exists() &&
            skActive.isExpiredBefore(today) &&
            bundledHeader != null &&
            !bundledHeader.isExpiredBefore(today) &&
            !bundledHeader.isFutureOnly(today)
        ) {
            if (hasUnfrozenTickets()) {
                onBeforeGraphEvicted(skActive)
            }
            runCatching { currentGtfsFile.delete() }
            skActive = loadBundled()
        }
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
            val finalActive = if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
                GtfsGraphMerger.mergeHistoric(skActive, histFiltered)
            } else skActive
            val finalUpcoming = skUpcoming?.let { up ->
                if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
                    GtfsGraphMerger.mergeHistoric(up, histFiltered)
                } else up
            }
            val activeLoaded = LoadedTimetable(finalActive, finalActive.sharedRouter)
            val upcomingLoaded = finalUpcoming?.let { LoadedTimetable(it, it.sharedRouter) }
            return GtfsTimetableSet(
                active = activeLoaded,
                upcoming = upcomingLoaded,
                skActiveHeader = skActive.toFeedHeader(),
                skUpcomingHeader = skUpcoming?.toFeedHeader(),
                historicActiveHeader = histHeader,
                historicTripCount = histTripsCount,
                historicEvents = histEventsFiltered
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

        val skCzActive = if (czActive != null) GtfsGraphMerger.merge(skActive, czActive) else skActive
        val mergedActive = if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
            GtfsGraphMerger.mergeHistoric(skCzActive, histFiltered)
        } else skCzActive
        val hasUpcoming = skUpcoming != null || czUpcoming != null
        val mergedUpcoming = if (hasUpcoming) {
            val upSk = skUpcoming ?: skActive
            val upCz = czUpcoming ?: czActive
            val upBase = if (upCz != null) GtfsGraphMerger.merge(upSk, upCz) else upSk
            if (histFiltered != null && histFiltered.trips.isNotEmpty()) {
                GtfsGraphMerger.mergeHistoric(upBase, histFiltered)
            } else upBase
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
            czStopCount = czActive?.stops?.size,
            historicActiveHeader = histHeader,
            historicTripCount = histTripsCount,
            historicEvents = histEventsFiltered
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
        private class SharedCacheState {
            val mutex = Mutex()

            @Volatile
            var cachedSet: GtfsTimetableSet? = null

            @Volatile
            var cachedLoadedDate: LocalDate? = null
        }

        private val sharedCaches = ConcurrentHashMap<String, SharedCacheState>()

        private fun sharedCacheFor(context: Context): SharedCacheState {
            val key = runCatching {
                val dir = context.filesDir
                dir?.canonicalPath ?: dir?.absolutePath
            }.getOrNull() ?: "default"
            return sharedCaches.getOrPut(key) { SharedCacheState() }
        }

        internal fun clearSharedCacheForTests() {
            sharedCaches.clear()
        }

        private const val PREFS_NAME = "cmeliak_gtfs_prefs"
        private const val KEY_SK_RAIL_ENABLED = "sk_rail_enabled"
        private const val KEY_CZ_RAIL_ENABLED = "cz_rail_enabled"
        private const val KEY_HISTORIC_RAIL_ENABLED = "historic_rail_enabled"
        private const val KEY_HISTORIC_CARRIER_SCOPE = "historic_carrier_scope"
        private const val KEY_HISTORIC_LAST_REMOTE_SIG = "gtfs_last_historic_remote_signature"
        private const val KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA = "block_auto_update_on_mobile_data"
        private const val KEY_GTFS_AUTO_CHECK_POLICY = "gtfs_auto_check_policy"
        private const val KEY_LAST_CHECK_EPOCH_MS = "gtfs_last_check_epoch_ms"
        private const val KEY_LAST_SK_REMOTE_URL = "gtfs_last_sk_remote_url"
        private const val KEY_LAST_SK_REMOTE_SIGNATURE = "gtfs_last_sk_remote_signature"
        private const val KEY_LAST_CZ_REMOTE_SIGNATURE = "gtfs_last_cz_remote_signature"

        fun isSlovakRailEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SK_RAIL_ENABLED, true)

        fun setSlovakRailEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SK_RAIL_ENABLED, enabled)
                .apply()
        }

        fun hasDownloadedCzechRail(context: Context): Boolean {
            val f = File(context.filesDir, "gtfs_cz_current.zip")
            return f.exists() && f.length() > 50_000L
        }

        fun isCzechRailEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_CZ_RAIL_ENABLED, false)

        fun hasDownloadedHistoricRail(context: Context): Boolean {
            val f = File(context.filesDir, "gtfs_historic_current.zip")
            return f.exists() && f.length() > 500L
        }

        fun isHistoricRailEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_HISTORIC_RAIL_ENABLED, false)

        fun setHistoricRailEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HISTORIC_RAIL_ENABLED, enabled)
                .apply()
        }

        fun getHistoricCarrierScope(context: Context): HistoricCarrierScope =
            HistoricCarrierScope.fromPref(
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_HISTORIC_CARRIER_SCOPE, null)
            )

        fun setHistoricCarrierScope(context: Context, scope: HistoricCarrierScope) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_HISTORIC_CARRIER_SCOPE, scope.name)
                .apply()
        }

        fun getAutoCheckPolicy(context: Context): GtfsAutoCheckPolicy {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (sp.contains(KEY_GTFS_AUTO_CHECK_POLICY)) {
                return GtfsAutoCheckPolicy.fromId(sp.getString(KEY_GTFS_AUTO_CHECK_POLICY, null))
            }
            if (sp.contains(KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA)) {
                val blockMobile = sp.getBoolean(KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA, true)
                return GtfsAutoCheckPolicy.fromLegacyBlockMobile(blockMobile)
            }
            return GtfsAutoCheckPolicy.DEFAULT
        }

        fun setAutoCheckPolicy(context: Context, policy: GtfsAutoCheckPolicy) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_GTFS_AUTO_CHECK_POLICY, policy.id)
                .putBoolean(KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA, !policy.allowsAutoDownloadOnMobileData)
                .apply()
        }

        fun isBlockAutoUpdateOnMobileData(context: Context): Boolean =
            !getAutoCheckPolicy(context).allowsAutoDownloadOnMobileData

        fun setBlockAutoUpdateOnMobileData(context: Context, enabled: Boolean) {
            val current = getAutoCheckPolicy(context)
            val next = when {
                enabled && current == GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK -> GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY
                enabled && current == GtfsAutoCheckPolicy.CHECK_ANY_NETWORK -> GtfsAutoCheckPolicy.CHECK_WIFI_ONLY
                !enabled && current == GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY -> GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK
                !enabled && current == GtfsAutoCheckPolicy.CHECK_WIFI_ONLY -> GtfsAutoCheckPolicy.CHECK_ANY_NETWORK
                else -> current
            }
            setAutoCheckPolicy(context, next)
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

        fun shouldBlockUpdateForNetwork(
            origin: GtfsUpdateOrigin,
            policy: GtfsAutoCheckPolicy,
            isMeteredOrMobile: Boolean
        ): Boolean = origin == GtfsUpdateOrigin.AUTO && !policy.permitsAutoDownloadOnNetwork(isMeteredOrMobile)

        private const val DATA_SLOVENSKO_SPARQL = "https://data.slovensko.sk/api/sparql"
        private const val ZSR_DATASET_URI = "https://data.gov.sk/set/ebeeedf1-aca2-451a-bdc0-35d536714888"
        private const val FALLBACK_DATA_SLOVENSKO_ZIP_URL =
            "https://data.slovensko.sk/download?id=9f1751af-dd3d-4720-b558-12f15248ca3d"

        private const val CMELIAK_CZ_GTFS_URL =
            "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs.zip"
        private const val CMELIAK_CZ_UPCOMING_GTFS_URL =
            "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs_upcoming.zip"
        private const val HISTORIC_GTFS_RELEASE_BASE =
            "https://github.com/cMonedula/cmeliak/releases/download/historic-rail-gtfs-data"
        private const val HISTORIC_GTFS_ZIP_URL = "$HISTORIC_GTFS_RELEASE_BASE/historic_rail_gtfs.zip"
        private const val HISTORIC_GTFS_META_URL = "$HISTORIC_GTFS_RELEASE_BASE/historic_rail_gtfs_meta.json"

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
