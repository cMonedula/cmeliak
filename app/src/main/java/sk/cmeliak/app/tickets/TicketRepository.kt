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
    val legs: List<ParsedTicketLeg> = emptyList()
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
     * Imports either a PDF ticket OR an image (PNG/JPG/WebP) ticket.
     * Extracts exact vector Aztec BitMatrix (~600 bytes) + structured UTF-8 metadata
     * and discards the original image/PDF completely.
     */
    suspend fun importFromUri(uri: Uri): StoredTicket? = withContext(Dispatchers.IO) {
        val mime = appContext.contentResolver.getType(uri).orEmpty().lowercase()
        val isPdf = mime.contains("pdf") || uri.toString().lowercase().endsWith(".pdf")

        val bitmap: Bitmap = if (isPdf) {
            renderFirstPdfPageFromUri(uri)
        } else {
            decodeBitmapFromUri(uri)
        } ?: return@withContext null

        try {
            parseAndSaveBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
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

        val bitmap: Bitmap = if (isPdf) {
            val tempPdf = File.createTempFile("zssk_dl_", ".pdf", appContext.cacheDir)
            try {
                tempPdf.writeBytes(bytes)
                renderFirstPdfPageFromFile(tempPdf)
            } finally {
                runCatching { tempPdf.delete() }
            }
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } ?: return emptyList()

        return try {
            listOfNotNull(parseAndSaveBitmap(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun importPdfStream(inputStream: InputStream): StoredTicket? = withContext(Dispatchers.IO) {
        importBytesAutoDetect(inputStream.readBytes()).firstOrNull()
    }

    private fun parseAndSaveBitmap(sourceBitmap: Bitmap): StoredTicket? {
        val extracted = ZsskTicketParser.parseFromBitmap(sourceBitmap) ?: return null
        val d = extracted.data
        val item = StoredTicket(
            id = UUID.randomUUID().toString(),
            title = d.displayTitle,
            matrixSize = extracted.matrixSize,
            matrixBitsBase64 = extracted.matrixBitsBase64,
            addedAtMillis = System.currentTimeMillis(),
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
            legs = d.legs
        )

        val current = readIndex().toMutableList()
        if (item.documentNumber.isNotBlank()) {
            current.removeAll { it.documentNumber == item.documentNumber }
        }
        current.add(0, item)
        writeIndex(current)
        return item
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

    private fun renderFirstPdfPageFromUri(uri: Uri): Bitmap? {
        val tempPdf = File.createTempFile("zssk_uri_", ".pdf", appContext.cacheDir)
        return try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                tempPdf.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            renderFirstPdfPageFromFile(tempPdf)
        } finally {
            runCatching { tempPdf.delete() }
        }
    }

    private fun renderFirstPdfPageFromFile(file: File): Bitmap? {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val targetW = 2200f
                        val scale = (targetW / page.width.coerceAtLeast(1)).coerceIn(2f, 4.5f)
                        val w = (page.width * scale).toInt()
                        val h = (page.height * scale).toInt()
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        }.getOrNull()
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        return runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull()
    }

    private fun readIndex(): List<StoredTicket> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val mSize = o.optInt("matrixSize", 0)
                    val mBits = o.optString("matrixBitsBase64", "")
                    if (mSize <= 0 || mBits.isBlank()) continue
                    val legsArr = o.optJSONArray("legs") ?: JSONArray()
                    val legs = buildList(legsArr.length()) {
                        for (j in 0 until legsArr.length()) {
                            val lo = legsArr.getJSONObject(j)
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
                    add(
                        StoredTicket(
                            id = o.getString("id"),
                            title = o.getString("title"),
                            matrixSize = mSize,
                            matrixBitsBase64 = mBits,
                            addedAtMillis = o.getLong("addedAtMillis"),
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
                            legs = legs
                        )
                    )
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
