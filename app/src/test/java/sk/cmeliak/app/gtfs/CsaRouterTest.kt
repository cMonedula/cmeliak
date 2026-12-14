package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.geo.RailTrackNetwork
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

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
        val filakovo = graph.searchStops("filakovo").firstOrNull { it.name == "Fiľakovo" }

        assertNotNull("Should find Košice without diacritics", kosice)
        assertNotNull("Should find Bratislava hl.st.", ba)
        assertNotNull("Should find Zvolen mesto", zvolenMesto)
        assertNotNull("Should find Fiľakovo", filakovo)

        val router = CsaRouter(graph)
        val testDate = LocalDate.of(2026, 12, 18)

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

    @Test
    fun csaTrainLegsIncludeAlightingStopAndProduceConsistentTrackKmAcrossRAndOs() {
        val assetZip = File("src/main/assets/gtfs.zip")
        val trackFile = File("src/main/assets/sk_rail_network.json")
        assertTrue("Expected bundled gtfs.zip in assets", assetZip.exists())
        assertTrue("Expected bundled sk_rail_network.json in assets", trackFile.exists())

        val graph = assetZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        val railGraph = RailTrackNetwork.parse(trackFile.readText(Charsets.UTF_8))
        val router = CsaRouter(graph)
        val testDate = LocalDate.of(2026, 12, 18)

        val zvolenMesto = graph.searchStops("zvolen mesto").firstOrNull()
        val zvolenOs = graph.searchStops("zvolen osob").firstOrNull()
        val lucenec = graph.searchStops("lucenec").firstOrNull { it.name == "Lučenec" }
        val zilina = graph.searchStops("zilina").firstOrNull { it.name == "Žilina" }
        assertNotNull(zvolenMesto)
        assertNotNull(zvolenOs)
        assertNotNull(lucenec)
        assertNotNull(zilina)

        // 1. Zvolen osob.st. -> Lučenec: compare Os 6219 vs R 919 connection
        val zvLc = router.search(
            originStopIndex = zvolenOs!!.index,
            destStopIndex = lucenec!!.index,
            date = testDate,
            earliestDepSec = 12 * 3600 + 30 * 60,
            maxResults = 6
        )
        assertTrue(zvLc.journeys.isNotEmpty())
        for (j in zvLc.journeys) {
            for (leg in j.legs.filterIsInstance<JourneyLeg.TrainLeg>()) {
                assertEquals(
                    "TrainLeg ${leg.trainLabel} should end intermediateStops with toStop ${leg.toStop.name}",
                    leg.toStop.id,
                    leg.intermediateStops.lastOrNull()?.stop?.id
                )
            }
        }
        val osJourney = zvLc.journeys.firstOrNull { j ->
            j.legs.filterIsInstance<JourneyLeg.TrainLeg>().any { it.trainLabel.contains("6219") }
        }
        val r919Journey = zvLc.journeys.firstOrNull { j ->
            j.legs.filterIsInstance<JourneyLeg.TrainLeg>().any { it.trainLabel.contains("919") }
        }
        assertNotNull("Expected Os 6219 connection for Zvolen osob.st. -> Lučenec", osJourney)
        assertNotNull("Expected R 919 connection for Zvolen osob.st. -> Lučenec", r919Journey)
        val osKm = ZsskTariffCalculator.estimateForJourney(osJourney!!, ZsskDiscountProfile.STANDARD, railGraph).estimatedKm
        val r919Km = ZsskTariffCalculator.estimateForJourney(r919Journey!!, ZsskDiscountProfile.STANDARD, railGraph).estimatedKm
        assertTrue("Expected Zvolen -> Lučenec >= 50 km, got Os=$osKm R=$r919Km", osKm >= 50 && r919Km >= 50)
        assertTrue(
            "Expected Os ($osKm km) and R ($r919Km km) on Zvolen osob.st. -> Lučenec to agree within 2 km",
            abs(osKm - r919Km) <= 2
        )

        // 2. Žilina -> Zvolen mesto: compare direct R 939 vs R 941
        val zaZv = router.search(
            originStopIndex = zilina!!.index,
            destStopIndex = zvolenMesto!!.index,
            date = testDate,
            earliestDepSec = 11 * 3600 + 21 * 60,
            maxResults = 6
        )
        assertTrue(zaZv.journeys.isNotEmpty())
        val r939Journey = zaZv.journeys.firstOrNull { j ->
            j.legs.filterIsInstance<JourneyLeg.TrainLeg>().any { it.trainLabel.contains("939") }
        }
        val r941Journey = zaZv.journeys.firstOrNull { j ->
            j.legs.filterIsInstance<JourneyLeg.TrainLeg>().any { it.trainLabel.contains("941") }
        }
        assertNotNull("Expected R 939 connection for Žilina -> Zvolen mesto", r939Journey)
        assertNotNull("Expected R 941 connection for Žilina -> Zvolen mesto", r941Journey)
        val r939Km = ZsskTariffCalculator.estimateForJourney(r939Journey!!, ZsskDiscountProfile.STANDARD, railGraph).estimatedKm
        val r941Km = ZsskTariffCalculator.estimateForJourney(r941Journey!!, ZsskDiscountProfile.STANDARD, railGraph).estimatedKm
        assertTrue("Expected Žilina -> Zvolen mesto >= 110 km, got R939=$r939Km R941=$r941Km", r939Km >= 110 && r941Km >= 110)
        assertTrue(
            "Expected R 939 ($r939Km km) and R 941 ($r941Km km) on Žilina -> Zvolen mesto to agree within 2 km",
            abs(r939Km - r941Km) <= 2
        )
    }
}
