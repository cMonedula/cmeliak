package sk.cmeliak.app.gtfs

import android.content.Context
import sk.cmeliak.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class LoadedTimetable(
    val graph: GtfsGraph,
    val router: CsaRouter
)

/**
 * Holds the currently valid offline timetable ([active]) and optionally a staged future
 * timetable ([upcoming]) when a new ŽSR timetable has been published ahead of its start date.
 */
data class GtfsTimetableSet(
    val active: LoadedTimetable,
    val upcoming: LoadedTimetable? = null,
    val skActiveHeader: GtfsFeedHeader? = null,
    val skUpcomingHeader: GtfsFeedHeader? = null,
    val czActiveHeader: GtfsFeedHeader? = null,
    val czUpcomingHeader: GtfsFeedHeader? = null,
    val upcomingSwitchDate: LocalDate? = null,
    val czStopCount: Int? = null,
    val historicActiveHeader: GtfsFeedHeader? = null,
    val historicTripCount: Int? = null,
    val historicEvents: List<HistoricCatalogEvent> = emptyList()
) {
    fun forDate(date: LocalDate): LoadedTimetable {
        val staged = upcoming ?: return active
        val switchDate = upcomingSwitchDate ?: staged.graph.effectiveStartDate
        if (switchDate != null) {
            if (!date.isBefore(switchDate)) return staged
            if (active.graph.coversDate(date)) return active
        }
        val activeCovers = active.graph.coversDate(date)
        val upcomingCovers = staged.graph.coversDate(date)
        if (upcomingCovers && !activeCovers) return staged
        if (activeCovers && !upcomingCovers) return active
        val upcomingStart = staged.graph.effectiveStartDate
        return if (upcomingStart != null && !date.isBefore(upcomingStart)) staged else active
    }

    fun forEpochMillis(
        epochMs: Long,
        zone: ZoneId = ZoneId.of("Europe/Bratislava")
    ): LoadedTimetable {
        if (epochMs <= 0L) return active
        val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        return forDate(date)
    }

    fun formatFeedInfoText(updatedJustNow: Boolean = false, slovakEnabled: Boolean = true): String {
        if (!slovakEnabled) {
            return "Vypnuté • zapnutím sa obnoví slovenský grafikon ŽSR"
        }
        val fmt = SlovakDateFormat.DATE_FMT
        val curHeader = skActiveHeader ?: active.graph.toFeedHeader()
        val curEnd = formatGtfsYmdSk(curHeader.feedEndDate)
            .ifBlank { active.graph.effectiveEndDate?.format(fmt).orEmpty() }
        val staged = upcoming
        val upHeader = if (staged == null) {
            null
        } else {
            skUpcomingHeader ?: if (skActiveHeader == null && czActiveHeader == null) staged.graph.toFeedHeader() else null
        }
        if (upHeader != null && staged != null) {
            val upStart = formatGtfsYmdSk(upHeader.feedStartDate)
                .ifBlank { staged.graph.effectiveStartDate?.format(fmt).orEmpty() }
            val upEnd = formatGtfsYmdSk(upHeader.feedEndDate)
                .ifBlank { staged.graph.effectiveEndDate?.format(fmt).orEmpty() }
            return "Aktuálny GVD do $curEnd • Nový od $upStart do $upEnd"
        }
        return if (updatedJustNow) {
            "GVD do $curEnd (aktualizované)"
        } else {
            "GVD do $curEnd (${active.graph.loadDurationMs} ms)"
        }
    }

    fun formatFeedInfoText(context: Context, updatedJustNow: Boolean = false, slovakEnabled: Boolean = true): String {
        if (!slovakEnabled) {
            return context.getString(R.string.gtfs_sk_disabled)
        }
        val fmt = SlovakDateFormat.DATE_FMT
        val curHeader = skActiveHeader ?: active.graph.toFeedHeader()
        val curEnd = formatGtfsYmdSk(curHeader.feedEndDate)
            .ifBlank { active.graph.effectiveEndDate?.format(fmt).orEmpty() }
        val staged = upcoming
        val upHeader = if (staged == null) {
            null
        } else {
            skUpcomingHeader ?: if (skActiveHeader == null && czActiveHeader == null) staged.graph.toFeedHeader() else null
        }
        if (upHeader != null && staged != null) {
            val upStart = formatGtfsYmdSk(upHeader.feedStartDate)
                .ifBlank { staged.graph.effectiveStartDate?.format(fmt).orEmpty() }
            val upEnd = formatGtfsYmdSk(upHeader.feedEndDate)
                .ifBlank { staged.graph.effectiveEndDate?.format(fmt).orEmpty() }
            return context.getString(R.string.gtfs_info_dual, curEnd, upStart, upEnd)
        }
        return if (updatedJustNow) {
            context.getString(R.string.gtfs_info_updated, curEnd)
        } else {
            context.getString(R.string.gtfs_info_loaded, curEnd, active.graph.loadDurationMs)
        }
    }

    fun formatCzechFeedInfoText(enabled: Boolean): String {
        if (!enabled) {
            return "Vypnuté • zapnutím sa stiahne český železničný grafikon"
        }
        val activeCz = czActiveHeader ?: return "Zapnuté • čaká na stiahnutie"
        val curEnd = formatGtfsYmdSk(activeCz.feedEndDate).ifBlank { activeCz.feedEndDate }
        val upCz = czUpcomingHeader
        if (upCz != null) {
            val upStart = formatGtfsYmdSk(upCz.feedStartDate).ifBlank { upCz.feedStartDate }
            val upEnd = formatGtfsYmdSk(upCz.feedEndDate).ifBlank { upCz.feedEndDate }
            return "Aktuálny ČR do $curEnd • Nový od $upStart do $upEnd"
        }
        val suffix = czStopCount?.takeIf { it > 0 }?.let { " • $it staníc" }.orEmpty()
        return "ČR GVD do $curEnd$suffix"
    }

    fun formatCzechFeedInfoText(context: Context, enabled: Boolean): String {
        if (!enabled) {
            return context.getString(R.string.gtfs_cz_disabled)
        }
        val activeCz = czActiveHeader ?: return context.getString(R.string.gtfs_cz_waiting)
        val curEnd = formatGtfsYmdSk(activeCz.feedEndDate).ifBlank { activeCz.feedEndDate }
        val upCz = czUpcomingHeader
        if (upCz != null) {
            val upStart = formatGtfsYmdSk(upCz.feedStartDate).ifBlank { upCz.feedStartDate }
            val upEnd = formatGtfsYmdSk(upCz.feedEndDate).ifBlank { upCz.feedEndDate }
            return context.getString(R.string.gtfs_cz_dual, curEnd, upStart, upEnd)
        }
        val count = czStopCount?.takeIf { it > 0 }
        return if (count != null) {
            val stCount = context.resources.getQuantityString(R.plurals.common_station_count, count, count)
            context.getString(R.string.gtfs_cz_loaded_with_count, curEnd, stCount)
        } else {
            context.getString(R.string.gtfs_cz_loaded_no_count, curEnd)
        }
    }

    fun formatHistoricFeedInfoText(enabled: Boolean, scope: HistoricCarrierScope): String {
        if (!enabled) {
            return "Vypnuté • zapnutím sa stiahne doplnkový historický grafikon"
        }
        val activeHist = historicActiveHeader ?: return "Zapnuté • čaká na stiahnutie"
        val curEnd = formatGtfsYmdSk(activeHist.feedEndDate).ifBlank { activeHist.feedEndDate }
        val trips = historicTripCount ?: 0
        val events = historicEvents.size
        val scopeLabel = when (scope) {
            HistoricCarrierScope.BOTH -> "SK + ČR"
            HistoricCarrierScope.SK_ONLY -> "SK"
            HistoricCarrierScope.CZ_ONLY -> "ČR"
        }
        return "Historický ($scopeLabel) do $curEnd • $trips spojov • $events akcií"
    }

    fun formatHistoricFeedInfoText(context: Context, enabled: Boolean, scope: HistoricCarrierScope): String {
        if (!enabled) {
            return context.getString(R.string.gtfs_historic_disabled)
        }
        val activeHist = historicActiveHeader ?: return context.getString(R.string.gtfs_historic_waiting)
        val curEnd = formatGtfsYmdSk(activeHist.feedEndDate).ifBlank { activeHist.feedEndDate }
        val trips = historicTripCount ?: 0
        val events = historicEvents.size
        val scopeLabel = when (scope) {
            HistoricCarrierScope.BOTH -> context.getString(R.string.gtfs_historic_scope_both)
            HistoricCarrierScope.SK_ONLY -> context.getString(R.string.gtfs_historic_scope_sk)
            HistoricCarrierScope.CZ_ONLY -> context.getString(R.string.gtfs_historic_scope_cz)
        }
        return context.getString(R.string.gtfs_historic_loaded, scopeLabel, curEnd, trips, events)
    }
}

