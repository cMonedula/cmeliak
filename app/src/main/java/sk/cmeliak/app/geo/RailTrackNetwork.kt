package sk.cmeliak.app.geo

import android.content.Context
import org.json.JSONObject
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class RailGeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

data class RailEdge(
    val u: Int,
    val v: Int,
    val lat: DoubleArray,
    val lon: DoubleArray,
    val cumLenM: DoubleArray,
    val totalLenM: Double,
    val isBackground: Boolean
)

/**
 * Pure JVM offline railway track graph and sub-edge A* router built from OpenStreetMap rail ways.
 * Supports multi-candidate snapping for multi-gauge junctions (e.g. ZSR + TEZ) and caches
 * consecutive station-pair paths cleanly.
 */
class RailTrackGraph(
    val nodeLat: DoubleArray,
    val nodeLon: DoubleArray,
    val edges: List<RailEdge>,
    val sourceAttribution: String = "OpenStreetMap contributors (ODbL)",
    coverageBoundsOverride: List<RailGeoBounds> = emptyList()
) {
    val coverageBounds: List<RailGeoBounds> = coverageBoundsOverride.ifEmpty {
        RailTrackNetwork.computeGraphBounds(edges)?.let(::listOf) ?: emptyList()
    }
    private data class CachedSegmentRoute(
        val points: List<Pair<Double, Double>>,
        val routedOnTrack: Boolean
    )

    private val adj: Array<IntArray>
    private val spatialGrid: Map<Long, LongArray>
    private val segmentCacheLock = Any()
    private val segmentCache = object : LinkedHashMap<Long, CachedSegmentRoute>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, CachedSegmentRoute>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    @Volatile
    private var cachedBackgroundPolylines: List<List<Pair<Double, Double>>>? = null

    init {
        val adjLists = Array(nodeLat.size) { ArrayList<Int>(4) }
        val gridBuckets = HashMap<Long, ArrayList<Long>>(edges.size * 2)

        for (edgeIdx in edges.indices) {
            val e = edges[edgeIdx]
            if (e.u in adjLists.indices) adjLists[e.u].add(edgeIdx)
            if (e.v != e.u && e.v in adjLists.indices) adjLists[e.v].add(edgeIdx)

            val segCount = (e.lat.size - 1).coerceAtLeast(0)
            for (segIdx in 0 until segCount) {
                val minLat = min(e.lat[segIdx], e.lat[segIdx + 1])
                val maxLat = max(e.lat[segIdx], e.lat[segIdx + 1])
                val minLon = min(e.lon[segIdx], e.lon[segIdx + 1])
                val maxLon = max(e.lon[segIdx], e.lon[segIdx + 1])

                val gx0 = floor(minLat * GRID_SCALE).toInt()
                val gx1 = floor(maxLat * GRID_SCALE).toInt()
                val gy0 = floor(minLon * GRID_SCALE).toInt()
                val gy1 = floor(maxLon * GRID_SCALE).toInt()

                val packed = (edgeIdx.toLong() shl 32) or (segIdx.toLong() and 0xFFFF_FFFFL)
                for (gx in gx0..gx1) {
                    for (gy in gy0..gy1) {
                        val key = gridKey(gx, gy)
                        gridBuckets.getOrPut(key) { ArrayList(8) }.add(packed)
                    }
                }
            }
        }

        adj = Array(adjLists.size) { i -> adjLists[i].toIntArray() }
        spatialGrid = gridBuckets.mapValues { (_, list) -> list.toLongArray() }
    }

    fun backgroundPolylines(): List<List<Pair<Double, Double>>> {
        cachedBackgroundPolylines?.let { return it }
        val result = ArrayList<List<Pair<Double, Double>>>(edges.size)
        for (e in edges) {
            if (!e.isBackground || e.lat.size < 2) continue
            val pts = ArrayList<Pair<Double, Double>>(e.lat.size)
            for (i in e.lat.indices) {
                pts.add(e.lat[i] to e.lon[i])
            }
            result.add(pts)
        }
        cachedBackgroundPolylines = result
        return result
    }

    fun routeStops(stops: List<Pair<Double, Double>>): List<List<Pair<Double, Double>>> {
        if (stops.size < 2) return emptyList()
        return List(stops.size - 1) { i ->
            val a = stops[i]
            val b = stops[i + 1]
            routeSegment(a.first, a.second, b.first, b.second)
        }
    }

    fun routeStopsFlattened(stops: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (stops.size < 2) return stops
        val out = ArrayList<Pair<Double, Double>>(stops.size * 4)
        for (i in 0 until stops.lastIndex) {
            val seg = routeSegment(stops[i].first, stops[i].second, stops[i + 1].first, stops[i + 1].second)
            for (pt in seg) {
                appendUnique(out, pt)
            }
        }
        return out
    }

    fun routeSegment(
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double
    ): List<Pair<Double, Double>> = routeSegmentDetailed(aLat, aLon, bLat, bLon).points

    /**
     * Returns the physical railway track length in meters between two stops along the OSM rail graph,
     * or null if the endpoints could not be routed on the rail network.
     */
    fun routeSegmentDistanceMeters(
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double
    ): Double? {
        if (aLat == 0.0 || aLon == 0.0 || bLat == 0.0 || bLon == 0.0) return null
        val directM = haversineM(aLat, aLon, bLat, bLon)
        if (directM < 80.0) return directM
        val res = routeSegmentDetailed(aLat, aLon, bLat, bLon)
        if (!res.routedOnTrack) return null
        return polylineLenM(res.points)
    }

    private fun routeSegmentDetailed(
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double
    ): CachedSegmentRoute {
        if (aLat == 0.0 || aLon == 0.0 || bLat == 0.0 || bLon == 0.0 || edges.isEmpty()) {
            return CachedSegmentRoute(listOf(aLat to aLon, bLat to bLon), routedOnTrack = false)
        }
        val directM = haversineM(aLat, aLon, bLat, bLon)
        if (directM < 80.0) {
            return CachedSegmentRoute(listOf(aLat to aLon, bLat to bLon), routedOnTrack = true)
        }

        val cacheKey = pairCacheKey(aLat, aLon, bLat, bLon)
        synchronized(segmentCacheLock) {
            segmentCache[cacheKey]?.let { return it }
        }

        val computed = computeRouteSegmentDetailed(aLat, aLon, bLat, bLon, directM)
        synchronized(segmentCacheLock) {
            segmentCache[cacheKey] = computed
        }
        return computed
    }

    private fun computeRouteSegmentDetailed(
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double,
        directM: Double
    ): CachedSegmentRoute {
        val fallback = CachedSegmentRoute(listOf(aLat to aLon, bLat to bLon), routedOnTrack = false)
        val candA = snapCandidates(aLat, aLon)
        val candB = snapCandidates(bLat, bLon)
        if (candA.isEmpty() || candB.isEmpty()) return fallback

        val maxAllowedM = max(directM * MAX_DETOUR_RATIO, directM + MAX_DETOUR_SLACK_M)

        // 1. Check same-edge direct slice candidates first (picks shortest valid option)
        var bestSameCost = Double.MAX_VALUE
        var bestSameA: SnapCandidate? = null
        var bestSameB: SnapCandidate? = null
        for (ca in candA) {
            for (cb in candB) {
                if (ca.edgeIdx == cb.edgeIdx) {
                    val c = abs(cb.alongEdgeM - ca.alongEdgeM) + ca.snapDistM + cb.snapDistM
                    if (c < bestSameCost) {
                        bestSameCost = c
                        bestSameA = ca
                        bestSameB = cb
                    }
                }
            }
        }

        // 2. Multi-edge A* between start candidate edge endpoints and goal candidate edge endpoints
        val goalCostToEnd = HashMap<Int, Double>(candB.size * 2)
        val goalCandidateByNode = HashMap<Int, SnapCandidate>(candB.size * 2)
        for (cb in candB) {
            val e = edges[cb.edgeIdx]
            val costU = cb.alongEdgeM + cb.snapDistM
            val costV = (e.totalLenM - cb.alongEdgeM).coerceAtLeast(0.0) + cb.snapDistM
            if (costU < (goalCostToEnd[e.u] ?: Double.MAX_VALUE)) {
                goalCostToEnd[e.u] = costU
                goalCandidateByNode[e.u] = cb
            }
            if (costV < (goalCostToEnd[e.v] ?: Double.MAX_VALUE)) {
                goalCostToEnd[e.v] = costV
                goalCandidateByNode[e.v] = cb
            }
        }

        val dist = HashMap<Int, Double>(128)
        val parentNode = HashMap<Int, Int>(128)
        val parentEdge = HashMap<Int, Int>(128)
        val startCandidateUsed = HashMap<Int, SnapCandidate>(candA.size * 2)

        val pq = PriorityQueue<AStarState>(64)

        for (ca in candA) {
            val e = edges[ca.edgeIdx]
            val du = ca.alongEdgeM + ca.snapDistM
            val dv = (e.totalLenM - ca.alongEdgeM).coerceAtLeast(0.0) + ca.snapDistM

            if (du < (dist[e.u] ?: Double.MAX_VALUE) && du <= maxAllowedM) {
                dist[e.u] = du
                parentNode[e.u] = -1
                parentEdge[e.u] = -1
                startCandidateUsed[e.u] = ca
                pq.add(AStarState(e.u, du, du + haversineM(nodeLat[e.u], nodeLon[e.u], bLat, bLon)))
            }
            if (dv < (dist[e.v] ?: Double.MAX_VALUE) && dv <= maxAllowedM) {
                dist[e.v] = dv
                parentNode[e.v] = -1
                parentEdge[e.v] = -1
                startCandidateUsed[e.v] = ca
                pq.add(AStarState(e.v, dv, dv + haversineM(nodeLat[e.v], nodeLon[e.v], bLat, bLon)))
            }
        }

        var bestGraphCost = bestSameCost
        var bestGoalNode = -1

        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            if (cur.f >= bestGraphCost || cur.f > maxAllowedM) break
            val bestRecordedG = dist[cur.node] ?: Double.MAX_VALUE
            if (cur.g > bestRecordedG + 1e-6) continue

            val endCost = goalCostToEnd[cur.node]
            if (endCost != null) {
                val total = cur.g + endCost
                if (total <= maxAllowedM && total < bestGraphCost) {
                    bestGraphCost = total
                    bestGoalNode = cur.node
                }
            }

            for (eIdx in adj[cur.node]) {
                val edge = edges[eIdx]
                val nextNode = if (edge.u == cur.node) edge.v else edge.u
                val nextG = cur.g + edge.totalLenM
                if (nextG <= maxAllowedM && nextG < (dist[nextNode] ?: Double.MAX_VALUE)) {
                    dist[nextNode] = nextG
                    parentNode[nextNode] = cur.node
                    parentEdge[nextNode] = eIdx
                    val h = haversineM(nodeLat[nextNode], nodeLon[nextNode], bLat, bLon)
                    pq.add(AStarState(nextNode, nextG, nextG + h))
                }
            }
        }

        val out = ArrayList<Pair<Double, Double>>(32)
        appendUnique(out, aLat to aLon)

        if (bestGoalNode >= 0 && bestGraphCost < bestSameCost) {
            // Reconstruct node + edge chain from startNode -> bestGoalNode
            val edgeChain = ArrayList<Pair<Int, Boolean>>() // (edgeIdx, forward u->v)
            var cur = bestGoalNode
            while (true) {
                val pNode = parentNode[cur] ?: -1
                val pEdge = parentEdge[cur] ?: -1
                if (pNode < 0 || pEdge < 0) break
                val forward = edges[pEdge].u == pNode
                edgeChain.add(pEdge to forward)
                cur = pNode
            }
            val startNode = cur
            val ca = startCandidateUsed[startNode]
            val cb = goalCandidateByNode[bestGoalNode]
            if (ca == null || cb == null) return fallback

            // Partial slice from start snap point to startNode
            sliceCandidateToNode(ca, startNode, out)

            // Full A* edges from startNode to bestGoalNode
            for (idx in edgeChain.indices.reversed()) {
                val (eIdx, forward) = edgeChain[idx]
                appendEdgePoints(edges[eIdx], forward, out)
            }

            // Partial slice from bestGoalNode to end snap point
            sliceNodeToCandidate(bestGoalNode, cb, out)
        } else if (bestSameA != null && bestSameB != null && bestSameCost <= maxAllowedM) {
            sliceSameEdge(bestSameA, bestSameB, out)
        } else {
            return fallback
        }

        appendUnique(out, bLat to bLon)

        val totalRoutedM = polylineLenM(out)
        if (out.size < 2 || totalRoutedM > maxAllowedM) {
            return fallback
        }
        return CachedSegmentRoute(out, routedOnTrack = true)
    }

    private fun sliceSameEdge(
        a: SnapCandidate,
        b: SnapCandidate,
        out: MutableList<Pair<Double, Double>>
    ) {
        val e = edges[a.edgeIdx]
        appendUnique(out, a.snapLat to a.snapLon)
        if (a.alongEdgeM <= b.alongEdgeM) {
            for (i in (a.segIdx + 1)..b.segIdx) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        } else {
            for (i in a.segIdx downTo (b.segIdx + 1)) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        }
        appendUnique(out, b.snapLat to b.snapLon)
    }

    private fun sliceCandidateToNode(
        c: SnapCandidate,
        targetNode: Int,
        out: MutableList<Pair<Double, Double>>
    ) {
        val e = edges[c.edgeIdx]
        appendUnique(out, c.snapLat to c.snapLon)
        if (targetNode == e.u) {
            for (i in c.segIdx downTo 0) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        } else {
            for (i in (c.segIdx + 1) until e.lat.size) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        }
    }

    private fun sliceNodeToCandidate(
        fromNode: Int,
        c: SnapCandidate,
        out: MutableList<Pair<Double, Double>>
    ) {
        val e = edges[c.edgeIdx]
        if (fromNode == e.u) {
            for (i in 0..c.segIdx) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        } else {
            for (i in e.lat.lastIndex downTo (c.segIdx + 1)) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        }
        appendUnique(out, c.snapLat to c.snapLon)
    }

    private fun appendEdgePoints(
        e: RailEdge,
        forward: Boolean,
        out: MutableList<Pair<Double, Double>>
    ) {
        if (forward) {
            for (i in e.lat.indices) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        } else {
            for (i in e.lat.lastIndex downTo 0) {
                appendUnique(out, e.lat[i] to e.lon[i])
            }
        }
    }

    private fun snapCandidates(lat: Double, lon: Double): List<SnapCandidate> {
        val gx = floor(lat * GRID_SCALE).toInt()
        val gy = floor(lon * GRID_SCALE).toInt()
        val bestByEdge = HashMap<Int, SnapCandidate>(8)

        for (dx in -1..1) {
            for (dy in -1..1) {
                val bucket = spatialGrid[gridKey(gx + dx, gy + dy)] ?: continue
                for (packed in bucket) {
                    val eIdx = (packed ushr 32).toInt()
                    val segIdx = packed.toInt()
                    val e = edges[eIdx]
                    val aLat = e.lat[segIdx]
                    val aLon = e.lon[segIdx]
                    val bLat = e.lat[segIdx + 1]
                    val bLon = e.lon[segIdx + 1]

                    val (t, perpM) = projectPointOntoSegmentM(lat, lon, aLat, aLon, bLat, bLon)
                    if (perpM <= MAX_SNAP_METERS) {
                        val existing = bestByEdge[eIdx]
                        if (existing == null || perpM < existing.snapDistM) {
                            val segStartM = e.cumLenM[segIdx]
                            val segLenM = e.cumLenM[segIdx + 1] - segStartM
                            bestByEdge[eIdx] = SnapCandidate(
                                edgeIdx = eIdx,
                                segIdx = segIdx,
                                snapDistM = perpM,
                                alongEdgeM = segStartM + t * segLenM,
                                snapLat = aLat + t * (bLat - aLat),
                                snapLon = aLon + t * (bLon - aLon)
                            )
                        }
                    }
                }
            }
        }

        return bestByEdge.values
            .sortedBy { it.snapDistM }
            .take(MAX_SNAP_CANDIDATES)
    }

    private data class SnapCandidate(
        val edgeIdx: Int,
        val segIdx: Int,
        val snapDistM: Double,
        val alongEdgeM: Double,
        val snapLat: Double,
        val snapLon: Double
    )

    private data class AStarState(
        val node: Int,
        val g: Double,
        val f: Double
    ) : Comparable<AStarState> {
        override fun compareTo(other: AStarState): Int = f.compareTo(other.f)
    }

    companion object {
        private const val GRID_SCALE = 10.0 // 0.1 deg cells (~7-11 km in Central Europe)
        private const val MAX_SNAP_METERS = 2500.0
        private const val MAX_SNAP_CANDIDATES = 4
        private const val MAX_DETOUR_RATIO = 2.6
        private const val MAX_DETOUR_SLACK_M = 15_000.0
        private const val MAX_CACHE_ENTRIES = 512

        private fun gridKey(gx: Int, gy: Int): Long =
            (gx.toLong() shl 32) or (gy.toLong() and 0xFFFF_FFFFL)

        private fun pairCacheKey(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Long {
            val q1 = ((aLat * 2000.0).toLong() and 0xFFFFL) shl 48
            val q2 = ((aLon * 2000.0).toLong() and 0xFFFFL) shl 32
            val q3 = ((bLat * 2000.0).toLong() and 0xFFFFL) shl 16
            val q4 = (bLon * 2000.0).toLong() and 0xFFFFL
            return q1 or q2 or q3 or q4
        }

        private fun appendUnique(out: MutableList<Pair<Double, Double>>, pt: Pair<Double, Double>) {
            val prev = out.lastOrNull()
            if (prev == null ||
                abs(prev.first - pt.first) > 1e-5 ||
                abs(prev.second - pt.second) > 1e-5
            ) {
                out.add(pt)
            }
        }

        private fun polylineLenM(pts: List<Pair<Double, Double>>): Double {
            var total = 0.0
            for (i in 0 until pts.lastIndex) {
                total += haversineM(pts[i].first, pts[i].second, pts[i + 1].first, pts[i + 1].second)
            }
            return total
        }

        internal fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp * 0.5) * sin(dp * 0.5) +
                cos(p1) * cos(p2) * sin(dl * 0.5) * sin(dl * 0.5)
            return 2.0 * r * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        }

        internal fun projectPointOntoSegmentM(
            pLat: Double,
            pLon: Double,
            aLat: Double,
            aLon: Double,
            bLat: Double,
            bLon: Double
        ): Pair<Double, Double> {
            val midLatRad = Math.toRadians((aLat + bLat) * 0.5)
            val mPerDegLat = 111_132.0
            val mPerDegLon = 111_320.0 * cos(midLatRad)
            val bx = (bLon - aLon) * mPerDegLon
            val by = (bLat - aLat) * mPerDegLat
            val px = (pLon - aLon) * mPerDegLon
            val py = (pLat - aLat) * mPerDegLat
            val lenSq = bx * bx + by * by
            val t = if (lenSq < 1e-6) 0.0 else ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
            val dx = px - t * bx
            val dy = py - t * by
            return t to sqrt(dx * dx + dy * dy)
        }
    }
}

