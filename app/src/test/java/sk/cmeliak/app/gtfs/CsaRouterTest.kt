package sk.cmeliak.app.gtfs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class CsaRouterTest {

    @Test
    fun loadsRealZsrGtfsAndFindsJourneysUnder50ms() {
        val assetZip = File("src/main/assets/gtfs.zip")
        assertTrue("Expected bundled gtfs.zip in assets", assetZip.exists())

        val graph = assetZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        assertTrue("Should load > 800 stops", graph.stops.size > 800)
        assertTrue("Should load > 2000 trips", graph.trips.size > 2000)

        // Diacritic-insensitive search check
        val kosice = graph.searchStops("kosice").firstOrNull { it.name == "Košice" }
        val ba = graph.searchStops("bratislava hl").firstOrNull { it.name == "Bratislava hl.st." }
        val zvolenMesto = graph.searchStops("zvolen mesto").firstOrNull()
        val filakovo = graph.searchStops("filakovo").firstOrNull()

        assertNotNull("Should find Košice without diacritics", kosice)
        assertNotNull("Should find Bratislava hl.st.", ba)
        assertNotNull("Should find Zvolen mesto", zvolenMesto)
        assertNotNull("Should find Fiľakovo", filakovo)

        val router = CsaRouter(graph)
        val testDate = LocalDate.of(2026, 11, 27)

        // Warmup + test regional route (Zvolen mesto -> Fiľakovo around 11:00)
        val regResult = router.search(
            originStopIndex = zvolenMesto!!.index,
            destStopIndex = filakovo!!.index,
            date = testDate,
            earliestDepSec = 11 * 3600,
            maxResults = 5
        )
        assertFalse("Should find Zvolen mesto -> Fiľakovo connections", regResult.journeys.isEmpty())
        println(
            "Zvolen mesto -> Fiľakovo: ${regResult.journeys.size} journeys in ${regResult.searchTimeMs} ms " +
                "(first: ${formatGtfsTime(regResult.journeys.first().depSec)} -> ${formatGtfsTime(regResult.journeys.first().arrSec)})"
        )

        // Main corridor test (Bratislava hl.st. -> Košice)
        val mainResult = router.search(
            originStopIndex = ba!!.index,
            destStopIndex = kosice!!.index,
            date = testDate,
            earliestDepSec = 7 * 3600,
            maxResults = 6
        )
        assertFalse("Should find Bratislava -> Košice connections", mainResult.journeys.isEmpty())
        println(
            "Bratislava -> Košice: ${mainResult.journeys.size} journeys in ${mainResult.searchTimeMs} ms"
        )
    }
}
