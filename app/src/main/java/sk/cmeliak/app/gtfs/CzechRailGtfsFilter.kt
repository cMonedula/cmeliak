package sk.cmeliak.app.gtfs

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class CzechRailFilterStats(
    val agencyCount: Int,
    val routeCount: Int,
    val tripCount: Int,
    val stopCount: Int,
    val stopTimeCount: Int,
    val feedHeader: GtfsFeedHeader
)

/**
 * Pure JVM streaming converter that extracts a rail-only GTFS archive from the raw
 * CIS JR / tangero regional dataset (removing buses, trolleybuses, ferries, and
 * non-passenger capacity offers).
 */
object CzechRailGtfsFilter {

    fun isRailRouteType(rawType: String?): Boolean {
        val clean = rawType?.trim().orEmpty()
        if (clean == "2") return true
        val num = clean.toIntOrNull() ?: return false
        return num in 100..117
    }

    fun isCatalogOfferAgency(agencyName: String): Boolean {
        return normalizeSk(agencyName).contains("nabidkova trasa")
    }

    fun filterToRailOnlyZip(
        openAgency: () -> InputStream,
        openRoutes: () -> InputStream,
        openTrips: () -> InputStream,
        openStopTimes: () -> InputStream,
        openStops: () -> InputStream,
        openCalendar: () -> InputStream,
        openCalendarDates: () -> InputStream,
        feedVersion: String,
        outputZip: OutputStream
    ): CzechRailFilterStats {
        // 1. Parse agencies and identify non-passenger path offers to exclude.
        val excludedAgencyIds = HashSet<String>()
        val keptAgencyLines = ArrayList<Pair<String, String>>() // agencyId to raw CSV line
        var agencyHeaderLine = "agency_id,agency_name,agency_url,agency_timezone,agency_lang"
        openAgency().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF")
            if (header != null) {
                agencyHeaderLine = header
                val col = headerColumns(header)
                val idIdx = col["agency_id"] ?: 0
                val nameIdx = col["agency_name"] ?: 1
                var line = reader.readLine()
                while (line != null) {
                    if (line.isNotBlank()) {
                        val row = GtfsLoader.parseCsvLine(line)
                        if (row.size > maxOf(idIdx, nameIdx)) {
                            val id = row[idIdx]
                            val name = row[nameIdx]
                            if (isCatalogOfferAgency(name)) {
                                excludedAgencyIds.add(id)
                            } else {
                                keptAgencyLines.add(id to line)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        // 2. Filter routes to rail route types only.
        val railRouteIds = HashSet<String>(1200)
        val usedAgencyIds = HashSet<String>(32)
        val keptRouteLines = ArrayList<String>(1200)
        var routesHeaderLine = "route_id,agency_id,route_short_name,route_long_name,route_type"
        openRoutes().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF")
            if (header != null) {
                routesHeaderLine = header
                val col = headerColumns(header)
                val idIdx = col["route_id"] ?: 0
                val agIdx = col["agency_id"] ?: 1
                val typeIdx = col["route_type"] ?: -1
                var line = reader.readLine()
                while (line != null) {
                    if (line.isNotBlank()) {
                        val row = GtfsLoader.parseCsvLine(line)
                        val routeType = if (typeIdx in row.indices) row[typeIdx] else null
                        if (row.size > maxOf(idIdx, agIdx) && isRailRouteType(routeType)) {
                            val agId = row[agIdx]
                            if (agId !in excludedAgencyIds) {
                                railRouteIds.add(row[idIdx])
                                usedAgencyIds.add(agId)
                                keptRouteLines.add(line)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        // 3. Filter trips belonging to kept rail routes.
        val railTripIds = HashSet<String>(30_000)
        val usedServiceIds = HashSet<String>(8_000)
        val keptTripLines = ArrayList<String>(30_000)
        var tripsHeaderLine = "trip_id,route_id,service_id"
        openTrips().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF")
            if (header != null) {
                tripsHeaderLine = header
                val col = headerColumns(header)
                val idIdx = col["trip_id"] ?: 0
                val rIdx = col["route_id"] ?: 1
                val sIdx = col["service_id"] ?: 2
                var line = reader.readLine()
                while (line != null) {
                    if (line.isNotBlank()) {
                        val row = GtfsLoader.parseCsvLine(line)
                        if (row.size > maxOf(idIdx, rIdx, sIdx)) {
                            val rId = row[rIdx]
                            if (rId in railRouteIds) {
                                railTripIds.add(row[idIdx])
                                usedServiceIds.add(row[sIdx])
                                keptTripLines.add(line)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        val usedStopIds = HashSet<String>(4_000)
        var keptAgencyCount = 0
        var keptStopCount = 0
        var keptStopTimeCount = 0
        val calStarts = ArrayList<LocalDate>(4_000)
        val calEnds = ArrayList<LocalDate>(4_000)
        val fallbackDates = ArrayList<LocalDate>()

        val zos = ZipOutputStream(outputZip)
        val writer = BufferedWriter(OutputStreamWriter(zos, StandardCharsets.UTF_8))

        fun writeEntryHeader(name: String, header: String) {
            zos.putNextEntry(ZipEntry(name))
            writer.write(header)
            writer.newLine()
        }

        fun finishEntry() {
            writer.flush()
            zos.closeEntry()
        }

        writeEntryHeader("agency.txt", agencyHeaderLine)
        for ((agId, line) in keptAgencyLines) {
            if (agId in usedAgencyIds) {
                writer.write(line)
                writer.newLine()
                keptAgencyCount++
            }
        }
        finishEntry()

        writeEntryHeader("routes.txt", routesHeaderLine)
        for (line in keptRouteLines) {
            writer.write(line)
            writer.newLine()
        }
        finishEntry()

        writeEntryHeader("trips.txt", tripsHeaderLine)
        for (line in keptTripLines) {
            writer.write(line)
            writer.newLine()
        }
        finishEntry()

        // 4. Stream stop_times line-by-line to keep peak memory small on 800k+ regional rows.
        openStopTimes().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF") ?: "trip_id,stop_id,stop_sequence,arrival_time,departure_time"
            val col = headerColumns(header)
            val tIdx = col["trip_id"] ?: 0
            val stIdx = col["stop_id"] ?: 3
            writeEntryHeader("stop_times.txt", header)
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val row = GtfsLoader.parseCsvLine(line)
                    if (row.size > maxOf(tIdx, stIdx) && row[tIdx] in railTripIds) {
                        usedStopIds.add(row[stIdx])
                        writer.write(line)
                        writer.newLine()
                        keptStopTimeCount++
                    }
                }
                line = reader.readLine()
            }
            finishEntry()
        }

        // 5. Stream stops used by kept rail stop_times.
        openStops().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF") ?: "stop_id,stop_name,stop_lat,stop_lon"
            val col = headerColumns(header)
            val idIdx = col["stop_id"] ?: 0
            writeEntryHeader("stops.txt", header)
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val row = GtfsLoader.parseCsvLine(line)
                    if (row.size > idIdx && row[idIdx] in usedStopIds) {
                        writer.write(line)
                        writer.newLine()
                        keptStopCount++
                    }
                }
                line = reader.readLine()
            }
            finishEntry()
        }

        // 6. Stream calendar and collect real validity bounds (ignoring multi-decade sentinel outliers).
        openCalendar().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF")
                ?: "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date"
            val col = headerColumns(header)
            val idIdx = col["service_id"] ?: 0
            val startIdx = col["start_date"] ?: 8
            val endIdx = col["end_date"] ?: 9
            writeEntryHeader("calendar.txt", header)
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val row = GtfsLoader.parseCsvLine(line)
                    if (row.size > idIdx && row[idIdx] in usedServiceIds) {
                        writer.write(line)
                        writer.newLine()
                        if (startIdx in row.indices) {
                            parseValidRailDate(row[startIdx])?.let { calStarts.add(it) }
                        }
                        if (endIdx in row.indices) {
                            parseValidRailDate(row[endIdx])?.let { calEnds.add(it) }
                        }
                    }
                }
                line = reader.readLine()
            }
            finishEntry()
        }

        // 7. Stream calendar_dates for kept rail services.
        openCalendarDates().use { stream ->
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
            val header = reader.readLine()?.removePrefix("\uFEFF") ?: "service_id,date,exception_type"
            val col = headerColumns(header)
            val idIdx = col["service_id"] ?: 0
            val dateIdx = col["date"] ?: 1
            val exIdx = col["exception_type"] ?: 2
            writeEntryHeader("calendar_dates.txt", header)
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val row = GtfsLoader.parseCsvLine(line)
                    if (row.size > idIdx && row[idIdx] in usedServiceIds) {
                        writer.write(line)
                        writer.newLine()
                        if (dateIdx in row.indices && (exIdx !in row.indices || row[exIdx].trim() == "1")) {
                            parseValidRailDate(row[dateIdx])?.let { fallbackDates.add(it) }
                        }
                    }
                }
                line = reader.readLine()
            }
            finishEntry()
        }

        val minStart = calStarts.minOrNull() ?: fallbackDates.minOrNull()
        val maxEnd = if (minStart != null) {
            calEnds.filter { !it.isAfter(minStart.plusYears(3)) }.maxOrNull() ?: calEnds.maxOrNull()
        } else {
            calEnds.maxOrNull() ?: fallbackDates.maxOrNull()
        }
        val startYmd = minStart?.toYmd()?.toString().orEmpty()
        val endYmd = maxEnd?.toYmd()?.toString().orEmpty()
        val cleanVersion = feedVersion.replace("\"", "").replace(",", "").trim().ifBlank { startYmd }

        writeEntryHeader(
            "feed_info.txt",
            "feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version"
        )
        writer.write(
            "\"CIS JR / tangero\",\"https://github.com/tangero/jizdni-rady-czech-republic\",ces,$startYmd,$endYmd,$cleanVersion"
        )
        writer.newLine()
        finishEntry()
        zos.finish()

        return CzechRailFilterStats(
            agencyCount = keptAgencyCount,
            routeCount = keptRouteLines.size,
            tripCount = keptTripLines.size,
            stopCount = keptStopCount,
            stopTimeCount = keptStopTimeCount,
            feedHeader = GtfsFeedHeader(
                feedVersion = cleanVersion,
                feedStartDate = startYmd,
                feedEndDate = endYmd
            )
        )
    }

    private fun headerColumns(headerLine: String): Map<String, Int> {
        return GtfsLoader.parseCsvLine(headerLine).withIndex().associate { it.value.trim() to it.index }
    }

    private fun parseValidRailDate(raw: String): LocalDate? {
        val clean = raw.trim()
        val ymd = clean.toIntOrNull() ?: return null
        if (ymd !in 20200101..20991231) return null
        return parseGtfsYmdOrNull(clean)
    }
}