object RailTrackNetwork {
    private const val SK_ASSET_NAME = "sk_rail_network.json"
    private const val CZ_ASSET_NAME = "cz_rail_network.json"

    @Volatile
    private var cachedSkGraph: RailTrackGraph? = null
    @Volatile
    private var cachedCzGraph: RailTrackGraph? = null
    @Volatile
    private var cachedCsGraph: RailTrackGraph? = null

    fun getCached(): RailTrackGraph? = cachedCsGraph ?: cachedSkGraph ?: cachedCzGraph

    internal fun computeGraphBounds(edges: List<RailEdge>): RailGeoBounds? {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        var found = false
        for (e in edges) {
            if (!e.isBackground) continue
            for (i in e.lat.indices) {
                found = true
                val lat = e.lat[i]
                val lon = e.lon[i]
                if (lat < minLat) minLat = lat
                if (lat > maxLat) maxLat = lat
                if (lon < minLon) minLon = lon
                if (lon > maxLon) maxLon = lon
            }
        }
        return if (found) RailGeoBounds(minLat, maxLat, minLon, maxLon) else null
    }

    fun merge(first: RailTrackGraph, second: RailTrackGraph): RailTrackGraph {
        val snapScale = 250.0 // ~440 m bucket width for fast neighbor lookup
        val nodeGrid = HashMap<Long, ArrayList<Int>>(first.nodeLat.size)
        val mergedLat = ArrayList<Double>(first.nodeLat.size + second.nodeLat.size)
        val mergedLon = ArrayList<Double>(first.nodeLon.size + second.nodeLon.size)

        fun key(gx: Int, gy: Int): Long = (gx.toLong() shl 32) or (gy.toLong() and 0xFFFF_FFFFL)

        for (i in first.nodeLat.indices) {
            val lat = first.nodeLat[i]
            val lon = first.nodeLon[i]
            mergedLat.add(lat)
            mergedLon.add(lon)
            val gx = floor(lat * snapScale).toInt()
            val gy = floor(lon * snapScale).toInt()
            nodeGrid.getOrPut(key(gx, gy)) { ArrayList(2) }.add(i)
        }

        val firstBounds = computeGraphBounds(first.edges)
        val firstBgGrid = HashMap<Long, ArrayList<Pair<Double, Double>>>(first.edges.size * 2)
        val bgScale = 100.0
        for (e in first.edges) {
            if (!e.isBackground) continue
            for (i in e.lat.indices) {
                val gx = floor(e.lat[i] * bgScale).toInt()
                val gy = floor(e.lon[i] * bgScale).toInt()
                firstBgGrid.getOrPut(key(gx, gy)) { ArrayList(4) }.add(e.lat[i] to e.lon[i])
            }
        }

        fun nearFirstBg(lat: Double, lon: Double, maxDistM: Double = 350.0): Boolean {
            if (firstBounds == null ||
                lat < firstBounds.minLat || lat > firstBounds.maxLat ||
                lon < firstBounds.minLon || lon > firstBounds.maxLon
            ) {
                return false
            }
            val gx = floor(lat * bgScale).toInt()
            val gy = floor(lon * bgScale).toInt()
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val pts = firstBgGrid[key(gx + dx, gy + dy)] ?: continue
                    for ((pLat, pLon) in pts) {
                        if (RailTrackGraph.haversineM(lat, lon, pLat, pLon) <= maxDistM) {
                            return true
                        }
                    }
                }
            }
            return false
        }

        val remapSecond = IntArray(second.nodeLat.size)
        for (i in second.nodeLat.indices) {
            val lat = second.nodeLat[i]
            val lon = second.nodeLon[i]
            val gx = floor(lat * snapScale).toInt()
            val gy = floor(lon * snapScale).toInt()
            var bestNode = -1
            var bestDist = 180.0
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val bucket = nodeGrid[key(gx + dx, gy + dy)] ?: continue
                    for (cand in bucket) {
                        val d = RailTrackGraph.haversineM(lat, lon, mergedLat[cand], mergedLon[cand])
                        if (d <= bestDist) {
                            bestDist = d
                            bestNode = cand
                        }
                    }
                }
            }
            if (bestNode >= 0) {
                remapSecond[i] = bestNode
            } else {
                val newIdx = mergedLat.size
                mergedLat.add(lat)
                mergedLon.add(lon)
                remapSecond[i] = newIdx
                nodeGrid.getOrPut(key(gx, gy)) { ArrayList(2) }.add(newIdx)
            }
        }

        val mergedEdges = ArrayList<RailEdge>(first.edges.size + second.edges.size)
        mergedEdges.addAll(first.edges)
        for (e in second.edges) {
            val u = remapSecond[e.u]
            val v = remapSecond[e.v]
            val midIdx = e.lat.size / 2
            val duplicateBg = e.isBackground &&
                nearFirstBg(e.lat.first(), e.lon.first()) &&
                nearFirstBg(e.lat.last(), e.lon.last()) &&
                nearFirstBg(e.lat[midIdx], e.lon[midIdx])
            mergedEdges.add(
                RailEdge(
                    u = u,
                    v = v,
                    lat = e.lat,
                    lon = e.lon,
                    cumLenM = e.cumLenM,
                    totalLenM = e.totalLenM,
                    isBackground = e.isBackground && !duplicateBg
                )
            )
        }

        return RailTrackGraph(
            nodeLat = mergedLat.toDoubleArray(),
            nodeLon = mergedLon.toDoubleArray(),
            edges = mergedEdges,
            sourceAttribution = first.sourceAttribution,
            coverageBoundsOverride = first.coverageBounds + second.coverageBounds
        )
    }

    fun parse(jsonText: String): RailTrackGraph {
        val root = JSONObject(jsonText)
        val source = root.optString("source", "OpenStreetMap contributors (ODbL)")
        val nodesArr = root.getJSONArray("nodes")
        val nodeCount = nodesArr.length() / 2
        val nodeLat = DoubleArray(nodeCount)
        val nodeLon = DoubleArray(nodeCount)
        for (i in 0 until nodeCount) {
            nodeLat[i] = nodesArr.getInt(2 * i) / 10_000.0
            nodeLon[i] = nodesArr.getInt(2 * i + 1) / 10_000.0
        }

        val edgesArr = root.getJSONArray("edges")
        val edges = ArrayList<RailEdge>(edgesArr.length())
        for (eIdx in 0 until edgesArr.length()) {
            val arr = edgesArr.getJSONArray(eIdx)
            val u = arr.getInt(0)
            val v = arr.getInt(1)
            if (u !in 0 until nodeCount || v !in 0 until nodeCount) continue
            val declaredLenM = arr.optDouble(2, 0.0)
            val isBg = arr.optInt(3, 1) != 0
            val midsArr = arr.optJSONArray(4)
            val midCount = (midsArr?.length() ?: 0) / 2
            val ptCount = 2 + midCount
            val lats = DoubleArray(ptCount)
            val lons = DoubleArray(ptCount)
            lats[0] = nodeLat[u]
            lons[0] = nodeLon[u]
            for (k in 0 until midCount) {
                lats[k + 1] = midsArr!!.getInt(2 * k) / 10_000.0
                lons[k + 1] = midsArr.getInt(2 * k + 1) / 10_000.0
            }
            lats[ptCount - 1] = nodeLat[v]
            lons[ptCount - 1] = nodeLon[v]

            val cum = DoubleArray(ptCount)
            var polyLen = 0.0
            for (k in 0 until ptCount - 1) {
                polyLen += RailTrackGraph.haversineM(lats[k], lons[k], lats[k + 1], lons[k + 1])
                cum[k + 1] = polyLen
            }
            val totalLen = max(polyLen, declaredLenM)
            edges.add(
                RailEdge(
                    u = u,
                    v = v,
                    lat = lats,
                    lon = lons,
                    cumLenM = cum,
                    totalLenM = totalLen,
                    isBackground = isBg
                )
            )
        }

        return RailTrackGraph(
            nodeLat = nodeLat,
            nodeLon = nodeLon,
            edges = edges,
            sourceAttribution = source
        )
    }

    private fun loadAsset(context: Context, assetName: String): RailTrackGraph? = runCatching {
        context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { reader ->
            parse(reader.readText())
        }
    }.getOrNull()

    fun load(context: Context): RailTrackGraph? =
        load(context, includeSlovakia = true, includeCzechia = false)

    fun load(
        context: Context,
        includeSlovakia: Boolean,
        includeCzechia: Boolean
    ): RailTrackGraph? {
        if (!includeSlovakia && !includeCzechia) return null
        if (includeSlovakia && !includeCzechia) {
            cachedSkGraph?.let { return it }
            synchronized(this) {
                cachedSkGraph?.let { return it }
                return loadAsset(context, SK_ASSET_NAME)?.also { cachedSkGraph = it }
            }
        }
        if (!includeSlovakia && includeCzechia) {
            cachedCzGraph?.let { return it }
            synchronized(this) {
                cachedCzGraph?.let { return it }
                return loadAsset(context, CZ_ASSET_NAME)?.also { cachedCzGraph = it }
            }
        }
        cachedCsGraph?.let { return it }
        synchronized(this) {
            cachedCsGraph?.let { return it }
            val sk = cachedSkGraph ?: loadAsset(context, SK_ASSET_NAME)?.also { cachedSkGraph = it }
            val cz = cachedCzGraph ?: loadAsset(context, CZ_ASSET_NAME)?.also { cachedCzGraph = it }
            val combined = when {
                sk != null && cz != null -> merge(sk, cz)
                sk != null -> sk
                else -> cz
            }
            if (combined != null) {
                cachedCsGraph = combined
            }
            return combined
        }
    }
}
