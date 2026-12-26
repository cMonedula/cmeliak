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

    @Test
    fun autoCheckPolicyLevelsEnforceNetworkAndThrottleRules() {
        assertEquals(GtfsAutoCheckPolicy.OFF, GtfsAutoCheckPolicy.fromLevel(0))
        assertEquals(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY, GtfsAutoCheckPolicy.fromLevel(1))
        assertEquals(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK, GtfsAutoCheckPolicy.fromLevel(2))
        assertEquals(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY, GtfsAutoCheckPolicy.fromLevel(3))
        assertEquals(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK, GtfsAutoCheckPolicy.fromLevel(4))
        assertEquals(GtfsAutoCheckPolicy.OFF, GtfsAutoCheckPolicy.fromLevel(-5))
        assertEquals(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK, GtfsAutoCheckPolicy.fromLevel(99))

        assertEquals(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY, GtfsAutoCheckPolicy.fromLegacyBlockMobile(true))
        assertEquals(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK, GtfsAutoCheckPolicy.fromLegacyBlockMobile(false))
        assertEquals(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY, GtfsAutoCheckPolicy.fromId("check_wifi"))
        assertEquals(GtfsAutoCheckPolicy.DEFAULT, GtfsAutoCheckPolicy.fromId("unknown"))

        assertFalse(GtfsAutoCheckPolicy.OFF.checksForUpdates)
        assertFalse(GtfsAutoCheckPolicy.OFF.allowsCheckOnMobileData)
        assertFalse(GtfsAutoCheckPolicy.OFF.autoDownloads)
        assertFalse(GtfsAutoCheckPolicy.OFF.allowsAutoDownloadOnMobileData)

        assertTrue(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.checksForUpdates)
        assertFalse(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.allowsCheckOnMobileData)
        assertFalse(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.autoDownloads)
        assertFalse(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.allowsAutoDownloadOnMobileData)

        assertTrue(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.checksForUpdates)
        assertTrue(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.allowsCheckOnMobileData)
        assertFalse(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.autoDownloads)
        assertFalse(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.allowsAutoDownloadOnMobileData)

        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.checksForUpdates)
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.allowsCheckOnMobileData)
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.autoDownloads)
        assertFalse(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.allowsAutoDownloadOnMobileData)

        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.checksForUpdates)
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.allowsCheckOnMobileData)
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.autoDownloads)
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.allowsAutoDownloadOnMobileData)

        // Monotone network permission matrix (Wi-Fi vs mobile data)
        assertFalse(GtfsAutoCheckPolicy.OFF.permitsCheckOnNetwork(false))
        assertFalse(GtfsAutoCheckPolicy.OFF.permitsCheckOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.permitsCheckOnNetwork(false))
        assertFalse(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.permitsCheckOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.permitsCheckOnNetwork(false))
        assertTrue(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.permitsCheckOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.permitsCheckOnNetwork(false))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.permitsCheckOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.permitsCheckOnNetwork(false))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.permitsCheckOnNetwork(true))

        assertFalse(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.permitsAutoDownloadOnNetwork(false))
        assertFalse(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.permitsAutoDownloadOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.permitsAutoDownloadOnNetwork(false))
        assertFalse(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.permitsAutoDownloadOnNetwork(true))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.permitsAutoDownloadOnNetwork(false))
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK.permitsAutoDownloadOnNetwork(true))

        val nowMs = 1_700_000_000_000L
        assertFalse(GtfsAutoCheckPolicy.OFF.shouldCheckNow(false, 0L, nowMs, isActiveExpired = true))
        assertFalse(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.shouldCheckNow(true, 0L, nowMs, isActiveExpired = true))
        assertTrue(GtfsAutoCheckPolicy.CHECK_WIFI_ONLY.shouldCheckNow(false, 0L, nowMs, isActiveExpired = false))
        assertTrue(GtfsAutoCheckPolicy.CHECK_ANY_NETWORK.shouldCheckNow(true, 0L, nowMs, isActiveExpired = false))
        // Level 3 checks on mobile data (notifies) while auto-downloading only on Wi-Fi
        assertTrue(GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.shouldCheckNow(true, 0L, nowMs, isActiveExpired = false))
        // 24h normal interval vs 3h expired retry interval
        assertFalse(
            GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.shouldCheckNow(
                isMeteredOrMobile = false,
                lastCheckEpochMs = nowMs - 4L * 3600_000L,
                nowMs = nowMs,
                isActiveExpired = false
            )
        )
        assertTrue(
            GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.shouldCheckNow(
                isMeteredOrMobile = false,
                lastCheckEpochMs = nowMs - 4L * 3600_000L,
                nowMs = nowMs,
                isActiveExpired = true
            )
        )
        assertTrue(
            GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY.shouldCheckNow(
                isMeteredOrMobile = false,
                lastCheckEpochMs = nowMs - 25L * 3600_000L,
                nowMs = nowMs,
                isActiveExpired = false
            )
        )

        assertTrue(GtfsRepository.shouldBlockUpdateForNetwork(GtfsUpdateOrigin.AUTO, GtfsAutoCheckPolicy.CHECK_ANY_NETWORK, false))
        assertTrue(GtfsRepository.shouldBlockUpdateForNetwork(GtfsUpdateOrigin.AUTO, GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY, true))
        assertFalse(GtfsRepository.shouldBlockUpdateForNetwork(GtfsUpdateOrigin.AUTO, GtfsAutoCheckPolicy.AUTO_UPDATE_WIFI_ONLY, false))
        assertFalse(GtfsRepository.shouldBlockUpdateForNetwork(GtfsUpdateOrigin.AUTO, GtfsAutoCheckPolicy.AUTO_UPDATE_ANY_NETWORK, true))
        assertFalse(GtfsRepository.shouldBlockUpdateForNetwork(GtfsUpdateOrigin.MANUAL, GtfsAutoCheckPolicy.OFF, true))
    }

    @Test
    fun effectiveFeedHeaderFallsBackToCalendarDatesAndEvictsExpiredDownload() {
        val today = LocalDate.of(2026, 12, 25)
        val oldDownloadedWithoutFeedInfo = buildTestGraph(
            feedStartDate = "",
            feedEndDate = "",
            calendars = mapOf(
                "OLD" to ServiceCalendar("OLD", 0b1111111, 20251214, 20261212)
            )
        )
        val bundledCurrent = GtfsFeedHeader("20261211", "20261213", "20271211")
        val effectiveHeader = oldDownloadedWithoutFeedInfo.toEffectiveFeedHeader()

        assertEquals("20251214", effectiveHeader.feedStartDate)
        assertEquals("20261212", effectiveHeader.feedEndDate)
        assertEquals(
            BundledComparisonDecision.USE_BUNDLED_AND_DELETE_DOWNLOADED,
            GtfsDualSlotPlanner.decideDownloadedVsBundled(effectiveHeader, bundledCurrent, today)
        )
    }

    @Test
    fun standaloneCzechNormalizationPrefixesMinorCarriersAndSupportsFlexibleStopLookup() {
        val pardubice = Stop(0, "5458378", "Pardubice hl.n.", normalizeSk("Pardubice hl.n."), 50.032, 15.756)
        val gwRoute = RouteInfo("r1", "3252", "GW Train", "Os 18400", "GW Train Regio", "", "FFFFFF", "000000")
        val gwTrip = TripInfo(0, "t1", gwRoute, "S1", "Hradec Králové hl.n.", "18400")
        val unknownRoute = RouteInfo("r2", "9999", "Nový Dopravce", "Os 19999", "Nový Dopravce", "", "FFFFFF", "000000")
        val unknownTrip = TripInfo(1, "t2", unknownRoute, "S1", "Pardubice hl.n.", "19999")
        val rawCz = GtfsGraph(
            feedVersion = "cz-2027",
            feedEndDate = "20271211",
            stops = listOf(pardubice),
            stopIdToIndex = mapOf(pardubice.id to 0),
            trips = listOf(gwTrip, unknownTrip),
            tripStops = listOf(
                listOf(StopTimeEntry(0, 8 * 3600, 8 * 3600, 1)),
                listOf(StopTimeEntry(0, 9 * 3600, 9 * 3600, 1))
            ),
            calendars = mapOf("S1" to ServiceCalendar("S1", 0b1111111, 20261213, 20271211)),
            addedDates = mapOf(20261224 to setOf("S1")),
            removedDates = mapOf(20261225 to setOf("S1")),
            footpaths = listOf(emptyList()),
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )

        val norm = GtfsGraphMerger.normalizeStandaloneCzech(rawCz)
        val normTrip = norm.trips[0]
        val normUnknown = norm.trips[1]
        assertEquals("cz:t1", normTrip.id)
        assertEquals("cz:S1", normTrip.serviceId)
        assertEquals("cz:r1", normTrip.route.id)
        assertEquals("cz:3252", normTrip.route.agencyId)
        assertTrue(norm.isServiceActive("cz:S1", LocalDate.of(2026, 12, 24)))
        assertFalse(norm.isServiceActive("cz:S1", LocalDate.of(2026, 12, 25)))
        assertEquals(sk.cmeliak.app.trip.Carrier.GW_TRAIN, sk.cmeliak.app.trip.Carrier.detect(normTrip.route, "Os 18400"))
        assertEquals("cz:9999", normUnknown.route.agencyId)
        assertEquals(sk.cmeliak.app.trip.Carrier.CD, sk.cmeliak.app.trip.Carrier.detect(normUnknown.route, "Os 19999"))

        // Idempotent when called twice
        val normTwice = GtfsGraphMerger.normalizeStandaloneCzech(norm)
        assertEquals("cz:3252", normTwice.trips.first().route.agencyId)
        assertEquals("cz:t1", normTwice.trips.first().id)

        // Stop ID remains bare UIC while flexible lookup matches both prefixed and bare IDs
        assertEquals("5458378", norm.stops.first().id)
        assertEquals(pardubice.id, norm.findStopByIdFlexible("5458378")?.id)
        assertEquals(pardubice.id, norm.findStopByIdFlexible("cz:5458378")?.id)

        // Feed info text reflects disabled SK state rather than Czech end date
        val czOnlySet = GtfsTimetableSet(
            active = LoadedTimetable(norm, CsaRouter(norm)),
            skActiveHeader = null,
            czActiveHeader = norm.toFeedHeader()
        )
        assertEquals("Vypnuté • zapnutím sa obnoví slovenský grafikon ŽSR", czOnlySet.formatFeedInfoText(slovakEnabled = false))
    }
}
