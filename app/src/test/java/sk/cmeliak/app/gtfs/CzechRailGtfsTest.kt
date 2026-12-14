package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.tickets.FrozenStopPoint
import sk.cmeliak.app.tickets.FrozenTicketLeg
import sk.cmeliak.app.tickets.FrozenTicketRouteSnapshot
import sk.cmeliak.app.tickets.ParsedTicketLeg
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketArchiveSnapshotBuilder
import sk.cmeliak.app.tickets.TicketBarcodeType
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.ItineraryBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class CzechRailGtfsTest {

    @Test
    fun securityValidatorAllowsOnlyTangeroCzechRailRepo() {
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs.zip"
            )
        )
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://github.com/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs_upcoming.zip"
            )
        )
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-2e65be/12345"
            )
        )
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/12345"
            )
        )
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://raw.githubusercontent.com/tangero/jizdni-rady-czech-republic/main/data/regional/routes.txt"
            )
        )
        assertTrue(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://api.github.com/repos/tangero/jizdni-rady-czech-republic/commits?path=data/regional&per_page=1"
            )
        )

        assertFalse(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://github.com/otheruser/cmeliak/releases/download/cz-rail-gtfs-data/cz_rail_gtfs.zip"
            )
        )

        assertFalse(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://raw.githubusercontent.com/otheruser/jizdni-rady-czech-republic/main/data/regional/routes.txt"
            )
        )
        assertFalse(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "http://raw.githubusercontent.com/tangero/jizdni-rady-czech-republic/main/data/regional/routes.txt"
            )
        )
        assertFalse(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl(
                "https://raw.githubusercontent.com/tangero/jizdni-rady-czech-republic/main/data/../../evil"
            )
        )
        assertFalse(
            SecurityValidators.isTrustedCzechGtfsDownloadUrl("https://127.0.0.1/tangero/jizdni-rady-czech-republic/")
        )
    }

    @Test
    fun filterKeepsOnlyRailAndExcludesBusesAndCatalogOffers() {
        val agencyCsv = """
            agency_id,agency_name,agency_url,agency_timezone,agency_lang
            AG_CD,České dráhy, a.s.,https://cd.cz,Europe/Prague,cs
            AG_RJ,RegioJet a.s.,https://regiojet.cz,Europe/Prague,cs
            AG_BUS,Arriva autobusy,https://arriva.cz,Europe/Prague,cs
            AG_OFFER,nabídková trasa,https://sz.cz,Europe/Prague,cs
        """.trimIndent()

        val routesCsv = """
            route_id,agency_id,route_short_name,route_long_name,route_type
            R_CD,AG_CD,Os 6246,Pardubice hl.n. - Hronov,2
            R_RJ,AG_RJ,RJ 1048,Bratislava - Praha,102
            R_BUS,AG_BUS,600123,Bus linka,3
            R_OFFER,AG_OFFER,Ex 999,Ponuka kapacity,2
        """.trimIndent()

        val tripsCsv = """
            trip_id,route_id,service_id
            T_CD,R_CD,SV_1
            T_RJ,R_RJ,SV_1
            T_BUS,R_BUS,SV_BUS
            T_OFFER,R_OFFER,SV_2035
        """.trimIndent()

        val stopTimesRaw = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time
            T_CD,ST_PCE,1,10:00:00,10:00:00
            T_CD,ST_HRONOV,2,11:15:00,11:15:00
            T_RJ,ST_PCE,1,15:55:00,15:57:00
            T_RJ,ST_PHA,2,16:58:00,16:58:00
            T_BUS,ST_BUS_ONLY,1,08:00:00,08:00:00
            T_OFFER,ST_PCE,1,12:00:00,12:00:00
        """.trimIndent()

        val stopsCsv = """
            stop_id,stop_name,stop_lat,stop_lon
            ST_PCE,Pardubice hlavní nádraží,50.0326,15.7564
            ST_HRONOV,Hronov,50.4792,16.1835
            ST_PHA,Praha hlavní nádraží,50.0839,14.4359
            ST_BUS_ONLY,Autobusová zastávka,50.1000,15.5000
        """.trimIndent()

        val calendarCsv = """
            service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
            SV_1,1,1,1,1,1,1,1,20251214,20261212
            SV_BUS,1,1,1,1,1,0,0,20251214,20261212
            SV_2035,1,1,1,1,1,1,1,20251214,20351231
        """.trimIndent()

        val calendarDatesCsv = """
            service_id,date,exception_type
            SV_1,20261209,1
            SV_BUS,20261209,1
            SV_2035,20261209,1
        """.trimIndent()

        val gzStopTimes = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz ->
                gz.write(stopTimesRaw.toByteArray(StandardCharsets.UTF_8))
            }
            bos.toByteArray()
        }

        val zipBytes = ByteArrayOutputStream()
        val stats = CzechRailGtfsFilter.filterToRailOnlyZip(
            openAgency = { agencyCsv.byteInputStream(StandardCharsets.UTF_8) },
            openRoutes = { routesCsv.byteInputStream(StandardCharsets.UTF_8) },
            openTrips = { tripsCsv.byteInputStream(StandardCharsets.UTF_8) },
            openStopTimes = { GZIPInputStream(ByteArrayInputStream(gzStopTimes)) },
            openStops = { stopsCsv.byteInputStream(StandardCharsets.UTF_8) },
            openCalendar = { calendarCsv.byteInputStream(StandardCharsets.UTF_8) },
            openCalendarDates = { calendarDatesCsv.byteInputStream(StandardCharsets.UTF_8) },
            feedVersion = "20261207",
            outputZip = zipBytes
        )

        assertEquals(2, stats.agencyCount)
        assertEquals(2, stats.routeCount)
        assertEquals(2, stats.tripCount)
        assertEquals(3, stats.stopCount)
        assertEquals(4, stats.stopTimeCount)
        assertEquals("20251214", stats.feedHeader.feedStartDate)
        assertEquals("20261212", stats.feedHeader.feedEndDate)

        val graph = ByteArrayInputStream(zipBytes.toByteArray()).use { GtfsLoader.loadFromZipStream(it) }
        assertEquals(3, graph.stops.size)
        assertEquals(2, graph.trips.size)
        assertTrue(graph.stops.none { it.id == "ST_BUS_ONLY" })
        assertTrue(graph.trips.none { it.route.shortName.contains("600123") || it.route.shortName.contains("Ex 999") })
    }

    @Test
    fun mergerUnifiesSharedBorderStopsAndEnablesCrossBorderRouting() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val cal = ServiceCalendar("SV_SHARED", 0b1111111, 20251214, 20261212)

        val skStops = listOf(
            Stop(0, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.1598, 17.1064),
            Stop(1, "5453613", "Pardubice hl.n.", normalizeSk("Pardubice hl.n."), 50.0326, 15.7564)
        )
        val skRoute = RouteInfo("R_SK", "1", "RegioJet", "RJ 1048", "REGIOJET", "Bratislava-Praha", "FF671F", "FFFFFF")
        val skTrip = TripInfo(0, "T_SK_1048", skRoute, "SV_SHARED", "Praha", "1048")
        val skGraph = GtfsGraph(
            feedVersion = "20261113",
            feedEndDate = "20261212",
            stops = skStops,
            stopIdToIndex = skStops.associate { it.id to it.index },
            trips = listOf(skTrip),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 12 * 3600 + 40 * 60, 12 * 3600 + 40 * 60, 1),
                    StopTimeEntry(1, 15 * 3600 + 51 * 60, 15 * 3600 + 51 * 60, 2)
                )
            ),
            calendars = mapOf("SV_SHARED" to cal),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(skStops.size) { emptyList() },
            loadDurationMs = 5L,
            feedStartDate = "20251214"
        )

        val czStops = listOf(
            Stop(0, "ST_PCE", "Pardubice hlavní nádraží", normalizeSk("Pardubice hlavní nádraží"), 50.0325, 15.7565),
            Stop(1, "ST_HRONOV", "Hronov", normalizeSk("Hronov"), 50.4792, 16.1835)
        )
        val czRoute = RouteInfo("RT_CZ", "AG_CD", "ČD", "Os 6246", "Pardubice - Hronov", "", "E05A00", "FFFFFF")
        val czTrip = TripInfo(0, "TR_CZ_6246", czRoute, "SV_SHARED", "", "")
        val czGraph = GtfsGraph(
            feedVersion = "20261207",
            feedEndDate = "20261212",
            stops = czStops,
            stopIdToIndex = czStops.associate { it.id to it.index },
            trips = listOf(czTrip),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 16 * 3600 + 10 * 60, 16 * 3600 + 10 * 60, 1),
                    StopTimeEntry(1, 17 * 3600 + 25 * 60, 17 * 3600 + 25 * 60, 2)
                )
            ),
            calendars = mapOf("SV_SHARED" to cal),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(czStops.size) { emptyList() },
            loadDurationMs = 4L,
            feedStartDate = "20251214"
        )

        val merged = GtfsGraphMerger.merge(skGraph, czGraph)
        // Pardubice is deduplicated (2 SK + 1 unique CZ = 3 total stops).
        assertEquals(3, merged.stops.size)
        val hronov = merged.stops.first { it.name == "Hronov" }
        assertEquals("cz:ST_HRONOV", hronov.id)
        assertFalse(StationNameMatcher.isSlovakStop(hronov))

        val router = CsaRouter(merged)
        val res = router.search(
            originStopIndex = 0, // Bratislava hl.st.
            destStopIndex = hronov.index,
            date = dec10,
            earliestDepSec = 12 * 3600,
            maxResults = 3
        )
        assertTrue("Expected cross-border journey from Bratislava to Hronov", res.journeys.isNotEmpty())
        val first = res.journeys.first()
        assertEquals(1, first.transfersCount)
        assertEquals("Bratislava hl.st.", first.origin.name)
        assertEquals("Hronov", first.destination.name)
    }

    @Test
    fun dualSlotPlannerStagesUpcomingCzechTimetableAndRoutesByDate() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val dec13 = LocalDate.of(2026, 12, 13)

        fun graph(start: String, end: String, ver: String): GtfsGraph {
            val s = listOf(Stop(0, "cz:1", "Praha hl.n.", normalizeSk("Praha hl.n."), 50.08, 14.43))
            return GtfsGraph(
                feedVersion = ver,
                feedEndDate = end,
                stops = s,
                stopIdToIndex = mapOf("cz:1" to 0),
                trips = emptyList(),
                tripStops = emptyList(),
                calendars = emptyMap(),
                addedDates = emptyMap(),
                removedDates = emptyMap(),
                footpaths = List(1) { emptyList() },
                loadDurationMs = 10L,
                feedStartDate = start
            )
        }

        val czActive = graph("20251214", "20261212", "cz_old")
        val czFuture = graph("20261213", "20271211", "cz_new")

        assertEquals(
            DualSlotUpdateAction.KEEP_ACTIVE_AND_STAGE_UPCOMING,
            GtfsDualSlotPlanner.planUpdate(czActive, null, czFuture, dec10)
        )
        assertFalse(GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(czActive, czFuture, LocalDate.of(2026, 12, 12)))
        assertTrue(GtfsDualSlotPlanner.shouldPromoteUpcomingOnLoad(czActive, czFuture, dec13))

        val set = GtfsTimetableSet(
            active = LoadedTimetable(czActive, CsaRouter(czActive)),
            upcoming = LoadedTimetable(czFuture, CsaRouter(czFuture)),
            skActiveHeader = GtfsFeedHeader("20261113", "20251214", "20261212"),
            czActiveHeader = czActive.toFeedHeader(),
            czUpcomingHeader = czFuture.toFeedHeader(),
            upcomingSwitchDate = dec13,
            czStopCount = 2706
        )

        assertEquals("cz_old", set.forDate(LocalDate.of(2026, 12, 11)).graph.feedVersion)
        assertEquals("cz_new", set.forDate(LocalDate.of(2026, 12, 20)).graph.feedVersion)
        assertEquals(
            "Aktuálny ČR do 12. 12. 2026 • Nový od 13. 12. 2026 do 11. 12. 2027",
            set.formatCzechFeedInfoText(enabled = true)
        )
        assertEquals(
            "Vypnuté • zapnutím sa stiahne český železničný grafikon",
            set.formatCzechFeedInfoText(enabled = false)
        )
    }

    @Test
    fun matchesHlavniNadraziUnifies800mMainStationsAndPreservesMultiLegCdCodes() {
        val czMainStops = listOf(
            Stop(0, "cz:1", "Hradec Králové hlavní nádraží", normalizeSk("Hradec Králové hlavní nádraží"), 50.2138, 15.8099),
            Stop(1, "cz:2", "Brno hlavní nádraží", normalizeSk("Brno hlavní nádraží"), 49.1900, 16.6110)
        )
        assertEquals("Hradec Králové hlavní nádraží", StationNameMatcher.findBestStop(czMainStops, "Hradec Králové hl.n.")?.name)
        assertEquals("Brno hlavní nádraží", StationNameMatcher.findBestStop(czMainStops, "Brno hl.n.")?.name)

        // Merged SK (ends 20261212) + CZ (ends 20271211), including Brno ~800 m apart, covers 2026-12-25.
        val skStops = listOf(
            Stop(0, "5433295", "Brno hl.n.", normalizeSk("Brno hl.n."), 49.1914, 16.6128),
            Stop(1, "5453613", "Pardubice hl.n.", normalizeSk("Pardubice hl.n."), 50.0326, 15.7564)
        )
        val skGraph = GtfsGraph(
            feedVersion = "20261113",
            feedEndDate = "20261212",
            stops = skStops,
            stopIdToIndex = skStops.associate { it.id to it.index },
            trips = emptyList(),
            tripStops = emptyList(),
            calendars = emptyMap(),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(skStops.size) { emptyList() },
            loadDurationMs = 2L,
            feedStartDate = "20251214"
        )

        val dec25 = LocalDate.of(2026, 12, 25)
        val czCal = ServiceCalendar("CZ_1", 0b1111111, 20261213, 20271211)
        val czStops = listOf(
            Stop(0, "ST_BRNO", "Brno hlavní nádraží", normalizeSk("Brno hlavní nádraží"), 49.1850, 16.6120), // ~710 m from SK Brno
            Stop(1, "ST_PCE", "Pardubice hlavní nádraží", normalizeSk("Pardubice hlavní nádraží"), 50.0317, 15.7565),
            Stop(2, "ST_OPL", "Opatovice nad Labem", normalizeSk("Opatovice nad Labem"), 50.1450, 15.7850),
            Stop(3, "ST_HK", "Hradec Králové hlavní nádraží", normalizeSk("Hradec Králové hlavní nádraží"), 50.2139, 15.8099),
            Stop(4, "ST_JAR", "Jaroměř", normalizeSk("Jaroměř"), 50.3480, 15.9150),
            Stop(5, "ST_HRONOV", "Hronov", normalizeSk("Hronov"), 50.4723, 16.1772)
        )
        val route1 = RouteInfo("R1", "AG_CD", "ČD", "", "Pardubice - Hradec Králové", "", "E05A00", "FFFFFF")
        val route2 = RouteInfo("R2", "AG_CD", "ČD", "V3", "Hradec Králové - Hronov", "", "E05A00", "FFFFFF")
        val czGraph = GtfsGraph(
            feedVersion = "20261207",
            feedEndDate = "20271211",
            stops = czStops,
            stopIdToIndex = czStops.associate { it.id to it.index },
            trips = listOf(
                TripInfo(0, "TR_1", route1, "CZ_1", "", ""),
                TripInfo(1, "TR_2", route2, "CZ_1", "", "")
            ),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(1, 16 * 3600 + 32 * 60, 16 * 3600 + 32 * 60, 1),
                    StopTimeEntry(2, 16 * 3600 + 44 * 60, 16 * 3600 + 45 * 60, 2),
                    StopTimeEntry(3, 16 * 3600 + 55 * 60, 16 * 3600 + 55 * 60, 3)
                ),
                listOf(
                    StopTimeEntry(3, 17 * 3600 + 4 * 60, 17 * 3600 + 4 * 60, 1),
                    StopTimeEntry(4, 17 * 3600 + 20 * 60, 17 * 3600 + 21 * 60, 2),
                    StopTimeEntry(5, 18 * 3600 + 8 * 60, 18 * 3600 + 8 * 60, 3)
                )
            ),
            calendars = mapOf("CZ_1" to czCal),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(czStops.size) { emptyList() },
            loadDurationMs = 5L,
            feedStartDate = "20251214"
        )

        val merged = GtfsGraphMerger.merge(skGraph, czGraph)
        // Both Brno (~710 m apart) and Pardubice unified onto SK stops: 2 SK + 4 remaining CZ = 6 stops.
        assertEquals(6, merged.stops.size)
        assertTrue(merged.coversDate(dec25))

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = dec25.atTime(16, 32).atZone(zone).toInstant().toEpochMilli()
        val cdTicket = StoredTicket(
            id = "cd-multi-leg",
            title = "Pardubice hl.n. → Hronov",
            matrixSize = 65,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Pardubice hl.n.",
            destination = "Hronov",
            validFromDisplay = "25. 12. 2026 16:32",
            validToDisplay = "26. 12. 2026 24:00",
            departureEpochMillis = depMs,
            trainsSummary = "Os 6246, Sp 2090",
            legs = listOf(
                ParsedTicketLeg("Pardubice hl.n.", "Hradec Králové hl.n.", "Os 6246", "16:32 → 16:55"),
                ParsedTicketLeg("Hradec Králové hl.n.", "Hronov", "Sp 2090", "17:04 → 18:08")
            ),
            carrierId = Carrier.CD.id,
            barcodeType = TicketBarcodeType.QR_CODE
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(cdTicket, merged)
        assertEquals(2, legs.size)
        assertEquals("Os 6246", legs[0].trainCode)
        assertEquals(3, legs[0].allStops.size)
        assertEquals(listOf("Pardubice hl.n.", "Opatovice nad Labem", "Hradec Králové hlavní nádraží"), legs[0].allStops.map { it.name })
        assertEquals("Sp 2090", legs[1].trainCode)
        assertEquals(3, legs[1].allStops.size)
        assertEquals(listOf("Hradec Králové hlavní nádraží", "Jaroměř", "Hronov"), legs[1].allStops.map { it.name })
    }

    @Test
    fun coupledCzechTrainSp2090MergesV4AndV3AtStarkocWithoutFakeTransfer() {
        val dec25 = LocalDate.of(2026, 12, 25)
        val cal = ServiceCalendar("CZ_1", 0b1111111, 20261213, 20271211)
        val stops = listOf(
            Stop(0, "ST_PCE", "Pardubice hlavní nádraží", normalizeSk("Pardubice hlavní nádraží"), 50.0317, 15.7565),
            Stop(1, "ST_HK", "Hradec Králové hlavní nádraží", normalizeSk("Hradec Králové hlavní nádraží"), 50.2139, 15.8099),
            Stop(2, "ST_JAR", "Jaroměř", normalizeSk("Jaroměř"), 50.3480, 15.9150),
            Stop(3, "ST_STARKOC", "Starkoč", normalizeSk("Starkoč"), 50.4090, 16.0880),
            Stop(4, "ST_SVOBODA", "Svoboda nad Úpou", normalizeSk("Svoboda nad Úpou"), 50.6250, 15.8150),
            Stop(5, "ST_NACHOD", "Náchod", normalizeSk("Náchod"), 50.4167, 16.1628),
            Stop(6, "ST_HRONOV", "Hronov", normalizeSk("Hronov"), 50.4723, 16.1772),
            Stop(7, "ST_BROUMOV", "Broumov", normalizeSk("Broumov"), 50.5856, 16.3319)
        )
        val routeOs = RouteInfo("R_OS", "AG_CD", "ČD", "", "Pardubice - Hradec Králové", "", "E05A00", "FFFFFF")
        val routeV4 = RouteInfo("R_V4", "AG_CD", "ČD", "V4", "Pardubice - Hradec Králové - Jaroměř - Trutnov - Svoboda nad Úpou", "", "E05A00", "FFFFFF")
        val routeV3 = RouteInfo("R_V3", "AG_CD", "ČD", "V3", "Pardubice - Hradec Králové - Jaroměř - Náchod - Teplice nad Metují - Broumov", "", "E05A00", "FFFFFF")

        val graph = GtfsGraph(
            feedVersion = "20261209",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(
                TripInfo(0, "TR_OS", routeOs, "CZ_1", "", ""),
                TripInfo(1, "TR_V4", routeV4, "CZ_1", "", ""),
                TripInfo(2, "TR_V3", routeV3, "CZ_1", "", "")
            ),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 16 * 3600 + 32 * 60, 16 * 3600 + 32 * 60, 1),
                    StopTimeEntry(1, 16 * 3600 + 55 * 60, 16 * 3600 + 55 * 60, 2)
                ),
                listOf(
                    StopTimeEntry(1, 17 * 3600 + 4 * 60, 17 * 3600 + 4 * 60, 1),
                    StopTimeEntry(2, 17 * 3600 + 17 * 60, 17 * 3600 + 18 * 60, 2),
                    StopTimeEntry(3, 17 * 3600 + 35 * 60, 17 * 3600 + 39 * 60, 3),
                    StopTimeEntry(4, 18 * 3600 + 42 * 60, 18 * 3600 + 42 * 60, 4)
                ),
                listOf(
                    StopTimeEntry(3, 17 * 3600 + 42 * 60, 17 * 3600 + 42 * 60, 1),
                    StopTimeEntry(5, 17 * 3600 + 56 * 60, 18 * 3600 + 0 * 60, 2),
                    StopTimeEntry(6, 18 * 3600 + 8 * 60, 18 * 3600 + 9 * 60, 3),
                    StopTimeEntry(7, 18 * 3600 + 56 * 60, 18 * 3600 + 56 * 60, 4)
                )
            ),
            calendars = mapOf("CZ_1" to cal),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 3L,
            feedStartDate = "20261209"
        )

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = dec25.atTime(16, 32).atZone(zone).toInstant().toEpochMilli()
        val arrMs = dec25.atTime(18, 8).atZone(zone).toInstant().toEpochMilli()
        val beforeDepMs = depMs - 3600_000L
        val afterArrMs = arrMs + 2 * 24 * 3600_000L

        val cdTicket = StoredTicket(
            id = "cd-sp2090-coupled",
            title = "Pardubice hl.n. → Hronov",
            matrixSize = 65,
            matrixBitsBase64 = "",
            addedAtMillis = beforeDepMs,
            origin = "Pardubice hl.n.",
            destination = "Hronov",
            validFromDisplay = "25. 12. 2026 16:32",
            validToDisplay = "26. 12. 2026 24:00",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "Os 6246, Sp 2090",
            travelClass = "2. trieda",
            legs = listOf(
                ParsedTicketLeg("Pardubice hl.n.", "Hradec Králové hl.n.", "Os 6246", "16:32 → 16:55 • 2. trieda"),
                ParsedTicketLeg("Hradec Králové hl.n.", "Hronov", "Sp 2090", "17:04 → 18:08 • 2. trieda")
            ),
            carrierId = Carrier.CD.id,
            barcodeType = TicketBarcodeType.QR_CODE
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(cdTicket, graph)
        assertEquals(2, legs.size)
        assertEquals("Os 6246", legs[0].trainCode)
        val spLeg = legs[1]
        assertEquals("Sp 2090", spLeg.trainCode)
        assertEquals("17:04", spLeg.depTime)
        assertEquals("18:08", spLeg.arrTime)
        assertEquals(64, spLeg.durationMinutes)

        val starkocStops = spLeg.allStops.filter { it.name == "Starkoč" }
        assertEquals(1, starkocStops.size)
        assertEquals("17:35", starkocStops.first().arrivalTime)
        assertEquals("17:42", starkocStops.first().departureTime)
        assertEquals(
            listOf("Hradec Králové hlavní nádraží", "Jaroměř", "Starkoč", "Náchod", "Hronov"),
            spLeg.allStops.filter { it.isActiveSegment }.map { it.name }
        )
        assertEquals("Broumov", spLeg.allStops.last().name)
        assertFalse(spLeg.allStops.last().isActiveSegment)

        val stale3LegFrozen = FrozenTicketRouteSnapshot(
            feedVersion = graph.feedVersion,
            frozenAtMillis = beforeDepMs,
            estimatedKm = 74,
            legs = listOf(
                FrozenTicketLeg(
                    trainCode = "Os 6246",
                    trainName = "",
                    agencyName = "ČD",
                    fromName = "Pardubice hlavní nádraží",
                    toName = "Hradec Králové hlavní nádraží",
                    depTime = "16:32",
                    arrTime = "16:55",
                    durationMinutes = 23,
                    subtitleInfo = "2. trieda",
                    finalTerminal = "Hradec Králové hlavní nádraží",
                    stops = listOf(
                        FrozenStopPoint("Pardubice hlavní nádraží", "", "16:32", 50.0317, 15.7565, true, true, false),
                        FrozenStopPoint("Hradec Králové hlavní nádraží", "16:55", "", 50.2139, 15.8099, true, false, true)
                    ),
                    carrierId = Carrier.CD.id
                ),
                FrozenTicketLeg(
                    trainCode = "V4",
                    trainName = "",
                    agencyName = "ČD",
                    fromName = "Hradec Králové hlavní nádraží",
                    toName = "Starkoč",
                    depTime = "17:04",
                    arrTime = "17:35",
                    durationMinutes = 31,
                    subtitleInfo = "ČD",
                    finalTerminal = "Svoboda nad Úpou",
                    stops = listOf(
                        FrozenStopPoint("Hradec Králové hlavní nádraží", "", "17:04", 50.2139, 15.8099, true, true, false),
                        FrozenStopPoint("Starkoč", "17:35", "", 50.4090, 16.0880, true, false, true)
                    ),
                    carrierId = Carrier.CD.id
                ),
                FrozenTicketLeg(
                    trainCode = "V3",
                    trainName = "",
                    agencyName = "ČD",
                    fromName = "Starkoč",
                    toName = "Hronov",
                    depTime = "17:42",
                    arrTime = "18:08",
                    durationMinutes = 26,
                    subtitleInfo = "ČD",
                    finalTerminal = "Broumov",
                    stops = listOf(
                        FrozenStopPoint("Starkoč", "", "17:42", 50.4090, 16.0880, true, true, false),
                        FrozenStopPoint("Hronov", "18:08", "", 50.4723, 16.1772, true, false, true)
                    ),
                    carrierId = Carrier.CD.id
                )
            )
        )

        val frozenTicket = cdTicket.copy(frozenRoute = stale3LegFrozen)
        assertTrue(ItineraryBuilder.hasStaleSplitTicketLegs(frozenTicket, stale3LegFrozen))
        assertTrue(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(frozenTicket, graph, nowMs = beforeDepMs))
        assertFalse(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(frozenTicket, graph, nowMs = afterArrMs))

        val healedActiveModel = ItineraryBuilder.fromTickets(listOf(frozenTicket), graph = graph, nowMs = beforeDepMs)
        assertEquals(2, healedActiveModel.legs.size)
        assertEquals(listOf("Os 6246", "Sp 2090"), healedActiveModel.legs.map { it.trainCode })
    }

    @Test
    fun stopLookupIndexMatchesDirectSearchAndScalesAcrossLargeGraph() {
        val anchorStops = listOf(
            Stop(0, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.1586, 17.1066),
            Stop(1, "5613210", "Bratislava-Petržalka", normalizeSk("Bratislava-Petržalka"), 48.1217, 17.0992),
            Stop(2, "5453613", "Pardubice hlavní nádraží", normalizeSk("Pardubice hlavní nádraží"), 50.0317, 15.7565),
            Stop(3, "5453402", "Hradec Králové hlavní nádraží", normalizeSk("Hradec Králové hlavní nádraží"), 50.2139, 15.8099),
            Stop(4, "5613016", "Kúty", normalizeSk("Kúty"), 48.6629, 17.0474),
            Stop(5, "8103000", "Wien Hbf", normalizeSk("Wien Hbf"), 48.1851, 16.3764),
            Stop(6, "5434123", "Český Těšín (Czeski Cieszyn)", normalizeSk("Český Těšín (Czeski Cieszyn)"), 49.7460, 18.6226),
            Stop(7, "5453220", "Hronov", normalizeSk("Hronov"), 50.4723, 16.1772),
            Stop(8, "5453221", "Hronov zastávka", normalizeSk("Hronov zastávka"), 50.4810, 16.1820)
        )
        val filler = (anchorStops.size until 3600).map { idx ->
            val name = "Stanica č. $idx (oblast)"
            Stop(idx, "540$idx", name, normalizeSk(name), 49.5, 16.5)
        }
        val stops = anchorStops + filler
        val index = StationNameMatcher.buildLookupIndex(stops)

        val queries = listOf(
            "Bratislava, MS",
            "Pardubice, MS",
            "Hradec Králové hl.n.",
            "Kúty št. hr.",
            "Viedeň hl. st.",
            "Český Těšín",
            "Hronov"
        )
        for (q in queries) {
            val expected = StationNameMatcher.findBestStop(stops, q)
            val actual = index.findBestStop(q)
            assertEquals("Mismatch for query '$q'", expected?.id, actual?.id)
            assertEquals("Mismatch name for query '$q'", expected?.name, actual?.name)
        }

        val graph = GtfsGraph(
            feedVersion = "perf-test",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = emptyList(),
            tripStops = emptyList(),
            calendars = emptyMap(),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L,
            feedStartDate = "20261209"
        )
        assertTrue(graph.sharedRouter === graph.sharedRouter)
        assertEquals("Bratislava hl.st.", graph.findBestStop("Bratislava, MS")?.name)
    }

    @Test
    fun loadsPrebuiltSzRailGtfsArchiveWithRealTrainCategoriesAndNumbers() {
        val baos = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            fun addEntry(name: String, content: String) {
                zos.putNextEntry(java.util.zip.ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            addEntry(
                "agency.txt",
                """
                agency_id,agency_name,agency_url,agency_timezone,agency_lang
                1154,"České dráhy, a.s.",https://www.cd.cz,Europe/Prague,cs
                3990,"RegioJet a.s.",https://www.regiojet.cz,Europe/Prague,cs
                """.trimIndent()
            )
            addEntry(
                "stops.txt",
                """
                stop_id,stop_name,stop_desc,stop_lat,stop_lon
                5458378,Pardubice hl.n.,,50.03260,15.75640
                5454500,Praha hl.n.,,50.08390,14.43590
                5453120,Hradec Králové hl.n.,,50.21390,15.80990
                """.trimIndent()
            )
            addEntry(
                "routes.txt",
                """
                route_id,agency_id,route_short_name,route_long_name,route_type,route_color,route_text_color
                R_1,1154,EC 220,Valašský expres,2,0055A4,FFFFFF
                R_2,1154,Sp 2090,,2,0277BD,FFFFFF
                R_3,3990,RJ 1045,RegioJet,2,F5B400,1A1A1A
                """.trimIndent()
            )
            addEntry(
                "trips.txt",
                """
                route_id,service_id,trip_id,trip_headsign,trip_short_name,wheelchair_accessible
                R_1,SV_1,T_1,Praha hl.n.,220,0
                R_2,SV_1,T_2,Hradec Králové hl.n.,2090,0
                R_3,SV_1,T_3,Praha hl.n.,1045,0
                """.trimIndent()
            )
            addEntry(
                "stop_times.txt",
                """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence
                T_1,16:00:00,16:02:00,5458378,1
                T_1,16:58:00,16:58:00,5454500,2
                T_2,16:10:00,16:10:00,5458378,1
                T_2,16:32:00,16:32:00,5453120,2
                T_3,16:15:00,16:16:00,5458378,1
                T_3,17:12:00,17:12:00,5454500,2
                """.trimIndent()
            )
            addEntry(
                "calendar.txt",
                """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                SV_1,1,1,1,1,1,1,1,20261213,20271211
                """.trimIndent()
            )
            addEntry(
                "calendar_dates.txt",
                "service_id,date,exception_type\n"
            )
            addEntry(
                "feed_info.txt",
                """
                feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version
                "Správa železnic (CIS JŘ)",https://portal.cisjr.cz,cs,20261213,20271211,sz-2027-20261213
                """.trimIndent()
            )
        }

        val graph = GtfsLoader.loadFromZipStream(ByteArrayInputStream(baos.toByteArray()))
        assertEquals("sz-2027-20261213", graph.feedVersion)
        assertEquals(3, graph.stops.size)
        assertEquals("ČD", graph.trips.first().route.agencyName)

        val alighting = AlightingConnectionsResolver.resolve(
            graph = graph,
            stationName = "Pardubice hl.n.",
            tripDate = LocalDate.of(2026, 12, 25),
            arrivalTimeDisplay = "15:51",
            windowMinutes = 120
        )!!
        assertEquals(listOf("EC 220", "Sp 2090", "RJ 1045"), alighting.connections.map { it.trainLabel })
    }

    @Test
    fun resolvesCoupledCzechBranchToHronovAndOnwardConnectionsWhenPrimaryMatchedTripSplitsAtStarkoc() {
        val stops = listOf(
            Stop(0, "5453120", "Hradec Králové hl.n.", normalizeSk("Hradec Králové hl.n."), 50.2139, 15.8099),
            Stop(1, "5453125", "Jaroměř", normalizeSk("Jaroměř"), 50.3510, 15.9210),
            Stop(2, "5453130", "Starkoč", normalizeSk("Starkoč"), 50.4090, 16.0880),
            Stop(3, "5453135", "Svoboda nad Úpou", normalizeSk("Svoboda nad Úpou"), 50.6250, 15.8170),
            Stop(4, "5453140", "Náchod", normalizeSk("Náchod"), 50.4167, 16.1631),
            Stop(5, "5453820", "Hronov", normalizeSk("Hronov"), 50.4723, 16.1772),
            Stop(6, "5453829", "Broumov", normalizeSk("Broumov"), 50.5855, 16.3318)
        )
        val rMain = RouteInfo("R_2090", "1154", "ČD", "Sp 2090", "", "", "0277BD", "FFFFFF")
        val rCoupled = RouteInfo("R_1872", "1154", "ČD", "Sp 1872", "", "", "0277BD", "FFFFFF")
        val rOnward = RouteInfo("R_1877", "1154", "ČD", "Sp 1877", "", "", "0277BD", "FFFFFF")

        val trips = listOf(
            TripInfo(0, "T_2090", rMain, "DAILY", "Svoboda nad Úpou", "2090"),
            TripInfo(1, "T_1872", rCoupled, "DAILY", "Broumov", "1872"),
            TripInfo(2, "T_1877", rOnward, "DAILY", "Starkoč", "1877")
        )
        val tripStops = listOf(
            listOf(
                StopTimeEntry(0, 17 * 3600 + 4 * 60, 17 * 3600 + 4 * 60, 1),
                StopTimeEntry(1, 17 * 3600 + 20 * 60, 17 * 3600 + 21 * 60, 2),
                StopTimeEntry(2, 17 * 3600 + 35 * 60, 17 * 3600 + 38 * 60, 3),
                StopTimeEntry(3, 18 * 3600 + 25 * 60, 18 * 3600 + 25 * 60, 4)
            ),
            listOf(
                StopTimeEntry(2, 17 * 3600 + 42 * 60, 17 * 3600 + 42 * 60, 1),
                StopTimeEntry(4, 17 * 3600 + 55 * 60, 17 * 3600 + 56 * 60, 2),
                StopTimeEntry(5, 18 * 3600 + 8 * 60, 18 * 3600 + 9 * 60, 3),
                StopTimeEntry(6, 18 * 3600 + 35 * 60, 18 * 3600 + 35 * 60, 4)
            ),
            listOf(
                StopTimeEntry(5, 18 * 3600 + 49 * 60, 18 * 3600 + 49 * 60, 1),
                StopTimeEntry(2, 19 * 3600 + 5 * 60, 19 * 3600 + 5 * 60, 2)
            )
        )
        val graph = GtfsGraph(
            feedVersion = "sz-2027-test",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20261213, 20271211)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L,
            feedStartDate = "20261213"
        )

        val depMs = LocalDate.of(2026, 12, 25)
            .atTime(17, 4)
            .atZone(ZoneId.of("Europe/Bratislava"))
            .toInstant()
            .toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25)
            .atTime(18, 8)
            .atZone(ZoneId.of("Europe/Bratislava"))
            .toInstant()
            .toEpochMilli()

        val cdTicket = StoredTicket(
            id = "cd-coupled-hronov",
            title = "Hradec Králové hl.n. → Hronov",
            matrixSize = 65,
            matrixBitsBase64 = "",
            addedAtMillis = depMs - 3600_000L,
            validFromDisplay = "25. 12. 2026 17:04",
            validToDisplay = "25. 12. 2026 18:08",
            origin = "Hradec Králové hl.n.",
            destination = "Hronov",
            trainsSummary = "Sp 2090",
            travelClass = "2. trieda",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            carrierId = Carrier.CD.id,
            barcodeType = TicketBarcodeType.AZTEC,
            legs = listOf(
                ParsedTicketLeg("Hradec Králové hl.n.", "Hronov", "Sp 2090", "17:04 → 18:08 • 2. trieda")
            )
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(cdTicket, graph)
        assertEquals(1, legs.size)
        val leg = legs.single()
        assertEquals("Sp 2090", leg.trainCode)
        assertEquals("Hronov", leg.toName)
        assertEquals("18:08", leg.arrTime)
        assertEquals(
            listOf("Hradec Králové hl.n.", "Jaroměř", "Starkoč", "Náchod", "Hronov"),
            leg.allStops.filter { it.isActiveSegment }.map { it.name }
        )
        assertEquals(
            listOf("Hradec Králové hl.n.", "Jaroměř", "Starkoč", "Náchod", "Hronov", "Broumov"),
            leg.allStops.map { it.name }
        )
        assertTrue(leg.allStops.none { it.isForeignContinuation })

        val alighting = AlightingConnectionsResolver.resolve(
            graph = graph,
            stationName = leg.toName,
            tripDate = LocalDate.of(2026, 12, 25),
            arrivalTimeDisplay = leg.arrTime,
            arrivingTrainCodes = setOf(leg.trainCode)
        )
        assertNotNull(alighting)
        assertEquals(listOf("Sp 1877"), alighting!!.connections.map { it.trainLabel })
    }
}
