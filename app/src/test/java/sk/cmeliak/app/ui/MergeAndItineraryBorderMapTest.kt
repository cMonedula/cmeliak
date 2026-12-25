package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.tickets.StoredTicket

class MergeAndItineraryBorderMapTest {

    private fun ticket(
        id: String,
        origin: String,
        destination: String,
        depMs: Long,
        arrMs: Long = 0L
    ): StoredTicket = StoredTicket(
        id = id,
        title = "$origin → $destination",
        origin = origin,
        destination = destination,
        matrixSize = 23,
        matrixBitsBase64 = "AA==",
        addedAtMillis = depMs,
        departureEpochMillis = depMs,
        arrivalEpochMillis = arrMs
    )

    @Test
    fun stationNamesMatchHandlesMainStationVariantsWithoutFalsePositives() {
        assertTrue(StationNameMatcher.stationNamesMatch("Pardubice, MS", "Pardubice hl.n."))
        assertTrue(StationNameMatcher.stationNamesMatch("Bratislava, MS", "Bratislava hl.st."))
        assertTrue(StationNameMatcher.stationNamesMatch("Bratislava hl.", "Bratislava hl.st."))
        assertTrue(StationNameMatcher.stationNamesMatch("Praha", "Praha hl.n."))

        assertFalse(StationNameMatcher.stationNamesMatch("Zvolen mesto", "Zvolen os.st."))
        assertFalse(StationNameMatcher.stationNamesMatch("Bratislava-Nové Mesto", "Bratislava hl.st."))
        assertFalse(StationNameMatcher.stationNamesMatch("Pardubice-Rosice nad Labem", "Pardubice hl.n."))
        assertFalse(StationNameMatcher.stationNamesMatch("Žiar n.Hronom", "Žiar n.Hronom zast."))
    }

    @Test
    fun detectMergeSuggestionMatchesRegioJetAndCdAndPrioritizesActiveNonAdjacentPairs() {
        val now = 1_800_000_000_000L
        val h = 3_600_000L

        val rj = ticket("rj", "Bratislava, MS", "Pardubice, MS", now + 1 * h, now + 4 * h + 11 * 60_000L)
        val cd = ticket("cd", "Pardubice hl.n.", "Hronov", now + 4 * h + 52 * 60_000L, now + 6 * h + 28 * 60_000L)
        val direct = detectMergeSuggestion(listOf(rj, cd), nowMs = now)
        assertNotNull(direct)
        assertEquals(listOf("rj", "cd"), direct!!.ticketIds)
        assertEquals("Pardubice hl.n.", direct.hubName)

        // Older archived pair must not shadow an active upcoming pair
        val oldA = ticket("oldA", "Žilina", "Vrútky", now - 48 * h, now - 47 * h)
        val oldB = ticket("oldB", "Vrútky", "Zvolen os.st.", now - 46 * h, now - 44 * h)
        val unrelatedMid = ticket("mid", "Košice", "Prešov", now + 2 * h, now + 3 * h)
        val nonAdjacent = detectMergeSuggestion(listOf(oldA, oldB, rj, unrelatedMid, cd), nowMs = now)
        assertNotNull(nonAdjacent)
        assertEquals(listOf("rj", "cd"), nonAdjacent!!.ticketIds)

        // Inverted overlap (second departs > 30 min before first arrives) must be rejected
        val overlapB = ticket("ovB", "Pardubice hl.n.", "Hronov", now + 3 * h, now + 5 * h)
        assertNull(detectMergeSuggestion(listOf(rj, overlapB), nowMs = now))
    }

    @Test
    fun borderCrossingSeparatorAppearsOnlyWhenCrossingWithoutBorderBadge() {
        val ba = ItineraryStopPoint("Bratislava hl.st.", "", "12:40", 48.158, 17.106, true, true, false, isSlovakStop = true)
        val breclav = ItineraryStopPoint("Břeclav", "13:39", "13:41", 48.753, 16.893, true, false, false, isSlovakStop = false)
        assertTrue(shouldInsertBorderCrossingBefore(listOf(ba, breclav), 1))

        val kutyTagged = ItineraryStopPoint("Kúty", "13:20", "13:22", 48.660, 17.022, true, false, false, isBorderPoint = true, isSlovakStop = true)
        assertFalse(shouldInsertBorderCrossingBefore(listOf(ba, kutyTagged, breclav), 1))
        assertFalse(shouldInsertBorderCrossingBefore(listOf(ba, kutyTagged, breclav), 2))

        val pardubice = ItineraryStopPoint("Pardubice hl.n.", "", "16:32", 50.032, 15.756, true, true, false, isSlovakStop = false)
        val hradec = ItineraryStopPoint("Hradec Králové hl.n.", "16:55", "", 50.214, 15.810, true, false, true, isSlovakStop = false)
        assertFalse(shouldInsertBorderCrossingBefore(listOf(pardubice, hradec), 1))

        val trnava = ItineraryStopPoint("Trnava", "13:10", "", 48.370, 17.582, true, false, true, isSlovakStop = true)
        assertFalse(shouldInsertBorderCrossingBefore(listOf(ba, trnava), 1))
    }

