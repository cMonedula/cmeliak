package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.ParsedTicketLeg
import sk.cmeliak.app.tickets.StoredTicket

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
}
