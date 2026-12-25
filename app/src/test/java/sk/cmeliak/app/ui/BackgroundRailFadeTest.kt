package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.geo.RailTrackNetwork
import java.io.File

class BackgroundRailFadeTest {

    private fun assetFile(name: String): File {
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $name from ${File(".").absolutePath}")
    }

    private fun loadRegions(): List<RegionPolygon> =
        SlovakiaBasemap.parseRegionsJson(assetFile("sk_regions.json").readText(Charsets.UTF_8))

    private fun loadRailPolylines(): List<List<Pair<Double, Double>>> =
        RailTrackNetwork.parse(assetFile("sk_rail_network.json").readText(Charsets.UTF_8))
            .backgroundPolylines()

    @Test
    fun slovakCitiesInsideBorderKeepFullOpacity() {
        val regions = loadRegions()
        val polylines = loadRailPolylines()
        val railBounds = BackgroundRailFade.computeBounds(polylines)
        assertNotNull(railBounds)
        val borderIndex = SlovakiaBorderIndex(regions)

        val cities = listOf(
            "Bratislava" to (48.1486 to 17.1077),
            "Žilina" to (49.2231 to 18.7394),
            "Zvolen" to (48.5762 to 19.1371),
            "Košice" to (48.7164 to 21.2611),
            "Poprad" to (49.0614 to 20.2979),
            "Humenné" to (48.9371 to 21.9163)
        )
        for ((name, coords) in cities) {
            val factor = BackgroundRailFade.computeFadeFactor(
                coords.first,
                coords.second,
                borderIndex,
                railBounds!!
            )
            assertEquals("Expected full opacity inside Slovakia for $name", 1.0f, factor, 1e-6f)
        }
    }

    @Test
    fun fadeFactorDecreasesMonotonicallyOutsideSlovakiaAndReachesZero() {
        val regions = loadRegions()
        val borderIndex = SlovakiaBorderIndex(regions)
        // Use wide synthetic bounds so we isolate borderFade from bboxFade.
        val wideBounds = GeoBounds(minLat = 45.0, maxLat = 52.0, minLon = 12.0, maxLon = 26.0)

        // Move south from Zvolen/Lučenec area across Hungarian border.
        val southPoints = listOf(
            48.20 to 19.66, // inside SK
            48.12 to 19.66,
            48.05 to 19.66,
            47.98 to 19.66,
            47.90 to 19.66,
            47.82 to 19.66,
            47.70 to 19.66
        )
        var prev = 1.0f
        for ((lat, lon) in southPoints) {
            val cur = BackgroundRailFade.computeFadeFactor(lat, lon, borderIndex, wideBounds)
            assertTrue("Expected non-increasing fade south at ($lat, $lon): $cur > $prev", cur <= prev + 1e-6f)
            prev = cur
        }
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(49.64, 16.81, borderIndex, wideBounds), 1e-6f)
        assertEquals(0.0f, BackgroundRailFade.computeFadeFactor(47.70, 20.50, borderIndex, wideBounds), 1e-6f)

