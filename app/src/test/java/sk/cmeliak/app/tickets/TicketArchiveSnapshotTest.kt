package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.ServiceCalendar
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.StopTimeEntry
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.computeRailStats
import sk.cmeliak.app.webview.ZsskWebCacheCleaner
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class TicketArchiveSnapshotTest {

    private fun buildOldTimetable(): GtfsGraph {
        val stops = listOf(
            Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.2266, 18.7469),
            Stop(1, "5617800", "Vrútky", normalizeSk("Vrútky"), 49.1128, 18.9225),
            Stop(2, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.5707, 19.1200)
        )
        val route = RouteInfo(
            id = "R937",
            agencyId = "0",
            agencyName = "ZSSK",
            shortName = "R 937",
            longName = "Fatran",
            desc = "R",
            colorHex = "E05A00",
            textColorHex = "FFFFFF"
        )
        val trip = TripInfo(
            index = 0,
            id = "T937_OLD",
            route = route,
            serviceId = "DAILY",
            headsign = "Zvolen os.st.",
            shortName = "937"
        )
        val depSec = 11 * 3600 + 50 * 60
        val midSec = 12 * 3600 + 8 * 60
        val arrSec = 13 * 3600 + 54 * 60
        val stopTimes = listOf(
            StopTimeEntry(0, depSec, depSec, 1),
            StopTimeEntry(1, midSec, midSec + 60, 2),
            StopTimeEntry(2, arrSec, arrSec, 3)
        )
        return GtfsGraph(
            feedVersion = "20261113",
            feedStartDate = "20251214",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(stopTimes),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20251214, 20261212)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 5L
        )
    }

    private fun buildNewTimetableWithChangedSchedule(): GtfsGraph {
        val stops = listOf(
            Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.2266, 18.7469),
            Stop(1, "5610400", "Banská Bystrica", normalizeSk("Banská Bystrica"), 48.7362, 19.1533),
            Stop(2, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.5707, 19.1200)
        )
        val route = RouteInfo(
            id = "R937_NEW",
            agencyId = "0",
            agencyName = "ZSSK",
            shortName = "R 937",
            longName = "Fatran Nový",
            desc = "R",
            colorHex = "E05A00",
            textColorHex = "FFFFFF"
        )
        val trip = TripInfo(
            index = 0,
            id = "T937_NEW",
            route = route,
            serviceId = "DAILY_NEW",
            headsign = "Zvolen os.st.",
            shortName = "937"
        )
        val depSec = 12 * 3600 + 15 * 60
        val midSec = 13 * 3600 + 40 * 60
        val arrSec = 14 * 3600 + 10 * 60
        val stopTimes = listOf(
            StopTimeEntry(0, depSec, depSec, 1),
            StopTimeEntry(1, midSec, midSec + 120, 2),
            StopTimeEntry(2, arrSec, arrSec, 3)
        )
        return GtfsGraph(
            feedVersion = "20270101",
            feedStartDate = "20261213",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(stopTimes),
            calendars = mapOf("DAILY_NEW" to ServiceCalendar("DAILY_NEW", 0b1111111, 20261213, 20271211)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 5L
        )
    }

    @Test
    fun archivedTicketKeepsExactStopsTimesAndStatsWhenOldGtfsIsDeletedOrReplaced() {
        val oldGraph = buildOldTimetable()
        val newGraph = buildNewTimetableWithChangedSchedule()
        val zone = ZoneId.of("Europe/Bratislava")
        val pastDepMs = LocalDate.of(2026, 12, 4).atTime(11, 50).atZone(zone).toInstant().toEpochMilli()
        val pastArrMs = LocalDate.of(2026, 12, 4).atTime(13, 54).atZone(zone).toInstant().toEpochMilli()
        val afterArrivalMs = pastArrMs + 7 * 24 * 3600_000L

        val ticket = StoredTicket(
            id = "ticket-1",
            title = "Žilina → Zvolen os.st.",
            matrixSize = 23,
            matrixBitsBase64 = "AA==",
            addedAtMillis = pastDepMs - 3600_000L,
            documentNumber = "90012345",
            origin = "Žilina",
            destination = "Zvolen os.st.",
            validFromDisplay = "4. 12. 2026 11:50",
            validToDisplay = "4. 12. 2026 13:54",
            departureEpochMillis = pastDepMs,
            arrivalEpochMillis = pastArrMs,
            trainsSummary = "R 937",
            travelClass = "2. trieda",
            legs = listOf(
                ParsedTicketLeg(
                    from = "Žilina",
                    to = "Zvolen os.st.",
                    train = "R 937",
                    info = "2.tr."
                )
            )
        )

        val captured = TicketArchiveSnapshotBuilder.captureSnapshot(ticket, oldGraph, nowMs = pastDepMs)
        assertNotNull(captured)

        val jsonRoundTrip = FrozenTicketRouteSnapshot.fromJson(captured!!.toJson())
        assertNotNull(jsonRoundTrip)
        val archivedTicket = ticket.copy(frozenRoute = jsonRoundTrip)

        // Expired frozen ticket must never be overwritten even by a newer GTFS feed
        assertFalse(
            TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(
                ticket = archivedTicket,
                graph = newGraph,
                nowMs = afterArrivalMs
            )
        )

        // With GTFS completely absent (null) OR replaced by a modified newGraph, itinerary stays identical
        val withoutGraph = ItineraryBuilder.fromTickets(listOf(archivedTicket), graph = null, nowMs = afterArrivalMs)
        val withNewGraph = ItineraryBuilder.fromTickets(listOf(archivedTicket), graph = newGraph, nowMs = afterArrivalMs)

        listOf(withoutGraph, withNewGraph).forEach { model ->
            assertEquals(1, model.legs.size)
            val leg = model.legs.first()
            assertEquals("11:50", leg.depTime)
            assertEquals("13:54", leg.arrTime)
            assertEquals("Fatran", leg.trainName)
            assertEquals(listOf("Žilina", "Vrútky", "Zvolen os.st."), leg.allStops.map { it.name })
        }

        // RailStats must preserve km and polylines even with graph = null or newGraph
        val statsFromOld = computeRailStats(listOf(ticket), graph = oldGraph, nowMs = pastDepMs)
        val statsWithoutGraph = computeRailStats(listOf(archivedTicket), graph = null, nowMs = afterArrivalMs)
        val statsWithNewGraph = computeRailStats(listOf(archivedTicket), graph = newGraph, nowMs = afterArrivalMs)

        assertTrue(statsFromOld.totalKm > 0)
        assertEquals(statsFromOld.totalKm, statsWithoutGraph.totalKm)
        assertEquals(statsFromOld.totalKm, statsWithNewGraph.totalKm)
        assertEquals(statsFromOld.routePolylines.first().size, statsWithoutGraph.routePolylines.first().size)
        assertEquals(statsFromOld.routePolylines.first(), statsWithNewGraph.routePolylines.first())
    }

    @Test
    fun unexpiredTicketRefreshesWhenNewerFeedVersionCoversItsTravelDate() {
        val futureDepMs = LocalDate.of(2026, 12, 20).atTime(12, 15)
            .atZone(ZoneId.of("Europe/Bratislava")).toInstant().toEpochMilli()
        val futureArrMs = futureDepMs + 2 * 3600_000L
        val beforeTravelMs = LocalDate.of(2026, 12, 14).atTime(9, 0)
            .atZone(ZoneId.of("Europe/Bratislava")).toInstant().toEpochMilli()

        val initialGraph = buildNewTimetableWithChangedSchedule().copy(feedVersion = "20261213")
        val updatedGraph = buildNewTimetableWithChangedSchedule().copy(feedVersion = "20261219")

        val futureTicket = StoredTicket(
            id = "ticket-future",
            title = "Žilina → Zvolen os.st.",
            matrixSize = 23,
            matrixBitsBase64 = "AA==",
            addedAtMillis = beforeTravelMs,
            origin = "Žilina",
            destination = "Zvolen os.st.",
            departureEpochMillis = futureDepMs,
            arrivalEpochMillis = futureArrMs,
            trainsSummary = "R 937"
        )
        val initialSnap = TicketArchiveSnapshotBuilder.captureSnapshot(futureTicket, initialGraph, beforeTravelMs)
        val frozenFuture = futureTicket.copy(frozenRoute = initialSnap)

        assertTrue(
            TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(
                ticket = frozenFuture,
                graph = updatedGraph,
                nowMs = beforeTravelMs
            )
        )
    }

    @Test
    fun formatsFreedCacheBytesInSlovakNotation() {
        assertEquals("512 B", ZsskWebCacheCleaner.formatBytesSk(512L, SlovakDateFormat.SK_LOCALE))
        assertEquals("256 KB", ZsskWebCacheCleaner.formatBytesSk(256L * 1024L, SlovakDateFormat.SK_LOCALE))
        assertEquals("1,5 MB", ZsskWebCacheCleaner.formatBytesSk((1.5 * 1024.0 * 1024.0).toLong(), SlovakDateFormat.SK_LOCALE))
        assertEquals("1.5 MB", ZsskWebCacheCleaner.formatBytesSk((1.5 * 1024.0 * 1024.0).toLong(), Locale.US))
    }
}
