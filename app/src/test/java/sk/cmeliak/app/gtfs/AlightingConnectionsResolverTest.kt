package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AlightingConnectionsResolverTest {

    private fun buildSampleGraph(): GtfsGraph {
        val stops = listOf(
            Stop(0, "ZV", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.57, 19.12),
            Stop(1, "LC", "Lučenec", normalizeSk("Lučenec"), 48.33, 19.67),
            Stop(2, "FI", "Fiľakovo", normalizeSk("Fiľakovo"), 48.27, 19.82),
            Stop(3, "BB", "Banská Bystrica", normalizeSk("Banská Bystrica"), 48.74, 19.15)
        )
        val routeR = RouteInfo("r_r", "ZSSK", "ZSSK", "R 919", "R 919", "", "", "")
        val routeOs1 = RouteInfo("r_os1", "ZSSK", "ZSSK", "Os 6221", "Os 6221", "", "", "")
        val routeOs2 = RouteInfo("r_os2", "ZSSK", "ZSSK", "Os 6223", "Os 6223", "", "", "")
        val routeLate = RouteInfo("r_os3", "ZSSK", "ZSSK", "Os 6299", "Os 6299", "", "", "")

        val trips = listOf(
            TripInfo(0, "t_arr", routeR, "DAILY", "Lučenec", "919"),
            TripInfo(1, "t_tight", routeOs1, "DAILY", "Fiľakovo", "6221"),
            TripInfo(2, "t_safe", routeOs2, "DAILY", "Fiľakovo", "6223"),
            TripInfo(3, "t_too_late", routeLate, "DAILY", "Fiľakovo", "6299")
        )
        val tripStops = listOf(
            listOf(
                StopTimeEntry(0, 10 * 3600, 10 * 3600, 1),
                StopTimeEntry(1, 10 * 3600 + 45 * 60, 10 * 3600 + 50 * 60, 2)
            ),
            listOf(
                StopTimeEntry(1, 10 * 3600 + 55 * 60, 10 * 3600 + 55 * 60, 1),
                StopTimeEntry(2, 11 * 3600 + 15 * 60, 11 * 3600 + 15 * 60, 2)
            ),
            listOf(
                StopTimeEntry(1, 11 * 3600 + 25 * 60, 11 * 3600 + 25 * 60, 1),
                StopTimeEntry(2, 11 * 3600 + 45 * 60, 11 * 3600 + 45 * 60, 2)
            ),
            listOf(
                StopTimeEntry(1, 14 * 3600 + 30 * 60, 14 * 3600 + 30 * 60, 1),
                StopTimeEntry(2, 14 * 3600 + 50 * 60, 14 * 3600 + 50 * 60, 2)
            )
        )
        val calendars = mapOf(
            "DAILY" to ServiceCalendar("DAILY", 0b1111111, 20260101, 20271231)
        )
        return GtfsGraph(
            feedVersion = "test",
            feedEndDate = "20271231",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = calendars,
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
    }

    @Test
    fun resolvesConnectionsAfterAlightingAndRespectsDelayWindow() {
        val graph = buildSampleGraph()
        val date = LocalDate.of(2026, 12, 18)

        val onTime = AlightingConnectionsResolver.resolve(
            graph = graph,
            stationName = "Lučenec",
            tripDate = date,
            arrivalTimeDisplay = "10:45",
            arrivingTrainCodes = setOf("R 919"),
            activeDelayMinutes = 0
        )
        assertNotNull(onTime)
        assertEquals("Lučenec", onTime!!.stationName)
        assertEquals("10:45", onTime.effectiveArrivalDisplay)
        assertEquals(listOf("Os 6221", "Os 6223"), onTime.connections.map { it.trainLabel })
        assertEquals(10, onTime.connections.first().waitMinutes)
        assertTrue(onTime.connections.none { it.trainLabel.contains("919") })

        val delayed = AlightingConnectionsResolver.resolve(
            graph = graph,
            stationName = "Lučenec",
            tripDate = date,
            arrivalTimeDisplay = "10:45",
            arrivingTrainCodes = setOf("R 919"),
            activeDelayMinutes = 20
        )
        assertNotNull(delayed)
        assertEquals("11:05", delayed!!.effectiveArrivalDisplay)
        assertEquals(listOf("Os 6223"), delayed.connections.map { it.trainLabel })
        assertEquals(20, delayed.connections.single().waitMinutes)
    }

    @Test
    fun returnsNullWhenStationOrArrivalTimeMissing() {
        val graph = buildSampleGraph()
        val date = LocalDate.of(2026, 12, 18)
        assertNull(
            AlightingConnectionsResolver.resolve(
                graph = graph,
                stationName = "Neznama stanica",
                tripDate = date,
                arrivalTimeDisplay = "10:45"
            )
        )
        assertNull(
            AlightingConnectionsResolver.resolve(
                graph = graph,
                stationName = "Lučenec",
                tripDate = date,
                arrivalTimeDisplay = "--:--"
            )
        )
    }

    @Test
    fun hidesAlightingConnectionsForArchivedOrPastTrips() {
        val now = 1_800_000_000_000L

        assertFalse(
            AlightingConnectionsResolver.shouldShowForItinerary(
                isArchived = true,
                arrivalEpochMs = now + 3_600_000L,
                nowMs = now
            )
        )
        assertFalse(
            AlightingConnectionsResolver.shouldShowForItinerary(
                isArchived = false,
                arrivalEpochMs = now - 60_000L,
                activeDelayMinutes = 0,
                nowMs = now
            )
        )
        assertTrue(
            AlightingConnectionsResolver.shouldShowForItinerary(
                isArchived = false,
                arrivalEpochMs = now - 600_000L,
                activeDelayMinutes = 20,
                nowMs = now
            )
        )
        assertTrue(
            AlightingConnectionsResolver.shouldShowForItinerary(
                isArchived = false,
                arrivalEpochMs = now + 1_800_000L,
                nowMs = now
            )
        )
        assertTrue(
            AlightingConnectionsResolver.shouldShowForItinerary(
                isArchived = false,
                arrivalEpochMs = 0L,
                nowMs = now
            )
        )
    }
}
