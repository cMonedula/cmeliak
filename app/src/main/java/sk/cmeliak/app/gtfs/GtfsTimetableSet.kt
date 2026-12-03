package sk.cmeliak.app.gtfs

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    val upcoming: LoadedTimetable? = null
) {
    fun forDate(date: LocalDate): LoadedTimetable {
        val staged = upcoming ?: return active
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

    fun formatFeedInfoText(updatedJustNow: Boolean = false): String {
        val fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val curEnd = formatGtfsYmdSk(active.graph.feedEndDate)
            .ifBlank { active.graph.effectiveEndDate?.format(fmt).orEmpty() }
        val staged = upcoming
        if (staged != null) {
            val upStart = formatGtfsYmdSk(staged.graph.feedStartDate)
                .ifBlank { staged.graph.effectiveStartDate?.format(fmt).orEmpty() }
            val upEnd = formatGtfsYmdSk(staged.graph.feedEndDate)
                .ifBlank { staged.graph.effectiveEndDate?.format(fmt).orEmpty() }
            return "Aktuálny GVD do $curEnd • Nový od $upStart do $upEnd"
        }
        return if (updatedJustNow) {
            "GVD do $curEnd (aktualizované)"
        } else {
            "GVD do $curEnd (${active.graph.loadDurationMs} ms)"
        }
    }
}

enum class DualSlotUpdateAction {
    KEEP_ACTIVE_AND_STAGE_UPCOMING,
    REPLACE_ACTIVE_KEEP_UPCOMING,
    REPLACE_ACTIVE_CLEAR_UPCOMING
}

/**
 * Pure decision helper determining whether a newly downloaded GTFS feed replaces the active slot
 * or should be staged as [GtfsTimetableSet.upcoming] until its validity period starts.
 */
object GtfsDualSlotPlanner {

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
