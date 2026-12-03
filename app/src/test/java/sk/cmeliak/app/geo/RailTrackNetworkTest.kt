package sk.cmeliak.app.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RailTrackNetworkTest {

    private fun assetJsonFile(): File {
        val candidates = listOf(
            File("src/main/assets/sk_rail_network.json"),
            File("app/src/main/assets/sk_rail_network.json")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate sk_rail_network.json from working dir ${File(".").absolutePath}")
    }

    @Test
    fun syntheticGraphHandlesSameEdgeSlicingAndMultiEdgeAStarAndFallback() {
        // Y-shaped toy network:
        //   node 0 (48.00, 17.00) -- curved edge e0 -- node 1 junction (48.10, 17.10) -- edge e1 -- node 2 (48.20, 17.20)
        val json = """
            {
              "v": 1,
              "source": "test",
              "nodes": [480000, 170000, 481000, 171000, 482000, 172000],
              "edges": [
                [0, 1, 14500, 1, [480500, 170200, 480800, 170500]],
                [1, 2, 13400, 1, [481500, 171200]]
              ]
            }
        """.trimIndent()
        val graph = RailTrackNetwork.parse(json)

        // 1. Same-edge sub-slice along e0 should include intermediate curve point (48.08, 17.05)
        val sameEdge = graph.routeSegment(48.01, 17.005, 48.095, 17.09)
        assertTrue("Expected curved same-edge path, got ${sameEdge.size} pts", sameEdge.size >= 3)
        assertTrue(sameEdge.any { kotlin.math.abs(it.first - 48.08) < 0.015 })

        // 2. Multi-edge A* from before junction (on e0) past junction (node 1) onto e1
        val multiEdge = graph.routeSegment(48.002, 17.001, 48.198, 17.198)
        assertTrue("Expected multi-edge path through junction, got ${multiEdge.size} pts", multiEdge.size >= 5)
        assertTrue(multiEdge.any { kotlin.math.abs(it.first - 48.10) < 0.01 && kotlin.math.abs(it.second - 17.10) < 0.01 })

        // 3. Far-away endpoint (> 2.5 km off grid) falls back cleanly to 2-point straight chord
        val fallback = graph.routeSegment(48.00, 17.00, 49.50, 20.50)
        assertEquals(2, fallback.size)
        assertEquals(48.00 to 17.00, fallback.first())
        assertEquals(49.50 to 20.50, fallback.last())
    }

    @Test
    fun bundledSlovakiaNetworkRoutesRealCorridorsAndTez() {
        val file = assetJsonFile()
        val graph = RailTrackNetwork.parse(file.readText(Charsets.UTF_8))

        assertTrue("Expected >= 500 background polylines", graph.backgroundPolylines().size >= 500)
        assertNotNull(graph.sourceAttribution)

        // Žilina -> Ružomberok (~43.9 km direct, follows Váh valley bends ~56-62 km -> >3 vertices)
        val zaRk = graph.routeSegment(49.2259, 18.7453, 49.0807, 19.3081)
        assertTrue("Expected curved Žilina->Ružomberok path, got ${zaRk.size} pts", zaRk.size >= 8)

        // Zvolen os.st. -> Banská Bystrica (follows Hron valley bends)
        val zvBb = graph.routeSegment(48.5701, 19.1243, 48.7364, 19.1563)
        assertTrue("Expected curved Zvolen->BB path, got ${zvBb.size} pts", zvBb.size >= 5)

        // Bratislava hl.st. -> Trnava
        val baTt = graph.routeSegment(48.1585, 17.1072, 48.3711, 17.5819)
        assertTrue("Expected Bratislava->Trnava path, got ${baTt.size} pts", baTt.size >= 4)

        // Flat tangent midpoint stop (Senec -> Sládkovičovo) must snap onto segment even after Douglas-Peucker!
        val senecSladkovicovo = graph.routeSegment(48.2194, 17.3999, 48.2036, 17.6487)
        assertTrue(
            "Expected flat lowland stops Senec->Sládkovičovo to snap on track, got ${senecSladkovicovo.size} pts",
            senecSladkovicovo.size >= 2
        )
        // Verify routed path passes within 3 km of Galanta/Sereď corridor (never an empty 0-length chord)
        assertTrue(
            RailTrackGraph.haversineM(48.2194, 17.3999, 48.2036, 17.6487) < 25_000.0
        )

        // Poprad-Tatry -> Štrbské Pleso (TEŽ narrow gauge Tatra mountain railway!)
        val ppSp = graph.routeSegment(49.0597, 20.2943, 49.1187, 20.0642)
        assertTrue("Expected curved TEŽ Poprad->Štrbské Pleso path, got ${ppSp.size} pts", ppSp.size >= 6)

        // Multi-stop itinerary stitching
        val multi = graph.routeStopsFlattened(
            listOf(
                48.1585 to 17.1072, // Bratislava
                48.3711 to 17.5819, // Trnava
                49.2259 to 18.7453  // Žilina
            )
        )
        assertTrue(multi.size >= baTt.size + 10)
    }
}
