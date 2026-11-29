package sk.cmeliak.app.tickets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID

data class StoredTicket(
    val id: String,
    val title: String,
    val matrixSize: Int,
    val matrixBitsBase64: String,
    val addedAtMillis: Long,
    val documentNumber: String = "",
    val origin: String = "",
    val destination: String = "",
    val validFromDisplay: String = "",
    val validToDisplay: String = "",
    val departureEpochMillis: Long = 0L,
    val arrivalEpochMillis: Long = 0L,
    val trainsSummary: String = "",
    val travelClass: String = "",
    val priceDisplay: String = "",
    val passengerName: String = "",
    val customerCardId: String = "",
    val tariff: String = "",
    val legs: List<ParsedTicketLeg> = emptyList(),
    val seatNote: String = ""
) {
    fun decodeMatrix(): BooleanArray {
        val packed = Base64.decode(matrixBitsBase64, Base64.NO_WRAP)
        return ZsskTicketParser.unpackBitMatrix(matrixSize, packed)
    }

    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return arrivalEpochMillis > 0L && arrivalEpochMillis < nowMillis
    }
}

data class MergeSuggestion(
    val ticketIds: List<String>,
    val combinedRouteLabel: String,
    val hubName: String
)

data class TicketTripGroup(
    val id: String,
    val ticketIds: List<String>,
    val createdAtMillis: Long
)

data class ResolvedTripGroup(
    val group: TicketTripGroup,
    val tickets: List<StoredTicket>,
    /** Actual layover minutes between ticket[i] arrival (from GTFS) and ticket[i+1] departure */
    val layoverMinutesBetweenTickets: List<Int?> = emptyList()
) {
    val combinedTitle: String
        get() {
            val first = tickets.firstOrNull() ?: return "Zlúčená trasa"
            val last = tickets.lastOrNull() ?: return first.title
            return if (first.origin.isNotBlank() && last.destination.isNotBlank()) {
                "${first.origin} → ${last.destination}"
            } else {
                "${first.title} + ${tickets.size - 1}"
            }
        }

    val viaHubsSummary: String
        get() {
            if (tickets.size < 2) return ""
            val hubs = tickets.dropLast(1).mapNotNull { it.destination.takeIf { d -> d.isNotBlank() } }.distinct()
            return if (hubs.isNotEmpty()) "cez ${hubs.joinToString(", ")}" else ""
        }

    val allTrainsSummary: String
        get() = tickets.mapNotNull { it.trainsSummary.takeIf { s -> s.isNotBlank() } }.joinToString(" • ")

    val firstDepartureDisplay: String
        get() = tickets.firstOrNull()?.validFromDisplay.orEmpty()

    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val last = tickets.lastOrNull() ?: return false
        return last.isExpired(nowMillis)
    }
}

class TicketRepository(private val appContext: Context) {

    private val ticketsDir: File
        get() = File(appContext.filesDir, "tickets_vec").apply { mkdirs() }

    private val indexFile: File
        get() = File(ticketsDir, "index.json")

    private val groupsFile: File
        get() = File(ticketsDir, "trip_groups.json")

    suspend fun listTickets(): List<StoredTicket> = withContext(Dispatchers.IO) {
        readIndex().sortedByDescending { it.addedAtMillis }
    }

    suspend fun listTripGroups(): List<TicketTripGroup> = withContext(Dispatchers.IO) {
        readGroups().sortedByDescending { it.createdAtMillis }
    }

    suspend fun createTripGroup(ticketIds: List<String>): TicketTripGroup? = withContext(Dispatchers.IO) {
        val unique = ticketIds.distinct()
        if (unique.size < 2) return@withContext null
        val allTickets = readIndex().associateBy { it.id }
        val orderedIds = unique
            .filter { it in allTickets }
            .sortedBy { allTickets[it]?.departureEpochMillis ?: Long.MAX_VALUE }
        if (orderedIds.size < 2) return@withContext null

        val group = TicketTripGroup(
            id = UUID.randomUUID().toString(),
            ticketIds = orderedIds,
            createdAtMillis = System.currentTimeMillis()
        )
        // Remove these tickets from any previous groups so each ticket belongs to at most 1 trip
        val cleanedGroups = readGroups().mapNotNull { existing ->
            val remaining = existing.ticketIds.filterNot { it in orderedIds }
            if (remaining.size >= 2) existing.copy(ticketIds = remaining) else null
        }
        writeGroups(listOf(group) + cleanedGroups)
        group
    }

