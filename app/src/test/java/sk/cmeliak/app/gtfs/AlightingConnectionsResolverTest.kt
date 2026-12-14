package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    @Test
    fun rejectsForeignPartialNameCollisionsWhenCzechGtfsNotLoaded() {
        val stops = listOf(
            Stop(0, "5616306", "Hronovce", normalizeSk("Hronovce"), 48.00, 18.65),
            Stop(1, "5610010", "Most pri Bratislave", normalizeSk("Most pri Bratislave"), 48.14, 17.27),
            Stop(2, "5610020", "Nové Mesto nad Váhom", normalizeSk("Nové Mesto nad Váhom"), 48.75, 17.83),
            Stop(3, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.16, 17.11),
            Stop(4, "5613223", "Zvolen osob.st.", normalizeSk("Zvolen osob.st."), 48.57, 19.12)
        )
        val route = RouteInfo("r_os", "ZSSK", "ZSSK", "Os 5930", "Os 5930", "", "", "")
        val trips = listOf(TripInfo(0, "t0", route, "DAILY", "Štúrovo", "5930"))
        val tripStops = listOf(
            listOf(
                StopTimeEntry(0, 19 * 3600 + 41 * 60, 19 * 3600 + 41 * 60, 1),
                StopTimeEntry(3, 21 * 3600, 21 * 3600, 2)
            )
        )
        val skOnlyGraph = GtfsGraph(
            feedVersion = "test-sk",
            feedEndDate = "20271231",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20260101, 20271231)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
        val date = LocalDate.of(2026, 12, 18)

        assertEquals(-1, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Hronov"))
        assertNull(AlightingConnectionsResolver.resolve(skOnlyGraph, "Hronov", date, "18:08"))
        assertEquals(-1, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Most"))
        assertEquals(-1, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Nové Město"))
        assertEquals(-1, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Hradec Králové hl.n."))

        assertEquals(3, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Bratislava hl."))
        assertEquals(3, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Bratislava, MS"))
        assertEquals(4, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Zvolen"))
        assertEquals(4, AlightingConnectionsResolver.findStopIndex(skOnlyGraph, "Zvolen os.st."))
    }

    @Test
    fun guardsAgainstLongRouteDescriptionWhenShortNamesMissing() {
        val stops = listOf(
            Stop(0, "PCE", "Pardubice hl.n.", normalizeSk("Pardubice hl.n."), 50.03, 15.76),
            Stop(1, "HB", "Havlíčkův Brod", normalizeSk("Havlíčkův Brod"), 49.61, 15.58)
        )
        val longOnlyRoute = RouteInfo(
            id = "r_long",
            agencyId = "CD",
            agencyName = "ČD",
            shortName = "",
            longName = "Havlíčkův Brod - Pardubice centrum",
            desc = "",
            colorHex = "0055A4",
            textColorHex = "FFFFFF"
        )
        val trips = listOf(TripInfo(0, "t0", longOnlyRoute, "DAILY", "Havlíčkův Brod", ""))
        val tripStops = listOf(
            listOf(
                StopTimeEntry(0, 15 * 3600 + 58 * 60, 15 * 3600 + 58 * 60, 1),
                StopTimeEntry(1, 17 * 3600 + 15 * 60, 17 * 3600 + 15 * 60, 2)
            )
        )
        val graph = GtfsGraph(
            feedVersion = "test",
            feedEndDate = "20271211",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = trips,
            tripStops = tripStops,
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20260101, 20271231)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
        val res = AlightingConnectionsResolver.resolve(
            graph = graph,
            stationName = "Pardubice hl.n.",
            tripDate = LocalDate.of(2026, 12, 25),
            arrivalTimeDisplay = "15:51"
        )!!
        assertEquals(listOf("Vlak"), res.connections.map { it.trainLabel })
    }

    @Test
    fun resolvesHronovConnectionsWhenCzechGtfsIsMergedAlongsideHronovce() {
        val skStops = listOf(
            Stop(0, "5616306", "Hronovce", normalizeSk("Hronovce"), 48.00, 18.65),
            Stop(1, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.16, 17.11)
        )
        val skRoute = RouteInfo("r_sk", "ZSSK", "ZSSK", "Os 5930", "", "", "", "")
        val skGraph = GtfsGraph(
            feedVersion = "sk-test",
            feedEndDate = "20271211",
            stops = skStops,
            stopIdToIndex = skStops.associate { it.id to it.index },
            trips = listOf(TripInfo(0, "t_sk", skRoute, "DAILY", "Štúrovo", "5930")),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 19 * 3600 + 41 * 60, 19 * 3600 + 41 * 60, 1),
                    StopTimeEntry(1, 21 * 3600, 21 * 3600, 2)
                )
            ),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20260101, 20271231)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(skStops.size) { emptyList() },
            loadDurationMs = 1L
        )

        val czStops = listOf(
            Stop(0, "5453820", "Hronov", normalizeSk("Hronov"), 50.4723, 16.1772),
            Stop(1, "5453822", "Starkoč", normalizeSk("Starkoč"), 50.4090, 16.0880),
            Stop(2, "5453829", "Broumov", normalizeSk("Broumov"), 50.5855, 16.3318)
        )
        val rSp1877 = RouteInfo("r_1877", "1154", "ČD", "Sp 1877", "", "", "0277BD", "FFFFFF")
        val rSp1874 = RouteInfo("r_1874", "1154", "ČD", "Sp 1874", "", "", "0277BD", "FFFFFF")
        val czGraph = GtfsGraph(
            feedVersion = "cz-test",
            feedEndDate = "20271211",
            stops = czStops,
            stopIdToIndex = czStops.associate { it.id to it.index },
            trips = listOf(
                TripInfo(0, "t_1877", rSp1877, "DAILY", "Starkoč", "1877"),
                TripInfo(1, "t_1874", rSp1874, "DAILY", "Broumov", "1874")
            ),
            tripStops = listOf(
                listOf(
                    StopTimeEntry(0, 18 * 3600 + 49 * 60, 18 * 3600 + 49 * 60, 1),
                    StopTimeEntry(1, 19 * 3600 + 5 * 60, 19 * 3600 + 5 * 60, 2)
                ),
                listOf(
                    StopTimeEntry(0, 19 * 3600 + 9 * 60, 19 * 3600 + 9 * 60, 1),
                    StopTimeEntry(2, 19 * 3600 + 35 * 60, 19 * 3600 + 35 * 60, 2)
                )
            ),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20260101, 20271231)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(czStops.size) { emptyList() },
            loadDurationMs = 1L
        )

        val merged = GtfsGraphMerger.merge(skGraph, czGraph)
        val res = AlightingConnectionsResolver.resolve(
            graph = merged,
            stationName = "Hronov",
            tripDate = LocalDate.of(2026, 12, 25),
            arrivalTimeDisplay = "18:08",
            arrivingTrainCodes = setOf("Sp 2090")
        )
        assertNotNull(res)
        assertEquals("Hronov", res!!.stationName)
        assertEquals(listOf("Sp 1877", "Sp 1874"), res.connections.map { it.trainLabel })
    }

    @Test
    fun tripsByStopDeduplicatesLoopVisitsAndParsesCustomStopTimesColumns() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun add(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            add(
                "agency.txt",
                "agency_id,agency_name,agency_url,agency_timezone,agency_lang\nZSSK,ZSSK,https://zssk.sk,Europe/Bratislava,sk\n"
            )
            add(
                "stops.txt",
                """
                stop_id,stop_name,stop_desc,stop_lat,stop_lon
                ZA,Žilina,,49.22,18.74
                BB,Banská Bystrica,,48.73,19.15
                ZV,Zvolen os.st.,,48.57,19.12
                """.trimIndent()
            )
            add(
                "routes.txt",
                """
                route_id,agency_id,route_short_name,route_long_name,route_type
                R_933,ZSSK,R 933,FATRAN,2
                R_7311,ZSSK,Os 7311,Osobný vlak,2
                """.trimIndent()
            )
            add(
                "trips.txt",
                """
                route_id,service_id,trip_id,trip_headsign,trip_short_name
                R_933,DAILY,T_933,Banská Bystrica,933
                R_7311,DAILY,T_7311,Zvolen os.st.,7311
                """.trimIndent()
            )
            // Non-standard column order + mix of unquoted fast-path and quoted CSV row + loop visit to ZA
            add(
                "stop_times.txt",
                """
                stop_sequence,trip_id,stop_id,departure_time,arrival_time
                1,T_933,ZA,08:00:00,08:00:00
                2,"T_933","BB",09:30:00,09:28:00
                3,T_933,ZA,10:00:00,10:00:00
                1,T_7311,BB,09:35:00,09:35:00
                2,T_7311,ZV,10:05:00,10:05:00
                """.trimIndent()
            )
            add(
                "calendar.txt",
                "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nDAILY,1,1,1,1,1,1,1,20260101,20271231\n"
            )
        }

        val graph = GtfsLoader.loadFromZipStream(ByteArrayInputStream(baos.toByteArray()))
        val zaIdx = graph.stopIdToIndex["ZA"]!!
        val bbIdx = graph.stopIdToIndex["BB"]!!
        // Loop visit to ZA must not duplicate tripIndex 0 in tripsByStop[zaIdx]
        assertEquals(listOf(0), graph.tripsByStop[zaIdx].toList())
        assertEquals(listOf(0, 1), graph.tripsByStop[bbIdx].toList())

        // Verify indexed station departure returns standard direct trip without R/Os continuation merging
        val graphNoLoop = graph.copy(
            tripStops = listOf(
                graph.tripStops[0].take(2),
                graph.tripStops[1]
            )
        )
        val deps = graphNoLoop.sharedRouter.getStationDepartures(
            stopIndex = zaIdx,
            date = LocalDate.of(2026, 12, 25),
            fromSec = 7 * 3600
        )
        assertEquals(1, deps.size)
        assertEquals("R 933", deps.single().trip.route.shortName)
        assertNull(deps.single().combinedTrainLabel)
        assertEquals("Banská Bystrica", deps.single().terminalStop.name)
    }
}
