package sk.cmeliak.app.gtfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AdvancedSearchFiltersTest {

    private fun buildSyntheticGtfsZip(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun addCsv(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.trimIndent().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addCsv(
                "agency.txt",
                """
                agency_id,agency_name,agency_url,agency_timezone
                0,"Železničná spoločnosť Slovensko, a.s.",https://www.slovakrail.sk,Europe/Bratislava
                """.trimIndent()
            )
            addCsv(
                "calendar.txt",
                """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                ALL,1,1,1,1,1,1,1,20260101,20261231
                """.trimIndent()
            )
            // Stop A -> Stop B -> Stop C -> Stop D, plus Stop W1 (~1300m from A) & Stop W2 (~1550m from A)
            // At lat ~48.5, 0.0117 deg lat ~= 1300m, 0.0140 deg lat ~= 1556m
            addCsv(
                "stops.txt",
                """
                stop_id,stop_code,stop_name,stop_desc,stop_lat,stop_lon
                A,,Stanica A,,48.5000,19.0000
                B,,Stanica B,,48.5500,19.1000
                C,,Stanica C,,48.6000,19.2000
                D,,Stanica D,,48.6500,19.3000
                W1,,Blizka W1,,48.5117,19.0000
                W2,,Daleka W2,,48.5140,19.0000
                """.trimIndent()
            )
            addCsv(
                "routes.txt",
                """
                route_id,agency_id,route_short_name,route_long_name,route_desc,route_type
                R_IC,0,"IC 501","Tatran","",102
                R_OS1,0,"Os 101","Osobny","",106
                R_OS2,0,"Os 102","Osobny","",106
                R_OS3,0,"Os 103","Osobny","",106
                R_REX,0,"REX 201","Express","",102
                R_W1,0,"Os 901","WalkFeed","",106
                """.trimIndent()
            )
            addCsv(
                "trips.txt",
                """
                trip_id,route_id,service_id,trip_headsign,trip_short_name,direction_id,block_id,shape_id,wheelchair_accessible
                T_FAST2_1,R_IC,ALL,B,IC 501,0,,,0
                T_FAST2_2,R_OS2,ALL,C,Os 102,0,,,1
                T_FAST2_3,R_OS3,ALL,D,Os 103,0,,,1
                T_ONE_TR_1,R_REX,ALL,C,REX 201,0,,,1
                T_DIRECT,R_IC,ALL,D,IC 501,0,,,0
                T_WALK_FEED,R_W1,ALL,D,Os 901,0,,,1
                """.trimIndent()
            )
            addCsv(
                "stop_times.txt",
                """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence
                T_FAST2_1,08:00:00,08:00:00,A,1
                T_FAST2_1,08:20:00,08:20:00,B,2
                T_FAST2_2,08:24:00,08:24:00,B,1
                T_FAST2_2,08:40:00,08:40:00,C,2
                T_FAST2_3,08:50:00,08:50:00,C,1
                T_FAST2_3,09:10:00,09:10:00,D,2
                T_ONE_TR_1,08:00:00,08:00:00,A,1
                T_ONE_TR_1,08:42:00,08:42:00,C,2
                T_DIRECT,10:00:00,10:00:00,A,1
                T_DIRECT,11:30:00,11:30:00,D,2
                T_WALK_FEED,09:30:00,09:30:00,W1,1
                T_WALK_FEED,10:05:00,10:05:00,D,2
                """.trimIndent()
            )
        }
        return baos.toByteArray()
    }

    @Test
    fun parsesWheelchairAccessibleFromBundledZsrGtfs() {
        val assetZip = File("src/main/assets/gtfs.zip")
        assertTrue(assetZip.exists())
        val graph = assetZip.inputStream().use { GtfsLoader.loadFromZipStream(it) }
        val wcCount = graph.trips.count { it.wheelchairAccessible }
        assertTrue("Expected > 900 wheelchair accessible trips in ŽSR GTFS, found $wcCount", wcCount > 900)
        assertTrue(graph.trips.any { !it.wheelchairAccessible })
    }

    @Test
    fun footpathPrecomputes1300mAndExcludes1550mAndSupportsMaxTransfers() {
        val graph = GtfsLoader.loadFromZipStream(ByteArrayInputStream(buildSyntheticGtfsZip()))
        val a = graph.stopIdToIndex["A"]!!
        val w1 = graph.stopIdToIndex["W1"]!!
        val w2 = graph.stopIdToIndex["W2"]!!
        val d = graph.stopIdToIndex["D"]!!

        assertTrue("1300m footpath A<->W1 should exist", graph.footpaths[a].any { it.toStopIndex == w1 })
        assertFalse("1556m footpath A<->W2 should NOT exist (>1400m)", graph.footpaths[a].any { it.toStopIndex == w2 })

        val router = CsaRouter(graph)
        val date = LocalDate.of(2026, 6, 15)

        // Fastest journey from 08:00 arrives at 09:10 via 1-transfer (REX+Os) rather than 2-transfer (IC+Os+Os),
        // and excluding REX forces 2 transfers (arrives 09:10 via IC+Os+Os) vs maxTransfers = 1 (falls back to W1 walk / direct)
        val res2 = router.search(
            originStopIndex = a,
            destStopIndex = d,
            date = date,
            earliestDepSec = 8 * 3600,
            maxTransfers = 2,
            allowedCategories = TrainCategory.entries.toSet() - TrainCategory.REX
        )
        assertEquals(9 * 3600 + 10 * 60, res2.journeys.first().arrSec)
        assertEquals(2, res2.journeys.first().transfersCount)

        // Limiting to max 1 transfer avoids the 2-transfer path (even though 2-transfer arrives earlier at 09:10!)
        val resNoRex1Transfer = router.search(
            originStopIndex = a,
            destStopIndex = d,
            date = date,
            earliestDepSec = 8 * 3600,
            maxTransfers = 1,
            allowedCategories = TrainCategory.entries.toSet() - TrainCategory.REX
        )
        assertTrue(resNoRex1Transfer.journeys.isNotEmpty())
        assertTrue(resNoRex1Transfer.journeys.all { it.transfersCount <= 1 })
        assertTrue(resNoRex1Transfer.journeys.first().arrSec > 9 * 3600 + 10 * 60)

        // Wheelchair only excludes IC 501 (wheelchair_accessible = 0)
        val resWc = router.search(
            originStopIndex = a,
            destStopIndex = d,
            date = date,
            earliestDepSec = 8 * 3600,
            wheelchairOnly = true
        )
        assertTrue(resWc.journeys.isNotEmpty())
        assertTrue(resWc.journeys.all { it.isWheelchairAccessible })
        assertFalse(
            resWc.journeys.any { j ->
                j.legs.filterIsInstance<JourneyLeg.TrainLeg>().any { it.trainLabel.startsWith("IC") }
            }
        )
    }

    @Test
    fun respectsMinAndMaxTransferWindowBounds() {
        val graph = GtfsLoader.loadFromZipStream(ByteArrayInputStream(buildSyntheticGtfsZip()))
        val a = graph.stopIdToIndex["A"]!!
        val d = graph.stopIdToIndex["D"]!!
        val router = CsaRouter(graph)
        val date = LocalDate.of(2026, 6, 15)

        // At 08:00, T_FAST2_1 arrives B at 08:20 and T_FAST2_2 departs B at 08:24 (4 min layover).
        // With minTransferSec = 600 (10 min), that 4-min B transfer is excluded, using REX arriving C at 08:42 -> Os 08:50 (8 min, still < 10 min) -> falls back to direct 10:00 or walk!
        val resMin10 = router.search(
            originStopIndex = a,
            destStopIndex = d,
            date = date,
            earliestDepSec = 8 * 3600,
            minTransferSec = 10 * 60
        )
        assertTrue(resMin10.journeys.isNotEmpty())
        assertTrue(resMin10.journeys.first().depSec > 8 * 3600)

        // Direct only picks 10:00 -> 11:30
        val direct = router.search(a, d, date, 8 * 3600, maxTransfers = 0)
        assertEquals(1, direct.journeys.size)
        assertEquals(10 * 3600, direct.journeys.first().depSec)
        assertEquals(0, direct.journeys.first().transfersCount)
    }

    @Test
    fun favoriteRoutesOrientAndSortByGpsLocation() {
        val kalinovo = Stop(0, "1", "Kalinovo", "kalinovo", 48.396, 19.708)
        val lucenec = Stop(1, "2", "Lučenec", "lucenec", 48.332, 19.667)
        val kosice = Stop(2, "3", "Košice", "kosice", 48.722, 21.268)
        val bratislava = Stop(3, "4", "Bratislava hl.st.", "bratislava hl.st.", 48.158, 17.106)

        val saved = listOf(bratislava to kosice, kalinovo to lucenec)
        // User is currently right next to Lučenec
        val ordered = FavoriteRouteOrdering.sortAndOrientForLocation(saved, userLat = 48.333, userLon = 19.668)

        assertEquals("Lučenec", ordered.first().first.name)
        assertEquals("Kalinovo", ordered.first().second.name)
        // Košice (~125 km) is closer to Lučenec than Bratislava (~190 km), so that route is also flipped
        assertEquals("Košice", ordered.last().first.name)
        assertEquals("Bratislava hl.st.", ordered.last().second.name)
    }
}