        // Move north from Žilina area across Polish/Moravian border.
        val northPoints = listOf(
            49.40 to 18.75,
            49.50 to 18.75,
            49.60 to 18.75,
            49.70 to 18.75,
            49.80 to 18.75,
            49.90 to 18.75
        )
        var prevN = 1.0f
        for ((lat, lon) in northPoints) {
            val cur = BackgroundRailFade.computeFadeFactor(lat, lon, borderIndex, wideBounds)
            assertTrue("Expected non-increasing fade north at ($lat, $lon): $cur > $prevN", cur <= prevN + 1e-6f)
            prevN = cur
        }
        assertEquals(0.0f, prevN, 1e-6f)
    }

    @Test
    fun tightBorderExtremesFadeDownNearAssetBoundingBox() {
        val regions = loadRegions()
        val polylines = loadRailPolylines()
        val railBounds = BackgroundRailFade.computeBounds(polylines)!!
        val borderIndex = SlovakiaBorderIndex(regions)

        val westStub = BackgroundRailFade.computeFadeFactor(48.3714, 16.8012, borderIndex, railBounds)
        val southStub = BackgroundRailFade.computeFadeFactor(47.680, 18.305, borderIndex, railBounds)

        assertTrue("Expected west stub fade < 0.15, got $westStub", westStub < 0.15f)
        assertTrue("Expected south stub fade < 0.15, got $southStub", southStub < 0.15f)
    }

    @Test
    fun realAssetBandsOrderFaintestToFullAndEliminateOuterBboxCutoff() {
        val regions = loadRegions()
        val polylines = loadRailPolylines()
        val railBounds = BackgroundRailFade.computeBounds(polylines)!!
        val borderIndex = SlovakiaBorderIndex(regions)

        val bands = BackgroundRailFade.buildFadedBackgroundBands(polylines, regions)
        assertTrue("Expected multiple fade bands, got ${bands.size}", bands.size >= 4)

        // Ordered faintest -> full (1.0f last)
        for (i in 0 until bands.lastIndex) {
            assertTrue(
                "Bands must be ordered ascending by alphaMultiplier: ${bands[i].alphaMultiplier} vs ${bands[i + 1].alphaMultiplier}",
                bands[i].alphaMultiplier < bands[i + 1].alphaMultiplier
            )
        }
        assertEquals(1.0f, bands.last().alphaMultiplier, 1e-6f)

        val interiorBand = bands.last()
        val interiorPts = interiorBand.polylines.sumOf { it.points.size }
        assertTrue("Expected substantial interior Slovak rail network, got $interiorPts points", interiorPts > 1000)

        // No visible polyline midpoint outside Slovakia may sit within 0.5 km of the asset rectangular bbox.
        var offendingCount = 0
        for (band in bands) {
            for (poly in band.polylines) {
                for (i in 0 until poly.points.lastIndex) {
                    val a = poly.points[i]
                    val b = poly.points[i + 1]
                    val midLat = (a.first + b.first) * 0.5
                    val midLon = (a.second + b.second) * 0.5
                    if (borderIndex.isInsideSlovakia(midLat, midLon)) continue
                    val distBboxKm = minOf(
                        (midLat - railBounds.minLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                        (railBounds.maxLat - midLat) * BackgroundRailFade.KM_PER_DEG_LAT,
                        (midLon - railBounds.minLon) * BackgroundRailFade.KM_PER_DEG_LON,
                        (railBounds.maxLon - midLon) * BackgroundRailFade.KM_PER_DEG_LON
                    )
                    if (distBboxKm < 0.5) {
                        offendingCount++
                    }
                }
            }
        }
        assertEquals("Expected zero visible midpoints within 0.5 km of outer rail bbox", 0, offendingCount)
    }

    @Test
    fun emptyRegionsFallbackReturnsSingleFullBand() {
        val sample = listOf(
            listOf(48.15 to 17.11, 48.38 to 17.59),
            listOf(48.72 to 21.26, 49.00 to 21.23)
        )
        val bands = BackgroundRailFade.buildFadedBackgroundBands(sample, emptyList())
        assertEquals(1, bands.size)
        assertEquals(1.0f, bands[0].alphaMultiplier, 1e-6f)
        assertEquals(2, bands[0].polylines.size)
    }

    @Test
    fun borderCrossingSegmentSubdividesAcrossMultipleFadeBands() {
        val regions = loadRegions()
        // Add corner stubs far outside (>35 km, dropped) and well inside SK (1.0f) so synthetic bounds
        // do not collapse onto the vertical crossing segment, ensuring intermediate bands come from it alone.
        val crossing = listOf(
            listOf(47.80 to 18.12, 47.53 to 18.12),
            listOf(47.40 to 17.50, 47.40 to 17.51),
            listOf(48.30 to 18.80, 48.30 to 18.81)
        )
        val bands = BackgroundRailFade.buildFadedBackgroundBands(crossing, regions)
        assertTrue("Expected subdivided segment across multiple bands, got ${bands.size}", bands.size >= 3)
        assertEquals(1.0f, bands.last().alphaMultiplier, 1e-6f)
    }
}
