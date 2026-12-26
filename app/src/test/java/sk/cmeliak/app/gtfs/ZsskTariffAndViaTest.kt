package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.trip.Carrier
import java.time.LocalDate
import kotlin.math.abs

class ZsskTariffAndViaTest {

    @Test
    fun carrierDetectionMatchesSlovakAndCrossBorderCarriers() {
        assertEquals(
            Carrier.OEBB,
            Carrier.detect(agencyId = "0", trainCode = "RRR 7765", routeDesc = "Wien Hbf-Bratislava-Petržalka")
        )
        assertEquals(
            Carrier.MAV,
            Carrier.detect(agencyId = "0", trainCode = "RRR 1354", routeDesc = "Hegyeshalom-Bratislava-N.Mesto")
        )
        assertEquals(
            Carrier.ZSSK,
            Carrier.detect(agencyId = "0", trainCode = "Os 3037", routeDesc = "Bratislava-N.Mesto-Trnava")
        )
        assertEquals(
            Carrier.REGIOJET,
            Carrier.detect(agencyId = "1", agencyName = "RegioJet,a.s.", trainCode = "RJ 1003")
        )
        assertEquals(
            Carrier.LEO_EXPRESS,
            Carrier.detect(agencyId = "4", agencyName = "Leo Express Slovensko s.r.o.", trainCode = "REX 1431")
        )
        assertEquals(
            Carrier.CD,
            Carrier.detect(agencyId = "0", trainCode = "rj 270", routeLongName = "METROPOLITAN", routeDesc = "Budapest-Praha hl.n.")
        )
        assertEquals(
            Carrier.LEO_EXPRESS,
            Carrier.detect(agencyId = "3", agencyName = "Leo Express Slovensko s.r.o.", trainCode = "REX 1431")
        )
        assertEquals(
            Carrier.ZSSK,
            Carrier.detect(agencyId = "3", agencyName = "", trainCode = "Os 33295")
        )
        assertEquals(
            Carrier.TREZ,
            Carrier.detect(agencyId = "3", agencyName = "Trenčianska elektrická železnica, n.o.", trainCode = "Os 33295")
        )
        assertEquals(
            Carrier.ARRIVA,
            Carrier.detect(agencyId = "cz:3189", agencyName = "Arriva", trainCode = "R 1071")
        )
        assertEquals(
            Carrier.ARRIVA,
            Carrier.detect(agencyId = "cz:3189", agencyName = "ARRIVA vlaky s.r.o.", trainCode = "R 1071")
        )
        assertNotEquals(Carrier.CD.brandBgArgb, Carrier.ARRIVA.brandBgArgb)
    }

    @Test
    fun zsskSecondClassTariffMatchesKnownBenchmarks() {
        assertEquals(0.50, ZsskTariffCalculator.estimatePriceEur(5, ZsskDiscountProfile.STANDARD), 0.01)
        assertEquals(2.75, ZsskTariffCalculator.estimatePriceEur(50, ZsskDiscountProfile.STANDARD), 0.05)
        assertEquals(5.25, ZsskTariffCalculator.estimatePriceEur(100, ZsskDiscountProfile.STANDARD), 0.05)
        assertEquals(2.63, ZsskTariffCalculator.estimatePriceEur(100, ZsskDiscountProfile.STUDENT_HALF), 0.05)
        assertEquals(0.0, ZsskTariffCalculator.estimatePriceEur(100, ZsskDiscountProfile.FREE), 0.001)
    }

    @Test
    fun nonZsskCarrierReturnsDistanceWithoutZsskPrice() {
        val ba = Stop(0, "5613206", "Bratislava hl.st.", "bratislava hl.st.", 48.158, 17.106)
        val za = Stop(1, "5617915", "Žilina", "zilina", 49.227, 18.746)
        val rjRoute = RouteInfo("r1", "RJ", "RegioJet", "RJ 1003", "RegioJet", "", "FFC107", "000000")
        val trip = TripInfo(0, "t1", rjRoute, "S1", "Košice", "1003")
        val leg = JourneyLeg.TrainLeg(
            trip = trip,
            fromStop = ba,
            toStop = za,
            depSec = 8 * 3600,
            arrSec = 10 * 3600,
            intermediateStops = listOf(IntermediateStop(za, 10 * 3600, 10 * 3600))
        )
        val est = ZsskTariffCalculator.estimateForJourney(Journey(LocalDate.of(2026, 6, 1), listOf(leg)), ZsskDiscountProfile.STANDARD)
        assertNull(est.estimatedPriceEur)
        assertTrue(est.estimatedKm in 180..220)
        assertTrue(est.formatChipText().contains("km"))
    }