data class GtfsFeedHeader(
    val feedVersion: String,
    val feedStartDate: String,
    val feedEndDate: String
) {
    val startDate: LocalDate?
        get() = parseGtfsYmdOrNull(feedStartDate)

    val endDate: LocalDate?
        get() = parseGtfsYmdOrNull(feedEndDate)

    val versionDate: LocalDate?
        get() = parseGtfsYmdOrNull(feedVersion)

    fun isExpiredBefore(today: LocalDate): Boolean =
        endDate?.isBefore(today) == true

    fun isFutureOnly(today: LocalDate): Boolean =
        startDate?.isAfter(today) == true

    fun isSameFeedAs(other: GtfsFeedHeader): Boolean {
        val v1 = feedVersion.trim()
        val v2 = other.feedVersion.trim()
        val s1 = feedStartDate.trim()
        val s2 = other.feedStartDate.trim()
        val e1 = feedEndDate.trim()
        val e2 = other.feedEndDate.trim()
        return v1.isNotBlank() && v1 == v2 &&
            s1.isNotBlank() && s1 == s2 &&
            e1.isNotBlank() && e1 == e2
    }
}

enum class GtfsAutoCheckPolicy(val id: String, val level: Int) {
    OFF("off", 0),
    CHECK_WIFI_ONLY("check_wifi", 1),
    CHECK_ANY_NETWORK("check_any", 2),
    AUTO_UPDATE_WIFI_ONLY("auto_wifi", 3),
    AUTO_UPDATE_ANY_NETWORK("auto_any", 4);

