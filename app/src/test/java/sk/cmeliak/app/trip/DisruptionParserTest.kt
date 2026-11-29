package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