    @Test
    fun viaRoutingPreservesThroughTrainAndStitchesTransferRoutes() {
        val stops = listOf(
            Stop(0, "5600001", "A", "a", 48.0, 17.0),
            Stop(1, "5600002", "VIA", "via", 48.5, 18.0),
            Stop(2, "5600003", "B_FAST", "b_fast", 48.6, 18.5),
            Stop(3, "5600004", "C", "c", 49.0, 19.0)
        )
        val zsskRoute = RouteInfo("r1", "ZSSK", "ZSSK", "R 601", "Expres", "", "FF671F", "FFFFFF")
        val localRoute1 = RouteInfo("r2", "ZSSK", "ZSSK", "Os 101", "Os", "", "2E7D32", "FFFFFF")
        val localRoute2 = RouteInfo("r3", "ZSSK", "ZSSK", "Os 202", "Os", "", "2E7D32", "FFFFFF")

        val trips = listOf(
            // Trip 0: fast A -> B_FAST -> C (skips VIA)
            TripInfo(0, "t_fast", zsskRoute, "ALL", "C", "601"),
            // Trip 1: through-train A -> VIA -> C (passes VIA directly!)
            TripInfo(1, "t_through", zsskRoute, "ALL", "C", "603"),
            // Trip 2 + 3: transfer route A -> VIA, then VIA -> C
            TripInfo(2, "t_leg1", localRoute1, "ALL", "VIA", "101"),
            TripInfo(3, "t_leg2", localRoute2, "ALL", "C", "202")
        )
        val tripStops = listOf(
            listOf(
                StopTimeEntry(0, 8 * 3600, 8 * 3600, 1),
                StopTimeEntry(2, 8 * 3600 + 1800, 8 * 3600 + 1800, 2),
                StopTimeEntry(3, 9 * 3600, 9 * 3600, 3)
            ),
            listOf(
                StopTimeEntry(0, 9 * 3600, 9 * 3600, 1),
                StopTimeEntry(1, 9 * 3600 + 1800, 9 * 3600 + 1860, 2),
                StopTimeEntry(3, 10 * 3600 + 1800, 10 * 3600 + 1800, 3)
            ),
            listOf(
                StopTimeEntry(0, 7 * 3600, 7 * 3600, 1),
                StopTimeEntry(1, 7 * 3600 + 1800, 7 * 3600 + 1800, 2)
            ),
            listOf(
                StopTimeEntry(1, 7 * 3600 + 2400, 7 * 3600 + 2400, 1),
                StopTimeEntry(3, 8 * 3600 + 2400, 8 * 3600 + 2400, 2)
            )
        )
        val cal = mapOf("ALL" to ServiceCalendar("ALL", 0b1111111, 20260101, 20261231))
        val graph = GtfsGraph(
            feedVersion = "test",
            feedEndDate = "2026-12-31",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = cal,
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
        val router = CsaRouter(graph)
        val date = LocalDate.of(2026, 6, 1)

        // With VIA = 1: should find transfer route (07:00) AND through-train (09:00, merged into 1 direct leg!), skipping t_fast (08:00)
        val res = router.search(
            originStopIndex = 0,
            destStopIndex = 3,
            date = date,
            earliestDepSec = 6 * 3600,
            viaStopIndex = 1
        )
        assertEquals(2, res.journeys.size)
        val first = res.journeys[0]
        assertEquals(7 * 3600, first.depSec)
        assertEquals(1, first.transfersCount)

        val second = res.journeys[1]
        assertEquals(9 * 3600, second.depSec)
        assertEquals(0, second.transfersCount) // Merged seamlessly without a fake transfer at VIA!

        // Direct-only + VIA = 1: should return ONLY the through-train (09:00)
        val directVia = router.search(
            originStopIndex = 0,
            destStopIndex = 3,
            date = date,
            earliestDepSec = 6 * 3600,
            directOnly = true,
            viaStopIndex = 1
        )
        assertEquals(1, directVia.journeys.size)
        assertNotNull(directVia.journeys.firstOrNull { it.depSec == 9 * 3600 })
    }

    @Test
    fun estimateRailKmIncludesMissingToStopAndMatchesCurvedTrackAcrossStopDensities() {
        val stopA = Stop(0, "s0", "Start", "start", 48.00, 17.00)
        val stopMid1 = Stop(1, "s1", "Mid1", "mid1", 48.05, 17.02)
        val stopMid2 = Stop(2, "s2", "Mid2", "mid2", 48.08, 17.05)
        val stopB = Stop(3, "s3", "End", "end", 48.10, 17.10)
        val osRoute = RouteInfo("rOs", "0", "ZSSK", "Os 101", "Os", "", "2E7D32", "FFFFFF")
        val rRoute = RouteInfo("rR", "0", "ZSSK", "R 601", "R", "", "E05A00", "FFFFFF")
        val osTrip = TripInfo(0, "tOs", osRoute, "S", "End", "101")
        val rTrip = TripInfo(1, "tR", rRoute, "S", "End", "601")

        // Defensively includes final hop even when caller passed intermediateStops without toStop
        val incompleteLeg = JourneyLeg.TrainLeg(
            trip = osTrip,
            fromStop = stopA,
            toStop = stopB,
            depSec = 8 * 3600,
            arrSec = 8 * 3600 + 1800,
            intermediateStops = listOf(IntermediateStop(stopMid1, 8 * 3600 + 600, 8 * 3600 + 600))
        )
        val completeLeg = incompleteLeg.copy(
            intermediateStops = listOf(
                IntermediateStop(stopMid1, 8 * 3600 + 600, 8 * 3600 + 600),
                IntermediateStop(stopB, 8 * 3600 + 1800, 8 * 3600 + 1800)
            )
        )
        assertEquals(
            ZsskTariffCalculator.estimateRailKmForLeg(completeLeg),
            ZsskTariffCalculator.estimateRailKmForLeg(incompleteLeg)
        )

        // Synthetic curved rail edge: Os stops at every curve vertex, R skips intermediate stops
        val railJson = """
            {
              "v": 1,
              "source": "test",
              "nodes": [480000, 170000, 481000, 171000],
              "edges": [
                [0, 1, 14500, 1, [480500, 170200, 480800, 170500]]
              ]
            }
        """.trimIndent()
        val railGraph = RailTrackNetwork.parse(railJson)

        val osFull = JourneyLeg.TrainLeg(
            trip = osTrip,
            fromStop = stopA,
            toStop = stopB,
            depSec = 9 * 3600,
            arrSec = 9 * 3600 + 1800,
            intermediateStops = listOf(
                IntermediateStop(stopMid1, 9 * 3600 + 600, 9 * 3600 + 600),
                IntermediateStop(stopMid2, 9 * 3600 + 1200, 9 * 3600 + 1200),
                IntermediateStop(stopB, 9 * 3600 + 1800, 9 * 3600 + 1800)
            )
        )
        val rExpress = JourneyLeg.TrainLeg(
            trip = rTrip,
            fromStop = stopA,
            toStop = stopB,
            depSec = 9 * 3600,
            arrSec = 9 * 3600 + 1200,
            intermediateStops = listOf(
                IntermediateStop(stopB, 9 * 3600 + 1200, 9 * 3600 + 1200)
            )
        )
        val osTrackKm = ZsskTariffCalculator.estimateRailKmForLeg(osFull, railGraph)
        val rTrackKm = ZsskTariffCalculator.estimateRailKmForLeg(rExpress, railGraph)
        assertTrue("Expected Os and R on the same curved track to match closely ($osTrackKm vs $rTrackKm)", abs(osTrackKm - rTrackKm) <= 1)
    }

    @Test
    fun carrierDetectionMatchesAllCzechAndCrossBorderCarriersWithoutAgencyPrefix() {
        val cases = listOf(
            "GW Train Regio" to Carrier.GW_TRAIN,
            "GW Train" to Carrier.GW_TRAIN,
            "Die Länderbahn" to Carrier.TRILEX,
            "Trilex" to Carrier.TRILEX,
            "KŽC Doprava" to Carrier.KZC,
            "KŽC" to Carrier.KZC,
            "AŽD Praha" to Carrier.AZD,
            "AŽD" to Carrier.AZD,
            "Jindřichohradecké místní dráhy" to Carrier.JHMD,
            "JHMD" to Carrier.JHMD,
            "Slezské zemské dráhy" to Carrier.SZD,
            "SZD" to Carrier.SZD,
            "Zubačka" to Carrier.ZUBACKA,
            "Railway Capital" to Carrier.RAILWAY_CAPITAL,
            "Výtopna Zdice" to Carrier.VYTOPNA_ZDICE,
            "MBM rail" to Carrier.MBM_RAIL,
            "CityRail, a.s." to Carrier.CITY_RAIL,
            "CityRail" to Carrier.CITY_RAIL,
            "Rail system, s.r.o." to Carrier.RAIL_SYSTEM,
            "Rail system" to Carrier.RAIL_SYSTEM,
            "Gepard Express" to Carrier.GEPARD_EXPRESS,
            "DB Fernverkehr" to Carrier.DB,
            "DB" to Carrier.DB,
            "Agilis / DB Regio" to Carrier.AGILIS,
            "agilis" to Carrier.AGILIS,
            "PKP Intercity" to Carrier.PKP_IC,
            "PKP IC" to Carrier.PKP_IC,
            "Koleje Śląskie" to Carrier.KOLEJE_SLASKIE,
            "KŚ" to Carrier.KOLEJE_SLASKIE,
            "European Sleeper" to Carrier.EUROPEAN_SLEEPER,
            "České dráhy / Erzgebirgsbahn" to Carrier.CD,
            "České dráhy / alex" to Carrier.CD
        )
        for ((agencyName, expected) in cases) {
            assertEquals(
                "Expected $agencyName to resolve to $expected",
                expected,
                Carrier.detect(agencyId = "", agencyName = agencyName)
            )
        }
    }
}
