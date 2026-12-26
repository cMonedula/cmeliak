package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.geo.RailTrackNetwork
import java.io.File

class MapFocusModesTest {

    private fun assetFile(name: String): File {
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $name from ${File(".").absolutePath}")
    }

    private fun loadRegions(name: String): List<RegionPolygon> =
        SlovakiaBasemap.parseRegionsJson(assetFile(name).readText(Charsets.UTF_8))

    private fun loadNeighbors(): List<CountryPolygon> =
        SlovakiaBasemap.parseNeighborCountriesJson(assetFile("ce_neighbors.json").readText(Charsets.UTF_8))

    private fun loadSkOutline(): CountryPolygon {
        val parsed = SlovakiaBasemap.parseSingleCountryJson(
            assetFile("sk_country_outline.json").readText(Charsets.UTF_8)
        )
        assertNotNull(parsed)
        return parsed!!
    }

    private fun loadRail(name: String): RailTrackGraph =
        RailTrackNetwork.parse(assetFile(name).readText(Charsets.UTF_8))

    @Test
    fun mapFocusModeResolvesAllFeedCombinations() {
        assertEquals(MapFocusMode.SK_ONLY, MapFocusMode.fromEnabledFeeds(slovakEnabled = true, czechEnabled = false))
        assertEquals(MapFocusMode.CS_BOTH, MapFocusMode.fromEnabledFeeds(slovakEnabled = true, czechEnabled = true))
        assertEquals(MapFocusMode.CZ_ONLY, MapFocusMode.fromEnabledFeeds(slovakEnabled = false, czechEnabled = true))
        assertEquals(MapFocusMode.SK_ONLY, MapFocusMode.fromEnabledFeeds(slovakEnabled = false, czechEnabled = false))
    }

    @Test
    fun czechRegionsAndSlovakiaOutlineAssetsParseCleanly() {
        val czRegions = loadRegions("cz_regions.json")
        assertEquals("Expected 14 Czech regions", 14, czRegions.size)
        assertTrue(czRegions.all { r -> r.name.isNotBlank() && r.rings.isNotEmpty() && r.rings.all { it.size >= 4 } })

        val skOutline = loadSkOutline()
        assertEquals("SK", skOutline.code)
        assertTrue(skOutline.rings.isNotEmpty())
        assertTrue(skOutline.rings.first().size >= 50)
    }

    @Test
    fun czechAndMergedRailGraphsRouteOnPhysicalTracks() {
        val skRail = loadRail("sk_rail_network.json")
        val czRail = loadRail("cz_rail_network.json")
        assertTrue("Expected substantial Czech rail background network", czRail.backgroundPolylines().size >= 100)

        val brnoToPardubice = czRail.routeSegment(49.1906, 16.6129, 50.0320, 15.7565)
        assertTrue(
            "Expected multi-point Czech rail route Brno -> Pardubice, got ${brnoToPardubice.size}",
            brnoToPardubice.size >= 5
        )

        val merged = RailTrackNetwork.merge(skRail, czRail)
        assertEquals(2, merged.coverageBounds.size)

        val baToPardubice = merged.routeSegment(48.158, 17.106, 50.0320, 15.7565)
        assertTrue(
            "Expected continuous cross-border route Bratislava -> Pardubice, got ${baToPardubice.size}",
            baToPardubice.size >= 10
        )
    }