    val checksForUpdates: Boolean
        get() = level >= CHECK_WIFI_ONLY.level

    val allowsCheckOnMobileData: Boolean
        get() = level >= CHECK_ANY_NETWORK.level

    val autoDownloads: Boolean
        get() = level >= AUTO_UPDATE_WIFI_ONLY.level

    val allowsAutoDownloadOnMobileData: Boolean
        get() = this == AUTO_UPDATE_ANY_NETWORK

    fun permitsCheckOnNetwork(isMeteredOrMobile: Boolean): Boolean =
        checksForUpdates && (!isMeteredOrMobile || allowsCheckOnMobileData)

    fun permitsAutoDownloadOnNetwork(isMeteredOrMobile: Boolean): Boolean =
        autoDownloads && (!isMeteredOrMobile || allowsAutoDownloadOnMobileData)

    fun shouldCheckNow(
        isMeteredOrMobile: Boolean,
        lastCheckEpochMs: Long,
        nowMs: Long,
        isActiveExpired: Boolean,
        minIntervalMs: Long = 24L * 3600_000L,
        expiredRetryIntervalMs: Long = 3L * 3600_000L
    ): Boolean {
        if (!permitsCheckOnNetwork(isMeteredOrMobile)) return false
        if (lastCheckEpochMs <= 0L) return true
        val elapsed = (nowMs - lastCheckEpochMs).coerceAtLeast(0L)
        val requiredInterval = if (isActiveExpired) expiredRetryIntervalMs else minIntervalMs
        return elapsed >= requiredInterval
    }