    suspend fun dissolveTripGroup(groupId: String) = withContext(Dispatchers.IO) {
        val updated = readGroups().filterNot { it.id == groupId }
        writeGroups(updated)
    }

    /**
     * Imports ALL tickets from a PDF (all pages), image (single or vertically stacked multi-ticket PNG/JPG),
     * or ZIP archive. Extracts exact vector Aztec BitMatrices (~600B each) and discards original files.
     */
    suspend fun importFromUri(uri: Uri): List<StoredTicket> = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext emptyList()
        importBytesAutoDetect(bytes)
    }

    /** Auto-detects PDF, PNG/JPG, or ZIP archive (multi-ticket download from ZSSK) from raw bytes. */
    suspend fun importBytesAutoDetect(bytes: ByteArray): List<StoredTicket> = withContext(Dispatchers.IO) {
        if (bytes.size < 16) return@withContext emptyList()
        val isZip = bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        if (isZip) {
            val results = ArrayList<StoredTicket>()
            runCatching {
                java.util.zip.ZipInputStream(bytes.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val inner = zis.readBytes()
                            results.addAll(importSingleFileBytes(inner))
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            return@withContext results
        }
        importSingleFileBytes(bytes)
    }

    private fun importSingleFileBytes(bytes: ByteArray): List<StoredTicket> {
        if (bytes.size < 16) return emptyList()
        val isPdf = bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()

        if (isPdf) {
            val tempPdf = File.createTempFile("zssk_dl_", ".pdf", appContext.cacheDir)
            return try {
                tempPdf.writeBytes(bytes)
                parseAllPdfPagesFromFile(tempPdf)
            } finally {
                runCatching { tempPdf.delete() }
            }
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return emptyList()
        return try {
            parseAllAndSaveBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun importPdfStream(inputStream: InputStream): StoredTicket? = withContext(Dispatchers.IO) {
        importBytesAutoDetect(inputStream.readBytes()).firstOrNull()
    }

    private fun parseAllAndSaveBitmap(sourceBitmap: Bitmap): List<StoredTicket> {
        val extractedList = ZsskTicketParser.parseAllFromBitmap(sourceBitmap)
        if (extractedList.isEmpty()) return emptyList()

        val current = readIndex().toMutableList()
        val saved = ArrayList<StoredTicket>(extractedList.size)
        val baseTime = System.currentTimeMillis()

        extractedList.forEachIndexed { idx, extracted ->
            val d = extracted.data
            val existingSeat = if (d.documentNumber.isNotBlank()) {
                current.firstOrNull { it.documentNumber == d.documentNumber }?.seatNote.orEmpty()
            } else ""
            val item = StoredTicket(
                id = UUID.randomUUID().toString(),
                title = d.displayTitle,
                matrixSize = extracted.matrixSize,
                matrixBitsBase64 = extracted.matrixBitsBase64,
                addedAtMillis = baseTime + idx,
                documentNumber = d.documentNumber,
                origin = d.origin,
                destination = d.destination,
                validFromDisplay = d.validFromDisplay,
                validToDisplay = d.validToDisplay,
                departureEpochMillis = d.departureEpochMillis,
                arrivalEpochMillis = d.arrivalEpochMillis,
                trainsSummary = d.trainsSummary,
                travelClass = d.travelClass,
                priceDisplay = d.priceDisplay,
                passengerName = d.passengerName,
                customerCardId = d.customerCardId,
                tariff = d.tariff,
                legs = d.legs,
                seatNote = existingSeat
            )
            if (item.documentNumber.isNotBlank()) {
                current.removeAll { it.documentNumber == item.documentNumber }
            }
            current.add(0, item)
            saved.add(item)
        }

        writeIndex(current)
        return saved
    }

    suspend fun updateSeatNote(ticketId: String, seatNote: String) = withContext(Dispatchers.IO) {
        val cleaned = seatNote.trim().take(60)
        val updated = readIndex().map { t ->
            if (t.id == ticketId) t.copy(seatNote = cleaned) else t
        }
        writeIndex(updated)
    }

    suspend fun deleteTicket(ticket: StoredTicket) = withContext(Dispatchers.IO) {
        val updated = readIndex().filterNot { it.id == ticket.id }
        writeIndex(updated)
        val updatedGroups = readGroups().mapNotNull { g ->
            val rem = g.ticketIds.filterNot { it == ticket.id }
            if (rem.size >= 2) g.copy(ticketIds = rem) else null
        }
        writeGroups(updatedGroups)
    }

    /** Exports raw JSON arrays of stored tickets & trip groups for portable backup. */
    suspend fun exportRawBackupPair(): Pair<JSONArray, JSONArray> = withContext(Dispatchers.IO) {
        val ticketsArr = if (indexFile.exists()) {
            runCatching { JSONArray(indexFile.readText()) }.getOrDefault(JSONArray())
        } else JSONArray()
        val groupsArr = if (groupsFile.exists()) {
            runCatching { JSONArray(groupsFile.readText()) }.getOrDefault(JSONArray())
        } else JSONArray()
        ticketsArr to groupsArr
    }

    /** Merge-imports tickets & trip groups from a Čmeliak backup JSON (deduplicated by docNumber/id). */
    suspend fun importFromBackupPair(ticketsArr: JSONArray?, groupsArr: JSONArray?): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val currentTickets = readIndex().toMutableList()
            val existingIds = currentTickets.map { it.id }.toHashSet()
            val existingDocs = currentTickets.mapNotNull { it.documentNumber.takeIf { d -> d.isNotBlank() } }.toHashSet()

            var addedTickets = 0
            if (ticketsArr != null) {
                for (i in 0 until ticketsArr.length()) {
                    val o = ticketsArr.optJSONObject(i) ?: continue
                    val parsed = parseTicketJson(o) ?: continue
                    val dupById = parsed.id in existingIds
                    val dupByDoc = parsed.documentNumber.isNotBlank() && parsed.documentNumber in existingDocs
                    if (!dupById && !dupByDoc) {
                        currentTickets.add(parsed)
                        existingIds.add(parsed.id)
                        if (parsed.documentNumber.isNotBlank()) existingDocs.add(parsed.documentNumber)
                        addedTickets++
                    }
                }
            }
            if (addedTickets > 0) {
                writeIndex(currentTickets.sortedByDescending { it.addedAtMillis })
            }

            val currentGroups = readGroups().toMutableList()
            val existingGroupIds = currentGroups.map { it.id }.toHashSet()
            var addedGroups = 0
            if (groupsArr != null) {
                for (i in 0 until groupsArr.length()) {
                    val o = groupsArr.optJSONObject(i) ?: continue
                    val gid = o.optString("id")
                    val idsArr = o.optJSONArray("ticketIds") ?: continue
                    val ids = (0 until idsArr.length()).mapNotNull { idx ->
                        idsArr.optString(idx).takeIf { it in existingIds }
                    }.distinct()
                    if (gid.isNotBlank() && gid !in existingGroupIds && ids.size >= 2) {
                        currentGroups.add(
                            TicketTripGroup(
                                id = gid,
                                ticketIds = ids,
                                createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
                            )
                        )
                        existingGroupIds.add(gid)
                        addedGroups++
                    }
                }
            }
            if (addedGroups > 0) {
                writeGroups(currentGroups)
            }
            addedTickets to addedGroups
        }

    private fun parseAllPdfPagesFromFile(file: File): List<StoredTicket> {
        val allSaved = ArrayList<StoredTicket>()
        val seenDocNumbers = HashSet<String>()
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pageCount = renderer.pageCount.coerceAtMost(20)
                    for (pageIdx in 0 until pageCount) {
                        val bmp = renderer.openPage(pageIdx).use { page ->
                            val targetW = 2200f
                            val scale = (targetW / page.width.coerceAtLeast(1)).coerceIn(2f, 4.5f)
                            val w = (page.width * scale).toInt()
                            val h = (page.height * scale).toInt()
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { canvasBmp ->
                                Canvas(canvasBmp).drawColor(Color.WHITE)
                                page.render(canvasBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                        try {
                            val pageTickets = parseAllAndSaveBitmap(bmp)
                            for (t in pageTickets) {
                                val key = t.documentNumber.ifBlank { t.id }
                                if (seenDocNumbers.add(key)) {
                                    allSaved.add(t)
                                }
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        return allSaved
    }

    private fun parseTicketJson(o: JSONObject): StoredTicket? {
        val mSize = o.optInt("matrixSize", 0)
        val mBits = o.optString("matrixBitsBase64", "")
        val id = o.optString("id", "")
        val title = o.optString("title", "")
        if (id.isBlank() || title.isBlank() || mSize <= 0 || mBits.isBlank()) return null
        val legsArr = o.optJSONArray("legs") ?: JSONArray()
        val legs = buildList(legsArr.length()) {
            for (j in 0 until legsArr.length()) {
                val lo = legsArr.optJSONObject(j) ?: continue
                add(
                    ParsedTicketLeg(
                        from = lo.optString("from"),
                        to = lo.optString("to"),
                        train = lo.optString("train"),
                        info = lo.optString("info")
                    )
                )
            }
        }
        return StoredTicket(
            id = id,
            title = title,
            matrixSize = mSize,
            matrixBitsBase64 = mBits,
            addedAtMillis = o.optLong("addedAtMillis", System.currentTimeMillis()),
            documentNumber = o.optString("documentNumber"),
            origin = o.optString("origin"),
            destination = o.optString("destination"),
            validFromDisplay = o.optString("validFromDisplay"),
            validToDisplay = o.optString("validToDisplay"),
            departureEpochMillis = o.optLong("departureEpochMillis"),
            arrivalEpochMillis = o.optLong("arrivalEpochMillis"),
            trainsSummary = o.optString("trainsSummary"),
            travelClass = o.optString("travelClass"),
            priceDisplay = o.optString("priceDisplay"),
            passengerName = o.optString("passengerName"),
            customerCardId = o.optString("customerCardId"),
            tariff = o.optString("tariff"),
            legs = legs,
            seatNote = o.optString("seatNote")
        )
    }

    private fun readIndex(): List<StoredTicket> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    parseTicketJson(o)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(items: List<StoredTicket>) {
        val arr = JSONArray()
        for (item in items) {
            val legsArr = JSONArray()
            for (leg in item.legs) {
                legsArr.put(
                    JSONObject().apply {
                        put("from", leg.from)
                        put("to", leg.to)
                        put("train", leg.train)
                        put("info", leg.info)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("matrixSize", item.matrixSize)
                    put("matrixBitsBase64", item.matrixBitsBase64)
                    put("addedAtMillis", item.addedAtMillis)
                    put("documentNumber", item.documentNumber)
                    put("origin", item.origin)
                    put("destination", item.destination)
                    put("validFromDisplay", item.validFromDisplay)
                    put("validToDisplay", item.validToDisplay)
                    put("departureEpochMillis", item.departureEpochMillis)
                    put("arrivalEpochMillis", item.arrivalEpochMillis)
                    put("trainsSummary", item.trainsSummary)
                    put("travelClass", item.travelClass)
                    put("priceDisplay", item.priceDisplay)
                    put("passengerName", item.passengerName)
                    put("customerCardId", item.customerCardId)
                    put("tariff", item.tariff)
                    put("legs", legsArr)
                    put("seatNote", item.seatNote)
                }
            )
        }
        indexFile.writeText(arr.toString())
    }

    private fun readGroups(): List<TicketTripGroup> {
        if (!groupsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(groupsFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val idsArr = o.getJSONArray("ticketIds")
                    val ids = buildList(idsArr.length()) {
                        for (j in 0 until idsArr.length()) add(idsArr.getString(j))
                    }
                    if (ids.size >= 2) {
                        add(
                            TicketTripGroup(
                                id = o.getString("id"),
                                ticketIds = ids,
                                createdAtMillis = o.optLong("createdAtMillis", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeGroups(groups: List<TicketTripGroup>) {
        val arr = JSONArray()
        for (g in groups) {
            val idsArr = JSONArray()
            g.ticketIds.forEach { idsArr.put(it) }
            arr.put(
                JSONObject().apply {
                    put("id", g.id)
                    put("ticketIds", idsArr)
                    put("createdAtMillis", g.createdAtMillis)
                }
            )
        }
        groupsFile.writeText(arr.toString())
    }
}
