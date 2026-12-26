package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.ServiceCalendar
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.StopTimeEntry
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.CmeliakWrappedEngine
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.WrappedPeriod
import sk.cmeliak.app.ui.computeRailStats
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class HistoricTrainJsonParserTest {

    private val bratislavaZone = ZoneId.of("Europe/Bratislava")

    private fun readTemplateBytes(): ByteArray {
        val candidates = listOf(
            File("templates/historic_train_template.json"),
            File("../templates/historic_train_template.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate templates/historic_train_template.json from ${File(".").absolutePath}")
        return file.readBytes()
    }

    private fun buildDummyGraph(): GtfsGraph {
        val stops = listOf(
            Stop(0, "5610010", "Bratislava východ", normalizeSk("Bratislava východ"), 48.1981, 17.1636),
            Stop(1, "5613206", "Bratislava hl.st.", normalizeSk("Bratislava hl.st."), 48.1583, 17.1066),
            Stop(2, "5612208", "Trnava", normalizeSk("Trnava"), 48.3709, 17.5819)
        )
        val route = RouteInfo(
            id = "R1",
            agencyId = "0",
            agencyName = "ZSSK",
            shortName = "Os 3000",
            longName = "",
            desc = "Os",
            colorHex = "178E57",
            textColorHex = "FFFFFF"
        )
        val trip = TripInfo(0, "T1", route, "DAILY", "Trnava", "3000")
        val stopTimes = listOf(
            StopTimeEntry(0, 36000, 36000, 1),
            StopTimeEntry(2, 39600, 39600, 2)
        )
        return GtfsGraph(
            feedVersion = "20261201",
            feedStartDate = "20251214",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(stopTimes),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20251214, 20261212)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
    }

    @Test
    fun parsesRepositoryTemplateFile() {
        val bytes = readTemplateBytes()
        assertTrue(HistoricTrainJsonParser.isHistoricTrainJsonBytes(bytes))

        val parsed = HistoricTrainJsonParser.parse(bytes, nowMs = 1_700_000_000_000L)
        assertEquals(1, parsed.size)

        val ticket = parsed.first()
        assertEquals(TicketBarcodeType.NONE, ticket.barcodeType)
        assertFalse(ticket.hasBarcode)
        assertEquals(0, ticket.matrixSize)
        assertEquals("", ticket.matrixBitsBase64)
        assertEquals(Carrier.HISTORIC, Carrier.fromId(ticket.carrierId))
        assertEquals("Parný vlak na Rendez", ticket.title)
        assertEquals("hist-2026-06-20-parny-vlak-trnava", ticket.documentNumber)
        assertEquals("Bratislava východ", ticket.origin)
        assertEquals("Trnava", ticket.destination)
        assertEquals("MOs 30101", ticket.trainsSummary)
        assertEquals("8,00 €", ticket.priceDisplay)
        assertEquals("Vozeň 2, miesto 14", ticket.seatNote)
        assertNotNull(ticket.frozenRoute)
        assertEquals(HistoricTrainJsonParser.CUSTOM_FEED_VERSION, ticket.frozenRoute?.feedVersion)
        assertEquals(46, ticket.frozenRoute?.estimatedKm)
        assertEquals(4, ticket.frozenRoute?.legs?.first()?.stops?.size)
        assertTrue(ticket.legs.first().info.contains("Km: 46"))
        assertTrue(ticket.legs.first().info.contains("477.013 Papagáj"))
        assertEquals(0, ticket.decodeMatrix().size)
    }

    @Test
    fun supportsMultiLegAndTripsWrapperWithSlovakDate() {
        val json = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "organizer": "Klub historickej techniky",
              "trips": [
                {
                  "date": "20. 6. 2026",
                  "title": "Výlet do Banskej Štiavnice",
                  "legs": [
                    {
                      "train": "Os 31001",
                      "distanceKm": 22,
                      "stops": [
                        { "name": "Zvolen os.st.", "dep": "08:10", "lat": 48.5707, "lon": 19.1200 },
                        { "name": "Hronská Dúbrava", "arr": "08:30", "lat": 48.5792, "lon": 18.9998 }
                      ]
                    },
                    {
                      "train": "MOs 31002",
                      "distanceKm": 20,
                      "stops": [
                        { "name": "Hronská Dúbrava", "dep": "08:45", "lat": 48.5792, "lon": 18.9998 },
                        { "name": "Banská Štiavnica", "arr": "09:20", "lat": 48.4586, "lon": 18.8931 }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = HistoricTrainJsonParser.parse(json.toByteArray(StandardCharsets.UTF_8))
        assertEquals(1, parsed.size)
        val ticket = parsed.first()
        assertEquals("Zvolen os.st.", ticket.origin)
        assertEquals("Banská Štiavnica", ticket.destination)
        assertEquals(2, ticket.legs.size)
        assertEquals(42, ticket.frozenRoute?.estimatedKm)
        assertEquals("Os 31001, MOs 31002", ticket.trainsSummary)
        assertTrue(ticket.documentNumber.startsWith("hist:2026-06-20:"))
        val depDate = Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(bratislavaZone).toLocalDate()
        assertEquals(LocalDate.of(2026, 6, 20), depDate)
    }

    @Test
    fun handlesOvernightRolloverAndHaversineKmFallbackAndBom() {
        val json = "\uFEFF  " + """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-07-10",
              "train": "Ex 99001",
              "stops": [
                { "name": "Bratislava hl.st.", "dep": "23:10", "lat": 48.1583, "lon": 17.1066 },
                { "name": "Trnava", "arr": "00:35", "lat": 48.3709, "lon": 17.5819 }
              ]
            }
        """.trimIndent()

        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        assertTrue(HistoricTrainJsonParser.isHistoricTrainJsonBytes(bytes))

        val ticket = HistoricTrainJsonParser.parse(bytes).single()
        val depDt = Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(bratislavaZone).toLocalDateTime()
        val arrDt = Instant.ofEpochMilli(ticket.arrivalEpochMillis).atZone(bratislavaZone).toLocalDateTime()
        assertEquals(LocalDate.of(2026, 7, 10), depDt.toLocalDate())
        assertEquals(LocalDate.of(2026, 7, 11), arrDt.toLocalDate())
        assertEquals(85, ticket.frozenRoute?.legs?.first()?.durationMinutes)
        assertTrue((ticket.frozenRoute?.estimatedKm ?: 0) in 45..65)
    }

    @Test
    fun rejectsUnrelatedOrInvalidJson() {
        val unrelated = """{"items":[{"text":"delay"}]}""".toByteArray(StandardCharsets.UTF_8)
        assertFalse(HistoricTrainJsonParser.isHistoricTrainJsonBytes(unrelated))
        assertTrue(HistoricTrainJsonParser.parse(unrelated).isEmpty())

        val wrongSchema = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 99,
              "date": "2026-06-20",
              "stops": [
                { "name": "A", "dep": "08:00" },
                { "name": "B", "arr": "09:00" }
              ]
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        assertTrue(HistoricTrainJsonParser.parse(wrongSchema).isEmpty())
    }

    @Test
    fun integratesWithFreezeGuardItineraryRailStatsAndWrapped() {
        val jsonWithoutCoords = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-06-20",
              "train": "MOs 30101",
              "distanceKm": 46,
              "stops": [
                { "name": "Bratislava východ", "dep": "09:15" },
                { "name": "Trnava", "arr": "10:35" }
              ]
            }
        """.trimIndent()
        val ticket = HistoricTrainJsonParser.parse(jsonWithoutCoords.toByteArray(StandardCharsets.UTF_8)).single()
        val graph = buildDummyGraph()

        assertFalse(TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, graph))

        val itinerary = ItineraryBuilder.fromTickets(listOf(ticket), graph)
        assertEquals(1, itinerary.legs.size)
        val stops = itinerary.legs.first().allStops
        assertEquals(48.1981, stops.first().lat, 0.001)
        assertEquals(48.3709, stops.last().lat, 0.001)

        val stats = computeRailStats(listOf(ticket), graph, period = WrappedPeriod.GVD_2025_2026)
        assertEquals(46, stats.totalKm)
        assertEquals(1, stats.totalTickets)
        assertEquals(1, stats.routePolylines.size)

        val wrapped = CmeliakWrappedEngine.compute(
            tickets = listOf(ticket),
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2025_2026
        )
        assertEquals(46, wrapped.totalKm)
        assertEquals(1, wrapped.totalJourneys)
        assertEquals(80, wrapped.onTrainMinutes)
    }

    @Test
    fun builderHtmlIsSelfContainedAndMatchesSchema() {
        val candidates = listOf(
            File("templates/historic_train_builder.html"),
            File("../templates/historic_train_builder.html")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate templates/historic_train_builder.html from ${File(".").absolutePath}")
        val html = file.readText(StandardCharsets.UTF_8)

        assertTrue(html.contains(HistoricTrainJsonParser.FORMAT_ID))
        assertTrue(html.contains("schemaVersion"))
        assertFalse(
            "Builder must not depend on external scripts",
            Regex("""<script[^>]+src\s*=\s*["']https?://""", RegexOption.IGNORE_CASE).containsMatchIn(html)
        )
        assertFalse(
            "Builder must not depend on external stylesheets",
            Regex("""<link[^>]+href\s*=\s*["']https?://""", RegexOption.IGNORE_CASE).containsMatchIn(html)
        )
        assertFalse(
            "Builder copy must not contain emdash characters",
            html.contains('\u2014')
        )
    }

    @Test
    fun historicJsonDetectionAcceptsTemplateAndRejectsPlainTextOrUrls() {
        val templateText = String(readTemplateBytes(), StandardCharsets.UTF_8)
        assertTrue(HistoricTrainJsonParser.isHistoricTrainJsonBytes(templateText.toByteArray(StandardCharsets.UTF_8)))
        assertFalse(HistoricTrainJsonParser.isHistoricTrainJsonBytes("https://www.zssk.sk".toByteArray(StandardCharsets.UTF_8)))
        assertFalse(HistoricTrainJsonParser.isHistoricTrainJsonBytes("Poznámka k výletu: cmeliak-historic-train".toByteArray(StandardCharsets.UTF_8)))
        assertFalse(HistoricTrainJsonParser.isHistoricTrainJsonBytes("  Ahoj, stretneme sa na stanici".toByteArray(StandardCharsets.UTF_8)))
    }

    private fun buildOravaGraph(): GtfsGraph {
        val stops = listOf(
            Stop(0, "5617800", "Vrútky", normalizeSk("Vrútky"), 49.1160, 18.9245),
            Stop(1, "5617404", "Kraľovany", normalizeSk("Kraľovany"), 49.1540, 19.1299),
            Stop(2, "5617107", "Dolný Kubín", normalizeSk("Dolný Kubín"), 49.2178, 19.2969),
            Stop(3, "5617115", "Oravský Podzámok", normalizeSk("Oravský Podzámok"), 49.2620, 19.3638)
        )
        val route = RouteInfo(
            id = "R_ORAVA",
            agencyId = "0",
            agencyName = "ZSSK",
            shortName = "Os 7900",
            longName = "",
            desc = "Os",
            colorHex = "178E57",
            textColorHex = "FFFFFF"
        )
        val trip = TripInfo(0, "T_ORAVA", route, "DAILY", "Oravský Podzámok", "7900")
        val stopTimes = listOf(
            StopTimeEntry(0, 32820, 32820, 1),
            StopTimeEntry(3, 38100, 38100, 4)
        )
        return GtfsGraph(
            feedVersion = "20261201",
            feedStartDate = "20251214",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(stopTimes),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20251214, 20261212)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
    }

    private val oravaRoundTripJson = """
        {
          "format": "cmeliak-historic-train",
          "schemaVersion": 1,
          "trips": [
            {
              "id": "hist-2026-12-30-koniec-roka-na-orave",
              "title": "Koniec roka na Orave",
              "date": "2026-12-30",
              "carrier": "historic",
              "organizer": "Spolok Výhrevne Vrútky",
              "locomotive": "750.182",
              "tariff": "Mimoriadny historický vlak",
              "stops": [
                { "name": "Vrútky", "dep": "09:07", "lat": 49.116, "lon": 18.9245 },
                { "name": "Kraľovany", "arr": "09:27", "dep": "09:40", "lat": 49.154, "lon": 19.1299 },
                { "name": "Dolný Kubín", "arr": "10:12", "dep": "10:16" },
                { "name": "Oravský Podzámok", "arr": "10:35" }
              ]
            },
            {
              "id": "hist-2026-12-30-koniec-roka-na-orave-spiatocna",
              "title": "Koniec roka na Orave (spiatočná)",
              "date": "2026-12-30",
              "carrier": "historic",
              "organizer": "Spolok Výhrevne Vrútky",
              "locomotive": "750.182",
              "tariff": "Mimoriadny historický vlak",
              "stops": [
                { "name": "Oravský Podzámok", "dep": "12:55" },
                { "name": "Dolný Kubín", "arr": "13:14", "dep": "13:15" },
                { "name": "Kraľovany", "arr": "13:50", "dep": "14:00", "lat": 49.154, "lon": 19.1299 },
                { "name": "Vrútky", "arr": "14:20", "lat": 49.116, "lon": 18.9245 }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun partialCoordsDoNotBakeTruncatedKmAndEnrichFromGtfsToFull46KmEachWay() {
        val parsed = HistoricTrainJsonParser.parse(oravaRoundTripJson.toByteArray(StandardCharsets.UTF_8))
        assertEquals(2, parsed.size)
        parsed.forEach { t ->
            assertEquals(0, t.frozenRoute?.estimatedKm)
            assertFalse(t.legs.first().info.contains("Km: 19"))
            assertTrue(HistoricTrainJsonParser.needsGraphEnrichment(t))
        }

        val graph = buildOravaGraph()
        val enriched = parsed.map { HistoricTrainJsonParser.enrichWithGraph(it, graph) }
        enriched.forEach { t ->
            assertFalse(HistoricTrainJsonParser.needsGraphEnrichment(t))
            assertEquals(46, t.frozenRoute?.estimatedKm)
            assertTrue(t.legs.first().info.contains("Km: 46"))
            assertTrue(t.frozenRoute?.legs?.first()?.subtitleInfo?.startsWith("46 km") == true)
            assertTrue(t.frozenRoute?.legs?.first()?.stops?.all { it.lat != 0.0 && it.lon != 0.0 } == true)
        }

        val stats = computeRailStats(parsed, graph, period = WrappedPeriod.GVD_2026_2027)
        assertEquals(92, stats.totalKm)
        assertEquals(2, stats.totalTickets)

        val wrapped = CmeliakWrappedEngine.compute(
            tickets = parsed,
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(92, wrapped.totalKm)
        assertEquals(2, wrapped.totalJourneys)
    }

    @Test
    fun legacyBakedPartial19KmSelfHealsWhenEnrichedWithGtfs() {
        val base = HistoricTrainJsonParser.parse(oravaRoundTripJson.toByteArray(StandardCharsets.UTF_8)).first()
        val legacyFrozen = base.frozenRoute!!.copy(
            estimatedKm = 19,
            legs = base.frozenRoute!!.legs.map { leg -> leg.copy(subtitleInfo = "19 km • 750.182") }
        )
        val legacyTicket = base.copy(
            legs = listOf(base.legs.first().copy(info = "Km: 19 • 750.182")),
            frozenRoute = legacyFrozen
        )
        val graph = buildOravaGraph()

        val healed = HistoricTrainJsonParser.enrichWithGraph(legacyTicket, graph)
        assertEquals(46, healed.frozenRoute?.estimatedKm)
        assertEquals("Km: 46 • 750.182", healed.legs.first().info)
        assertEquals("46 km • 750.182", healed.frozenRoute?.legs?.first()?.subtitleInfo)
        assertTrue(healed.frozenRoute?.legs?.first()?.stops?.all { it.lat != 0.0 && it.lon != 0.0 } == true)
    }

    @Test
    fun explicitDistanceKmIsPreservedWhileMissingCoordsAreFilled() {
        val json = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-12-30",
              "train": "MOs 30200",
              "distanceKm": 45,
              "stops": [
                { "name": "Vrútky", "dep": "09:07", "lat": 49.116, "lon": 18.9245 },
                { "name": "Kraľovany", "arr": "09:27", "dep": "09:40", "lat": 49.154, "lon": 19.1299 },
                { "name": "Dolný Kubín", "arr": "10:12", "dep": "10:16" },
                { "name": "Oravský Podzámok", "arr": "10:35" }
              ]
            }
        """.trimIndent()
        val parsed = HistoricTrainJsonParser.parse(json.toByteArray(StandardCharsets.UTF_8)).single()
        assertEquals(45, parsed.frozenRoute?.estimatedKm)
        assertTrue(parsed.legs.first().info.contains("Km: 45"))

        val enriched = HistoricTrainJsonParser.enrichWithGraph(parsed, buildOravaGraph())
        assertEquals(45, enriched.frozenRoute?.estimatedKm)
        assertTrue(enriched.legs.first().info.contains("Km: 45"))
        assertTrue(enriched.frozenRoute?.legs?.first()?.stops?.all { it.lat != 0.0 && it.lon != 0.0 } == true)
    }

    @Test
    fun historicCarrierUsesVvuzZmsrShortLabelAndAliases() {
        assertEquals("VVUŽ-ŽMSR", Carrier.HISTORIC.shortLabel)
        assertEquals(Carrier.HISTORIC, Carrier.fromId("historic"))
        assertEquals(Carrier.HISTORIC, Carrier.fromId("VVUŽ-ŽMSR"))
        assertEquals(Carrier.HISTORIC, Carrier.fromId("vvuz-zmsr"))
        assertEquals(Carrier.HISTORIC, Carrier.fromId("žmsr"))
        assertEquals(Carrier.HISTORIC, Carrier.detect(agencyName = "VVUŽ-ŽMSR"))

        val aliasJson = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-06-20",
              "carrier": "VVUŽ-ŽMSR",
              "stops": [
                { "name": "Vrútky", "dep": "09:07", "lat": 49.116, "lon": 18.9245 },
                { "name": "Kraľovany", "arr": "09:27", "lat": 49.154, "lon": 19.1299 }
              ]
            }
        """.trimIndent()
        val ticket = HistoricTrainJsonParser.parse(aliasJson.toByteArray(StandardCharsets.UTF_8)).single()
        assertEquals("historic", ticket.carrierId)
        assertEquals("VVUŽ-ŽMSR", ticket.frozenRoute?.legs?.first()?.agencyName)
    }

    @Test
    fun co2ExcludesOnlyHistoricCarrierAndPreservesOtherCarriers() {
        val graph = buildOravaGraph()

        // 1. VVUŽ-ŽMSR round trip counts in totalKm (92 km) but adds 0.0 to CO₂ savings
        val oravaTickets = HistoricTrainJsonParser.parse(oravaRoundTripJson.toByteArray(StandardCharsets.UTF_8))
        val oravaStats = computeRailStats(oravaTickets, graph, period = WrappedPeriod.GVD_2026_2027)
        assertEquals(92, oravaStats.totalKm)
        assertEquals(0.0, oravaStats.co2SavedKg, 0.0001)

        val oravaWrapped = CmeliakWrappedEngine.compute(
            tickets = oravaTickets,
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(92, oravaWrapped.totalKm)
        assertEquals(0.0, oravaWrapped.co2SavedKg, 0.0001)

        // 2. TREŽ and ZSSK historic JSON rides remain included in CO₂ savings
        val trezJson = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-07-18",
              "carrier": "trez",
              "distanceKm": 10,
              "stops": [
                { "name": "Trenčianska Teplá", "dep": "13:00", "lat": 48.9389, "lon": 18.1137 },
                { "name": "Trenčianske Teplice", "arr": "13:18", "lat": 48.9094, "lon": 18.1704 }
              ]
            }
        """.trimIndent()
        val trezTicket = HistoricTrainJsonParser.parse(trezJson.toByteArray(StandardCharsets.UTF_8)).single()
        val trezStats = computeRailStats(listOf(trezTicket), graph, period = WrappedPeriod.GVD_2025_2026)
        assertEquals(10, trezStats.totalKm)
        assertEquals(1.45, trezStats.co2SavedKg, 0.0001)

        // 3. Mixed multi-leg JSON (ZSSK leg 20 km + VVUŽ-ŽMSR leg 30 km) counts 50 km total, 20 km for CO₂
        val mixedJson = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-12-30",
              "title": "Zmiešaná cesta",
              "legs": [
                {
                  "train": "Os 7900",
                  "carrier": "zssk",
                  "distanceKm": 20,
                  "stops": [
                    { "name": "Vrútky", "dep": "09:00", "lat": 49.116, "lon": 18.9245 },
                    { "name": "Kraľovany", "arr": "09:20", "lat": 49.154, "lon": 19.1299 }
                  ]
                },
                {
                  "train": "MOs 30200",
                  "carrier": "historic",
                  "distanceKm": 30,
                  "stops": [
                    { "name": "Kraľovany", "dep": "09:35", "lat": 49.154, "lon": 19.1299 },
                    { "name": "Oravský Podzámok", "arr": "10:25", "lat": 49.262, "lon": 19.3638 }
                  ]
                }
              ]
            }
        """.trimIndent()
        val mixedTicket = HistoricTrainJsonParser.parse(mixedJson.toByteArray(StandardCharsets.UTF_8)).single()
        val mixedStats = computeRailStats(listOf(mixedTicket), graph, period = WrappedPeriod.GVD_2026_2027)
        assertEquals(50, mixedStats.totalKm)
        assertEquals(20 * 0.145, mixedStats.co2SavedKg, 0.0001)

        val mixedWrapped = CmeliakWrappedEngine.compute(
            tickets = listOf(mixedTicket),
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(50, mixedWrapped.totalKm)
        assertEquals(20 * 0.145, mixedWrapped.co2SavedKg, 0.0001)

        // 4. Merged journey combining one ZSSK ticket and one VVUŽ-ŽMSR ticket
        val zsskTicket = trezTicket.copy(
            id = "zssk-leg",
            carrierId = "zssk",
            departureEpochMillis = oravaTickets.first().departureEpochMillis - 3_600_000L,
            arrivalEpochMillis = oravaTickets.first().departureEpochMillis - 1_800_000L,
            validFromDisplay = "30. 12. 2026 08:00",
            frozenRoute = trezTicket.frozenRoute?.copy(
                legs = trezTicket.frozenRoute!!.legs.map { it.copy(carrierId = "zssk") }
            )
        )
        val combinedWrapped = CmeliakWrappedEngine.compute(
            tickets = listOf(zsskTicket, oravaTickets.first()),
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(56, combinedWrapped.totalKm)
        assertEquals(10 * 0.145, combinedWrapped.co2SavedKg, 0.0001)
    }

    @Test
    fun co2ExcludesCzechHistoricCarriersAndPreservesRegularCzechCarriers() {
        val excluded = listOf(
            Carrier.HISTORIC,
            Carrier.KZC,
            Carrier.JHMD,
            Carrier.SZD,
            Carrier.ZUBACKA,
            Carrier.RAILWAY_CAPITAL,
            Carrier.VYTOPNA_ZDICE,
            Carrier.MBM_RAIL,
            Carrier.CITY_RAIL,
            Carrier.RAIL_SYSTEM
        )
        val included = listOf(
            Carrier.TREZ,
            Carrier.GW_TRAIN,
            Carrier.TRILEX,
            Carrier.AZD,
            Carrier.GEPARD_EXPRESS,
            Carrier.CD,
            Carrier.ARRIVA,
            Carrier.ZSSK
        )
        for (c in excluded) {
            assertTrue("Expected ${c.name} to be excluded from CO₂", c.excludesFromCo2)
        }
        for (c in included) {
            assertFalse("Expected ${c.name} to stay included in CO₂", c.excludesFromCo2)
        }

        val graph = buildOravaGraph()

        // 1. Standalone Czech historic carriers count in totalKm but add 0.0 to CO₂ savings
        for ((carrierId, distKm) in listOf("kzc" to 32, "zubacka" to 12)) {
            val json = """
                {
                  "format": "cmeliak-historic-train",
                  "schemaVersion": 1,
                  "date": "2026-07-18",
                  "carrier": "$carrierId",
                  "distanceKm": $distKm,
                  "stops": [
                    { "name": "Praha hl.n.", "dep": "09:00", "lat": 50.0833, "lon": 14.4352 },
                    { "name": "Lysá nad Labem", "arr": "09:40", "lat": 50.1972, "lon": 14.8428 }
                  ]
                }
            """.trimIndent()
            val ticket = HistoricTrainJsonParser.parse(json.toByteArray(StandardCharsets.UTF_8)).single()
            val stats = computeRailStats(listOf(ticket), graph, period = WrappedPeriod.GVD_2025_2026)
            assertEquals(distKm, stats.totalKm)
            assertEquals(0.0, stats.co2SavedKg, 0.0001)

            val wrapped = CmeliakWrappedEngine.compute(
                tickets = listOf(ticket),
                tripGroups = emptyList(),
                graph = graph,
                period = WrappedPeriod.GVD_2025_2026
            )
            assertEquals(distKm, wrapped.totalKm)
            assertEquals(0.0, wrapped.co2SavedKg, 0.0001)
        }

        // 2. Mixed multi-leg ticket (ČD 25 km + KŽC 15 km) counts 40 km total, 25 km for CO₂
        val mixedCzJson = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-12-30",
              "title": "Česká zmiešaná cesta",
              "legs": [
                {
                  "train": "R 880",
                  "carrier": "cd",
                  "distanceKm": 25,
                  "stops": [
                    { "name": "Praha hl.n.", "dep": "08:00", "lat": 50.0833, "lon": 14.4352 },
                    { "name": "Kolín", "arr": "08:38", "lat": 50.0252, "lon": 15.2141 }
                  ]
                },
                {
                  "train": "Os 18000",
                  "carrier": "kzc",
                  "distanceKm": 15,
                  "stops": [
                    { "name": "Kolín", "dep": "08:50", "lat": 50.0252, "lon": 15.2141 },
                    { "name": "Poděbrady", "arr": "09:10", "lat": 50.1494, "lon": 15.1187 }
                  ]
                }
              ]
            }
        """.trimIndent()
        val mixedCzTicket = HistoricTrainJsonParser.parse(mixedCzJson.toByteArray(StandardCharsets.UTF_8)).single()
        val mixedCzStats = computeRailStats(listOf(mixedCzTicket), graph, period = WrappedPeriod.GVD_2026_2027)
        assertEquals(40, mixedCzStats.totalKm)
        assertEquals(25 * 0.145, mixedCzStats.co2SavedKg, 0.0001)

        val mixedCzWrapped = CmeliakWrappedEngine.compute(
            tickets = listOf(mixedCzTicket),
            tripGroups = emptyList(),
            graph = graph,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(40, mixedCzWrapped.totalKm)
        assertEquals(25 * 0.145, mixedCzWrapped.co2SavedKg, 0.0001)

        // 3. Regular Czech regional carrier (GW Train, 20 km) stays included in CO₂ savings
        val gwJson = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-07-19",
              "carrier": "gwtrain",
              "distanceKm": 20,
              "stops": [
                { "name": "Karlovy Vary", "dep": "10:00", "lat": 50.2349, "lon": 12.8669 },
                { "name": "Bečov nad Teplou", "arr": "10:25", "lat": 50.0853, "lon": 12.8384 }
              ]
            }
        """.trimIndent()
        val gwTicket = HistoricTrainJsonParser.parse(gwJson.toByteArray(StandardCharsets.UTF_8)).single()
        val gwStats = computeRailStats(listOf(gwTicket), graph, period = WrappedPeriod.GVD_2025_2026)
        assertEquals(20, gwStats.totalKm)
        assertEquals(20 * 0.145, gwStats.co2SavedKg, 0.0001)
    }

    private fun buildZvolenLucenecGraph(): GtfsGraph {
        val stops = listOf(
            Stop(0, "5610001", "Zvolen osob.st.", normalizeSk("Zvolen osob.st."), 48.5705, 19.1206),
            Stop(1, "5610002", "Zvolen nákl.st.", normalizeSk("Zvolen nákl.st."), 48.5738, 19.1444),
            Stop(2, "5610011", "Vígľaš", normalizeSk("Vígľaš"), 48.5551, 19.2830),
            Stop(3, "5610012", "Detva", normalizeSk("Detva"), 48.5347, 19.4061),
            Stop(4, "5610013", "Kriváň", normalizeSk("Kriváň"), 48.5295, 19.4457),
            Stop(5, "5610020", "Lučenec", normalizeSk("Lučenec"), 48.3368, 19.6678),
            Stop(6, "5612301", "Nové Mesto n.Váhom", normalizeSk("Nové Mesto n.Váhom"), 48.7520, 17.8359),
            Stop(7, "5613210", "Devínska N.Ves", normalizeSk("Devínska N.Ves"), 48.2198, 16.9765),
            Stop(8, "5613211", "Bratislava-N.Mesto", normalizeSk("Bratislava-N.Mesto"), 48.1687, 17.1436)
        )
        val route = RouteInfo(
            id = "R_ZVLC",
            agencyId = "0",
            agencyName = "ZSSK",
            shortName = "Os 6200",
            longName = "",
            desc = "Os",
            colorHex = "178E57",
            textColorHex = "FFFFFF"
        )
        val trip = TripInfo(0, "T_ZVLC", route, "DAILY", "Lučenec", "6200")
        val stopTimes = listOf(
            StopTimeEntry(0, 36900, 36900, 1),
            StopTimeEntry(5, 41100, 41100, 6)
        )
        return GtfsGraph(
            feedVersion = "20261201",
            feedStartDate = "20251214",
            feedEndDate = "20261212",
            stops = stops,
            stopIdToIndex = stops.associate { it.id to it.index },
            trips = listOf(trip),
            tripStops = listOf(stopTimes),
            calendars = mapOf("DAILY" to ServiceCalendar("DAILY", 0b1111111, 20251214, 20261212)),
            addedDates = emptyMap(),
            removedDates = emptyMap(),
            footpaths = List(stops.size) { emptyList() },
            loadDurationMs = 1L
        )
    }

    @Test
    fun stationNameMatcherResolvesSpacedDottedAndExpandedSlovakNames() {
        val graph = buildZvolenLucenecGraph()
        assertEquals("Zvolen nákl.st.", StationNameMatcher.findBestStop(graph.stops, "Zvolen nákl. st.")?.name)
        assertEquals("Nové Mesto n.Váhom", StationNameMatcher.findBestStop(graph.stops, "Nové Mesto nad Váhom")?.name)
        assertEquals("Devínska N.Ves", StationNameMatcher.findBestStop(graph.stops, "Devínska Nová Ves")?.name)
        assertEquals("Bratislava-N.Mesto", StationNameMatcher.findBestStop(graph.stops, "Bratislava-Nové Mesto")?.name)
    }

    @Test
    fun zvolenLucenecPartialCoordsResolveAllFiveStopsAndHealTruncated49Km() {
        val json = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "trips": [
                {
                  "id": "hist-2026-09-19-mos-30101",
                  "date": "2026-09-19",
                  "carrier": "historic",
                  "organizer": "KHT Zvolen",
                  "tariff": "Mimoriadny historický vlak",
                  "stops": [
                    { "name": "Zvolen nákl. st.", "dep": "10:15" },
                    { "name": "Vígľaš", "arr": "10:29", "dep": "10:30" },
                    { "name": "Detva", "arr": "10:42", "dep": "10:43", "lat": 48.5347, "lon": 19.4061 },
                    { "name": "Kriváň", "arr": "10:48", "dep": "10:49" },
                    { "name": "Lučenec", "arr": "11:25", "lat": 48.3368, "lon": 19.6678 }
                  ]
                },
                {
                  "id": "hist-2026-09-19-mos-30101-spat",
                  "date": "2026-09-19",
                  "carrier": "historic",
                  "organizer": "KHT Zvolen",
                  "tariff": "Mimoriadny historický vlak",
                  "stops": [
                    { "name": "Lučenec", "dep": "11:55", "lat": 48.3368, "lon": 19.6678 },
                    { "name": "Kriváň", "arr": "12:35", "dep": "12:36" },
                    { "name": "Detva", "arr": "12:40", "dep": "12:41", "lat": 48.5347, "lon": 19.4061 },
                    { "name": "Vígľaš", "arr": "12:59", "dep": "13:00" },
                    { "name": "Zvolen nákl. st.", "arr": "13:15" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = HistoricTrainJsonParser.parse(json.toByteArray(StandardCharsets.UTF_8))
        assertEquals(2, parsed.size)
        val graph = buildZvolenLucenecGraph()

        parsed.forEach { ticket ->
            assertEquals(0, ticket.frozenRoute?.estimatedKm)
            val enriched = HistoricTrainJsonParser.enrichWithGraph(ticket, graph)
            assertFalse(HistoricTrainJsonParser.needsGraphEnrichment(enriched))
            val stops = enriched.frozenRoute!!.legs.first().stops
            assertEquals(5, stops.size)
            assertTrue("All 5 stops must have coords", stops.all { it.lat != 0.0 && it.lon != 0.0 })
            assertEquals(62, enriched.frozenRoute?.estimatedKm)
            assertTrue(enriched.legs.first().info.contains("Km: 62"))
        }

        // Legacy ticket with baked truncated 49 km (Vígľaš -> Lučenec) must self-heal to 62 km
        val first = parsed.first()
        val legacyTruncated = first.copy(
            legs = listOf(first.legs.first().copy(info = "Km: 49")),
            frozenRoute = first.frozenRoute!!.copy(
                estimatedKm = 49,
                legs = first.frozenRoute!!.legs.mapIndexed { idx, leg ->
                    if (idx == 0) {
                        leg.copy(
                            subtitleInfo = "49 km",
                            stops = leg.stops.map { pt ->
                                when (pt.name) {
                                    "Vígľaš" -> pt.copy(lat = 48.5551, lon = 19.2830)
                                    "Kriváň" -> pt.copy(lat = 48.5295, lon = 19.4457)
                                    else -> pt
                                }
                            }
                        )
                    } else leg
                }
            )
        )
        val healed = HistoricTrainJsonParser.enrichWithGraph(legacyTruncated, graph)
        assertEquals(62, healed.frozenRoute?.estimatedKm)
        assertEquals("Km: 62", healed.legs.first().info)
        assertEquals("62 km", healed.frozenRoute?.legs?.first()?.subtitleInfo)
        assertTrue(healed.frozenRoute!!.legs.first().stops.all { it.lat != 0.0 && it.lon != 0.0 })
    }

    @Test
    fun unresolvedEndpointDoesNotPersistTruncatedDistance() {
        val json = """
            {
              "format": "cmeliak-historic-train",
              "schemaVersion": 1,
              "date": "2026-09-19",
              "carrier": "historic",
              "stops": [
                { "name": "Neznáma Zastávka Xyz", "dep": "10:15" },
                { "name": "Detva", "arr": "10:42", "dep": "10:43", "lat": 48.5347, "lon": 19.4061 },
                { "name": "Kriváň", "arr": "10:48", "dep": "10:49" },
                { "name": "Lučenec", "arr": "11:25", "lat": 48.3368, "lon": 19.6678 }
              ]
            }
        """.trimIndent()
        val parsed = HistoricTrainJsonParser.parse(json.toByteArray(StandardCharsets.UTF_8)).single()
        val enriched = HistoricTrainJsonParser.enrichWithGraph(parsed, buildZvolenLucenecGraph())
        assertEquals(0, enriched.frozenRoute?.estimatedKm)
        assertFalse(enriched.legs.first().info.contains("Km:"))
        // Intermediate Kriváň should still be resolved cleanly
        val krivan = enriched.frozenRoute!!.legs.first().stops.first { it.name == "Kriváň" }
        assertTrue(krivan.lat != 0.0 && krivan.lon != 0.0)
    }
}
