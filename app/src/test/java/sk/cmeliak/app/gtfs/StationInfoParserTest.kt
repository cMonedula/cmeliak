package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationInfoParserTest {

    @Test
    fun computesZsrStationIdsFromUicStopIds() {
        assertEquals("179150", ZsrStationInfoParser.computeZsrStationId("5617915")) // Žilina
        assertEquals("132068", ZsrStationInfoParser.computeZsrStationId("5613206")) // Bratislava hl.st.
        assertEquals("132639", ZsrStationInfoParser.computeZsrStationId("5613263")) // Zvolen mesto
        assertEquals("159467", ZsrStationInfoParser.computeZsrStationId("5615946")) // Alekšince
        assertNull(ZsrStationInfoParser.computeZsrStationId("8100025")) // Foreign (Austria)
    }

    @Test
    fun parsesZsrStationHtmlSnippet() {
        val html = """
            <table>
              <tr><th>Názov ŽST</th><td>Žilina</td></tr>
              <tr><th>Adresa ŽST</th><td>P.O.Hviezdoslava 9, 01001</td></tr>
              <tr><th>Prístup bez schodov z referenčného bodu</th><td>Áno s výťahom</td></tr>
              <tr><th>Úrovňový prístup pre používateľov invalidných vozíkov</th><td>✅</td></tr>
              <tr><th>Dynamický vizuálny informačný systém</th><td>✅</td></tr>
              <tr><th>Toalety prístupné pre invalidné vozíky</th><td>✅</td></tr>
              <tr><th>Parkovacie miesta</th><td>56</td></tr>
            </table>
            <li data-value="Nástupište číslo 1"></li>
            <li data-value="Nástupište číslo 2"></li>
        """.trimIndent()

        val info = ZsrStationInfoParser.parseHtml("5617915", "179150", "Žilina", html)
        assertEquals("Žilina", info.name)
        assertEquals("P.O.Hviezdoslava 9, 01001", info.address)
        assertEquals("Áno s výťahom", info.stepFreeAccess)
        assertEquals(true, info.wheelchairPlatformAccess)
        assertEquals(true, info.visualBoards)
        assertEquals(true, info.accessibleWc)
        assertEquals("56", info.parkingSpaces)
        assertTrue(info.platforms.contains("Nástupište 1"))
        assertTrue(info.platforms.contains("Nástupište 2"))
    }
}
