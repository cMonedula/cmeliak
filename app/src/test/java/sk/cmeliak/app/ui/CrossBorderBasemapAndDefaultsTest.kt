package sk.cmeliak.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.normalizeSk
import java.io.File

class CrossBorderBasemapAndDefaultsTest {

    private fun assetFile(name: String): File {
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $name from ${File(".").absolutePath}")
    }

    @Test
    fun ceNeighborsAssetContainsCentralEuropeanCountriesWithoutSlovakia() {
        val raw = assetFile("ce_neighbors.json").readText(Charsets.UTF_8)
        val countries = SlovakiaBasemap.parseNeighborCountriesJson(raw)
        val codes = countries.map { it.code }.toSet()

        assertTrue(codes.containsAll(listOf("CZ", "AT", "HU", "PL", "DE", "UA", "CH")))
        assertFalse(codes.contains("SK"))
        assertTrue(countries.all { c -> c.rings.isNotEmpty() && c.rings.all { it.size >= 4 } })

        val cityNames = SlovakiaBasemap.europeanCities.map { it.name }.toSet()
        assertTrue(cityNames.containsAll(listOf("Praha", "Brno", "Wien", "Budapest", "Kraków")))
    }

    @Test
    fun emptyQueryDefaultHubsExcludePersonalVillages() {
        val stopNames = listOf(
            "Bratislava hl.st.",
            "Košice",
            "Žilina",
            "Zvolen osob.st.",
            "Zvolen mesto",
            "Fiľakovo",
            "Lučenec"
        )
        val stops = stopNames.mapIndexed { idx, name ->
            Stop(idx, "stop_$idx", name, normalizeSk(name), 48.5, 19.0)
        }
        val graph = GtfsGraph(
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

        val defaultHubs = graph.searchStops("").map { it.name }
        assertTrue(defaultHubs.contains("Bratislava hl.st."))
        assertTrue(defaultHubs.contains("Košice"))
        assertTrue(defaultHubs.contains("Žilina"))
        assertFalse(defaultHubs.contains("Fiľakovo"))
        assertFalse(defaultHubs.contains("Zvolen mesto"))
    }
}
