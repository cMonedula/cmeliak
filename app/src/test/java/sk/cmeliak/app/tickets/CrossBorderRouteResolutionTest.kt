package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.GtfsLoader
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.CmeliakWrappedEngine
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.WrappedPeriod
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CrossBorderRouteResolutionTest {

    private fun loadRealGtfsOrNull(): GtfsGraph? {
        val candidates = listOf(
            File("src/main/assets/gtfs.zip"),
            File("app/src/main/assets/gtfs.zip")
        )
        val file = candidates.firstOrNull { it.exists() } ?: return null
        return file.inputStream().use { GtfsLoader.loadFromZipStream(it) }
    }

    private fun testStop(idx: Int, id: String, name: String): Stop {
        return Stop(idx, id, name, normalizeSk(name), 48.0, 17.0)
    }

    @Test
    fun canonicalStationMatchingHandlesCarrierAndExonymNames() {
        val stops = listOf(
            testStop(0, "5613206", "Bratislava hl.st."),
            testStop(1, "5613210", "Bratislava-Petržalka"),
            testStop(2, "5453613", "Pardubice hl.n."),
            testStop(3, "5613016", "Kúty"),
            testStop(4, "8103000", "Wien Hbf"),
            testStop(5, "5434123", "Český Těšín (Czeski Cieszyn)")
        )

        assertEquals("Bratislava hl.st.", StationNameMatcher.findBestStop(stops, "Bratislava, MS")?.name)
        assertEquals("Pardubice hl.n.", StationNameMatcher.findBestStop(stops, "Pardubice, MS")?.name)
        assertEquals("Bratislava hl.st.", StationNameMatcher.findBestStop(stops, "Bratislava hl. st.")?.name)
        assertEquals("Kúty", StationNameMatcher.findBestStop(stops, "Kúty št. hr.")?.name)
        assertEquals("Wien Hbf", StationNameMatcher.findBestStop(stops, "Viedeň hl. st.")?.name)
        assertEquals("Český Těšín (Czeski Cieszyn)", StationNameMatcher.findBestStop(stops, "Český Těšín")?.name)
    }

    @Test
    fun regioJetBratislavaMsToPardubiceMsResolvesAllStopsFromGtfs() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(12, 40).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-1048",
            title = "Bratislava, MS → Pardubice, MS",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Bratislava, MS",
            destination = "Pardubice, MS",
            validFromDisplay = "25. 12. 2026 12:40",
            validToDisplay = "25. 12. 2026 15:51",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 1048",
            legs = listOf(ParsedTicketLeg("Bratislava, MS", "Pardubice, MS", "RJ 1048", "12:40 → 15:51 • STANDARD")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("Bratislava hl.st.", leg.fromName)
        assertEquals("Pardubice hl.n.", leg.toName)
        assertEquals(7, leg.allStops.size)

        val activeNames = leg.allStops.filter { it.isActiveSegment }.map { it.name }
        assertEquals(
            listOf("Bratislava hl.st.", "Břeclav", "Brno hl.n.", "Brno-Židenice", "Pardubice hl.n."),
            activeNames
        )
        assertTrue(leg.allStops.none { it.isForeignContinuation })
    }

    @Test
    fun outgoingCrossBorderOnMatchedTripAppendsForeignContinuation() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(12, 40).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-1048-hronov",
            title = "Bratislava, MS → Hronov",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Bratislava, MS",
            destination = "Hronov",
            validFromDisplay = "25. 12. 2026 12:40",
            validToDisplay = "25. 12. 2026 17:30",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 1048",
            legs = listOf(ParsedTicketLeg("Bratislava, MS", "Hronov", "RJ 1048", "12:40 → 17:30")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("Bratislava hl.st.", leg.fromName)
        assertEquals("Hronov", leg.toName)
        assertTrue(leg.allStops.size >= 7)

        val lastStop = leg.allStops.last()
        assertEquals("Hronov", lastStop.name)
        assertTrue(lastStop.isForeignContinuation)
        assertTrue(lastStop.isAlightStop)
        assertTrue(lastStop.isActiveSegment)
        assertTrue(leg.allStops.first().isBoardStop)
    }

    @Test
    fun incomingCrossBorderOnMatchedTripPrependsForeignContinuation() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(5, 30).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-1041-hronov",
            title = "Hronov → Bratislava, MS",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Hronov",
            destination = "Bratislava, MS",
            validFromDisplay = "25. 12. 2026 05:30",
            validToDisplay = "25. 12. 2026 11:54",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 1041",
            legs = listOf(ParsedTicketLeg("Hronov", "Bratislava, MS", "RJ 1041", "05:30 → 11:54")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("Hronov", leg.fromName)
        assertEquals("Bratislava hl.st.", leg.toName)
        assertTrue(leg.allStops.size >= 7)

        val firstStop = leg.allStops.first()
        assertEquals("Hronov", firstStop.name)
        assertTrue(firstStop.isForeignContinuation)
        assertTrue(firstStop.isBoardStop)
        assertTrue(firstStop.isActiveSegment)

        val lastStop = leg.allStops.last()
        assertEquals("Bratislava hl.st.", lastStop.name)
        assertTrue(lastStop.isAlightStop)
    }

    @Test
    fun unmatchedTrainOutgoingResolvesSlovakRouteToBorderPoint() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-9999-out",
            title = "Trnava → Hronov",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Trnava",
            destination = "Hronov",
            validFromDisplay = "25. 12. 2026 08:00",
            validToDisplay = "25. 12. 2026 14:30",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 9999",
            legs = listOf(ParsedTicketLeg("Trnava", "Hronov", "RJ 9999", "08:00 → 14:30")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("Trnava", leg.fromName)
        assertEquals("Hronov", leg.toName)
        assertTrue("Expected >= 3 stops (Trnava..Border -> Hronov), got ${leg.allStops.size}", leg.allStops.size >= 3)

        val boardStop = leg.allStops.firstOrNull { it.isBoardStop }
        assertNotNull("Expected a boarding stop", boardStop)
        assertEquals("Trnava", boardStop!!.name)
        val borderStop = leg.allStops.firstOrNull { it.isBorderPoint }
        assertNotNull("Expected a Slovak border stop", borderStop)
        assertFalse(borderStop!!.isForeignContinuation)
        val lastStop = leg.allStops.last()
        assertEquals("Hronov", lastStop.name)
        assertTrue(lastStop.isForeignContinuation)
        assertTrue(lastStop.isAlightStop)
    }

    @Test
    fun unmatchedEveningTrainOutgoingUsesCsaBorderFallback() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(20, 30).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-9997-evening",
            title = "Trnava → Hronov",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Trnava",
            destination = "Hronov",
            validFromDisplay = "25. 12. 2026 20:30",
            validToDisplay = "26. 12. 2026 02:00",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 9997",
            legs = listOf(ParsedTicketLeg("Trnava", "Hronov", "RJ 9997", "20:30 → 02:00")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertTrue("Expected >= 3 stops (Trnava..Border -> Hronov), got ${leg.allStops.size}", leg.allStops.size >= 3)
        assertEquals("Trnava", leg.allStops.first().name)
        assertTrue(leg.allStops.first().isBoardStop)
        val borderStop = leg.allStops.firstOrNull { it.isBorderPoint }
        assertNotNull("Expected a Slovak border stop", borderStop)
        assertFalse(borderStop!!.isForeignContinuation)
        assertEquals("Hronov", leg.allStops.last().name)
        assertTrue(leg.allStops.last().isForeignContinuation)
        assertTrue(leg.allStops.last().isAlightStop)
    }

    @Test
    fun unmatchedTrainIncomingResolvesSlovakRouteFromBorderPoint() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(6, 0).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "rj-9998-in",
            title = "Hronov → Trnava",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Hronov",
            destination = "Trnava",
            validFromDisplay = "25. 12. 2026 06:00",
            validToDisplay = "25. 12. 2026 13:30",
            departureEpochMillis = depMs,
            trainsSummary = "RJ 9998",
            legs = listOf(ParsedTicketLeg("Hronov", "Trnava", "RJ 9998", "06:00 → 13:30")),
            carrierId = Carrier.REGIOJET.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("Hronov", leg.fromName)
        assertEquals("Trnava", leg.toName)
        assertTrue("Expected >= 3 stops (Hronov -> Border..Trnava), got ${leg.allStops.size}", leg.allStops.size >= 3)

        val firstStop = leg.allStops.first()
        assertEquals("Hronov", firstStop.name)
        assertTrue(firstStop.isForeignContinuation)
        assertTrue(firstStop.isBoardStop)
        val borderStop = leg.allStops.firstOrNull { it.isBorderPoint }
        assertNotNull("Expected a Slovak border stop", borderStop)
        assertFalse(borderStop!!.isForeignContinuation)
        assertEquals("Trnava", leg.allStops.last().name)
        assertTrue(leg.allStops.last().isAlightStop)
    }

    @Test
    fun frozenStopPointRoundTripPreservesBorderAndForeignFlags() {
        val border = FrozenStopPoint(
            name = "Kúty",
            arrivalTime = "09:12",
            departureTime = "09:14",
            lat = 48.6629,
            lon = 17.0474,
            isActiveSegment = true,
            isBoardStop = false,
            isAlightStop = false,
            isBorderPoint = true,
            isForeignContinuation = false
        )
        val foreign = FrozenStopPoint(
            name = "Hronov",
            arrivalTime = "14:30",
            departureTime = "",
            lat = 0.0,
            lon = 0.0,
            isActiveSegment = true,
            isBoardStop = false,
            isAlightStop = true,
            isBorderPoint = false,
            isForeignContinuation = true
        )

        val borderRestored = FrozenStopPoint.fromJson(border.toJson())
        assertNotNull(borderRestored)
        assertTrue(borderRestored!!.isBorderPoint)
        assertFalse(borderRestored.isForeignContinuation)

        val foreignRestored = FrozenStopPoint.fromJson(foreign.toJson())
        assertNotNull(foreignRestored)
        assertFalse(foreignRestored!!.isBorderPoint)
        assertTrue(foreignRestored.isForeignContinuation)
    }

    @Test
    fun domesticPartialMatchR936ZvolenMestoToZilinaNeverShowsBorderBadges() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(10, 9).atZone(zone).toInstant().toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25).atTime(12, 1).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "zssk-r936-zv",
            title = "Zvolen mesto → Žilina",
            matrixSize = 23,
            matrixBitsBase64 = "",
            addedAtMillis = 1L,
            origin = "Zvolen mesto",
            destination = "Žilina",
            validFromDisplay = "25. 12. 2026 10:09",
            validToDisplay = "25. 12. 2026 12:01",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "R 936",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Zvolen mesto", "Žilina", "R 936", "10:09 → 12:01 • 2. trieda")),
            carrierId = Carrier.ZSSK.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertEquals("R 936", leg.trainCode)
        assertTrue(leg.allStops.size >= 7)

        val boardStop = leg.allStops.first { it.isBoardStop }
        assertEquals("Zvolen mesto", boardStop.name)
        assertFalse(boardStop.isForeignContinuation)
        assertTrue("Expected real Slovak latitude for Zvolen mesto", boardStop.lat > 48.0)
        assertTrue("Expected real Slovak longitude for Zvolen mesto", boardStop.lon > 18.0)

        val bbStop = leg.allStops.firstOrNull { it.name == "Banská Bystrica" }
        assertNotNull("Expected Banská Bystrica along R 936", bbStop)
        assertFalse(bbStop!!.isBorderPoint)

        val lastStop = leg.allStops.last()
        assertEquals("Žilina", lastStop.name)
        assertTrue(lastStop.isAlightStop)

        assertTrue("No stop may be marked foreign on a domestic journey", leg.allStops.none { it.isForeignContinuation })
        assertTrue("No stop may be marked as border on a domestic journey", leg.allStops.none { it.isBorderPoint })
    }

    @Test
    fun staleFrozenSnapshotWithBogusDomesticBorderBadgesIsSanitizedAndHealed() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(10, 9).atZone(zone).toInstant().toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25).atTime(12, 1).atZone(zone).toInstant().toEpochMilli()
        val beforeDepMs = depMs - 3600_000L
        val afterArrMs = arrMs + 2 * 24 * 3600_000L

        val staleFrozen = FrozenTicketRouteSnapshot(
            feedVersion = graph!!.feedVersion,
            frozenAtMillis = beforeDepMs,
            estimatedKm = 116,
            legs = listOf(
                FrozenTicketLeg(
                    trainCode = "R 936",
                    trainName = "FATRAN",
                    agencyName = "ZSSK",
                    fromName = "Zvolen mesto",
                    toName = "Žilina",
                    depTime = "10:09",
                    arrTime = "12:01",
                    durationMinutes = 112,
                    subtitleInfo = "2. trieda",
                    finalTerminal = "Žilina",
                    stops = listOf(
                        FrozenStopPoint(
                            name = "Zvolen mesto",
                            arrivalTime = "",
                            departureTime = "10:09",
                            lat = 0.0,
                            lon = 0.0,
                            isActiveSegment = true,
                            isBoardStop = true,
                            isAlightStop = false,
                            isBorderPoint = false,
                            isForeignContinuation = true
                        ),
                        FrozenStopPoint(
                            name = "Banská Bystrica",
                            arrivalTime = "10:36",
                            departureTime = "10:36",
                            lat = 48.7362,
                            lon = 19.1533,
                            isActiveSegment = true,
                            isBoardStop = false,
                            isAlightStop = false,
                            isBorderPoint = true,
                            isForeignContinuation = false
                        ),
                        FrozenStopPoint(
                            name = "Žilina",
                            arrivalTime = "12:01",
                            departureTime = "",
                            lat = 49.2266,
                            lon = 18.7469,
                            isActiveSegment = true,
                            isBoardStop = false,
                            isAlightStop = true,
                            isBorderPoint = false,
                            isForeignContinuation = false
                        )
                    )
                )
            )
        )

        val ticket = StoredTicket(
            id = "zssk-r936-stale-frozen",
            title = "Zvolen mesto → Žilina",
            matrixSize = 23,
            matrixBitsBase64 = "",
            addedAtMillis = beforeDepMs,
            origin = "Zvolen mesto",
            destination = "Žilina",
            validFromDisplay = "25. 12. 2026 10:09",
            validToDisplay = "25. 12. 2026 12:01",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "R 936",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Zvolen mesto", "Žilina", "R 936", "10:09 → 12:01 • 2. trieda")),
            carrierId = Carrier.ZSSK.id,
            frozenRoute = staleFrozen
        )

        assertTrue(ItineraryBuilder.hasInvalidDomesticBorderFlags(staleFrozen, graph))
        assertTrue(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, graph, nowMs = beforeDepMs))
        assertFalse(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, graph, nowMs = afterArrMs))

        val activeModel = ItineraryBuilder.fromTickets(listOf(ticket), graph = graph, nowMs = beforeDepMs)
        val expiredModel = ItineraryBuilder.fromTickets(listOf(ticket), graph = graph, nowMs = afterArrMs)

        listOf(activeModel, expiredModel).forEach { model ->
            val leg = model.legs.first()
            assertTrue(leg.allStops.none { it.isForeignContinuation })
            assertTrue(leg.allStops.none { it.isBorderPoint })
            assertTrue(leg.allStops.first().lat > 48.0)
        }
    }

    private fun loadSyntheticBBContinuationGraph(): GtfsGraph {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun addCsv(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.trimIndent().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addCsv(
                "feed_info.txt",
                """
                feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version
                iTranSys,https://itransys.eu,slk,20261201,20261231,20261113
                """.trimIndent()
            )
            addCsv(
                "agency.txt",
                """
                agency_id,agency_name,agency_url,agency_timezone
                0,"Železničná spoločnosť Slovensko, a.s.",https://www.slovakrail.sk,Europe/Bratislava
                """.trimIndent()
            )
            addCsv(
                "calendar.txt",
                """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                SVC1,1,1,1,1,1,1,1,20261201,20261231
                """.trimIndent()
            )
            addCsv(
                "stops.txt",
                """
                stop_id,stop_code,stop_name,stop_desc,stop_lat,stop_lon
                5613400,,Žilina,,49.2266,18.7469
                5613410,,Vrútky,,49.1133,18.9234
                5613420,,Banská Bystrica,,48.7362,19.1533
                5613430,,Zvolen mesto,,48.5790,19.1240
                5613440,,Zvolen osob.st.,,48.5720,19.1160
                """.trimIndent()
            )
            addCsv(
                "routes.txt",
                """
                route_id,agency_id,route_short_name,route_long_name,route_desc,route_type
                R_933,0,"R 933","FATRAN","",102
                R_7311,0,"Os 7311","","",106
                R_7313,0,"Os 7313","","",106
                """.trimIndent()
            )
            addCsv(
                "trips.txt",
                """
                trip_id,route_id,service_id,trip_headsign,trip_short_name,direction_id,block_id,shape_id,wheelchair_accessible
                T_933,R_933,SVC1,"Banská Bystrica","R 933",0,,,1
                T_7311,R_7311,SVC1,"Zvolen osob.st.","Os 7311",0,,,1
                T_7313,R_7313,SVC1,"Zvolen osob.st.","Os 7313",0,,,1
                """.trimIndent()
            )
            addCsv(
                "stop_times.txt",
                """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence
                T_933,07:50:00,07:50:00,5613400,1
                T_933,08:09:00,08:11:00,5613410,2
                T_933,09:25:00,09:25:00,5613420,3
                T_7311,09:48:00,09:48:00,5613420,1
                T_7311,10:16:00,10:17:00,5613430,2
                T_7311,10:20:00,10:20:00,5613440,3
                T_7313,11:21:00,11:21:00,5613430,1
                T_7313,11:24:00,11:24:00,5613440,2
                """.trimIndent()
            )
        }
        return GtfsLoader.loadFromZipStream(ByteArrayInputStream(baos.toByteArray()))
    }

    @Test
    fun zsskR933ZilinaToZvolenMestoResolvesBanskaBystricaContinuationAndTransferToOs7313() {
        val graph: GtfsGraph? = loadSyntheticBBContinuationGraph()

        val zone = ZoneId.of("Europe/Bratislava")
        val dep1 = LocalDate.of(2026, 12, 11).atTime(7, 50).atZone(zone).toInstant().toEpochMilli()
        val exp1 = LocalDate.of(2026, 12, 11).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dep2 = LocalDate.of(2026, 12, 11).atTime(11, 21).atZone(zone).toInstant().toEpochMilli()
        val exp2 = LocalDate.of(2026, 12, 11).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val ticket1 = StoredTicket(
            id = "zssk-r933-zv-mesto",
            title = "Žilina → Zvolen mesto",
            matrixSize = 23,
            matrixBitsBase64 = "",
            addedAtMillis = dep1 - 3600_000L,
            origin = "Žilina",
            destination = "Zvolen mesto",
            validFromDisplay = "11. 12. 2026 07:50",
            validToDisplay = "11. 12. 2026 12:00",
            departureEpochMillis = dep1,
            arrivalEpochMillis = exp1,
            trainsSummary = "R 933",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Žilina", "Zvolen mesto", "R 933", "Km: 96 NO-R-2.tr.")),
            carrierId = Carrier.ZSSK.id
        )
        val ticket2 = StoredTicket(
            id = "zssk-os7313-zv-os",
            title = "Zvolen mesto → Zvolen osob.st.",
            matrixSize = 23,
            matrixBitsBase64 = "",
            addedAtMillis = dep1 - 3600_000L,
            origin = "Zvolen mesto",
            destination = "Zvolen osob.st.",
            validFromDisplay = "11. 12. 2026 11:21",
            validToDisplay = "11. 12. 2026 12:00",
            departureEpochMillis = dep2,
            arrivalEpochMillis = exp2,
            trainsSummary = "Os 7313",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Zvolen mesto", "Zvolen osob.st.", "Os 7313", "Km: 1 NO-Os-2.tr.")),
            carrierId = Carrier.ZSSK.id
        )

        val model = ItineraryBuilder.fromTickets(listOf(ticket1, ticket2), graph, nowMs = dep1)
        assertEquals(3, model.legs.size)
        assertEquals("R 933", model.legs[0].trainCode)
        assertEquals("07:50", model.legs[0].depTime)
        assertEquals("09:25", model.legs[0].arrTime)
        assertEquals("Banská Bystrica", model.legs[0].toName)
        assertEquals(23, model.legs[0].transferWaitMinutesAfter)

        assertEquals("Os 7311", model.legs[1].trainCode)
        assertEquals("09:48", model.legs[1].depTime)
        assertEquals("10:16", model.legs[1].arrTime)
        assertEquals("Zvolen mesto", model.legs[1].toName)
        assertEquals(65, model.legs[1].transferWaitMinutesAfter)

        assertEquals("Os 7313", model.legs[2].trainCode)
        assertEquals("11:21", model.legs[2].depTime)
        assertEquals("11:24", model.legs[2].arrTime)
        assertEquals(null, model.legs[2].transferWaitMinutesAfter)

        assertEquals(30, ItineraryBuilder.computeTransferWaitMinutes("23:45", "00:15"))
        assertEquals(0, ItineraryBuilder.computeTransferWaitMinutes("10:16", "10:16"))

        val staleFrozenValidTo = FrozenTicketRouteSnapshot(
            feedVersion = graph!!.feedVersion,
            frozenAtMillis = dep1,
            estimatedKm = 96,
            legs = listOf(
                FrozenTicketLeg(
                    trainCode = "R 933",
                    trainName = "FATRAN",
                    agencyName = "ZSSK",
                    fromName = "Žilina",
                    toName = "Zvolen mesto",
                    depTime = "07:50",
                    arrTime = "12:00",
                    durationMinutes = 250,
                    subtitleInfo = "96 km • 2. trieda",
                    finalTerminal = "Zvolen mesto",
                    stops = listOf(
                        FrozenStopPoint("Žilina", "07:50", "07:50", 49.2266, 18.7469, true, true, false),
                        FrozenStopPoint("Banská Bystrica", "09:25", "09:25", 48.7362, 19.1533, true, false, false),
                        FrozenStopPoint("Zvolen mesto", "12:00", "", 48.5790, 19.1240, true, false, true)
                    ),
                    carrierId = Carrier.ZSSK.id
                )
            )
        )
        assertTrue(ItineraryBuilder.hasStalePartialValidToArrival(ticket1, staleFrozenValidTo))
        val staleTicket1 = ticket1.copy(frozenRoute = staleFrozenValidTo)
        assertTrue(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(staleTicket1, graph, nowMs = dep1))
        val healedModel = ItineraryBuilder.fromTickets(listOf(staleTicket1, ticket2), graph, nowMs = dep1)
        assertEquals(3, healedModel.legs.size)
        assertEquals(listOf("R 933", "Os 7311", "Os 7313"), healedModel.legs.map { it.trainCode })
        assertEquals(listOf(23, 65, null), healedModel.legs.map { it.transferWaitMinutesAfter })
    }

    @Test
    fun r832LeviceToTruncatedOrNbspBratislavaMatchesMainStationWithoutForeignTag() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(8, 12).atZone(zone).toInstant().toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val variants = listOf(
            "Bratislava hl.",
            "Bratislava\u00A0hl.",
            "Bratislava hl.\u00A0",
            "Bratislava hl.s",
            "Bratislava\u202Fhl."
        )

        for (destName in variants) {
            val ticket = StoredTicket(
                id = "r832-$destName",
                title = "Levice → $destName",
                matrixSize = 29,
                matrixBitsBase64 = "",
                addedAtMillis = depMs,
                origin = "Levice",
                destination = destName,
                validFromDisplay = "25. 12. 2026 08:12",
                validToDisplay = "25. 12. 2026 12:00",
                departureEpochMillis = depMs,
                arrivalEpochMillis = arrMs,
                trainsSummary = "R 832",
                travelClass = "2.tr.",
                legs = listOf(ParsedTicketLeg("Levice", destName, "R 832", "Km: 132 NO-R-2.tr.")),
                carrierId = Carrier.ZSSK.id
            )

            val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
            assertEquals("Expected 1 leg for '$destName'", 1, legs.size)
            val leg = legs.first()
            assertEquals("Bratislava hl.st.", leg.toName)
            assertEquals("10:08", leg.arrTime)
            assertEquals("Bratislava hl.st.", leg.finalTerminal)
            assertTrue("No stop should be foreign for '$destName'", leg.allStops.none { it.isForeignContinuation })
            assertEquals(1, leg.allStops.count { it.name == "Bratislava hl.st." })
            assertTrue(leg.allStops.last().isAlightStop)
        }
    }

    @Test
    fun matchTicketLegToTripPrefersActiveVariantForTravelDate() {
        val stops = listOf(
            Stop(0, "5610010", "Levice", normalizeSk("Levice"), 48.21, 18.60),
            Stop(1, "5614616", "Bratislava-N.Mesto", normalizeSk("Bratislava-N.Mesto"), 48.16, 17.13),
            Stop(2, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.16, 17.11)
        )
        val route = sk.cmeliak.app.gtfs.RouteInfo("r832", "0", "ZSSK", "R 832", "URPÍN", "R", "E05A00", "FFFFFF")
        val tOld = sk.cmeliak.app.gtfs.TripInfo(0, "t_old", route, "S_OLD", "Bratislava-N.Mesto", "832")
        val tNew = sk.cmeliak.app.gtfs.TripInfo(1, "t_new", route, "S_NEW", "Bratislava hl.st.", "832")
        val graph = GtfsGraph(
            feedVersion = "test-variants",
            feedStartDate = "20260901",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(tOld, tNew),
            tripStops = listOf(
                listOf(
                    sk.cmeliak.app.gtfs.StopTimeEntry(0, 8 * 3600 + 12 * 60, 8 * 3600 + 12 * 60, 1),
                    sk.cmeliak.app.gtfs.StopTimeEntry(1, 10 * 3600 + 11 * 60, 10 * 3600 + 11 * 60, 2)
                ),
                listOf(
                    sk.cmeliak.app.gtfs.StopTimeEntry(0, 8 * 3600 + 12 * 60, 8 * 3600 + 12 * 60, 1),
                    sk.cmeliak.app.gtfs.StopTimeEntry(2, 10 * 3600 + 8 * 60, 10 * 3600 + 8 * 60, 2)
                )
            ),
            calendars = mapOf(
                "S_OLD" to sk.cmeliak.app.gtfs.ServiceCalendar("S_OLD", 0b1111111, 20260901, 20261121),
                "S_NEW" to sk.cmeliak.app.gtfs.ServiceCalendar("S_NEW", 0b1111111, 20261122, 20261212)
            ),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )

        val octMatch = graph.matchTicketLegToTrip("R 832", "Levice", "Bratislava hl.", LocalDate.of(2026, 10, 15))
        val decMatch = graph.matchTicketLegToTrip("R 832", "Levice", "Bratislava hl.", LocalDate.of(2026, 12, 5))
        assertEquals("t_old", octMatch?.id)
        assertEquals("t_new", decMatch?.id)
    }

    @Test
    fun domesticZsskTicketUnknownStopNeverGetsForeignTagOrTariffEndTime() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(8, 12).atZone(zone).toInstant().toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "r832-unknown-ba",
            title = "Levice → Bratislava-Nová Stanica",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = depMs,
            origin = "Levice",
            destination = "Bratislava-Nová Stanica",
            validFromDisplay = "25. 12. 2026 08:12",
            validToDisplay = "25. 12. 2026 12:00",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "R 832",
            travelClass = "2.tr.",
            legs = listOf(ParsedTicketLeg("Levice", "Bratislava-Nová Stanica", "R 832", "Km: 132 NO-R-2.tr.")),
            carrierId = Carrier.ZSSK.id
        )

        val legs = ItineraryBuilder.resolveLiveLegsForTicket(ticket, graph)
        assertEquals(1, legs.size)
        val leg = legs.first()
        assertTrue(leg.allStops.none { it.isForeignContinuation })
        assertEquals("", leg.arrTime)
    }

    @Test
    fun healsFrozenSnapshotWithDuplicateBratislavaForeignStopAnd1200() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("gtfs.zip asset must exist", graph != null)

        val zone = ZoneId.of("Europe/Bratislava")
        val depMs = LocalDate.of(2026, 12, 25).atTime(8, 12).atZone(zone).toInstant().toEpochMilli()
        val arrMs = LocalDate.of(2026, 12, 25).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val brokenFrozen = FrozenTicketRouteSnapshot(
            feedVersion = graph!!.feedVersion,
            frozenAtMillis = depMs,
            estimatedKm = 132,
            legs = listOf(
                FrozenTicketLeg(
                    trainCode = "R 832",
                    trainName = "URPÍN",
                    agencyName = "ZSSK",
                    fromName = "Levice",
                    toName = "Bratislava hl.",
                    depTime = "08:12",
                    arrTime = "12:00",
                    durationMinutes = 228,
                    subtitleInfo = "132 km • 2. trieda",
                    finalTerminal = "Bratislava hl.",
                    stops = listOf(
                        FrozenStopPoint("Levice", "08:10", "08:12", 48.21, 18.60, true, true, false),
                        FrozenStopPoint("Bratislava-Vinohrady", "10:01", "10:03", 48.18, 17.13, true, false, false),
                        FrozenStopPoint("Bratislava hl.st.", "10:08", "10:08", 48.16, 17.11, true, false, false),
                        FrozenStopPoint("Bratislava hl.", "12:00", "", 0.0, 0.0, true, false, true, isForeignContinuation = true)
                    ),
                    carrierId = Carrier.ZSSK.id
                )
            )
        )
        val ticket = StoredTicket(
            id = "r832-broken-frozen",
            title = "Levice → Bratislava hl.",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = depMs,
            origin = "Levice",
            destination = "Bratislava hl.",
            validFromDisplay = "25. 12. 2026 08:12",
            validToDisplay = "25. 12. 2026 12:00",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "R 832",
            travelClass = "2.tr.",
            legs = listOf(ParsedTicketLeg("Levice", "Bratislava hl.", "R 832", "Km: 132 NO-R-2.tr.")),
            frozenRoute = brokenFrozen,
            carrierId = Carrier.ZSSK.id
        )

        assertTrue(ItineraryBuilder.hasInvalidDomesticBorderFlags(brokenFrozen, graph))
        assertTrue(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, graph, nowMs = depMs))

        val healed = ItineraryBuilder.fromTickets(listOf(ticket), graph, nowMs = depMs)
        assertEquals(1, healed.legs.size)
        val leg = healed.legs.first()
        assertEquals("Bratislava hl.st.", leg.toName)
        assertEquals("10:08", leg.arrTime)
        assertTrue(leg.allStops.none { it.isForeignContinuation })
        assertEquals(1, leg.allStops.count { it.name == "Bratislava hl.st." })
    }

    @Test
    fun resolveLegCarrierForTicketPreservesNonZsskCarrierOverGenericZssk() {
        assertEquals(Carrier.CD, ItineraryBuilder.resolveLegCarrierForTicket(Carrier.ZSSK, "cd"))
        assertEquals(Carrier.ARRIVA, ItineraryBuilder.resolveLegCarrierForTicket(Carrier.ARRIVA, "cd"))
        assertEquals(Carrier.CD, ItineraryBuilder.resolveLegCarrierForTicket(Carrier.CD, "zssk"))
        assertEquals(Carrier.ZSSK, ItineraryBuilder.resolveLegCarrierForTicket(Carrier.ZSSK, "zssk"))
        assertEquals(Carrier.ZSSK, ItineraryBuilder.resolveLegCarrierForTicket(Carrier.ZSSK, null))
    }

    @Test
    fun frozenCdTicketSelfHealsLegacyZsskLegCarrierInItineraryAndWrapped() {
        val depDate = LocalDate.of(2025, 12, 18)
        val depMs = depDate.atTime(7, 21).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val arrMs = depDate.atTime(10, 3).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val legacyFrozen = FrozenTicketRouteSnapshot(
            feedVersion = "legacy-2025",
            frozenAtMillis = depMs,
            estimatedKm = 180,
            legs = listOf(
                FrozenTicketLeg(
                    trainCode = "EC 220",
                    trainName = "Valašský expres",
                    agencyName = "ZSSK",
                    fromName = "Žilina",
                    toName = "Olomouc hl.n.",
                    depTime = "07:21",
                    arrTime = "10:03",
                    durationMinutes = 162,
                    subtitleInfo = "2. trieda",
                    finalTerminal = "Praha hl.n.",
                    stops = listOf(
                        FrozenStopPoint("Žilina", "", "07:21", 49.227, 18.746, true, true, false),
                        FrozenStopPoint("Olomouc hl.n.", "10:03", "", 49.592, 17.278, true, false, true)
                    ),
                    carrierId = Carrier.ZSSK.id
                )
            )
        )
        val healedLegs = ItineraryBuilder.legsFromFrozenSnapshot(
            snapshot = legacyFrozen,
            graph = null,
            ticketCarrierId = Carrier.CD.id
        )
        assertEquals(1, healedLegs.size)
        assertEquals(Carrier.CD, healedLegs.first().carrier)
        assertEquals("ČD", healedLegs.first().agencyName)

        val cdTicket = StoredTicket(
            id = "synthetic-cd-ec220",
            title = "Žilina → Olomouc hl.n.",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = depMs,
            origin = "Žilina",
            destination = "Olomouc hl.n.",
            validFromDisplay = "18. 12. 2025 07:21",
            validToDisplay = "18. 12. 2025 10:03",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "EC 220",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Žilina", "Olomouc hl.n.", "EC 220", "2. trieda")),
            frozenRoute = legacyFrozen,
            carrierId = Carrier.CD.id
        )
        val period = WrappedPeriod(
            id = "2025-2026",
            label = "2025/2026",
            startDate = LocalDate.of(2025, 12, 14),
            endDate = LocalDate.of(2026, 12, 12)
        )
        val wrapped = CmeliakWrappedEngine.compute(
            tickets = listOf(cdTicket),
            tripGroups = emptyList(),
            graph = null,
            period = period,
            nowMs = arrMs + 86_400_000L
        )
        assertEquals(1, wrapped.carrierBreakdown.firstOrNull { it.label == "ČD" }?.count)
        assertEquals(null, wrapped.carrierBreakdown.firstOrNull { it.label == "ZSSK" })
    }

    @Test
    fun liveResolutionPreservesCdCarrierWhenMatchedZsrTripUsesGenericZsskAgency() {
        val graph = loadRealGtfsOrNull()
        assumeTrue("Bundled gtfs.zip not available", graph != null)
        graph!!

        val depDate = LocalDate.of(2026, 12, 18)
        val depMs = depDate.atTime(7, 21).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val arrMs = depDate.atTime(10, 3).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val cdTicket = StoredTicket(
            id = "synthetic-cd-ec220-live",
            title = "Žilina → Olomouc hl.n.",
            matrixSize = 29,
            matrixBitsBase64 = "",
            addedAtMillis = depMs,
            origin = "Žilina",
            destination = "Olomouc hl.n.",
            validFromDisplay = "18. 12. 2026 07:21",
            validToDisplay = "18. 12. 2026 10:03",
            departureEpochMillis = depMs,
            arrivalEpochMillis = arrMs,
            trainsSummary = "EC 220",
            travelClass = "2. trieda",
            legs = listOf(ParsedTicketLeg("Žilina", "Olomouc hl.n.", "EC 220", "2. trieda")),
            carrierId = Carrier.CD.id
        )

        val liveLegs = ItineraryBuilder.resolveLiveLegsForTicket(cdTicket, graph)
        assertEquals(1, liveLegs.size)
        assertEquals(Carrier.CD, liveLegs.first().carrier)
        assertEquals("ČD", liveLegs.first().agencyName)
    }
}
