package sk.cmeliak.app.gtfs

import sk.cmeliak.app.security.BoundedInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.floor

object GtfsLoader {

    private const val MAX_GTFS_ZIP_ENTRIES = 50
    private const val MAX_GTFS_UNCOMPRESSED_BYTES = 80L * 1024 * 1024
    private const val MAX_HISTORIC_EVENTS_BYTES = 4L * 1024 * 1024

    fun loadFromZipStream(inputStream: InputStream): GtfsGraph {
        val t0 = System.nanoTime()

        val agencies = HashMap<String, String>()
        val agencyUrls = HashMap<String, String>()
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
                                val urlIdx = col["agency_url"] ?: -1
                                reader.forEachCsvRow { row ->
                                    if (row.size > maxOf(idIdx, nameIdx)) {
                                        val agId = row[idIdx]
                                        agencies[agId] = shortAgencyName(row[nameIdx])
                                        if (urlIdx in row.indices && row[urlIdx].isNotBlank()) {
                                            agencyUrls[agId] = row[urlIdx].trim()
                                        }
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
                                            textColorHex = (if (textColorIdx in row.indices) row[textColorIdx] else "").ifBlank { "FFFFFF" },
                                            agencyUrl = agencyUrls[agId].orEmpty()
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
                                val maxRequiredIdx = maxOf(tIdx, arrIdx, depIdx, stIdx, seqIdx)
                                var line = reader.readLine()
                                while (line != null) {
                                    if (line.isNotBlank()) {
                                        if (line.indexOf('"') < 0) {
                                            parseStopTimeLineFast(
                                                line = line,
                                                tIdx = tIdx,
                                                arrIdx = arrIdx,
                                                depIdx = depIdx,
                                                stIdx = stIdx,
                                                seqIdx = seqIdx,
                                                maxRequiredIdx = maxRequiredIdx
                                            ) { tripId, stopId, arrSec, depSec, seq ->
                                                rawStopTimes.add(
                                                    RawStopTime(
                                                        tripId = tripId,
                                                        stopId = stopId,
                                                        arrSec = arrSec,
                                                        depSec = depSec,
                                                        seq = seq
                                                    )
                                                )
                                            }
                                        } else {
                                            val row = parseCsvLine(line)
                                            if (row.size > maxRequiredIdx) {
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
                                    line = reader.readLine()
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

        // Fix up agency names and URLs in routes if routes.txt was read before agency.txt in ZIP order
        if (agencies.isNotEmpty() || agencyUrls.isNotEmpty()) {
            for ((k, r) in routes.entries) {
                val resolvedName = agencies[r.agencyId] ?: r.agencyName
                val resolvedUrl = agencyUrls[r.agencyId].orEmpty().ifBlank { r.agencyUrl }
                if (resolvedName != r.agencyName || resolvedUrl != r.agencyUrl) {
                    routes[k] = r.copy(agencyName = resolvedName, agencyUrl = resolvedUrl)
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

    fun loadHistoricEventsFromZipStream(inputStream: InputStream): List<HistoricCatalogEvent> = runCatching {
        ZipInputStream(BufferedInputStream(inputStream, 16 * 1024)).use { zis ->
            var entry = zis.nextEntry
            var entryCount = 0
            while (entry != null && entryCount < MAX_GTFS_ZIP_ENTRIES) {
                if (!entry.isDirectory) {
                    entryCount++
                    if (entry.name.substringAfterLast('/') == "historic_events.json") {
                        val bounded = BoundedInputStream(zis, MAX_HISTORIC_EVENTS_BYTES, closeDelegate = false)
                        val text = bounded.bufferedReader(StandardCharsets.UTF_8).readText()
                        return@runCatching parseHistoricEventsJson(text)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        emptyList()
    }.getOrDefault(emptyList())

    internal fun parseHistoricEventsJson(rawJson: String): List<HistoricCatalogEvent> = runCatching {
        val root = JSONObject(rawJson)
        if (root.optString("format") != "cmeliak-historic-events") return@runCatching emptyList()
        val arr = root.optJSONArray("events") ?: return@runCatching emptyList()
        val out = ArrayList<HistoricCatalogEvent>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val title = obj.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val datesArr = obj.optJSONArray("dates")
            val dates = ArrayList<LocalDate>()
            if (datesArr != null) {
                for (dIdx in 0 until datesArr.length()) {
                    val ds = datesArr.optString(dIdx).trim()
                    runCatching { LocalDate.parse(ds) }.getOrNull()?.let { dates.add(it) }
                }
            }
            val routeArr = obj.optJSONArray("route")
            val routeStops = ArrayList<HistoricEventStop>()
            if (routeArr != null) {
                for (rIdx in 0 until routeArr.length()) {
                    val st = routeArr.optJSONObject(rIdx) ?: continue
                    val nm = st.optString("name").trim()
                    if (nm.isEmpty()) continue
                    routeStops.add(
                        HistoricEventStop(
                            name = nm,
                            stopId = st.optString("stopId").trim(),
                            lat = st.optDouble("lat", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                            lon = st.optDouble("lon", 0.0).takeIf { !it.isNaN() } ?: 0.0
                        )
                    )
                }
            }
            out.add(
                HistoricCatalogEvent(
                    id = id,
                    title = title,
                    kind = obj.optString("kind", "ride"),
                    status = obj.optString("status", "planned"),
                    carrierId = obj.optString("carrierId", "historic"),
                    country = obj.optString("country", "SK").uppercase(),
                    dates = dates.sorted(),
                    routeStops = routeStops,
                    roundTrip = obj.optBoolean("roundTrip", false),
                    rollingStock = obj.optString("rollingStock").trim(),
                    traction = obj.optString("traction", "mixed").trim(),
                    organizer = obj.optString("organizer").trim(),
                    url = obj.optString("url").trim(),
                    phone = obj.optString("phone").trim(),
                    note = obj.optString("note").trim(),
                    timedTripsCount = obj.optInt("timedTripsCount", 0),
                    fare = parseHistoricEventFare(obj.optJSONObject("fare"))
                )
            )
        }
        out
    }.getOrDefault(emptyList())

    private fun parseHistoricEventFare(obj: JSONObject?): HistoricEventFare? {
        if (obj == null) return null
        val rawCurrency = obj.optString("currency", "EUR").trim().uppercase()
        val currency = if (rawCurrency == "CZK") "CZK" else "EUR"
        val isFree = obj.optBoolean("isFree", false)
        val standardDiscountsApply = obj.optBoolean("standardDiscountsApply", false)
        val note = obj.optString("note").trim()
        val tiersArr = obj.optJSONArray("tiers")
        val tiers = ArrayList<HistoricFareTier>()
        if (tiersArr != null) {
            for (i in 0 until tiersArr.length()) {
                val t = tiersArr.optJSONObject(i) ?: continue
                val category = HistoricFareCategory.fromId(t.optString("category"))
                val label = t.optString("label").trim()
                val price = parseOptionalNonNegativeDouble(t, "price")
                val roundTripPrice = parseOptionalNonNegativeDouble(t, "roundTripPrice")
                if (price == null && roundTripPrice == null && category != HistoricFareCategory.FREE) {
                    continue
                }
                tiers.add(
                    HistoricFareTier(
                        category = category,
                        label = label,
                        price = price,
                        roundTripPrice = roundTripPrice
                    )
                )
            }
        }
        val fare = HistoricEventFare(
            currency = currency,
            isFree = isFree,
            standardDiscountsApply = standardDiscountsApply,
            note = note,
            tiers = tiers
        )
        return fare.takeIf { it.hasDisplayableInfo }
    }

    private fun parseOptionalNonNegativeDouble(obj: JSONObject, key: String): Double? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key) ?: return null
        val value = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().replace(",", ".").toDoubleOrNull()
            else -> null
        } ?: return null
        return value.takeIf { it.isFinite() && it >= 0.0 }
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
        full.contains("PKP Intercity", ignoreCase = true) -> "PKP IC"
        full.contains("ÖBB", ignoreCase = true) -> "ÖBB"
        full.contains("Agilis", ignoreCase = true) -> "agilis"
        full.contains("DB Fernverkehr", ignoreCase = true) || full.contains("DB Regio", ignoreCase = true) -> "DB"
        full.contains("European Sleeper", ignoreCase = true) -> "European Sleeper"
        full.contains("Jindřichohradecké", ignoreCase = true) || full.contains("JHMD", ignoreCase = true) -> "JHMD"
        full.contains("Slezské zemské dráhy", ignoreCase = true) -> "SZD"
        full.contains("CityRail", ignoreCase = true) -> "CityRail"
        full.contains("Rail system", ignoreCase = true) -> "Rail system"
        full.contains("Koleje Śląskie", ignoreCase = true) -> "KŚ"
        full.contains("Trenčianska", ignoreCase = true) -> "TREŽ"
        else -> full
    }

    private inline fun parseStopTimeLineFast(
        line: String,
        tIdx: Int,
        arrIdx: Int,
        depIdx: Int,
        stIdx: Int,
        seqIdx: Int,
        maxRequiredIdx: Int,
        onParsed: (tripId: String, stopId: String, arrSec: Int, depSec: Int, seq: Int) -> Unit
    ) {
        var col = 0
        var start = 0
        val len = line.length
        var tripId = ""
        var stopId = ""
        var arrSec = 0
        var depSec = 0
        var seq = 0

        while (true) {
            val comma = line.indexOf(',', start)
            val end = if (comma < 0) len else comma
            when (col) {
                tIdx -> tripId = line.substring(start, end)
                arrIdx -> arrSec = parseGtfsTimeRangeToSec(line, start, end)
                depIdx -> depSec = parseGtfsTimeRangeToSec(line, start, end)
                stIdx -> stopId = line.substring(start, end)
                seqIdx -> seq = parseIntRangeOrZero(line, start, end)
            }
            if (comma < 0) break
            col++
            if (col > maxRequiredIdx) {
                onParsed(tripId, stopId, arrSec, depSec, seq)
                return
            }
            start = comma + 1
        }
        if (col >= maxRequiredIdx) {
            onParsed(tripId, stopId, arrSec, depSec, seq)
        }
    }

    private fun parseIntRangeOrZero(s: String, rawStart: Int, rawEnd: Int): Int {
        var i = rawStart
        var end = rawEnd
        while (i < end && s[i] <= ' ') i++
        while (end > i && s[end - 1] <= ' ') end--
        if (i >= end) return 0
        var neg = false
        if (s[i] == '-') {
            neg = true
            i++
        } else if (s[i] == '+') {
            i++
        }
        if (i >= end) return 0
        var acc = 0
        while (i < end) {
            val d = s[i] - '0'
            if (d !in 0..9) return 0
            acc = acc * 10 + d
            i++
        }
        return if (neg) -acc else acc
    }

    private fun parseGtfsTimeRangeToSec(s: String, rawStart: Int, rawEnd: Int): Int {
        var start = rawStart
        var end = rawEnd
        while (start < end && s[start] <= ' ') start++
        while (end > start && s[end - 1] <= ' ') end--
        if (end - start < 5) return 0
        val p1 = s.indexOf(':', start)
        if (p1 < 0 || p1 >= end) return 0
        val p2Raw = s.indexOf(':', p1 + 1)
        val p2 = if (p2Raw in (p1 + 1) until end) p2Raw else -1
        val hh = parseIntRangeOrZero(s, start, p1)
        val mm = if (p2 > p1) parseIntRangeOrZero(s, p1 + 1, p2) else parseIntRangeOrZero(s, p1 + 1, end)
        val ss = if (p2 > 0 && p2 + 1 < end) parseIntRangeOrZero(s, p2 + 1, end) else 0
        return hh * 3600 + mm * 60 + ss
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
