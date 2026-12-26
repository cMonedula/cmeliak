package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.tickets.HistoricTrainJsonParser
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.MapFocusMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HistoricTimetableTest {

    private fun buildZip(files: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun gtfsLoaderParsesAgencyUrlAndEmbeddedHistoricEvents() {
        val eventsJson = """
            {
              "format": "cmeliak-historic-events",
              "schemaVersion": 1,
              "events": [
                {
                  "id": "sk-2026-test",
                  "title": "Mikulášska jazda",
                  "kind": "ride",
                  "status": "planned",
                  "carrierId": "historic",
                  "country": "SK",
                  "dates": ["2026-12-05"],
                  "route": [
                    { "name": "Vrútky", "stopId": "5610001", "lat": 49.116, "lon": 18.924 }
                  ],
                  "roundTrip": true,
                  "rollingStock": "498.104 Albatros",
                  "traction": "steam",
                  "organizer": "Albatros klub",
                  "url": "https://www.albatrosklub.sk",
                  "phone": "",
                  "note": "",
                  "timedTripsCount": 0
                }
              ]
            }
        """.trimIndent()

        val zipBytes = buildZip(
            mapOf(
                "routes.txt" to "route_id,agency_id,route_short_name,route_long_name,route_type,route_color,route_text_color\nR_1,hist_sk:historic,MOs 30200,Test,2,1B6B46,FFF4DC\n",
                "agency.txt" to "agency_id,agency_name,agency_url,agency_timezone,agency_lang\nhist_sk:historic,VVUŽ-ŽMSR,https://www.vyhrevna-vrutky.sk,Europe/Bratislava,sk\n",
                "stops.txt" to "stop_id,stop_name,stop_desc,stop_lat,stop_lon\n5610001,Vrútky,,49.116,18.924\n5610002,Kraľovany,,49.154,19.130\n",
                "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nSV_1,0,0,0,0,0,0,0,20261230,20261230\n",
                "calendar_dates.txt" to "service_id,date,exception_type\nSV_1,20261230,1\n",
                "trips.txt" to "route_id,service_id,trip_id,trip_headsign,trip_short_name,wheelchair_accessible\nR_1,SV_1,T_1,Kraľovany,MOs 30200,0\n",
                "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT_1,09:00:00,09:00:00,5610001,1\nT_1,09:20:00,09:20:00,5610002,2\n",
                "feed_info.txt" to "feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version\nTest,https://example.com,sk,20261230,20261230,hist-test\n",
                "historic_events.json" to eventsJson
            )
        )

        val graph = GtfsLoader.loadFromZipStream(ByteArrayInputStream(zipBytes))
        assertEquals("https://www.vyhrevna-vrutky.sk", graph.trips.single().route.agencyUrl)

        val events = GtfsLoader.loadHistoricEventsFromZipStream(ByteArrayInputStream(zipBytes))
        assertEquals(1, events.size)
        assertEquals("sk-2026-test", events.single().id)
        assertEquals("SK", events.single().country)
        assertEquals(listOf(LocalDate.of(2026, 12, 5)), events.single().dates)
    }

    @Test
    fun historicScopeFilteringMergeAndRouterModesWorkEndToEnd() {
        val vrutky = Stop(0, "5610001", "Vrútky", normalizeSk("Vrútky"), 49.116, 18.924)
        val kralovany = Stop(1, "5610002", "Kraľovany", normalizeSk("Kraľovany"), 49.154, 19.130)
        val tanvald = Stop(2, "5470001", "Tanvald", normalizeSk("Tanvald"), 50.737, 15.306)
        val harrachov = Stop(3, "5470002", "Harrachov", normalizeSk("Harrachov"), 50.774, 15.424)

        val regRoute = RouteInfo("rReg", "0", "ZSSK", "Os 7900", "Os", "", "2E7D32", "FFFFFF")
        val skBase = GtfsGraph(
            feedVersion = "sk-2027",
            feedEndDate = "20271211",
            stops = listOf(vrutky, kralovany),
            stopIdToIndex = mapOf(vrutky.id to 0, kralovany.id to 1),
            trips = listOf(TripInfo(0, "tReg", regRoute, "S_REG", "Kraľovany", "7900")),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 8 * 3600, 8 * 3600, 1),
                    StopTimeEntry(1, 8 * 3600 + 1200, 8 * 3600 + 1200, 2)
                )
            ),
            calendars = mapOf("S_REG" to ServiceCalendar("S_REG", 0b1111111, 20261213, 20271211)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = listOf(emptyList(), emptyList()),
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )

        val skHistRoute = RouteInfo("rHSk", "hist_sk:historic", "VVUŽ-ŽMSR", "MOs 30200", "Orava", "", "1B6B46", "FFF4DC", "https://www.vyhrevna-vrutky.sk")
        val czHistRoute = RouteInfo("rHCz", "hist_cz:5258", "Zubačka", "Os 16201", "Zubačka", "", "B53D1E", "FFF6E8", "https://www.zubacka.cz")
        val histCombined = GtfsGraph(
            feedVersion = "hist-20261225",
            feedEndDate = "20271211",
            stops = listOf(vrutky, kralovany, tanvald, harrachov),
            stopIdToIndex = mapOf(vrutky.id to 0, kralovany.id to 1, tanvald.id to 2, harrachov.id to 3),
            trips = listOf(
                TripInfo(0, "tHSk", skHistRoute, "S_HSK", "Kraľovany", "MOs 30200"),
                TripInfo(1, "tHCz", czHistRoute, "S_HCZ", "Harrachov", "16201")
            ),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 9 * 3600, 9 * 3600, 1),
                    StopTimeEntry(1, 9 * 3600 + 1500, 9 * 3600 + 1500, 2)
                ),
                listOf(
                    StopTimeEntry(2, 10 * 3600, 10 * 3600, 1),
                    StopTimeEntry(3, 10 * 3600 + 1500, 10 * 3600 + 1500, 2)
                )
            ),
            calendars = mapOf(
                "S_HSK" to ServiceCalendar("S_HSK", 0, 20261230, 20261230),
                "S_HCZ" to ServiceCalendar("S_HCZ", 0, 20270109, 20270109)
            ),
            addedDates = mapOf(
                20261230 to setOf("S_HSK"),
                20270109 to setOf("S_HCZ")
            ),
            removedDates = emptyMap(),
            footpaths = listOf(emptyList(), emptyList(), emptyList(), emptyList()),
            loadDurationMs = 1L,
            feedStartDate = "20261230"
        )

        val skOnlyHist = GtfsGraphMerger.filterHistoricByScope(histCombined, HistoricCarrierScope.SK_ONLY)
        assertEquals(1, skOnlyHist.trips.size)
        assertEquals("MOs 30200", skOnlyHist.trips.single().route.shortName)
        assertEquals(2, skOnlyHist.stops.size)

        val czOnlyHist = GtfsGraphMerger.filterHistoricByScope(histCombined, HistoricCarrierScope.CZ_ONLY)
        assertEquals(1, czOnlyHist.trips.size)
        assertEquals("Zubačka", czOnlyHist.trips.single().route.agencyName)

        // Merging SK historic reuses existing bare UIC stops (still 2 stops total!)
        val merged = GtfsGraphMerger.mergeHistoric(skBase, skOnlyHist)
        assertEquals(2, merged.stops.size)
        assertEquals(2, merged.trips.size)
        val router = CsaRouter(merged)
        val dec30 = LocalDate.of(2026, 12, 30)
        val dec25 = LocalDate.of(2026, 12, 25)

        // 3-way filter on dec 30: INCLUDE = 2, EXCLUDE = 1 (ZSSK only), ONLY = 1 (historic only)
        assertEquals(2, router.search(0, 1, dec30, 7 * 3600, historicFilterMode = HistoricFilterMode.INCLUDE).journeys.size)
        assertEquals(1, router.search(0, 1, dec30, 7 * 3600, historicFilterMode = HistoricFilterMode.EXCLUDE).journeys.size)
        val onlyRes = router.search(0, 1, dec30, 7 * 3600, historicFilterMode = HistoricFilterMode.ONLY)
        assertEquals(1, onlyRes.journeys.size)
        assertEquals("MOs 30200", (onlyRes.journeys.single().legs.single() as JourneyLeg.TrainLeg).trip.route.shortName)

        // Station-free browse on dec 30 lists historic trip
        val browseAll = router.browseHistoricJourneys(date = dec30)
        assertTrue(browseAll.isHistoricBrowseResult)
        assertEquals(1, browseAll.journeys.size)
        assertEquals(1, router.browseHistoricJourneys(date = dec30, originStopIndex = 0).journeys.size)
        assertTrue(router.browseHistoricJourneys(date = dec25).journeys.isEmpty())

        // Nearest historic date finder jumps from dec 25 -> dec 30 09:00
        val nearest = router.findNearestHistoricDate(startDate = dec25, startDepSec = 0)
        assertEquals(dec30 to 9 * 3600, nearest)

        // Returns null when no matching historic train exists (reversed direction)
        assertNull(router.findNearestHistoricDate(startDate = dec25, startDepSec = 0, originStopIndex = 1, destStopIndex = 0))

        // Saving historic journey record produces valid CUSTOM_FEED_VERSION StoredTicket with CO2 exclusion
        val saved = HistoricTrainJsonParser.fromHistoricJourney(onlyRes.journeys.single())
        assertEquals(HistoricTrainJsonParser.CUSTOM_FEED_VERSION, saved.frozenRoute?.feedVersion)
        assertEquals("historic", saved.carrierId)
        assertTrue(Carrier.fromId(saved.carrierId).excludesFromCo2)
        assertTrue(saved.frozenRoute?.legs?.single()?.stops?.size == 2)
    }

    @Test
    fun historicSecurityValidatorAndMapFocusScopeWorkCorrectly() {
        assertTrue(
            SecurityValidators.isTrustedHistoricGtfsDownloadUrl(
                "https://github.com/cMonedula/cmeliak/releases/download/historic-rail-gtfs-data/historic_rail_gtfs.zip"
            )
        )
        assertFalse(
            SecurityValidators.isTrustedHistoricGtfsDownloadUrl(
                "https://evil.example.com/historic_rail_gtfs.zip"
            )
        )
        assertFalse(
            SecurityValidators.isTrustedHistoricGtfsDownloadUrl(
                "https://github.com/cMonedula/cmeliak/releases/download/other-tag/historic_rail_gtfs.zip"
            )
        )

        assertEquals(
            MapFocusMode.SK_ONLY,
            MapFocusMode.fromEnabledFeeds(false, false, historicEnabled = true, historicScope = HistoricCarrierScope.SK_ONLY)
        )
        assertEquals(
            MapFocusMode.CZ_ONLY,
            MapFocusMode.fromEnabledFeeds(false, false, historicEnabled = true, historicScope = HistoricCarrierScope.CZ_ONLY)
        )
        assertEquals(
            MapFocusMode.CS_BOTH,
            MapFocusMode.fromEnabledFeeds(false, false, historicEnabled = true, historicScope = HistoricCarrierScope.BOTH)
        )
        assertEquals(
            MapFocusMode.CS_BOTH,
            MapFocusMode.fromEnabledFeeds(true, false, historicEnabled = true, historicScope = HistoricCarrierScope.CZ_ONLY)
        )
        assertNotNull(HistoricCarrierScope.fromPref("CZ_ONLY"))
    }

    @Test
    fun sameDayRepeatedHistoricJourneysProduceDistinctDocumentNumbers() {
        val poprad = Stop(0, "5613001", "Poprad-Tatry", normalizeSk("Poprad-Tatry"), 49.059, 20.296)
        val lomnica = Stop(1, "5613002", "Tatranská Lomnica", normalizeSk("Tatranská Lomnica"), 49.166, 20.281)
        val route = RouteInfo("rKometa", "hist_sk:historic", "VVUŽ-ŽMSR", "Kométa", "Kométa", "", "1B6B46", "FFF4DC")
        val date = LocalDate.of(2026, 12, 30)

        fun buildJourney(tripId: String, depSec: Int, arrSec: Int): Journey {
            val trip = TripInfo(0, tripId, route, "S_KOM", "Tatranská Lomnica", "Kométa")
            return Journey(
                date = date,
                legs = listOf(
                    JourneyLeg.TrainLeg(
                        trip = trip,
                        fromStop = poprad,
                        toStop = lomnica,
                        depSec = depSec,
                        arrSec = arrSec,
                        intermediateStops = listOf(IntermediateStop(lomnica, arrSec, arrSec))
                    )
                )
            )
        }

        val morning = HistoricTrainJsonParser.fromHistoricJourney(buildJourney("t1", 9 * 3600, 9 * 3600 + 2400))
        val noon = HistoricTrainJsonParser.fromHistoricJourney(buildJourney("t2", 12 * 3600, 12 * 3600 + 2400))
        val morningRepeat = HistoricTrainJsonParser.fromHistoricJourney(buildJourney("t1", 9 * 3600, 9 * 3600 + 2400))

        assertTrue(morning.documentNumber.startsWith("HIST-2026-12-30-0900-"))
        assertTrue(noon.documentNumber.startsWith("HIST-2026-12-30-1200-"))
        assertNotEquals(morning.documentNumber, noon.documentNumber)
        assertEquals(morning.documentNumber, morningRepeat.documentNumber)
    }

    @Test
    fun regularCzechKzcS34DoesNotLeakIntoHistoricOnlySkScope() {
        val prahaMas = Stop(0, "5457026", "Praha Masarykovo nádraží", normalizeSk("Praha Masarykovo nádraží"), 50.087, 14.432)
        val cakovice = Stop(1, "5457156", "Praha-Čakovice", normalizeSk("Praha-Čakovice"), 50.153, 14.525)
        val vrutky = Stop(2, "5610001", "Vrútky", normalizeSk("Vrútky"), 49.116, 18.924)
        val kralovany = Stop(3, "5610002", "Kraľovany", normalizeSk("Kraľovany"), 49.154, 19.130)
        val tTepla = Stop(4, "5612001", "Trenčianska Teplá", normalizeSk("Trenčianska Teplá"), 48.938, 18.172)
        val tTeplice = Stop(5, "5612002", "Trenčianske Teplice", normalizeSk("Trenčianske Teplice"), 48.912, 18.165)

        val kzcS34Route = RouteInfo("cz:R_S34", "cz:3332", "KŽC Doprava", "Os 7750", "S34", "", "2E7D32", "FFFFFF")
        val skHistRoute = RouteInfo("hist_sk:R_1", "hist_sk:historic", "VVUŽ-ŽMSR", "MOs 30200", "Orava", "", "1B6B46", "FFF4DC")
        val trezRoute = RouteInfo("R_TREZ", "trez", "TREŽ", "Os 1", "TREŽ", "", "8B1E24", "FFF4DC")

        val kzcS34Trip = TripInfo(0, "cz:T_S34", kzcS34Route, "cz:S_DAILY", "Praha-Čakovice", "7750")
        val skHistTrip = TripInfo(1, "hist_sk:T_1", skHistRoute, "hist_sk:S_1", "Kraľovany", "MOs 30200")
        val trezTrip = TripInfo(2, "T_TREZ", trezRoute, "S_TREZ", "Trenčianske Teplice", "1")

        assertFalse(SearchFilterOptions.isHistoricTrip(kzcS34Trip))
        assertTrue(SearchFilterOptions.isHistoricTrip(skHistTrip))
        assertTrue(SearchFilterOptions.isHistoricTrip(trezTrip))

        val graph = GtfsGraph(
            feedVersion = "merged-test",
            feedEndDate = "20271211",
            stops = listOf(prahaMas, cakovice, vrutky, kralovany, tTepla, tTeplice),
            stopIdToIndex = mapOf(
                prahaMas.id to 0,
                cakovice.id to 1,
                vrutky.id to 2,
                kralovany.id to 3,
                tTepla.id to 4,
                tTeplice.id to 5
            ),
            trips = listOf(kzcS34Trip, skHistTrip, trezTrip),
            tripStops = listOf(
                listOf(StopTimeEntry(0, 8 * 3600, 8 * 3600, 1), StopTimeEntry(1, 8 * 3600 + 1200, 8 * 3600 + 1200, 2)),
                listOf(StopTimeEntry(2, 9 * 3600, 9 * 3600, 1), StopTimeEntry(3, 9 * 3600 + 1500, 9 * 3600 + 1500, 2)),
                listOf(StopTimeEntry(4, 10 * 3600, 10 * 3600, 1), StopTimeEntry(5, 10 * 3600 + 900, 10 * 3600 + 900, 2))
            ),
            calendars = mapOf(
                "cz:S_DAILY" to ServiceCalendar("cz:S_DAILY", 0b1111111, 20261213, 20271211),
                "hist_sk:S_1" to ServiceCalendar("hist_sk:S_1", 0b1111111, 20261213, 20271211),
                "S_TREZ" to ServiceCalendar("S_TREZ", 0b1111111, 20261213, 20271211)
            ),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(6) { emptyList() },
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )

        val router = CsaRouter(graph)
        val dec30 = LocalDate.of(2026, 12, 30)

        val skRes = router.browseHistoricJourneys(date = dec30, historicScope = HistoricCarrierScope.SK_ONLY)
        val skShortNames = skRes.journeys.map { (it.legs.single() as JourneyLeg.TrainLeg).trip.route.shortName }
        assertEquals(listOf("MOs 30200", "Os 1"), skShortNames)

        val czRes = router.browseHistoricJourneys(date = dec30, historicScope = HistoricCarrierScope.CZ_ONLY)
        assertTrue(czRes.journeys.isEmpty())
    }

    @Test
    fun historicFilterVisibilityAndCancellationGuardsWorkCorrectly() {
        val disabledState = sk.cmeliak.app.ui.MainUiState(
            slovakRailEnabled = true,
            historicRailEnabled = false,
            hasDownloadedHistoricRail = true,
            searchFilters = SearchFilterOptions(historicFilterMode = HistoricFilterMode.ONLY)
        )
        assertFalse(disabledState.canToggleHistoricFilter)
        assertFalse(disabledState.effectiveHistoricOnlySearch)

        val notDownloadedState = sk.cmeliak.app.ui.MainUiState(
            slovakRailEnabled = true,
            historicRailEnabled = true,
            hasDownloadedHistoricRail = false,
            searchFilters = SearchFilterOptions(historicFilterMode = HistoricFilterMode.ONLY)
        )
        assertFalse(notDownloadedState.canToggleHistoricFilter)
        assertFalse(notDownloadedState.effectiveHistoricOnlySearch)

        val historicOnlyFeedState = sk.cmeliak.app.ui.MainUiState(
            slovakRailEnabled = false,
            czechRailEnabled = false,
            historicRailEnabled = true,
            hasDownloadedHistoricRail = true
        )
        assertFalse(historicOnlyFeedState.canToggleHistoricFilter)
        assertTrue(historicOnlyFeedState.effectiveHistoricOnlySearch)

        val combinedState = sk.cmeliak.app.ui.MainUiState(
            slovakRailEnabled = true,
            historicRailEnabled = true,
            hasDownloadedHistoricRail = true,
            searchFilters = SearchFilterOptions(historicFilterMode = HistoricFilterMode.EXCLUDE)
        )
        assertTrue(combinedState.canToggleHistoricFilter)
        assertFalse(combinedState.effectiveHistoricOnlySearch)

        assertEquals(
            0,
            SearchFilterOptions(historicFilterMode = HistoricFilterMode.ONLY)
                .countActiveAdvancedFilters(returnTripEnabled = false, historicFilterVisible = false)
        )
        assertEquals(
            1,
            SearchFilterOptions(historicFilterMode = HistoricFilterMode.ONLY)
                .countActiveAdvancedFilters(returnTripEnabled = false, historicFilterVisible = true)
        )

        val orig = Stop(0, "5610001", "Vrútky", normalizeSk("Vrútky"), 49.116, 18.924)
        val dest = Stop(1, "5610002", "Kraľovany", normalizeSk("Kraľovany"), 49.154, 19.130)
        val histRoute = RouteInfo("hist_sk:R_1", "hist_sk:historic", "VVUŽ-ŽMSR", "MOs 30200", "Orava", "", "1B6B46", "FFF4DC")
        val histTrip = TripInfo(0, "hist_sk:T_1", histRoute, "hist_sk:S_1", "Kraľovany", "MOs 30200")
        val graph = GtfsGraph(
            feedVersion = "cancel-test",
            feedEndDate = "20271211",
            stops = listOf(orig, dest),
            stopIdToIndex = mapOf(orig.id to 0, dest.id to 1),
            trips = listOf(histTrip),
            tripStops = listOf(
                listOf(StopTimeEntry(0, 9 * 3600, 9 * 3600, 1), StopTimeEntry(1, 9 * 3600 + 1200, 9 * 3600 + 1200, 2))
            ),
            calendars = mapOf("hist_sk:S_1" to ServiceCalendar("hist_sk:S_1", 0b1111111, 20261213, 20271211)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(2) { emptyList() },
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )
        val router = CsaRouter(graph)
        val cancelledResult = router.findNearestHistoricDate(
            startDate = LocalDate.of(2026, 12, 30),
            startDepSec = 0,
            shouldCancel = { true }
        )
        assertNull(cancelledResult)
    }

    @Test
    fun historicFareParsingAndResolverRespectClubSpecificTariffs() {
        val rawEvents = """
            {
              "format": "cmeliak-historic-events",
              "schemaVersion": 1,
              "events": [
                {
                  "id": "sk-2027-01-06-trojkralova-elektricka",
                  "title": "Trojkráľová električka",
                  "kind": "ride",
                  "status": "confirmed",
                  "carrierId": "trez",
                  "country": "SK",
                  "dates": ["2027-01-06"],
                  "route": [],
                  "fare": {
                    "currency": "EUR",
                    "isFree": false,
                    "standardDiscountsApply": false,
                    "note": "Predaj vo vlaku.",
                    "tiers": [
                      { "category": "adult", "label": "Dospelý", "price": 6.0, "roundTripPrice": 10.0 },
                      { "category": "child", "label": "Dieťa 6–15 r.", "price": 3.0, "roundTripPrice": 5.0 },
                      { "category": "family", "label": "Rodinný", "price": 15.0 }
                    ]
                  }
                },
                {
                  "id": "sk-2027-no-fare",
                  "title": "Bez tarify",
                  "kind": "ride",
                  "status": "planned",
                  "carrierId": "historic",
                  "country": "SK",
                  "dates": ["2027-05-01"],
                  "route": []
                }
              ]
            }
        """.trimIndent()

        val events = GtfsLoader.parseHistoricEventsJson(rawEvents)
        assertEquals(2, events.size)
        assertNull(events[1].fare)

        val clubFare = events[0].fare!!
        assertEquals("EUR", clubFare.currency)
        assertFalse(clubFare.isFree)
        assertFalse(clubFare.standardDiscountsApply)
        assertEquals("Predaj vo vlaku.", clubFare.note)
        assertEquals(3, clubFare.tiers.size)

        // Club with only adult / child / family does NOT silently apply student/senior/free discounts
        val stdRes = HistoricFareResolver.resolve(clubFare, ZsskDiscountProfile.STANDARD)
        assertEquals(6.0, stdRes.oneWayPrice!!, 1e-6)
        assertEquals(10.0, stdRes.roundTripPrice!!, 1e-6)
        assertNull(stdRes.fellBackFromProfile)

        val studentRes = HistoricFareResolver.resolve(clubFare, ZsskDiscountProfile.STUDENT_HALF)
        assertEquals(6.0, studentRes.oneWayPrice!!, 1e-6)
        assertEquals(ZsskDiscountProfile.STUDENT_HALF, studentRes.fellBackFromProfile)

        val seniorRes = HistoricFareResolver.resolve(clubFare, ZsskDiscountProfile.SENIOR)
        assertEquals(6.0, seniorRes.oneWayPrice!!, 1e-6)
        assertEquals(ZsskDiscountProfile.SENIOR, seniorRes.fellBackFromProfile)

        val freeRes = HistoricFareResolver.resolve(clubFare, ZsskDiscountProfile.FREE)
        assertFalse(freeRes.isFree)
        assertEquals(6.0, freeRes.oneWayPrice!!, 1e-6)
        assertEquals(ZsskDiscountProfile.FREE, freeRes.fellBackFromProfile)

        // Club with explicit reduced tier matches student and senior cleanly, while FREE still falls back
        val reducedFare = HistoricEventFare(
            currency = "CZK",
            standardDiscountsApply = false,
            tiers = listOf(
                HistoricFareTier(HistoricFareCategory.ADULT, price = 150.0),
                HistoricFareTier(HistoricFareCategory.REDUCED, price = 90.0)
            )
        )
        val reducedStudent = HistoricFareResolver.resolve(reducedFare, ZsskDiscountProfile.STUDENT_HALF)
        assertEquals(90.0, reducedStudent.oneWayPrice!!, 1e-6)
        assertNull(reducedStudent.fellBackFromProfile)
        val reducedSenior = HistoricFareResolver.resolve(reducedFare, ZsskDiscountProfile.SENIOR)
        assertEquals(90.0, reducedSenior.oneWayPrice!!, 1e-6)
        assertNull(reducedSenior.fellBackFromProfile)
        val reducedFree = HistoricFareResolver.resolve(reducedFare, ZsskDiscountProfile.FREE)
        assertFalse(reducedFree.isFree)
        assertEquals(150.0, reducedFree.oneWayPrice!!, 1e-6)
        assertEquals(ZsskDiscountProfile.FREE, reducedFree.fellBackFromProfile)

        // Free historic event always resolves to 0.0 regardless of profile
        val freeEventFare = HistoricEventFare(currency = "EUR", isFree = true)
        val alwaysFree = HistoricFareResolver.resolve(freeEventFare, ZsskDiscountProfile.STANDARD)
        assertTrue(alwaysFree.isFree)
        assertEquals(0.0, alwaysFree.oneWayPrice!!, 1e-6)
        assertNull(alwaysFree.fellBackFromProfile)

        // Trip ID extraction supports both bare and merged hist: prefix
        assertEquals(
            "sk-2027-01-06-trojkralova-elektricka",
            HistoricCatalogEvent.extractEventIdFromTripId("hist_sk:sk-2027-01-06-trojkralova-elektricka__T1")
        )
        assertEquals(
            "sk-2027-01-06-trojkralova-elektricka",
            HistoricCatalogEvent.extractEventIdFromTripId("hist:hist_sk:sk-2027-01-06-trojkralova-elektricka__T2")
        )
        assertNull(HistoricCatalogEvent.extractEventIdFromTripId("cz:T_S34"))
    }
}