    companion object {
        val DEFAULT: GtfsAutoCheckPolicy = AUTO_UPDATE_WIFI_ONLY

        fun fromLevel(level: Int): GtfsAutoCheckPolicy =
            entries.firstOrNull { it.level == level }
                ?: if (level <= 0) OFF else AUTO_UPDATE_ANY_NETWORK

        fun fromId(id: String?): GtfsAutoCheckPolicy {
            if (id.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: DEFAULT
        }

        fun fromLegacyBlockMobile(blockMobile: Boolean): GtfsAutoCheckPolicy =
            if (blockMobile) AUTO_UPDATE_WIFI_ONLY else AUTO_UPDATE_ANY_NETWORK
    }
}

fun GtfsGraph.toFeedHeader(): GtfsFeedHeader = GtfsFeedHeader(
    feedVersion = feedVersion,
    feedStartDate = feedStartDate,
    feedEndDate = feedEndDate
)

fun GtfsGraph.toEffectiveFeedHeader(): GtfsFeedHeader = GtfsFeedHeader(
    feedVersion = feedVersion,
    feedStartDate = feedStartDate.ifBlank { effectiveStartDate?.toYmd()?.toString().orEmpty() },
    feedEndDate = feedEndDate.ifBlank { effectiveEndDate?.toYmd()?.toString().orEmpty() }
)

enum class BundledComparisonDecision {
    KEEP_DOWNLOADED,
    USE_BUNDLED_AND_DELETE_DOWNLOADED
}

enum class DualSlotUpdateAction {
    KEEP_ACTIVE_AND_STAGE_UPCOMING,
    REPLACE_ACTIVE_KEEP_UPCOMING,
    REPLACE_ACTIVE_CLEAR_UPCOMING
}

/**
 * Pure decision helper determining whether a newly downloaded GTFS feed replaces the active slot
 * or should be staged as [GtfsTimetableSet.upcoming] until its validity period starts, and when
 * an app-bundled GTFS feed makes a previously downloaded copy redundant.
 */
object GtfsDualSlotPlanner {

    fun decideDownloadedVsBundled(
        downloaded: GtfsFeedHeader,
        bundled: GtfsFeedHeader,
        today: LocalDate
    ): BundledComparisonDecision {
        if (downloaded.isSameFeedAs(bundled)) {
            return BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED
        }
        val downloadedEnd = downloaded.endDate ?: return BundledComparisonDecision.KEEP_DOWNLOADED
        val bundledEnd = bundled.endDate ?: return BundledComparisonDecision.KEEP_DOWNLOADED

        if (downloaded.isExpiredBefore(today) && !bundled.isExpiredBefore(today)) {
            return BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED
        }
        if (!bundled.isFutureOnly(today)) {
            if (bundledEnd.isAfter(downloadedEnd)) {
                return BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED
            }
            if (bundledEnd == downloadedEnd) {
                val bundledVer = bundled.versionDate
                val downloadedVer = downloaded.versionDate
                if (bundledVer != null && downloadedVer != null && !bundledVer.isBefore(downloadedVer)) {
                    return BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED
                }
            }
        }
        return BundledComparisonDecision.KEEP_DOWNLOADED
    }

    fun planUpdate(
        currentActive: GtfsGraph,
        currentUpcoming: GtfsGraph?,
        downloaded: GtfsGraph,
        today: LocalDate
    ): DualSlotUpdateAction {
        if (downloaded.isFutureOnly(today) && !currentActive.isFutureOnly(today)) {
            return DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING
        }
        if (currentUpcoming != null && currentUpcoming.isFutureOnly(today)) {
            val upEnd = currentUpcoming.effectiveEndDate
            val dlEnd = downloaded.effectiveEndDate
            if (upEnd != null && (dlEnd == null || upEnd.isAfter(dlEnd))) {
                return DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING
            }
        }
        return DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING
    }

    fun shouldPromoteUpcomingOnLoad(
        active: GtfsGraph,
        upcoming: GtfsGraph,
        today: LocalDate
    ): Boolean {
        return !upcoming.isFutureOnly(today) &&
            (active.isExpiredBefore(today) || active.isFutureOnly(today))
    }
}