    @Test
    fun fadeEngineSupportsSkOnlyCzOnlyAndSeamlessCsBothModes() {
        val skRegions = loadRegions("sk_regions.json")
        val czRegions = loadRegions("cz_regions.json")
        val skRail = loadRail("sk_rail_network.json")
        val czRail = loadRail("cz_rail_network.json")
        val mergedRail = RailTrackNetwork.merge(skRail, czRail)

        fun boundsFor(rail: RailTrackGraph): List<GeoBounds> =
            rail.coverageBounds.map { GeoBounds(it.minLat, it.maxLat, it.minLon, it.maxLon) }

        // SK_ONLY
        val skIdx = SlovakiaBorderIndex(skRegions)
        val skBounds = boundsFor(skRail)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(48.1486, 17.1077, skIdx, skBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(49.2231, 18.7394, skIdx, skBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(48.7164, 21.2611, skIdx, skBounds), 1e-6f)
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(50.0833, 14.4352, skIdx, skBounds), 1e-6f)

        // CZ_ONLY
        val czIdx = SlovakiaBorderIndex(czRegions)
        val czBounds = boundsFor(czRail)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(50.0833, 14.4352, czIdx, czBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(49.1906, 16.6129, czIdx, czBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(49.8511, 18.2673, czIdx, czBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(49.7435, 13.3881, czIdx, czBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(50.0320, 15.7565, czIdx, czBounds), 1e-6f)
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(48.7164, 21.2611, czIdx, czBounds), 1e-6f)

        val czBands = BackgroundRailFade.getCachedBands(czRail, czRegions)
        assertTrue("Expected multiple fade bands for CZ_ONLY, got ${czBands.size}", czBands.size >= 4)
        assertEquals(1.0f, czBands.last().alphaMultiplier, 1e-6f)
        val czInteriorPts = czBands.last().polylines.sumOf { it.points.size }
        assertTrue("Expected substantial Czech interior rail network, got $czInteriorPts points", czInteriorPts > 500)

        val czFadedPts = czBands.filter { it.alphaMultiplier < 1.0f }.flatMap { it.polylines }.flatMap { it.points }
        assertTrue("Expected faded DE west stubs (lon < 12.1) in CZ_ONLY", czFadedPts.any { it.second < 12.1 })
        assertTrue("Expected faded DE/PL north stubs (lat > 51.05) in CZ_ONLY", czFadedPts.any { it.first > 51.05 })
        assertTrue("Expected faded AT south stubs (lat < 48.55) in CZ_ONLY", czFadedPts.any { it.first < 48.55 })
        assertTrue("Expected faded SK/PL east stubs (lon > 18.85) in CZ_ONLY", czFadedPts.any { it.second > 18.85 })

        var czOffending = 0
        for (band in czBands) {
            for (poly in band.polylines) {
                for (i in 0 until poly.points.lastIndex) {
                    val a = poly.points[i]
                    val b = poly.points[i + 1]
                    val midLat = (a.first + b.first) * 0.5
                    val midLon = (a.second + b.second) * 0.5
                    if (czIdx.isInsideSlovakia(midLat, midLon)) continue
                    val distEdgeKm = czBounds.maxOf { bb ->
                        minOf(
                            (midLat - bb.minLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                            (bb.maxLat - midLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                            (midLon - bb.minLon) * BackgroundRailFade.KM_PER_DEG_LON,
                            (bb.maxLon - midLon) * BackgroundRailFade.KM_PER_DEG_LON
                        )
                    }
                    if (distEdgeKm < 0.5) czOffending++
                }
            }
        }
        assertEquals("Expected zero visible midpoints within 0.5 km of CZ_ONLY outer edge", 0, czOffending)

        // CS_BOTH
        val csRegions = czRegions + skRegions
        val csIdx = SlovakiaBorderIndex(csRegions)
        val csBounds = boundsFor(mergedRail)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(48.1486, 17.1077, csIdx, csBounds), 1e-6f)
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(50.0833, 14.4352, csIdx, csBounds), 1e-6f)
        // Border corridor between Kúty and Břeclav must stay seamlessly at 1.0f
        assertEquals(1.0f, BackgroundRailFade.computeFadeFactor(48.69, 17.00, csIdx, csBounds), 1e-6f)
        // Far outside cities fade to 0.0f
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(48.1402, 11.5583, csIdx, csBounds), 1e-6f) // München
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(47.5004, 19.0839, csIdx, csBounds), 1e-6f) // Budapest
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(52.2288, 21.0033, csIdx, csBounds), 1e-6f) // Warszawa

        val csBands = BackgroundRailFade.getCachedBands(mergedRail, csRegions)
        assertTrue(csBands.size >= 4)
        assertEquals(1.0f, csBands.last().alphaMultiplier, 1e-6f)

        val csFadedPts = csBands.filter { it.alphaMultiplier < 1.0f }.flatMap { it.polylines }.flatMap { it.points }
        assertTrue("Expected faded DE west stubs (lon < 12.1) in CS_BOTH", csFadedPts.any { it.second < 12.1 })
        assertTrue("Expected faded DE/PL north stubs (lat > 51.05) in CS_BOTH", csFadedPts.any { it.first > 51.05 })
        assertTrue("Expected faded AT south stubs (lat < 48.6, lon < 16.5) in CS_BOTH", csFadedPts.any { it.first < 48.6 && it.second < 16.5 })

