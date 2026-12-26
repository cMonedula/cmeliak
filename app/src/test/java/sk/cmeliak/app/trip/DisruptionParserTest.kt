package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.ParsedTicketLeg
import sk.cmeliak.app.tickets.StoredTicket
import java.time.ZoneId
import java.time.ZonedDateTime

class DisruptionParserTest {

    @Test
    fun parsesLiveZsskMastodonRss() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <item>
                <guid>https://mastodon.social/@zssk_mimoriadne/1</guid>
                <pubDate>Sat, 28 Nov 2026 17:33:10 +0000</pubDate>
                <description>&lt;p&gt;REX 1928 (Humenné 17:31 - Košice 18:59) predpoklad meškania zo stanice Humenné cca 70 minút.&lt;/p&gt;</description>
              </item>
              <item>
                <guid>https://mastodon.social/@zssk_mimoriadne/2</guid>
                <pubDate>Sat, 28 Nov 2026 17:18:23 +0000</pubDate>
                <description>&lt;p&gt;Vlaky v úseku Jablonica - Smolenice a späť do odvolania nahradené náhradnou autobusovou dopravou.&lt;/p&gt;</description>
              </item>
              <item>
                <guid>https://mastodon.social/@zssk_mimoriadne/3</guid>
                <pubDate>Sat, 28 Nov 2026 16:58:10 +0000</pubDate>
                <description>&lt;p&gt;R 920 ( Košice 15:20-Zvolen os. st. 18:30 ) predpokladané meškanie zo stanice Košice cca 35 minút.&lt;/p&gt;</description>
              </item>
            </channel></rss>
        """.trimIndent()

        val items = DisruptionParser.parsePayload(rss)
        assertEquals(3, items.size)

        assertTrue("1928" in items[0].trainNumbers)
        assertEquals(70, items[0].delayMinutes)
        assertEquals(DisruptionSeverity.DELAY, items[0].severity)

        assertTrue(items[1].trainNumbers.isEmpty())
        assertEquals(DisruptionSeverity.NAD, items[1].severity)

        assertTrue("920" in items[2].trainNumbers)
        assertEquals(35, items[2].delayMinutes)
    }

    @Test
    fun parsesCustomSelfHostedJsonEndpoint() {
        val json = """
            {
              "items": [
                {
                  "id": "d1",
                  "text": "R 933 mešká 25 minút pre výluku",
                  "trains": ["R 933"],
                  "delayMinutes": 25,
                  "severity": "DELAY",
                  "epochMs": 1795887000000
                }
              ]
            }
        """.trimIndent()

        val items = DisruptionParser.parsePayload(json)
        assertEquals(1, items.size)
        assertTrue("933" in items[0].trainNumbers)
        assertEquals(25, items[0].delayMinutes)
        assertEquals(DisruptionSeverity.DELAY, items[0].severity)
    }

    @Test
    fun parsesCdOmezeniRssFormat() {
        val cdRss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <item>
                <guid>https://www.cd.cz/jizdni-rad/omezeni-provozu/vyluka/25559/</guid>
                <title> Výluka na trati 017 v úseku Moravská Třebová - Dzbel</title>
                <description>Trať číslo: 017
                  Úsek: Moravská Třebová - Dzbel
                  <a href="https://www.cd.cz/jizdni-rad/omezeni-provozu/vyluka/25559/">Více</a>
                </description>
                <link>https://www.cd.cz/jizdni-rad/omezeni-provozu/vyluka/25559/</link>
                <pubDate>29.11.2026 6:00</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()

        val items = DisruptionParser.parsePayload(cdRss, DisruptionSourceSlot.CD)
        assertEquals(1, items.size)
        assertEquals(DisruptionSeverity.NAD, items[0].severity)
        assertEquals("České dráhy (ČD)", items[0].sourceLabel)
        assertTrue(!items[0].text.endsWith("Více"))

        // Purely Czech domestic outage must be rejected by Slovakia filter
        val filteredDomestic = DisruptionMatcher.filterToSlovakia(items, null)
        assertEquals(0, filteredDomestic.size)

        // Cross-border SK-CZ outage mentioning Kúty must pass
        val crossBorder = items[0].copy(id = "cd:sk", text = "Výluka v úseku Břeclav - Kúty, zavedena NAD")
        val filteredCross = DisruptionMatcher.filterToSlovakia(listOf(items[0], crossBorder), null)
        assertEquals(1, filteredCross.size)
        assertEquals("cd:sk", filteredCross[0].id)
    }

    @Test
    fun cdCorridorHeaderDoesNotLeakCzechSectionIntoSlovakia() {
        val cdRss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <item>
                <guid>https://www.cd.cz/omezeni/280-lipnik</guid>
                <title>Výluka na trati 280 v úseku Lipník nad Bečvou - Hranice na Moravě</title>
                <description>Trať číslo: 280 Přerov - Hranice na Moravě - Horní Lideč - Žilina Úsek: Lipník nad Bečvou - Hranice na Moravě Více</description>
                <pubDate>02.12.2026 20:00</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()

        val items = DisruptionParser.parsePayload(cdRss, DisruptionSourceSlot.CD)
        assertEquals(1, items.size)
        val filtered = DisruptionMatcher.filterToSlovakia(items, null)
        assertEquals(0, filtered.size)
    }

    @Test
    fun vsetinPuchovOutageDoesNotMatchDomesticPuchovOrZilinaTrains() {
        val now = 1_800_000_000_000L
        val cdVsetinPuchov = DisruptionParser.parsePayload(
            """
            <rss version="2.0"><channel><item>
              <guid>https://www.cd.cz/omezeni/280-vsetin-puchov</guid>
              <title>Výluka na trati 280 v úseku Vsetín - Púchov</title>
              <description>Trať číslo: 280 Přerov - Hranice na Moravě - Horní Lideč - Žilina Úsek: Vsetín - Púchov Zavedena NAD.</description>
            </item></channel></rss>
            """.trimIndent(),
            DisruptionSourceSlot.CD
        ).first().copy(publishedEpochMs = now - 30 * 60_000L)

        // Passes Slovakia feed filter because Púchov is directly in Úsek: Vsetín - Púchov
        assertEquals(1, DisruptionMatcher.filterToSlovakia(listOf(cdVsetinPuchov), null).size)

        fun fakeTicket(origin: String, destination: String, train: String) = StoredTicket(
            id = "t_${origin}_${destination}",
            title = "$origin - $destination",
            matrixSize = 1,
            matrixBitsBase64 = "",
            addedAtMillis = now,
            origin = origin,
            destination = destination,
            arrivalEpochMillis = now + 2 * 3600_000L,
            trainsSummary = train,
            legs = listOf(ParsedTicketLeg(from = origin, to = destination, train = train, info = ""))
        )

        // Domestic trains from/to Púchov or passing Žilina hub must NOT match Vsetín - Púchov outage
        val puchovToBratislava = fakeTicket("Púchov", "Bratislava hl.st.", "R 705")
        val puchovToZilina = fakeTicket("Púchov", "Žilina", "Os 3315")
        val zilinaToKosice = fakeTicket("Žilina", "Košice", "Ex 605")
        assertTrue(DisruptionMatcher.matchForTicket(puchovToBratislava, listOf(cdVsetinPuchov), now).isEmpty())
        assertTrue(DisruptionMatcher.matchForTicket(puchovToZilina, listOf(cdVsetinPuchov), now).isEmpty())
        assertTrue(DisruptionMatcher.matchForTicket(zilinaToKosice, listOf(cdVsetinPuchov), now).isEmpty())

        // Cross-border train actually entering the Vsetín - Púchov border corridor MUST match
        val puchovToHorniLidec = fakeTicket("Púchov", "Horní Lideč", "Ex 125")
        val puchovToStrelenka = fakeTicket("Púchov", "Strelenka", "Os 3201")
        assertEquals(1, DisruptionMatcher.matchForTicket(puchovToHorniLidec, listOf(cdVsetinPuchov), now).size)
        assertEquals(1, DisruptionMatcher.matchForTicket(puchovToStrelenka, listOf(cdVsetinPuchov), now).size)
    }

    @Test
    fun domesticSectionAndCategorySpecificTrainMatching() {
        val now = 1_800_000_000_000L
        val jablonicaSmolenice = TrainDisruption(
            id = "zssk:nad",
            text = "Vlaky v úseku Jablonica - Smolenice a späť do odvolania nahradené NAD.",
            publishedEpochMs = now - 10 * 60_000L,
            trainNumbers = emptySet(),
            trainLabels = emptyList(),
            delayMinutes = null,
            severity = DisruptionSeverity.NAD
        )
        val os125Only = TrainDisruption(
            id = "cd:os125",
            text = "Vlak Os 125 mešká 20 minút",
            publishedEpochMs = now - 10 * 60_000L,
            trainNumbers = setOf("125"),
            trainLabels = listOf("Os 125"),
            delayMinutes = 20,
            severity = DisruptionSeverity.DELAY,
            sourceId = DisruptionSourceSlot.CD.id
        )

        val crossingTicket = StoredTicket(
            id = "t1", title = "Jablonica - Smolenice", matrixSize = 1, matrixBitsBase64 = "",
            addedAtMillis = now, origin = "Jablonica", destination = "Smolenice",
            arrivalEpochMillis = now + 3600_000L, trainsSummary = "Os 2615"
        )
        val nonCrossingTicket = StoredTicket(
            id = "t2", title = "Senica - Jablonica", matrixSize = 1, matrixBitsBase64 = "",
            addedAtMillis = now, origin = "Senica", destination = "Jablonica",
            arrivalEpochMillis = now + 3600_000L, trainsSummary = "Os 2615"
        )
        val ex125Ticket = StoredTicket(
            id = "t3", title = "Žilina - Praha", matrixSize = 1, matrixBitsBase64 = "",
            addedAtMillis = now, origin = "Žilina", destination = "Praha hl.n.",
            arrivalEpochMillis = now + 3600_000L, trainsSummary = "Ex 125"
        )

        assertEquals(1, DisruptionMatcher.matchForTicket(crossingTicket, listOf(jablonicaSmolenice), now).size)
        assertTrue(DisruptionMatcher.matchForTicket(nonCrossingTicket, listOf(jablonicaSmolenice), now).isEmpty())
        assertTrue(DisruptionMatcher.matchForTicket(ex125Ticket, listOf(os125Only), now).isEmpty())
    }

    @Test
    fun matchesPreAnnouncedDelayOnMatchingSameDayTrainSegment() {
        val now = 1_796_380_000_000L
        val segments = listOf(
            LiveSegment("Os 3515", "Rajec", "Žilina", now - 20 * 60_000L, now - 2 * 60_000L, 0x2E7D32, isTransfer = false),
            LiveSegment("Prestup", "Žilina", "Žilina", now - 2 * 60_000L, now + 10 * 60_000L, 0x607D8B, isTransfer = true),
            LiveSegment("R 937", "Žilina", "Zvolen os.st.", now + 10 * 60_000L, now + 130 * 60_000L, 0xFF671F, isTransfer = false)
        )

        val oldUpdate = TrainDisruption(
            id = "zssk:937:old",
            text = "R 937 predpoklad meškania cca 15 minút",
            publishedEpochMs = now - 40 * 60_000L,
            trainNumbers = setOf("937"),
            trainLabels = listOf("R 937"),
            delayMinutes = 15,
            severity = DisruptionSeverity.DELAY
        )
        val newerUpdate = TrainDisruption(
            id = "zssk:937:new",
            text = "R 937 ( Žilina 11:50-Zvolen os. st. 13:54 ) predpoklad meškania zo stanice Žilina cca 30 minút",
            publishedEpochMs = now - 12 * 60_000L,
            trainNumbers = setOf("937"),
            trainLabels = listOf("R 937"),
            delayMinutes = 30,
            severity = DisruptionSeverity.DELAY
        )
        val expiredUpdate = newerUpdate.copy(id = "zssk:937:expired", publishedEpochMs = now - 7 * 3600_000L, delayMinutes = 90)
        val resolvedUpdate = newerUpdate.copy(id = "zssk:937:resolved", severity = DisruptionSeverity.RESOLVED, delayMinutes = null)
        val osCategoryMismatch = newerUpdate.copy(id = "zssk:os937", trainLabels = listOf("Os 937"), delayMinutes = 45)

        val matched = DisruptionMatcher.matchPreAnnouncedDelayForSegments(
            segments = segments,
            disruptions = listOf(oldUpdate, newerUpdate, expiredUpdate, resolvedUpdate, osCategoryMismatch),
            nowMs = now
        )
        assertNotNull(matched)
        assertEquals(2, matched!!.segmentIndex)
        assertEquals("R 937", matched.trainLabel)
        assertEquals(30, matched.delayMinutes)
        assertEquals("zssk:937:new", matched.disruption.id)

        // Category mismatch alone (Os 937 vs R 937) must not trigger
        assertNull(
            DisruptionMatcher.matchPreAnnouncedDelayForSegments(
                segments = segments,
                disruptions = listOf(osCategoryMismatch),
                nowMs = now
            )
        )

        // Non-DELAY or stale (>6h) must not trigger
        assertNull(
            DisruptionMatcher.matchPreAnnouncedDelayForSegments(
                segments = segments,
                disruptions = listOf(expiredUpdate, resolvedUpdate),
                nowMs = now
            )
        )

        // Tomorrow's ticket (>12h in the future) must not trigger today's disruption
        val tomorrowSegments = listOf(
            LiveSegment("R 937", "Žilina", "Zvolen os.st.", now + 24 * 3600_000L, now + 26 * 3600_000L, 0xFF671F, isTransfer = false)
        )
        assertNull(
            DisruptionMatcher.matchPreAnnouncedDelayForSegments(
                segments = tomorrowSegments,
                disruptions = listOf(newerUpdate),
                nowMs = now
            )
        )
    }

    @Test
    fun formatsDisruptionTimestampInSlovakWithSpacedOlderDates() {
        val zone = ZoneId.of("Europe/Bratislava")
        val now = ZonedDateTime.of(2026, 12, 4, 11, 25, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals(
            "práve teraz (11:24)",
            formatDisruptionTimestampSk(now - 20_000L, now, zone)
        )
        assertEquals(
            "pred 12 min (11:13)",
            formatDisruptionTimestampSk(now - 12 * 60_000L, now, zone)
        )
        assertEquals(
            "pred 3 h (08:25)",
            formatDisruptionTimestampSk(now - 3 * 3600_000L, now, zone)
        )
        assertEquals(
            "3. 12. 10:15",
            formatDisruptionTimestampSk(
                ZonedDateTime.of(2026, 12, 3, 10, 15, 0, 0, zone).toInstant().toEpochMilli(),
                now,
                zone
            )
        )
    }

    @Test
    fun timelineAnalyzerHighlightsNadSpanAndDetectsCoachOrderChange() {
        val now = 1_796_380_000_000L
        val rss = """
            <rss><channel>
              <item>
                <guid>nad-937</guid>
                <title>R 937</title>
                <description>R 937 v úseku Vrútky - Banská Bystrica nahradený náhradnou autobusovou dopravou (NAD).</description>
              </item>
              <item>
                <guid>ord-603</guid>
                <title>Ex 603</title>
                <description>Ex 603 zmena radenia vozňov, chýba reštauračný vozeň.</description>
              </item>
            </channel></rss>
        """.trimIndent()
        val parsed = DisruptionParser.parseRss(rss).map { it.copy(publishedEpochMs = now - 60_000L) }
        assertEquals(DisruptionSeverity.NAD, parsed[0].severity)
        assertEquals(DisruptionSeverity.COACH_ORDER, parsed[1].severity)

        val stops = listOf("Žilina", "Vrútky", "Martin", "Banská Bystrica", "Zvolen os.st.")
        val nadOverlay = DisruptionTimelineAnalyzer.analyzeLeg(
            legTrainCode = "R 937",
            stopNames = stops,
            activeStopIndices = setOf(0, 1, 2, 3, 4),
            allDisruptions = parsed,
            nowMs = now
        )
        assertNotNull(nadOverlay)
        assertEquals(StopSegmentDisruptionKind.NAD, nadOverlay!!.primaryKind)
        assertEquals(setOf(1, 2, 3), nadOverlay.affectedStopIndices)

        val orderOverlay = DisruptionTimelineAnalyzer.analyzeLeg(
            legTrainCode = "Ex 603",
            stopNames = listOf("Bratislava hl.st.", "Žilina", "Košice"),
            activeStopIndices = setOf(0, 1, 2),
            allDisruptions = parsed,
            nowMs = now
        )
        assertNotNull(orderOverlay)
        assertEquals(StopSegmentDisruptionKind.COACH_ORDER, orderOverlay!!.primaryKind)
    }

    @Test
    fun countryFilterSupportsCzechOnlySlovakOnlyAndCombinedModes() {
        val now = 1_800_000_000_000L
        val skDomestic = DisruptionParser.parseRss(
            """
            <rss version="2.0"><channel><item>
              <guid>sk-dom</guid>
              <title>Os 7320</title>
              <description>Mimoriadnosť v úseku Zvolen - Banská Bystrica.</description>
            </item></channel></rss>
            """.trimIndent(),
            DisruptionSourceSlot.ZSSK
        ).first().copy(publishedEpochMs = now)

        val skCrossBorder = DisruptionParser.parseRss(
            """
            <rss version="2.0"><channel><item>
              <guid>sk-cross</guid>
              <title>EC 220</title>
              <description>Mimoriadnosť v úseku Žilina - Olomouc hl.n.</description>
            </item></channel></rss>
            """.trimIndent(),
            DisruptionSourceSlot.ZSSK
        ).first().copy(publishedEpochMs = now)

        val cdDomestic = DisruptionParser.parsePayload(
            """
            <rss version="2.0"><channel><item>
              <guid>cz-dom</guid>
              <title>Výluka Praha - Kolín</title>
              <description>Úsek: Praha hl.n. - Kolín zavedena NAD.</description>
            </item></channel></rss>
            """.trimIndent(),
            DisruptionSourceSlot.CD
        ).first().copy(publishedEpochMs = now)

        val all = listOf(skDomestic, skCrossBorder, cdDomestic)

        val skOnly = DisruptionMatcher.filterByCountries(all, includeSlovakia = true, includeCzechia = false, graph = null)
        assertEquals(setOf("zssk:sk-dom", "zssk:sk-cross"), skOnly.map { it.id }.toSet())

        val czOnly = DisruptionMatcher.filterByCountries(all, includeSlovakia = false, includeCzechia = true, graph = null)
        assertEquals(setOf("zssk:sk-cross", "cd:cz-dom"), czOnly.map { it.id }.toSet())

        val both = DisruptionMatcher.filterByCountries(all, includeSlovakia = true, includeCzechia = true, graph = null)
        assertEquals(3, both.size)
    }
}
