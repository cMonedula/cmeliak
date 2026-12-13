package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GtfsDualTimetableTest {

    private fun buildTestGraph(
        feedStartDate: String,
        feedEndDate: String,
        stops: List<Stop> = listOf(
            Stop(0, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.57, 19.12),
            Stop(1, "5610002", "Banská Bystrica", normalizeSk("Banská Bystrica"), 48.73, 19.15)
        ),
        calendars: Map<String, ServiceCalendar> = emptyMap()
    ): GtfsGraph {
        return GtfsGraph(
            feedVersion = "${feedStartDate}_${feedEndDate}",
            feedEndDate = feedEndDate,
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = emptyList(),
            tripStops = emptyList(),
            calendars = calendars,
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 12L,
            feedStartDate = feedStartDate
        )
    }

    @Test
    fun stagesFutureTimetableInDecemberAndPreservesCurrent() {
        val dec3 = LocalDate.of(2026, 12, 3)
        val current = buildTestGraph(feedStartDate = "20251214", feedEndDate = "20261212")
        val publishedUpcoming = buildTestGraph(feedStartDate = "20261213", feedEndDate = "20271211")

        assertFalse(current.isFutureOnly(dec3))
        assertTrue(publishedUpcoming.isFutureOnly(dec3))

        val action = GtfsDualSlotPlanner.planUpdate(
            currentActive = current,
            currentUpcoming = null,
            downloaded = publishedUpcoming,
            today = dec3
        )
        assertEquals(DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING, action)
        assertFalse(GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(current, publishedUpcoming, dec3))
    }

    @Test
    fun promotesUpcomingTimetableOnceValidityStarts() {
        val dec12 = LocalDate.of(2026, 12, 12)
        val dec13 = LocalDate.of(2026, 12, 13)
        val current = buildTestGraph(feedStartDate = "20251214", feedEndDate = "20261212")
        val upcoming = buildTestGraph(feedStartDate = "20261213", feedEndDate = "20271211")

        assertFalse(GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(current, upcoming, dec12))
        assertTrue(GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(current, upcoming, dec13))
    }

    @Test
    fun midYearUpdateReplacesActiveAndKeepsStrictlyLaterUpcoming() {
        val dec5 = LocalDate.of(2026, 12, 5)
        val oldCurrent = buildTestGraph(feedStartDate = "20251214", feedEndDate = "20261212")
        val hotfixCurrent = buildTestGraph(feedStartDate = "20251214", feedEndDate = "20261212")
        val stagedUpcoming = buildTestGraph(feedStartDate = "20261213", feedEndDate = "20271211")

        val actionWithFuture = GtfsDualSlotPlanner.planUpdate(
            currentActive = oldCurrent,
            currentUpcoming = stagedUpcoming,
            downloaded = hotfixCurrent,
            today = dec5
        )
        assertEquals(DualSlotUpdateAction.REPLACE_ACTIVE_KEEP_UPCOMING, actionWithFuture)

        val actionWithoutFuture = GtfsDualSlotPlanner.planUpdate(
            currentActive = oldCurrent,
            currentUpcoming = null,
            downloaded = hotfixCurrent,
            today = dec5
        )
        assertEquals(DualSlotUpdateAction.REPLACE_ACTIVE_CLEAR_UPCOMING, actionWithoutFuture)
    }

    @Test
    fun selectsMatchingTimetableByDateAndFormatsDualBanner() {
        val currentGraph = buildTestGraph(feedStartDate = "20251214", feedEndDate = "20261212")
        val upcomingGraph = buildTestGraph(feedStartDate = "20261213", feedEndDate = "20271211")
        val set = GtfsTimetableSet(
            active = LoadedTimetable(currentGraph, CsaRouter(currentGraph)),
            upcoming = LoadedTimetable(upcomingGraph, CsaRouter(upcomingGraph))
        )

        // Outbound on Dec 9 uses current timetable, return on Dec 15 uses upcoming timetable
        assertEquals(currentGraph, set.forDate(LocalDate.of(2026, 12, 9)).graph)
        assertEquals(currentGraph, set.forDate(LocalDate.of(2026, 12, 12)).graph)
        assertEquals(upcomingGraph, set.forDate(LocalDate.of(2026, 12, 13)).graph)
        assertEquals(upcomingGraph, set.forDate(LocalDate.of(2026, 12, 15)).graph)

        val infoText = set.formatFeedInfoText()
        assertEquals("Aktuálny GVD do 12. 12. 2026 • Nový od 13. 12. 2026 do 11. 12. 2027", infoText)
    }

    @Test
    fun resolvesStopIndicesSafelyWhenReorderedInUpcomingGraph() {
        val activeStop = Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.22, 18.74)
        val legacyNamedStop = Stop(1, "9999999", "Zvolen mesto", normalizeSk("Zvolen mesto"), 48.57, 19.13)

        val upcomingStops = listOf(
            Stop(0, "5600000", "Košice", normalizeSk("Košice"), 48.72, 21.26),
            Stop(1, "5610003", "Zvolen mesto", normalizeSk("Zvolen mesto"), 48.57, 19.13),
            Stop(2, "5617915", "Žilina", normalizeSk("Žilina"), 49.22, 18.74)
        )
        val upcomingGraph = buildTestGraph(
            feedStartDate = "20261213",
            feedEndDate = "20271211",
            stops = upcomingStops
        )

        assertEquals(2, upcomingGraph.resolveStopIndex(activeStop))
        assertEquals(1, upcomingGraph.resolveStopIndex(legacyNamedStop))
    }

    @Test
    fun fallsBackToCalendarDatesWhenFeedInfoDatesAreMissing() {
        val calGraph = buildTestGraph(
            feedStartDate = "",
            feedEndDate = "",
            calendars = mapOf(
                "S1" to ServiceCalendar("S1", daysMask = 0b1111111, startDateYmd = 20261213, endDateYmd = 20270630)
            )
        )
        assertEquals(LocalDate.of(2026, 12, 13), calGraph.effectiveStartDate)
        assertEquals(LocalDate.of(2027, 6, 30), calGraph.effectiveEndDate)
        assertTrue(calGraph.isFutureOnly(LocalDate.of(2026, 12, 3)))
        assertFalse(calGraph.coversDate(LocalDate.of(2026, 12, 3)))
        assertTrue(calGraph.coversDate(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun deduplicatesDownloadedVsBundledSafelyWithoutDroppingNewerOrActiveFeeds() {
        val today = LocalDate.of(2026, 12, 5)
        val bundled = GtfsFeedHeader("20261113", "20251214", "20261212")

        // 1. Exact duplicate -> delete redundant downloaded ZIP
        assertEquals(
            BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(bundled, bundled, today)
        )

        // 2. Old expired download vs active bundled -> delete expired download
        val expiredDownload = GtfsFeedHeader("20251101", "20241215", "20251213")
        assertEquals(
            BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(expiredDownload, bundled, today)
        )

        // 3. Same end date, bundled has newer feedVersion -> use bundled
        val olderSamePeriod = GtfsFeedHeader("20261001", "20251214", "20261212")
        assertEquals(
            BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(olderSamePeriod, bundled, today)
        )

        // 4. Downloaded has newer feedVersion -> keep downloaded
        val newerDownload = GtfsFeedHeader("20261201", "20251214", "20261212")
        assertEquals(
            BundledComparisonDecision.KEEP_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(newerDownload, bundled, today)
        )

        // 5. Bundled is future-only while downloaded covers today -> keep downloaded
        val futureBundled = GtfsFeedHeader("20261201", "20261213", "20271211")
        assertEquals(
            BundledComparisonDecision.KEEP_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(bundled, futureBundled, today)
        )
    }

    @Test
    fun mobileDataGuardBlocksOnlyAutoUpdatesAndAlwaysAllowsManual() {
        assertTrue(
            GtfsRepository.shouldBlockUpdateForNetwork(
                origin = GtfsUpdateOrigin.AUTO,
                blockAutoOnMobileData = true,
                isMeteredOrMobile = true
            )
        )
        assertFalse(
            GtfsRepository.shouldBlockUpdateForNetwork(
                origin = GtfsUpdateOrigin.MANUAL,
                blockAutoOnMobileData = true,
                isMeteredOrMobile = true
            )
        )
        assertFalse(
            GtfsRepository.shouldBlockUpdateForNetwork(
                origin = GtfsUpdateOrigin.AUTO,
                blockAutoOnMobileData = false,
                isMeteredOrMobile = true
            )
        )
        assertFalse(
            GtfsRepository.shouldBlockUpdateForNetwork(
                origin = GtfsUpdateOrigin.AUTO,
                blockAutoOnMobileData = true,
                isMeteredOrMobile = false
            )
        )
    }

    @Test
    fun nextDayRolloverWindowMatchesLateNightToNextMorningOnly() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val dec11 = LocalDate.of(2026, 12, 11)
        val dec12 = LocalDate.of(2026, 12, 12)
        val late2320 = 23 * 3600 + 20 * 60

        // 23:20 -> next day 04:45 (wait 5h 25m <= 18h) -> true
        assertTrue(
            JourneyPaginationHelper.isWithinNextDayRolloverWindow(
                searchDate = dec10,
                searchTimeSec = late2320,
                candidateDate = dec11,
                candidateDepSec = 4 * 3600 + 45 * 60
            )
        )
        // 23:20 -> next day 19:00 (wait 19h 40m > 18h) -> false
        assertFalse(
            JourneyPaginationHelper.isWithinNextDayRolloverWindow(
                searchDate = dec10,
                searchTimeSec = late2320,
                candidateDate = dec11,
                candidateDepSec = 19 * 3600
            )
        )
        // Same day -> false
        assertFalse(
            JourneyPaginationHelper.isWithinNextDayRolloverWindow(
                searchDate = dec10,
                searchTimeSec = late2320,
                candidateDate = dec10,
                candidateDepSec = 23 * 3600 + 50 * 60
            )
        )
        // Two days later -> false
        assertFalse(
            JourneyPaginationHelper.isWithinNextDayRolloverWindow(
                searchDate = dec10,
                searchTimeSec = late2320,
                candidateDate = dec12,
                candidateDepSec = 4 * 3600 + 45 * 60
            )
        )
    }
}
