package sk.cmeliak.app.ui

import sk.cmeliak.app.geo.RailTrackGraph
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal data class GeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

internal data class FadedRailPolyline(
    val points: List<Pair<Double, Double>>, // (lat, lon)
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

internal data class FadedRailBand(
    val alphaMultiplier: Float,
    val polylines: List<FadedRailPolyline>
)

internal class SlovakiaBorderIndex(regions: List<RegionPolygon>) {
    private class EdgeChunk(
        val minLon: Double,
        val maxLon: Double,
        val minLat: Double,
        val maxLat: Double,
        val startIdx: Int,
        val endIdx: Int
    )

    private class IndexedRing(
        val vertices: List<Pair<Double, Double>>, // (lon, lat)
        val minLon: Double,
        val maxLon: Double,
        val minLat: Double,
        val maxLat: Double,
        val chunks: Array<EdgeChunk>
    )

    private val rings: Array<IndexedRing>
    private val allMinLon: Double
    private val allMaxLon: Double
    private val allMinLat: Double
    private val allMaxLat: Double

    init {
        val indexed = ArrayList<IndexedRing>()
        var gMinLon = Double.POSITIVE_INFINITY
        var gMaxLon = Double.NEGATIVE_INFINITY
        var gMinLat = Double.POSITIVE_INFINITY
        var gMaxLat = Double.NEGATIVE_INFINITY

        for (region in regions) {
            for (ring in region.rings) {
                if (ring.size < 3) continue
                var rMinLon = Double.POSITIVE_INFINITY
                var rMaxLon = Double.NEGATIVE_INFINITY
                var rMinLat = Double.POSITIVE_INFINITY
                var rMaxLat = Double.NEGATIVE_INFINITY

                val chunkList = ArrayList<EdgeChunk>((ring.size + CHUNK_SIZE - 1) / CHUNK_SIZE)
                var start = 0
                while (start < ring.size) {
                    val end = min(start + CHUNK_SIZE, ring.size)
                    var cMinLon = Double.POSITIVE_INFINITY
                    var cMaxLon = Double.NEGATIVE_INFINITY
                    var cMinLat = Double.POSITIVE_INFINITY
                    var cMaxLat = Double.NEGATIVE_INFINITY
                    for (i in start until end) {
                        val a = ring[i]
                        val b = ring[(i + 1) % ring.size]
                        if (a.first < cMinLon) cMinLon = a.first
                        if (a.first > cMaxLon) cMaxLon = a.first
                        if (a.second < cMinLat) cMinLat = a.second
                        if (a.second > cMaxLat) cMaxLat = a.second
                        if (b.first < cMinLon) cMinLon = b.first
                        if (b.first > cMaxLon) cMaxLon = b.first
                        if (b.second < cMinLat) cMinLat = b.second
                        if (b.second > cMaxLat) cMaxLat = b.second
                    }
                    if (cMinLon < rMinLon) rMinLon = cMinLon
                    if (cMaxLon > rMaxLon) rMaxLon = cMaxLon
                    if (cMinLat < rMinLat) rMinLat = cMinLat
                    if (cMaxLat > rMaxLat) rMaxLat = cMaxLat
                    chunkList.add(EdgeChunk(cMinLon, cMaxLon, cMinLat, cMaxLat, start, end))
                    start = end
                }

                if (rMinLon < gMinLon) gMinLon = rMinLon
                if (rMaxLon > gMaxLon) gMaxLon = rMaxLon
                if (rMinLat < gMinLat) gMinLat = rMinLat
                if (rMaxLat > gMaxLat) gMaxLat = rMaxLat

                indexed.add(
                    IndexedRing(
                        vertices = ring,
                        minLon = rMinLon,
                        maxLon = rMaxLon,
                        minLat = rMinLat,
                        maxLat = rMaxLat,
                        chunks = chunkList.toTypedArray()
                    )
                )
            }
        }

        rings = indexed.toTypedArray()
        allMinLon = gMinLon
        allMaxLon = gMaxLon
        allMinLat = gMinLat
        allMaxLat = gMaxLat
    }

    fun isInsideSlovakia(lat: Double, lon: Double): Boolean {
        if (rings.isEmpty()) return false
        if (lon < allMinLon || lon > allMaxLon || lat < allMinLat || lat > allMaxLat) return false
        for (ring in rings) {
            if (lon < ring.minLon || lon > ring.maxLon || lat < ring.minLat || lat > ring.maxLat) {
                continue
            }
            if (pointInRing(lon, lat, ring.vertices)) return true
        }
        return false
    }

    fun distanceToBorderKm(
        lat: Double,
        lon: Double,
        maxSearchKm: Double = BackgroundRailFade.BORDER_FADE_KM
    ): Double {
        if (rings.isEmpty()) return maxSearchKm
        if (isInsideSlovakia(lat, lon)) return 0.0
        if (bboxDistKm(lat, lon, allMinLon, allMaxLon, allMinLat, allMaxLat) >= maxSearchKm) {
            return maxSearchKm
        }

        var best = maxSearchKm
        for (ring in rings) {
            if (bboxDistKm(lat, lon, ring.minLon, ring.maxLon, ring.minLat, ring.maxLat) >= best) {
                continue
            }
            val verts = ring.vertices
            val n = verts.size
            for (chunk in ring.chunks) {
                if (bboxDistKm(lat, lon, chunk.minLon, chunk.maxLon, chunk.minLat, chunk.maxLat) >= best) {
                    continue
                }
                for (i in chunk.startIdx until chunk.endIdx) {
                    val a = verts[i]
                    val b = verts[(i + 1) % n]
                    val d = pointToSegmentKm(lat, lon, a.first, a.second, b.first, b.second)
                    if (d < best) best = d
                }
            }
        }
        return best
    }

    private fun pointInRing(lon: Double, lat: Double, ring: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val xi = ring[i].first
            val yi = ring[i].second
            val xj = ring[j].first
            val yj = ring[j].second
            val intersects = ((yi > lat) != (yj > lat)) &&
                (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun bboxDistKm(
        lat: Double,
        lon: Double,
        minLon: Double,
        maxLon: Double,
        minLat: Double,
        maxLat: Double
    ): Double {
        val dLon = max(0.0, max(minLon - lon, lon - maxLon)) * BackgroundRailFade.KM_PER_DEG_LON
        val dLat = max(0.0, max(minLat - lat, lat - maxLat)) * BackgroundRailFade.KM_PER_DEG_LAT
        return hypot(dLon, dLat)
    }

    private fun pointToSegmentKm(
        lat: Double,
        lon: Double,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double
    ): Double {
        val px = (lon - x1) * BackgroundRailFade.KM_PER_DEG_LON
        val py = (lat - y1) * BackgroundRailFade.KM_PER_DEG_LAT
        val bx = (x2 - x1) * BackgroundRailFade.KM_PER_DEG_LON
        val by = (y2 - y1) * BackgroundRailFade.KM_PER_DEG_LAT
        val lenSq = bx * bx + by * by
        val t = if (lenSq < 1e-12) 0.0 else ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
        return hypot(px - t * bx, py - t * by)
    }

    companion object {
        private const val CHUNK_SIZE = 32
    }
}

object BackgroundRailFade {
    internal const val BORDER_FADE_KM = 28.0
    internal const val BBOX_EDGE_FADE_KM = 6.0
    internal const val MAX_SUBSEG_KM = 3.5
    internal const val MIN_VISIBLE_ALPHA = 0.025f

    private const val REF_LAT_RAD = 49.2 * Math.PI / 180.0
    internal const val KM_PER_DEG_LAT = 111.132
    internal val KM_PER_DEG_LON = 111.320 * cos(REF_LAT_RAD)

    internal val BAND_ALPHAS = floatArrayOf(1.0f, 0.84f, 0.68f, 0.52f, 0.38f, 0.25f, 0.14f, 0.06f)

    private val cacheLock = Any()
    private val cachedBandsByKey = object : LinkedHashMap<Pair<Int, Int>, List<FadedRailBand>>(6, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, List<FadedRailBand>>?): Boolean {
            return size > 6
        }
    }

    internal fun getCachedBands(
        rail: RailTrackGraph,
        regions: List<RegionPolygon>
    ): List<FadedRailBand> {
        val cacheKey = System.identityHashCode(rail) to regions.hashCode()
        synchronized(cacheLock) {
            cachedBandsByKey[cacheKey]?.let { return it }
        }
        val covBounds = rail.coverageBounds.map { GeoBounds(it.minLat, it.maxLat, it.minLon, it.maxLon) }
        val computed = buildFadedBackgroundBands(
            polylines = rail.backgroundPolylines(),
            regions = regions,
            coverageBounds = covBounds.ifEmpty { null }
        )
        synchronized(cacheLock) {
            cachedBandsByKey[cacheKey] = computed
        }
        return computed
    }

    internal fun computeBounds(polylines: List<List<Pair<Double, Double>>>): GeoBounds? {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        var found = false
        for (poly in polylines) {
            for ((lat, lon) in poly) {
                found = true
                if (lat < minLat) minLat = lat
                if (lat > maxLat) maxLat = lat
                if (lon < minLon) minLon = lon
                if (lon > maxLon) maxLon = lon
            }
        }
        return if (found) GeoBounds(minLat, maxLat, minLon, maxLon) else null
    }

    private fun inwardDistKm(lat: Double, lon: Double, bounds: GeoBounds): Double = minOf(
        (lat - bounds.minLat) * KM_PER_DEG_LAT,
        (bounds.maxLat - lat) * KM_PER_DEG_LAT,
        (lon - bounds.minLon) * KM_PER_DEG_LON,
        (bounds.maxLon - lon) * KM_PER_DEG_LON
    )

    internal fun computeFadeFactor(
        lat: Double,
        lon: Double,
        borderIndex: SlovakiaBorderIndex,
        railBounds: GeoBounds
    ): Float = computeFadeFactor(lat, lon, borderIndex, listOf(railBounds))

    internal fun computeFadeFactor(
        lat: Double,
        lon: Double,
        borderIndex: SlovakiaBorderIndex,
        coverageBounds: List<GeoBounds>
    ): Float {
        if (borderIndex.isInsideSlovakia(lat, lon)) return 1.0f
        val distSkKm = borderIndex.distanceToBorderKm(lat, lon, BORDER_FADE_KM)
        if (distSkKm >= BORDER_FADE_KM) return 0.0f
        val t = (distSkKm / BORDER_FADE_KM).coerceIn(0.0, 1.0)
        val borderFade = (1.0 - t) * (1.0 - t)

        val distBboxKm = coverageBounds.maxOf { inwardDistKm(lat, lon, it) }.coerceAtLeast(0.0)
        val u = (distBboxKm / BBOX_EDGE_FADE_KM).coerceIn(0.0, 1.0)
        val bboxFade = u * u * (3.0 - 2.0 * u)
        return (borderFade * bboxFade).toFloat()
    }

    internal fun buildFadedBackgroundBands(
        polylines: List<List<Pair<Double, Double>>>,
        regions: List<RegionPolygon>,
        coverageBounds: List<GeoBounds>? = null
    ): List<FadedRailBand> {
        if (polylines.isEmpty()) return emptyList()
        if (regions.isEmpty()) {
            val all = polylines.filter { it.size >= 2 }.map { toFadedPolyline(it) }
            return if (all.isEmpty()) emptyList() else listOf(FadedRailBand(1.0f, all))
        }
        val activeCoverageBounds = coverageBounds?.takeIf { it.isNotEmpty() }
            ?: computeBounds(polylines)?.let(::listOf)
            ?: return emptyList()
        val borderIndex = SlovakiaBorderIndex(regions)
        val bandBuckets = Array(BAND_ALPHAS.size) { ArrayList<FadedRailPolyline>() }

        for (poly in polylines) {
            if (poly.size < 2) continue
            var activeBand = -1
            var activePoints: ArrayList<Pair<Double, Double>>? = null

            fun flushActive() {
                val pts = activePoints
                if (activeBand >= 0 && pts != null && pts.size >= 2) {
                    bandBuckets[activeBand].add(toFadedPolyline(pts))
                }
                activeBand = -1
                activePoints = null
            }

            for (i in 0 until poly.lastIndex) {
                val a = poly[i]
                val b = poly[i + 1]
                val segKm = hypot(
                    (b.first - a.first) * KM_PER_DEG_LAT,
                    (b.second - a.second) * KM_PER_DEG_LON
                )
                val steps = if (segKm > MAX_SUBSEG_KM) ceil(segKm / MAX_SUBSEG_KM).toInt() else 1
                var prevPt = a
                for (s in 1..steps) {
                    val curPt = if (s == steps) {
                        b
                    } else {
                        val frac = s.toDouble() / steps.toDouble()
                        (a.first + (b.first - a.first) * frac) to
                            (a.second + (b.second - a.second) * frac)
                    }
                    val midLat = (prevPt.first + curPt.first) * 0.5
                    val midLon = (prevPt.second + curPt.second) * 0.5
                    val alpha = computeFadeFactor(midLat, midLon, borderIndex, activeCoverageBounds)
                    val band = bandIndexForAlpha(alpha)
                    if (band < 0) {
                        flushActive()
                    } else if (band == activeBand && activePoints != null) {
                        activePoints!!.add(curPt)
                    } else {
                        flushActive()
                        activeBand = band
                        activePoints = ArrayList<Pair<Double, Double>>(8).apply {
                            add(prevPt)
                            add(curPt)
                        }
                    }
                    prevPt = curPt
                }
            }
            flushActive()
        }

        val result = ArrayList<FadedRailBand>(BAND_ALPHAS.size)
        for (bandIdx in BAND_ALPHAS.lastIndex downTo 0) {
            val bucket = bandBuckets[bandIdx]
            if (bucket.isNotEmpty()) {
                result.add(FadedRailBand(BAND_ALPHAS[bandIdx], bucket))
            }
        }
        return result
    }

    private fun bandIndexForAlpha(alpha: Float): Int = when {
        alpha >= 0.96f -> 0
        alpha >= 0.76f -> 1
        alpha >= 0.60f -> 2
        alpha >= 0.45f -> 3
        alpha >= 0.31f -> 4
        alpha >= 0.19f -> 5
        alpha >= 0.10f -> 6
        alpha >= MIN_VISIBLE_ALPHA -> 7
        else -> -1
    }

    private fun toFadedPolyline(points: List<Pair<Double, Double>>): FadedRailPolyline {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for ((lat, lon) in points) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
        }
        return FadedRailPolyline(points, minLat, maxLat, minLon, maxLon)
    }
}