    @Test
    fun routeMapViewportCentersSingleForeignPointAndPreservesOverviewMode() {
        val pardubice = ItineraryStopPoint("Pardubice hl.n.", "", "16:32", 50.032, 15.756, true, true, false, isSlovakStop = false)
        val single = computeRouteMapViewport(listOf(pardubice), showFullSlovakia = false)
        assertEquals(50.032, (single.minLat + single.maxLat) * 0.5, 1e-4)
        assertEquals(15.756, (single.minLon + single.maxLon) * 0.5, 1e-4)

        val fullSk = computeRouteMapViewport(listOf(pardubice), showFullSlovakia = true)
        assertEquals(47.65, fullSk.minLat, 1e-4)
        assertEquals(49.68, fullSk.maxLat, 1e-4)

        val ba = ItineraryStopPoint("Bratislava hl.st.", "", "12:40", 48.158, 17.106, true, true, false, isSlovakStop = true)
        val pair = computeRouteMapViewport(listOf(ba, pardubice), showFullSlovakia = false)
        assertTrue(pair.minLat < 48.158 && pair.maxLat > 50.032)
        assertTrue(pair.minLon < 15.756 && pair.maxLon > 17.106)
    }

    @Test
    fun filterImplausibleStopCoordinatesDropsCorruptedBroumovHomonym() {
        val hradec = ItineraryStopPoint("Hradec Králové hl.n.", "", "17:04", 50.214, 15.810, true, true, false, isSlovakStop = false)
        val hronov = ItineraryStopPoint("Hronov", "18:08", "18:09", 50.478, 16.183, true, false, true, isSlovakStop = false)
        val olivetin = ItineraryStopPoint("Broumov-Olivětín", "18:30", "18:31", 50.594, 16.327, false, false, false, isSlovakStop = false)
        val badBroumov = ItineraryStopPoint("Broumov", "18:35", "", 49.88921, 12.60683, false, false, false, isSlovakStop = false)

        val filtered = filterImplausibleStopCoordinates(listOf(hradec, hronov, olivetin, badBroumov))
        assertEquals(
            listOf("Hradec Králové hl.n.", "Hronov", "Broumov-Olivětín"),
            filtered.map { it.name }
        )
    }

    @Test
    fun filterImplausibleStopCoordinatesKeepsFastExpressStops() {
        val stops = listOf(
            ItineraryStopPoint("Bratislava hl.st.", "", "12:40", 48.158, 17.106, true, true, false, isSlovakStop = true),
            ItineraryStopPoint("Břeclav", "13:39", "13:41", 48.753, 16.893, true, false, false, isSlovakStop = false),
            ItineraryStopPoint("Brno hl.n.", "14:12", "14:16", 49.190, 16.612, true, false, false, isSlovakStop = false),
            ItineraryStopPoint("Pardubice hl.n.", "15:51", "15:53", 50.032, 15.756, true, false, true, isSlovakStop = false),
            ItineraryStopPoint("Praha hl.n.", "16:52", "", 50.083, 14.435, false, false, false, isSlovakStop = false)
        )
        assertEquals(stops.map { it.name }, filterImplausibleStopCoordinates(stops).map { it.name })
    }

    @Test
    fun filterImplausibleStopCoordinatesDropsFirstAndMiddleOutliers() {
        val badStart = ItineraryStopPoint("Bad Start", "", "10:00", 49.88921, 12.60683, true, true, false, isSlovakStop = false)
        val hronov = ItineraryStopPoint("Hronov", "10:15", "10:16", 50.478, 16.183, true, false, false, isSlovakStop = false)
        val nachod = ItineraryStopPoint("Náchod", "10:25", "", 50.415, 16.161, true, false, true, isSlovakStop = false)
        assertEquals(
            listOf("Hronov", "Náchod"),
            filterImplausibleStopCoordinates(listOf(badStart, hronov, nachod)).map { it.name }
        )

        val hradec = ItineraryStopPoint("Hradec Králové hl.n.", "", "17:04", 50.214, 15.810, true, true, false, isSlovakStop = false)
        val badMid = ItineraryStopPoint("Bad Mid", "17:30", "17:31", 49.88921, 12.60683, true, false, false, isSlovakStop = false)
        val hronovEnd = ItineraryStopPoint("Hronov", "18:08", "", 50.478, 16.183, true, false, true, isSlovakStop = false)
        assertEquals(
            listOf("Hradec Králové hl.n.", "Hronov"),
            filterImplausibleStopCoordinates(listOf(hradec, badMid, hronovEnd)).map { it.name }
        )
    }
}
