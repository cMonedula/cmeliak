package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.JourneyPaginationHelper
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.system.AppShortcutsManager
import sk.cmeliak.app.system.ShortcutKind
import sk.cmeliak.app.tickets.StoredTicket
import java.time.LocalDate

class SearchAndShortcutsTest {

    private fun testJourney(date: LocalDate, depSec: Int, train: String): Journey {
        val a = Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.22, 18.74)
        val b = Stop(1, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.57, 19.12)
        val route = RouteInfo("r_$train", "0", "ZSSK", train, "", "", "E05A00", "FFFFFF")
        val trip = TripInfo(0, "t_$train", route, "DAILY", "Zvolen os.st.", train.substringAfter(' '))
        return Journey(
            date = date,
            legs = listOf(JourneyLeg.TrainLeg(trip, a, b, depSec, depSec + 7200, emptyList()))
        )
    }

    @Test
    fun paginatesEarlierAndLaterJourneysWithoutDuplicates() {
        val d = LocalDate.of(2026, 12, 9)
        val j10 = testJourney(d, 10 * 3600, "R 935")
        val j12 = testJourney(d, 12 * 3600, "R 937")
        val j14 = testJourney(d, 14 * 3600, "R 939")
        val j08 = testJourney(d, 8 * 3600, "R 933")

        val afterEarlier = JourneyPaginationHelper.mergeAndSort(
            existing = listOf(j10, j12),
            incoming = listOf(j08, j10), // j10 duplicate must be deduped
            keepLatest = false
        )
        assertEquals(listOf(8 * 3600, 10 * 3600, 12 * 3600), afterEarlier.map { it.depSec })

        val afterLater = JourneyPaginationHelper.mergeAndSort(
            existing = afterEarlier,
            incoming = listOf(j12, j14),
            maxTotal = 3,
            keepLatest = true
        )
        assertEquals(listOf(10 * 3600, 12 * 3600, 14 * 3600), afterLater.map { it.depSec })
    }

    @Test
    fun stationHistoryMovesMostRecentFirstAndCapsSize() {
        var ids = emptyList<String>()
        listOf("1", "2", "3", "4", "2").forEach { id ->
            ids = StationHistoryHelper.recordStopId(ids, id, maxSize = 3)
        }
        assertEquals(listOf("2", "4", "3"), ids)
    }

    @Test
    fun stationHistoryDeduplicatesPrefixedAndBareStopIds() {
        val afterCz = StationHistoryHelper.recordStopId(
            existing = listOf("cz:5453546", "5410001"),
            stopId = "5453546"
        )
        assertEquals(listOf("5453546", "5410001"), afterCz)

        val afterHist = StationHistoryHelper.recordStopId(
            existing = listOf("hist:5610001", "5453546"),
            stopId = "5610001"
        )
        assertEquals(listOf("5610001", "5453546"), afterHist)
    }

    @Test
    fun czechOnlyGraphSearchStopsReturnsCzechHubsAndBoostsHln() {
        val stops = listOf(
            Stop(0, "5457076", "Praha-Holešovice", normalizeSk("Praha-Holešovice"), 50.10, 14.44),
            Stop(1, "5457016", "Praha hl.n.", normalizeSk("Praha hl.n."), 50.08, 14.43),
            Stop(2, "5457016", "Praha hl.n.", normalizeSk("Praha hl.n."), 50.08, 14.43),
            Stop(3, "5433016", "Brno hl.n.", normalizeSk("Brno hl.n."), 49.19, 16.61)
        )
        val graph = GtfsGraph(
            feedVersion = "cz-2027",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = emptyList(),
            tripStops = emptyList(),
            calendars = emptyMap(),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = emptyList(),
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )

        val defaultHubs = graph.searchStops("")
        assertEquals(listOf("Praha hl.n.", "Brno hl.n."), defaultHubs.map { it.name })

        val prahaMatches = graph.searchStops("praha")
        assertEquals("Praha hl.n.", prahaMatches.first().name)
        assertEquals(prahaMatches.map { it.id }.distinct().size, prahaMatches.size)
    }

    @Test
    fun buildsDynamicShortcutSpecsForUpcomingTicketAndFavoriteRoutes() {
        val now = 1_796_800_000_000L
        val a = Stop(0, "5617915", "Žilina", "zilina", 49.22, 18.74)
        val b = Stop(1, "5610001", "Zvolen os.st.", "zvolen os.st.", 48.57, 19.12)
        val c = Stop(2, "5613206", "Bratislava hl.st.", "bratislava hl.st.", 48.15, 17.10)

        val expired = StoredTicket(
            id = "old",
            title = "Past",
            matrixSize = 23,
            matrixBitsBase64 = "AA==",
            addedAtMillis = now - 10_000L,
            departureEpochMillis = now - 5_000L,
            arrivalEpochMillis = now - 1_000L
        )
        val upcoming = StoredTicket(
            id = "next",
            title = "Žilina → Zvolen os.st.",
            matrixSize = 23,
            matrixBitsBase64 = "AA==",
            addedAtMillis = now - 2_000L,
            departureEpochMillis = now + 3_600_000L,
            arrivalEpochMillis = now + 10_800_000L
        )

        val specs = AppShortcutsManager.buildShortcutSpecs(
            tickets = listOf(expired, upcoming),
            quickRoutes = listOf(a to b, b to c, c to a),
            nowMs = now
        )
        assertEquals(3, specs.size)
        assertEquals(ShortcutKind.NEXT_TICKET, specs[0].kind)
        assertEquals("Žilina → Zvolen os.st.", specs[0].longLabel)
        assertEquals(ShortcutKind.FAVORITE_ROUTE, specs[1].kind)
        assertEquals("5617915", specs[1].originId)
        assertEquals("5610001", specs[1].destId)
        assertTrue(specs[2].kind == ShortcutKind.FAVORITE_ROUTE)
    }
}
