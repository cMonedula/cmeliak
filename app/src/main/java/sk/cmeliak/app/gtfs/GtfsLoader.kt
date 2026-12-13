package sk.cmeliak.app.gtfs

import sk.cmeliak.app.security.BoundedInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.floor

object GtfsLoader {

    private const val MAX_GTFS_ZIP_ENTRIES = 50
    private const val MAX_GTFS_UNCOMPRESSED_BYTES = 80L * 1024 * 1024

    fun loadFromZipStream(inputStream: InputStream): GtfsGraph {
        val t0 = System.nanoTime()

        val agencies = HashMap<String, String>()
        val routes = HashMap<String, RouteInfo>(2400)
        val stops = ArrayList<Stop>(950)
        val stopIdToIndex = HashMap<String, Int>(1024)
        val calendars = HashMap<String, ServiceCalendar>(512)
        val addedDates = HashMap<Int, MutableSet<String>>(1024)
        val removedDates = HashMap<Int, MutableSet<String>>(1024)

        data class RawTrip(
            val id: String,
            val routeId: String,
            val serviceId: String,
            val headsign: String,
            val shortName: String,
            val wheelchairAccessible: Boolean
        )
        val rawTrips = ArrayList<RawTrip>(2500)

        data class RawStopTime(
            val tripId: String,
            val stopId: String,
            val arrSec: Int,
            val depSec: Int,
            val seq: Int
        )
        val rawStopTimes = ArrayList<RawStopTime>(31000)

        var feedVersion = ""
        var feedStartDate = ""
        var feedEndDate = ""

        ZipInputStream(BufferedInputStream(inputStream, 32 * 1024)).use { zis ->
            var entry = zis.nextEntry
            var entryCount = 0
            var totalDecompressed = 0L
            while (entry != null) {
                if (!entry.isDirectory) {
                    entryCount++
                    if (entryCount > MAX_GTFS_ZIP_ENTRIES) {
                        throw IllegalStateException("GTFS ZIP exceeded maximum entry count")
                    }
                    val remainingBytes = (MAX_GTFS_UNCOMPRESSED_BYTES - totalDecompressed).coerceAtLeast(0L)
                    if (remainingBytes == 0L) {
                        throw IllegalStateException("GTFS ZIP exceeded maximum uncompressed size")
                    }
                    val bounded = BoundedInputStream(zis, remainingBytes, closeDelegate = false)
                    val fileName = entry.name.substringAfterLast('/')
                    val reader = BufferedReader(InputStreamReader(bounded, StandardCharsets.UTF_8), 32 * 1024)
                    val headerLine = reader.readLine()?.removePrefix("\uFEFF")
                    if (headerLine != null) {
                        val headers = parseCsvLine(headerLine)
                        val col = headers.withIndex().associate { it.value.trim() to it.index }

                        when (fileName) {
                            "agency.txt" -> {
                                val idIdx = col["agency_id"] ?: 0
                                val nameIdx = col["agency_name"] ?: 1
                                reader.forEachCsvRow { row ->
                                    if (row.size > maxOf(idIdx, nameIdx)) {
                                        agencies[row[idIdx]] = shortAgencyName(row[nameIdx])
                                    }
                                }
                            }
                            "feed_info.txt" -> {
                                val verIdx = col["feed_version"] ?: -1
                                val startIdx = col["feed_start_date"] ?: -1
                                val endIdx = col["feed_end_date"] ?: -1
                                reader.forEachCsvRow { row ->
                                    if (verIdx in row.indices) feedVersion = row[verIdx]
                                    if (startIdx in row.indices) feedStartDate = row[startIdx]
                                    if (endIdx in row.indices) feedEndDate = row[endIdx]
                                }
                            }
                            "stops.txt" -> {
                                val idIdx = col["stop_id"] ?: 0
                                val nameIdx = col["stop_name"] ?: 2
                                val latIdx = col["stop_lat"] ?: 4
                                val lonIdx = col["stop_lon"] ?: 5
                                reader.forEachCsvRow { row ->
                                    if (row.size > lonIdx) {
                                        val id = row[idIdx]
                                        val name = row[nameIdx]
                                        val lat = row[latIdx].toDoubleOrNull() ?: 0.0
                                        val lon = row[lonIdx].toDoubleOrNull() ?: 0.0
                                        val idx = stops.size
                                        stops.add(
                                            Stop(
                                                index = idx,
                                                id = id,
                                                name = name,
                                                normalizedName = normalizeSk(name),
                                                lat = lat,
                                                lon = lon
                                            )
                                        )
                                        stopIdToIndex[id] = idx
                                    }
                                }
                            }
                            "routes.txt" -> {
                                val idIdx = col["route_id"] ?: 0
                                val agIdx = col["agency_id"] ?: 1
                                val shortIdx = col["route_short_name"] ?: 2
                                val longIdx = col["route_long_name"] ?: 3
                                val descIdx = col["route_desc"] ?: -1
                                val colorIdx = col["route_color"] ?: -1
                                val textColorIdx = col["route_text_color"] ?: -1
                                reader.forEachCsvRow { row ->
                                    if (row.size > shortIdx) {
                                        val id = row[idIdx]
                                        val agId = row.getOrElse(agIdx) { "0" }
                                        routes[id] = RouteInfo(
                                            id = id,
                                            agencyId = agId,
                                            agencyName = agencies[agId] ?: "ZSSK",
                                            shortName = row.getOrElse(shortIdx) { "" },
                                            longName = row.getOrElse(longIdx) { "" },
                                            desc = if (descIdx in row.indices) row[descIdx] else "",
                                            colorHex = (if (colorIdx in row.indices) row[colorIdx] else "").ifBlank { "E05A00" },
                                            textColorHex = (if (textColorIdx in row.indices) row[textColorIdx] else "").ifBlank { "FFFFFF" }
                                        )
                                    }
                                }
                            }
                            "calendar.txt" -> {
                                val idIdx = col["service_id"] ?: 0
                                val mIdx = col["monday"] ?: 1
                                val tuIdx = col["tuesday"] ?: 2
                                val wIdx = col["wednesday"] ?: 3
                                val thIdx = col["thursday"] ?: 4
                                val fIdx = col["friday"] ?: 5
                                val saIdx = col["saturday"] ?: 6
                                val suIdx = col["sunday"] ?: 7
                                val startIdx = col["start_date"] ?: 8
                                val endIdx = col["end_date"] ?: 9
                                reader.forEachCsvRow { row ->
                                    if (row.size > endIdx) {
                                        var mask = 0
                                        if (row[mIdx] == "1") mask = mask or (1 shl 0)
                                        if (row[tuIdx] == "1") mask = mask or (1 shl 1)
                                        if (row[wIdx] == "1") mask = mask or (1 shl 2)
                                        if (row[thIdx] == "1") mask = mask or (1 shl 3)
                                        if (row[fIdx] == "1") mask = mask or (1 shl 4)
                                        if (row[saIdx] == "1") mask = mask or (1 shl 5)
                                        if (row[suIdx] == "1") mask = mask or (1 shl 6)
                                        val sid = row[idIdx]
                                        calendars[sid] = ServiceCalendar(
                                            serviceId = sid,
                                            daysMask = mask,
                                            startDateYmd = row[startIdx].toIntOrNull() ?: 0,
                                            endDateYmd = row[endIdx].toIntOrNull() ?: 99991231
                                        )
                                    }
                                }
                            }
                            "calendar_dates.txt" -> {
                                val idIdx = col["service_id"] ?: 0
                                val dateIdx = col["date"] ?: 1
                                val exIdx = col["exception_type"] ?: 2
                                reader.forEachCsvRow { row ->
                                    if (row.size > exIdx) {
                                        val sid = row[idIdx]
                                        val ymd = row[dateIdx].toIntOrNull() ?: 0
                                        when (row[exIdx]) {
                                            "1" -> addedDates.getOrPut(ymd) { HashSet() }.add(sid)
                                            "2" -> removedDates.getOrPut(ymd) { HashSet() }.add(sid)
                                        }
                                    }
                                }
                            }
                            "trips.txt" -> {
                                val idIdx = col["trip_id"] ?: 0
                                val rIdx = col["route_id"] ?: 1
                                val sIdx = col["service_id"] ?: 2
                                val hIdx = col["trip_headsign"] ?: -1
                                val snIdx = col["trip_short_name"] ?: -1
                                val wcIdx = col["wheelchair_accessible"] ?: -1
                                reader.forEachCsvRow { row ->
                                    if (row.size > sIdx) {
                                        rawTrips.add(
                                            RawTrip(
                                                id = row[idIdx],
                                                routeId = row[rIdx],
                                                serviceId = row[sIdx],
                                                headsign = if (hIdx in row.indices) row[hIdx] else "",
                                                shortName = if (snIdx in row.indices) row[snIdx] else "",
                                                wheelchairAccessible = wcIdx in row.indices && row[wcIdx].trim() == "1"
                                            )
                                        )
                                    }
                                }
                            }
                            "stop_times.txt" -> {
                                val tIdx = col["trip_id"] ?: 0
                                val arrIdx = col["arrival_time"] ?: 1
                                val depIdx = col["departure_time"] ?: 2
                                val stIdx = col["stop_id"] ?: 3
                                val seqIdx = col["stop_sequence"] ?: 4
                                reader.forEachCsvRow { row ->
                                    if (row.size > seqIdx) {
                                        rawStopTimes.add(
                                            RawStopTime(
                                                tripId = row[tIdx],
                                                stopId = row[stIdx],
                                                arrSec = parseGtfsTimeToSec(row[arrIdx]),
                                                depSec = parseGtfsTimeToSec(row[depIdx]),
                                                seq = row[seqIdx].toIntOrNull() ?: 0
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    totalDecompressed += bounded.totalRead
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        // Fix up agency names in routes if routes.txt was read before agency.txt in ZIP order
        if (agencies.isNotEmpty()) {
            for ((k, r) in routes.entries) {
                val resolved = agencies[r.agencyId]
                if (resolved != null && resolved != r.agencyName) {
                    routes[k] = r.copy(agencyName = resolved)
                }
            }
        }

        val trips = ArrayList<TripInfo>(rawTrips.size)
        val tripIdToIndex = HashMap<String, Int>(rawTrips.size * 2)
        for (rt in rawTrips) {
            val route = routes[rt.routeId] ?: RouteInfo(
                id = rt.routeId,
                agencyId = "0",
                agencyName = "ZSSK",
                shortName = rt.shortName,
                longName = "",
                desc = "",
                colorHex = "E05A00",
                textColorHex = "FFFFFF"
            )
            val idx = trips.size
            trips.add(
                TripInfo(
                    index = idx,
                    id = rt.id,
                    route = route,
                    serviceId = rt.serviceId,
                    headsign = rt.headsign,
                    shortName = rt.shortName,
                    wheelchairAccessible = rt.wheelchairAccessible
                )
            )
            tripIdToIndex[rt.id] = idx
        }

        val groupedStopTimes = Array(trips.size) { ArrayList<StopTimeEntry>() }
        for (rst in rawStopTimes) {
            val tIdx = tripIdToIndex[rst.tripId] ?: continue
            val sIdx = stopIdToIndex[rst.stopId] ?: continue
            groupedStopTimes[tIdx].add(
                StopTimeEntry(
                    stopIndex = sIdx,
                    arrivalSec = rst.arrSec,
                    departureSec = rst.depSec,
                    stopSequence = rst.seq
                )
            )
        }
        val tripStops = groupedStopTimes.map { list ->
            list.sortBy { it.stopSequence }
            list
        }

        // Precompute walking footpaths between nearby stations (<= 1400 m) using a spatial grid (O(N)).
        val footpaths = Array(stops.size) { ArrayList<Footpath>() }
        val cellScale = 20.0 // ~5.5 km grid cells
        fun cellKey(gx: Int, gy: Int): Long = (gx.toLong() shl 32) or (gy.toLong() and 0xFFFF_FFFFL)
        val stopGrid = HashMap<Long, MutableList<Stop>>(stops.size)
        for (stop in stops) {
            if (stop.lat == 0.0 && stop.lon == 0.0) continue
            val k = cellKey(floor(stop.lat * cellScale).toInt(), floor(stop.lon * cellScale).toInt())
            stopGrid.getOrPut(k) { ArrayList(4) }.add(stop)
        }
        for (a in stops) {
            if (a.lat == 0.0) continue
            val gx = floor(a.lat * cellScale).toInt()
            val gy = floor(a.lon * cellScale).toInt()
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val bucket = stopGrid[cellKey(gx + dx, gy + dy)] ?: continue
                    for (b in bucket) {
                        if (b.index <= a.index) continue
                        if (abs(a.lat - b.lat) > 0.016 || abs(a.lon - b.lon) > 0.025) continue
                        val dist = haversineMeters(a.lat, a.lon, b.lat, b.lon)
                        if (dist in 1..1400) {
                            val walkSec = maxOf(180, (dist / 1.15).toInt() + 90)
                            footpaths[a.index].add(Footpath(b.index, walkSec, dist))
                            footpaths[b.index].add(Footpath(a.index, walkSec, dist))
                        }
                    }
                }
            }
        }

        val loadMs = (System.nanoTime() - t0) / 1_000_000L
        return GtfsGraph(
            feedVersion = feedVersion,
            feedEndDate = feedEndDate,
            stops = stops,
            stopIdToIndex = stopIdToIndex,
            trips = trips,
            tripStops = tripStops,
            calendars = calendars,
            addedDates = addedDates,
            removedDates = removedDates,
            footpaths = footpaths.map { it },
            loadDurationMs = loadMs,
            feedStartDate = feedStartDate
        )
    }

    private fun shortAgencyName(full: String): String = when {
        full.contains("Železničná spoločnosť", ignoreCase = true) -> "ZSSK"
        full.contains("České dráhy", ignoreCase = true) -> "ČD"
        full.contains("RegioJet", ignoreCase = true) -> "RegioJet"
        full.contains("Leo Express", ignoreCase = true) -> "Leo Express"
        full.contains("GW Train", ignoreCase = true) -> "GW Train"
        full.contains("ARRIVA", ignoreCase = true) -> "Arriva"
        full.contains("AŽD Praha", ignoreCase = true) -> "AŽD"
        full.contains("KŽC Doprava", ignoreCase = true) -> "KŽC"
        full.contains("Die Länderbahn", ignoreCase = true) || full.contains("Trilex", ignoreCase = true) -> "Trilex"
        full.contains("Trenčianska", ignoreCase = true) -> "TREŽ"
        else -> full
    }

    private inline fun BufferedReader.forEachCsvRow(action: (List<String>) -> Unit) {
        var line = readLine()
        while (line != null) {
            if (line.isNotBlank()) {
                action(parseCsvLine(line))
            }
            line = readLine()
        }
    }

    fun parseCsvLine(line: String): List<String> {
        if (line.indexOf('"') < 0) {
            val out = ArrayList<String>(8)
            var start = 0
            while (true) {
                val comma = line.indexOf(',', start)
                if (comma < 0) {
                    out.add(line.substring(start))
                    return out
                }
                out.add(line.substring(start, comma))
                start = comma + 1
            }
        }
        val out = ArrayList<String>(12)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
