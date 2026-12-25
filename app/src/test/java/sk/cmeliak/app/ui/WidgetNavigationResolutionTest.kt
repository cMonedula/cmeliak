package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.normalizeSk

class WidgetNavigationResolutionTest {

    private fun testGraph(stops: List<Stop>): GtfsGraph = GtfsGraph(
        feedVersion = "test",
        feedEndDate = "20261231",
        stops = stops,
        stopIdToIndex = stops.associate { it.id to it.index },
        trips = emptyList(),
        tripStops = emptyList(),
        calendars = emptyMap(),
        addedDates = emptyMap(),
        removedDates = emptyMap(),
        footpaths = List(stops.size) { emptyList() },
        loadDurationMs = 0L
    )

    private val za = Stop(0, "5617915", "Žilina", normalizeSk("Žilina"), 49.2231, 18.7394)
    private val zv = Stop(1, "5610001", "Zvolen os.st.", normalizeSk("Zvolen os.st."), 48.5762, 19.1371)
    private val ba = Stop(2, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.1486, 17.1077)
    private val ke = Stop(3, "5616000", "Košice", normalizeSk("Košice"), 48.7164, 21.2611)

    @Test
    fun favoriteRouteResolvesByExactIds() {
        val graph = testGraph(listOf(za, zv, ba, ke))
        val res = resolveWidgetFavoriteRoute(
            graph = graph,
            originId = za.id,
            destId = ba.id,
            originName = "Košice",
            destName = "Zvolen os.st."
        )
        assertNotNull(res)
        assertEquals(za, res!!.first)
        assertEquals(ba, res.second)
    }

    @Test
    fun favoriteRouteFallsBackToNamesWhenIdsAreStaleOrBlank() {
        val graph = testGraph(listOf(za, zv, ba, ke))
        val res = resolveWidgetFavoriteRoute(
            graph = graph,
            originId = "stale_id_1",
            destId = "",
            originName = "Žilina",
            destName = "Košice"
        )
        assertNotNull(res)
        assertEquals(za, res!!.first)
        assertEquals(ke, res.second)
    }

    @Test
    fun favoriteRouteReturnsNullWhenEndpointsMatch() {
        val graph = testGraph(listOf(za, zv, ba))
        assertNull(resolveWidgetFavoriteRoute(graph, za.id, za.id, za.name, za.name))
        assertNull(resolveWidgetFavoriteRoute(graph, "missing", "missing", za.name, za.name))
    }

    @Test
    fun departureRouteMatchesFavoriteOriginThenDestinationReversed() {
        val graph = testGraph(listOf(za, zv, ba, ke))
        val favs = listOf(za to zv, ba to ke)

        val forward = resolveWidgetDepartureRoute(
            graph = graph,
            stationId = za.id,
            stationName = za.name,
            favoriteRoutes = favs,
            currentOrigin = ba,
            currentDestination = ke
        )
        assertEquals(za to zv, forward)

        val reversed = resolveWidgetDepartureRoute(
            graph = graph,
            stationId = ke.id,
            stationName = ke.name,
            favoriteRoutes = favs,
            currentOrigin = za,
            currentDestination = zv
        )
        assertEquals(ke to ba, reversed)
    }

    @Test
    fun departureRouteFallsBackToCurrentDestinationOrSwapsAwayFromOrigin() {
        val graph = testGraph(listOf(za, zv, ba, ke))
        val favs = listOf(za to zv)

        val keepDest = resolveWidgetDepartureRoute(
            graph = graph,
            stationId = ba.id,
            stationName = ba.name,
            favoriteRoutes = favs,
            currentOrigin = za,
            currentDestination = ke
        )
        assertEquals(ba to ke, keepDest)

        val swapAway = resolveWidgetDepartureRoute(
            graph = graph,
            stationId = ba.id,
            stationName = ba.name,
            favoriteRoutes = favs,
            currentOrigin = ke,
            currentDestination = ba
        )
        assertEquals(ba to ke, swapAway)
    }
}