        // Zero visible midpoints outside CS_BOTH within 0.5 km of the outer union coverage edge
        var offending = 0
        for (band in csBands) {
            for (poly in band.polylines) {
                for (i in 0 until poly.points.lastIndex) {
                    val a = poly.points[i]
                    val b = poly.points[i + 1]
                    val midLat = (a.first + b.first) * 0.5
                    val midLon = (a.second + b.second) * 0.5
                    if (csIdx.isInsideSlovakia(midLat, midLon)) continue
                    val distUnionEdgeKm = csBounds.maxOf { bb ->
                        minOf(
                            (midLat - bb.minLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                            (bb.maxLat - midLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                            (midLon - bb.minLon) * BackgroundRailFade.KM_PER_DEG_LON,
                            (bb.maxLon - midLon) * BackgroundRailFade.KM_PER_DEG_LON
                        )
                    }
                    if (distUnionEdgeKm < 0.5) offending++
                }
            }
        }
        assertEquals("Expected zero visible midpoints within 0.5 km of CS_BOTH outer union edge", 0, offending)
    }

    @Test
    fun overviewBoundsReflectEachMapFocusModeAndCeNeighborsStillExcludesSk() {
        val sk = computeRouteMapViewport(emptyList(), true, MapFocusMode.SK_ONLY)
        val cs = computeRouteMapViewport(emptyList(), true, MapFocusMode.CS_BOTH)
        val cz = computeRouteMapViewport(emptyList(), true, MapFocusMode.CZ_ONLY)

        assertTrue(cs.minLon < sk.minLon && cs.maxLon == sk.maxLon)
        assertTrue(cz.maxLon < sk.maxLon && cz.minLon == cs.minLon)
        assertTrue(cz.maxLat > sk.maxLat)

        val neighbors = loadNeighbors()
        assertFalse(neighbors.any { it.code == "SK" })
    }

    @Test
    fun allTimeRoutesViewportZoomsToRoutesAndTogglesToFullOverview() {
        val localPts = listOf(49.22 to 18.74, 49.11 to 18.92)
        val zoomed = computeAllTimeRoutesViewport(localPts, showFullOverview = false, mapFocusMode = MapFocusMode.SK_ONLY)
        val fullSk = computeAllTimeRoutesViewport(localPts, showFullOverview = true, mapFocusMode = MapFocusMode.SK_ONLY)
        val skBounds = MapFocusMode.SK_ONLY.overviewBounds()

        assertEquals(skBounds.minLat, fullSk.minLat, 1e-4)
        assertEquals(skBounds.maxLat, fullSk.maxLat, 1e-4)
        assertEquals(skBounds.minLon, fullSk.minLon, 1e-4)
        assertEquals(skBounds.maxLon, fullSk.maxLon, 1e-4)

        assertTrue(zoomed.minLat < 49.11 && zoomed.maxLat > 49.22)
        assertTrue(zoomed.minLon < 18.74 && zoomed.maxLon > 18.92)
        assertTrue((zoomed.maxLon - zoomed.minLon) < (fullSk.maxLon - fullSk.minLon) * 0.5)

        val crossBorder = listOf(49.22 to 18.74, 50.08 to 14.43)
        val expanded = computeAllTimeRoutesViewport(crossBorder, showFullOverview = true, mapFocusMode = MapFocusMode.SK_ONLY)
        assertTrue(expanded.minLon < skBounds.minLon && expanded.maxLat > skBounds.maxLat)

        val emptyFallback = computeAllTimeRoutesViewport(emptyList(), showFullOverview = false, mapFocusMode = MapFocusMode.SK_ONLY)
        assertEquals(skBounds.minLat, emptyFallback.minLat, 1e-4)
        assertEquals(skBounds.maxLon, emptyFallback.maxLon, 1e-4)
    }

    @Test
    fun allTimeRoutesViewportUsesTightPaddingAndProjectsAboveToggleButton() {
        val pts = listOf(48.15 to 17.11, 49.85 to 19.05)
        val zoomed = computeAllTimeRoutesViewport(pts, showFullOverview = false, mapFocusMode = MapFocusMode.SK_ONLY)
        val padBottom = 48.15 - zoomed.minLat
        val padTop = zoomed.maxLat - 49.85
        assertTrue("Expected tight bottom lat padding (< 0.20), got $padBottom", padBottom < 0.20)
        assertTrue("Expected tight top lat padding (< 0.20), got $padTop", padTop < 0.20)

        val canvasW = 1000f
        val canvasH = 600f
        val topPad = 18f
        val bottomPad = 18f
        val overlayInset = 120f
        val proj = computeMapCanvasProjection(
            viewport = zoomed,
            canvasWidthPx = canvasW,
            canvasHeightPx = canvasH,
            horizontalPadPx = 24f,
            topPadPx = topPad,
            bottomPadPx = bottomPad,
            bottomOverlayInsetPx = overlayInset
        )
        val usableBottom = canvasH - overlayInset - bottomPad
        assertTrue("Expected offsetY >= topPad, got ${proj.offsetY}", proj.offsetY >= topPad - 1e-3f)
        assertTrue(
            "Expected bottom of projected map <= usableBottom ($usableBottom), got ${proj.offsetY + proj.mapPixelH}",
            proj.offsetY + proj.mapPixelH <= usableBottom + 1e-3f
        )
        val expectedMidY = (topPad + usableBottom) * 0.5f
        val actualMidY = proj.offsetY + proj.mapPixelH * 0.5f
        assertEquals(expectedMidY, actualMidY, 0.5f)
    }
}
