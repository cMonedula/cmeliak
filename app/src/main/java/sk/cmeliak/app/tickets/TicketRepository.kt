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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.GtfsTimetableSet
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.LocalVaultCipher
import sk.cmeliak.app.security.SecurityValidators
import java.io.File
import java.io.InputStream
import java.time.ZoneId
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
    val seatNote: String = "",
    val frozenRoute: FrozenTicketRouteSnapshot? = null,
    val barcodeType: TicketBarcodeType = TicketBarcodeType.AZTEC,
    val carrierId: String = "zssk",
    val isSeatReservation: Boolean = false
) {
    val hasBarcode: Boolean
        get() = barcodeType != TicketBarcodeType.NONE && matrixSize > 0 && matrixBitsBase64.isNotBlank()

    fun decodeMatrix(): BooleanArray {
        if (!hasBarcode) return BooleanArray(0)
        val packed = Base64.decode(matrixBitsBase64, Base64.NO_WRAP)
        return ZsskTicketParser.unpackBitMatrix(matrixSize, packed)
    }

    fun effectiveArrivalEpochMillis(zoneId: ZoneId = ZoneId.of("Europe/Bratislava")): Long {
        val scheduled = TicketSelectionHelper.resolveScheduledArrivalEpochMillis(this, zoneId)
        return when {
            scheduled != null && arrivalEpochMillis > departureEpochMillis -> minOf(scheduled, arrivalEpochMillis)
            scheduled != null -> scheduled
            else -> arrivalEpochMillis
        }
    }

    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val scheduled = TicketSelectionHelper.resolveScheduledArrivalEpochMillis(this)
        if (scheduled != null && (arrivalEpochMillis <= 0L || scheduled < arrivalEpochMillis)) {
            val graceCutoff = scheduled + SCHEDULED_ARRIVAL_ARCHIVE_GRACE_MS
            val effectiveCutoff = if (arrivalEpochMillis > 0L) minOf(graceCutoff, arrivalEpochMillis) else graceCutoff
            return effectiveCutoff < nowMillis
        }
        return arrivalEpochMillis > 0L && arrivalEpochMillis < nowMillis
    }

    companion object {
        const val SCHEDULED_ARRIVAL_ARCHIVE_GRACE_MS: Long = 45L * 60_000L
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

data class CompactRouteLeg(
    val fromName: String,
    val toName: String,
    val depTime: String,
    val trainCode: String,
    val waitMinutesAfter: Int? = null,
    val isBreakAfter: Boolean = false
)

data class CompactRoutePreview(
    val origin: String,
    val destination: String,
    val departureEpochMillis: Long = 0L,
    val arrivalEpochMillis: Long = 0L,
    val firstDepartureDisplay: String = "",
    val legs: List<CompactRouteLeg> = emptyList(),
    val viaHubs: List<String> = emptyList()
)

data class ResolvedTripGroup(
    val group: TicketTripGroup,
    val tickets: List<StoredTicket>,
    /** Actual layover minutes between ticket[i] arrival (from GTFS) and ticket[i+1] departure */
    val layoverMinutesBetweenTickets: List<Int?> = emptyList(),
    val overridePreview: CompactRoutePreview? = null
) {
    val combinedTitle: String
        get() {
            overridePreview?.let { ov ->
                if (ov.origin.isNotBlank() && ov.destination.isNotBlank()) {
                    return "${ov.origin} → ${ov.destination}"
                }
            }
            val first = tickets.firstOrNull() ?: return "Zlúčená trasa"
            val last = tickets.lastOrNull() ?: return first.title
            return if (first.origin.isNotBlank() && last.destination.isNotBlank()) {
                "${first.origin} → ${last.destination}"
            } else {
                "${first.title} + ${tickets.size - 1}"
            }
        }

    fun combinedTitle(context: Context): String {
        overridePreview?.let { ov ->
            if (ov.origin.isNotBlank() && ov.destination.isNotBlank()) {
                return "${ov.origin} → ${ov.destination}"
            }
        }
        val first = tickets.firstOrNull() ?: return context.getString(R.string.tickets_merged_default_title)
        val last = tickets.lastOrNull() ?: return first.title
        return if (first.origin.isNotBlank() && last.destination.isNotBlank()) {
            "${first.origin} → ${last.destination}"
        } else {
            "${first.title} + ${tickets.size - 1}"
        }
    }

    val viaHubsSummary: String
        get() {
            overridePreview?.let { ov ->
                return if (ov.viaHubs.isNotEmpty()) "cez ${ov.viaHubs.joinToString(", ")}" else ""
            }
            if (tickets.size < 2) return ""
            val hubs = tickets.dropLast(1).mapNotNull { it.destination.takeIf { d -> d.isNotBlank() } }.distinct()
            return if (hubs.isNotEmpty()) "cez ${hubs.joinToString(", ")}" else ""
        }

    fun viaHubsSummary(context: Context): String {
        overridePreview?.let { ov ->
            return if (ov.viaHubs.isNotEmpty()) context.getString(R.string.tickets_via_hubs, ov.viaHubs.joinToString(", ")) else ""
        }
        if (tickets.size < 2) return ""
        val hubs = tickets.dropLast(1).mapNotNull { it.destination.takeIf { d -> d.isNotBlank() } }.distinct()
        return if (hubs.isNotEmpty()) context.getString(R.string.tickets_via_hubs, hubs.joinToString(", ")) else ""
    }

    val allTrainsSummary: String
        get() {
            overridePreview?.let { ov ->
                val summary = ov.legs.mapNotNull { it.trainCode.takeIf { c -> c.isNotBlank() } }.joinToString(" • ")
                if (summary.isNotBlank()) return summary
            }
            return tickets.mapNotNull { it.trainsSummary.takeIf { s -> s.isNotBlank() } }.joinToString(" • ")
        }

    val firstDepartureDisplay: String
        get() = overridePreview?.firstDepartureDisplay?.takeIf { it.isNotBlank() }
            ?: tickets.firstOrNull()?.validFromDisplay.orEmpty()

    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val overrideArr = overridePreview?.arrivalEpochMillis?.takeIf { it > 0L }
        if (overrideArr != null) {
            return overrideArr + StoredTicket.SCHEDULED_ARRIVAL_ARCHIVE_GRACE_MS < nowMillis
        }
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

    private val pendingDir: File
        get() = File(appContext.cacheDir, "pending_imports").apply { mkdirs() }

    private val pendingIndexFile: File
        get() = File(pendingDir, "pending_index.json")

    suspend fun listTickets(): List<StoredTicket> = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val loaded = readIndex()
            var repairedAny = false
            val healed = loaded.map { ticket ->
                if (ticket.barcodeType == TicketBarcodeType.QR_CODE) {
                    val rawBits = runCatching { ticket.decodeMatrix() }.getOrNull()
                    val fixed = if (rawBits != null) {
                        runCatching { QrMatrixRepairer.repairStoredBitsIfNeeded(ticket.matrixSize, rawBits) }.getOrNull()
                    } else null
                    if (fixed != null) {
                        repairedAny = true
                        val (newSize, newBits) = fixed
                        val packed = ZsskTicketParser.packBooleanArray(newSize, newBits)
                        ticket.copy(
                            matrixSize = newSize,
                            matrixBitsBase64 = Base64.encodeToString(packed, Base64.NO_WRAP)
                        )
                    } else {
                        ticket
                    }
                } else if (ticket.barcodeType != TicketBarcodeType.AZTEC) {
                    ticket
                } else {
                    val rawBits = runCatching { ticket.decodeMatrix() }.getOrNull()
                    val fixedBits = if (rawBits != null) {
                        AztecMatrixRepairer.repairStoredBitsIfNeeded(ticket.matrixSize, rawBits)
                    } else null
                    if (fixedBits != null) {
                        repairedAny = true
                        val packed = ZsskTicketParser.packBooleanArray(ticket.matrixSize, fixedBits)
                        ticket.copy(matrixBitsBase64 = Base64.encodeToString(packed, Base64.NO_WRAP))
                    } else {
                        ticket
                    }
                }
            }
            if (repairedAny) {
                writeIndex(healed)
            }
            healed.sortedByDescending { it.addedAtMillis }
        }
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
    suspend fun importFromUri(uri: Uri): List<StoredTicket> =
        importFromUriDetailed(uri).outcomes.map { it.ticket }

    suspend fun importFromUriDetailed(
        uri: Uri,
        source: String = appContext.getString(R.string.tickets_source_file)
    ): TicketImportBatchResult = withContext(Dispatchers.IO) {
        if (!SecurityValidators.isSafeExternalImportUri(uri.scheme, uri.authority, appContext.packageName)) {
            return@withContext TicketImportBatchResult(emptyList(), null)
        }
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use {
                BoundedIo.readBytesLimited(it, MAX_TICKET_IMPORT_BYTES)
            }
        }.getOrNull() ?: return@withContext TicketImportBatchResult(emptyList(), null)
        importBytesDetailed(bytes, source = source, savePendingOnFailure = true)
    }

    /** Auto-detects PDF, PNG/JPG, or ZIP archive (multi-ticket download from ZSSK) from raw bytes. */
    suspend fun importBytesAutoDetect(bytes: ByteArray): List<StoredTicket> =
        importBytesDetailed(bytes, source = "Import", savePendingOnFailure = false).outcomes.map { it.ticket }

    suspend fun importBytesDetailed(
        bytes: ByteArray,
        source: String = "Import",
        savePendingOnFailure: Boolean = true
    ): TicketImportBatchResult = withContext(Dispatchers.IO) {
        if (bytes.size < 16 || bytes.size > MAX_TICKET_IMPORT_BYTES) {
            return@withContext TicketImportBatchResult(emptyList(), null)
        }
        val outcomes = ArrayList<TicketImportOutcome>()
        val isZip = bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        if (isZip) {
            runCatching {
                java.util.zip.ZipInputStream(bytes.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    var entryCount = 0
                    var totalExtracted = 0
                    while (entry != null && entryCount < MAX_ZIP_ENTRIES && totalExtracted < MAX_ZIP_TOTAL_BYTES) {
                        if (!entry.isDirectory) {
                            entryCount++
                            val remaining = (MAX_ZIP_TOTAL_BYTES - totalExtracted)
                                .coerceAtMost(MAX_ZIP_ENTRY_BYTES)
                            if (remaining <= 0) break
                            val inner = BoundedIo.readBytesLimited(zis, remaining)
                            totalExtracted += inner.size
                            outcomes.addAll(importSingleFileBytes(inner))
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        } else {
            outcomes.addAll(importSingleFileBytes(bytes))
        }

        if (outcomes.isEmpty() && savePendingOnFailure) {
            val kind = TicketImportFallbackHelper.detectSupportedFileKind(bytes)
            if (kind != null) {
                val (ext, mime) = kind
                val pending = savePendingImport(bytes, ext, mime, source)
                return@withContext TicketImportBatchResult(emptyList(), pending)
            }
        }
        TicketImportBatchResult(outcomes, null)
    }

    private fun importSingleFileBytes(bytes: ByteArray): List<TicketImportOutcome> {
        if (bytes.size < 16) return emptyList()
        if (HistoricTrainJsonParser.isHistoricTrainJsonBytes(bytes)) {
            val parsed = HistoricTrainJsonParser.parse(bytes)
            if (parsed.isNotEmpty()) {
                return saveBarcodeFreeTickets(parsed)
            }
            return emptyList()
        }
        val isPdf = bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()

        if (isPdf) {
            val tempPdf = File.createTempFile("zssk_dl_", ".pdf", appContext.cacheDir)
            return try {
                tempPdf.writeBytes(bytes)
                parseAllPdfPagesFromFile(tempPdf, rawPdfBytes = bytes)
            } finally {
                runCatching { tempPdf.delete() }
            }
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return emptyList()
        return try {
            val fast = parseAllAndSaveBitmap(bitmap, deepFallback = false)
            fast.ifEmpty { parseAllAndSaveBitmap(bitmap, deepFallback = true) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun saveBarcodeFreeTickets(items: List<StoredTicket>): List<TicketImportOutcome> {
        if (items.isEmpty()) return emptyList()
        return synchronized(ioLock) {
            val current = readIndex().toMutableList()
            val outcomes = ArrayList<TicketImportOutcome>(items.size)
            items.forEach { incoming ->
                val docNum = incoming.documentNumber.trim()
                val existingIdx = if (docNum.isNotBlank()) {
                    current.indexOfFirst {
                        it.documentNumber.trim() == docNum &&
                            it.barcodeType == TicketBarcodeType.NONE &&
                            !it.isSeatReservation
                    }
                } else -1

                if (existingIdx >= 0) {
                    val existing = current[existingIdx]
                    val merged = incoming.copy(
                        id = existing.id,
                        addedAtMillis = existing.addedAtMillis,
                        seatNote = incoming.seatNote.ifBlank { existing.seatNote }
                    )
                    current[existingIdx] = merged
                    val changed = existing.title != merged.title ||
                        existing.origin != merged.origin ||
                        existing.destination != merged.destination ||
                        existing.departureEpochMillis != merged.departureEpochMillis ||
                        existing.arrivalEpochMillis != merged.arrivalEpochMillis ||
                        existing.trainsSummary != merged.trainsSummary ||
                        existing.travelClass != merged.travelClass ||
                        existing.priceDisplay != merged.priceDisplay ||
                        existing.tariff != merged.tariff ||
                        existing.seatNote != merged.seatNote ||
                        existing.legs != merged.legs ||
                        existing.frozenRoute?.estimatedKm != merged.frozenRoute?.estimatedKm ||
                        existing.frozenRoute?.legs != merged.frozenRoute?.legs
                    if (changed) {
                        outcomes.add(
                            TicketImportOutcome(
                                merged,
                                TicketImportAction.UPDATED_WITH_DIFFS,
                                changedFields = listOf(appContext.getString(R.string.ticket_merge_field_route))
                            )
                        )
                    } else {
                        outcomes.add(TicketImportOutcome(merged, TicketImportAction.UNCHANGED_VERIFIED))
                    }
                } else {
                    current.add(0, incoming)
                    outcomes.add(TicketImportOutcome(incoming, TicketImportAction.ADDED))
                }
            }
            writeIndex(current)
            outcomes
        }
    }

    suspend fun importPdfStream(inputStream: InputStream): StoredTicket? = withContext(Dispatchers.IO) {
        val bytes = runCatching { BoundedIo.readBytesLimited(inputStream, MAX_TICKET_IMPORT_BYTES) }.getOrNull()
            ?: return@withContext null
        importBytesAutoDetect(bytes).firstOrNull()
    }

    private fun parseAllAndSaveBitmap(
        sourceBitmap: Bitmap,
        deepFallback: Boolean = false,
        pdfTextHint: String = ""
    ): List<TicketImportOutcome> {
        val zsskList = if (deepFallback) {
            ZsskTicketParser.parseAllFromBitmapDeep(sourceBitmap, pdfTextHint = pdfTextHint)
        } else {
            ZsskTicketParser.parseAllFromBitmap(sourceBitmap, pdfTextHint = pdfTextHint)
        }
        val extractedList = zsskList.ifEmpty {
            MultiCarrierTicketParser.parseAllFromBitmap(
                sourceBitmap = sourceBitmap,
                pdfTextHint = pdfTextHint,
                deepFallback = deepFallback
            )
        }
        if (extractedList.isEmpty()) return emptyList()

        return synchronized(ioLock) {
            val current = readIndex().toMutableList()
            val outcomes = ArrayList<TicketImportOutcome>(extractedList.size)
            val baseTime = System.currentTimeMillis()

            extractedList.forEachIndexed { idx, extracted ->
                val d = extracted.data
                val docNum = d.documentNumber.trim()
                val existingIdx = if (docNum.isNotBlank()) {
                    current.indexOfFirst {
                        it.documentNumber.trim() == docNum && it.isSeatReservation == d.isSeatReservation
                    }
                } else -1

                if (existingIdx >= 0) {
                    val outcome = TicketImportFallbackHelper.mergeWithExistingByDocNumber(
                        existing = current[existingIdx],
                        extracted = extracted,
                        strings = TicketMergeStrings.fromContext(appContext)
                    )
                    current[existingIdx] = outcome.ticket
                    outcomes.add(outcome)
                } else {
                    val item = StoredTicket(
                        id = UUID.randomUUID().toString(),
                        title = d.displayTitle,
                        matrixSize = extracted.matrixSize,
                        matrixBitsBase64 = extracted.matrixBitsBase64,
                        addedAtMillis = baseTime + idx,
                        documentNumber = docNum,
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
                        seatNote = d.seatNote,
                        barcodeType = extracted.barcodeType,
                        carrierId = d.carrierId.ifBlank { "zssk" },
                        isSeatReservation = d.isSeatReservation
                    )
                    current.add(0, item)
                    outcomes.add(TicketImportOutcome(item, TicketImportAction.ADDED))
                }
            }

            writeIndex(current)
            outcomes
        }
    }

    suspend fun updateSeatNote(ticketId: String, seatNote: String) = withContext(Dispatchers.IO) {
        val cleaned = seatNote.trim().take(60)
        val updated = readIndex().map { t ->
            if (t.id == ticketId) t.copy(seatNote = cleaned) else t
        }
        writeIndex(updated)
    }

    /**
     * Saves a manually recorded historic journey ticket, deduplicating by matching
     * document number (or same origin/destination/date/train summary for barcode-free records).
     * Returns `true` if a new record was added, `false` if an existing record was updated.
     */
    suspend fun saveHistoricJourneyRecord(ticket: StoredTicket): Boolean = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val current = readIndex().toMutableList()
            val existingIdx = current.indexOfFirst { ex ->
                (ticket.documentNumber.isNotBlank() && ex.documentNumber == ticket.documentNumber) ||
                    (ex.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION &&
                        ex.origin.equals(ticket.origin, ignoreCase = true) &&
                        ex.destination.equals(ticket.destination, ignoreCase = true) &&
                        ex.trainsSummary.equals(ticket.trainsSummary, ignoreCase = true) &&
                        ex.validFromDisplay == ticket.validFromDisplay)
            }
            if (existingIdx >= 0) {
                val existing = current[existingIdx]
                current[existingIdx] = ticket.copy(
                    id = existing.id,
                    addedAtMillis = existing.addedAtMillis,
                    seatNote = ticket.seatNote.ifBlank { existing.seatNote }
                )
                writeIndex(current)
                false
            } else {
                current.add(0, ticket)
                writeIndex(current)
                true
            }
        }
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

    fun hasUnfrozenTicketsSync(): Boolean = synchronized(ioLock) {
        readIndex().any { it.frozenRoute == null }
    }

    /**
     * Freezes or refreshes route snapshots for stored tickets against [graph].
     * Already-expired tickets with an existing snapshot are never modified.
     */
    fun freezeTicketsWithGraphSync(
        graph: GtfsGraph,
        nowMs: Long = System.currentTimeMillis(),
        forceUnfrozen: Boolean = false
    ): Int = synchronized(ioLock) {
        val current = readIndex()
        if (current.isEmpty()) return@synchronized 0
        val needsHistoricEnrichment = current.any { HistoricTrainJsonParser.needsGraphEnrichment(it) }
        val needsWork = needsHistoricEnrichment || current.any {
            TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(it, graph, nowMs, forceUnfrozen)
        }
        if (!needsWork) return@synchronized 0
        val railGraph = if (needsHistoricEnrichment) RailTrackNetwork.load(appContext) else null

        var updatedCount = 0
        val next = current.map { ticket ->
            if (ticket.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION) {
                val enriched = HistoricTrainJsonParser.enrichWithGraph(ticket, graph, railGraph)
                if (enriched != ticket) {
                    updatedCount++
                }
                enriched
            } else if (!TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, graph, nowMs, forceUnfrozen)) {
                ticket
            } else {
                val snapshot = TicketArchiveSnapshotBuilder.captureSnapshot(ticket, graph, nowMs)
                if (snapshot != null && snapshot != ticket.frozenRoute) {
                    updatedCount++
                    ticket.copy(frozenRoute = snapshot)
                } else {
                    ticket
                }
            }
        }
        if (updatedCount > 0) {
            writeIndex(next)
        }
        updatedCount
    }

    suspend fun freezeTicketsWithTimetableSet(
        timetableSet: GtfsTimetableSet,
        nowMs: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val current = readIndex()
            if (current.isEmpty()) return@withContext 0
            val railGraph = if (current.any { HistoricTrainJsonParser.needsGraphEnrichment(it) }) {
                RailTrackNetwork.load(appContext)
            } else null
            var updatedCount = 0
            val next = current.map { ticket ->
                val targetGraph = if (ticket.departureEpochMillis > 0L) {
                    timetableSet.forEpochMillis(ticket.departureEpochMillis).graph
                } else {
                    timetableSet.active.graph
                }
                if (ticket.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION) {
                    val enriched = HistoricTrainJsonParser.enrichWithGraph(ticket, targetGraph, railGraph)
                    if (enriched != ticket) {
                        updatedCount++
                    }
                    enriched
                } else if (!TicketArchiveSnapshotBuilder.shouldFreezeWithGraph(ticket, targetGraph, nowMs)) {
                    ticket
                } else {
                    val snapshot = TicketArchiveSnapshotBuilder.captureSnapshot(ticket, targetGraph, nowMs)
                    if (snapshot != null && snapshot != ticket.frozenRoute) {
                        updatedCount++
                        ticket.copy(frozenRoute = snapshot)
                    } else {
                        ticket
                    }
                }
            }
            if (updatedCount > 0) {
                writeIndex(next)
            }
            updatedCount
        }
    }

    /** Exports raw JSON arrays of stored tickets & trip groups for portable backup. */
    suspend fun exportRawBackupPair(): Pair<JSONArray, JSONArray> = withContext(Dispatchers.IO) {
        val ticketsJson = readEncryptedOrLegacyFile(indexFile)
        val ticketsArr = if (!ticketsJson.isNullOrBlank()) {
            runCatching { JSONArray(ticketsJson) }.getOrDefault(JSONArray())
        } else JSONArray()
        val groupsJson = readEncryptedOrLegacyFile(groupsFile)
        val groupsArr = if (!groupsJson.isNullOrBlank()) {
            runCatching { JSONArray(groupsJson) }.getOrDefault(JSONArray())
        } else JSONArray()
        ticketsArr to groupsArr
    }

    /** Merge-imports tickets & trip groups from a Čmeliak backup JSON (deduplicated by docNumber/id). */
    suspend fun importFromBackupPair(ticketsArr: JSONArray?, groupsArr: JSONArray?): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val currentTickets = readIndex().toMutableList()
            val existingIds = currentTickets.map { it.id }.toHashSet()
            val existingDocs = currentTickets
                .mapNotNull { t -> t.documentNumber.takeIf { d -> d.isNotBlank() }?.let { it to t.isSeatReservation } }
                .toHashSet()

            var addedTickets = 0
            if (ticketsArr != null) {
                for (i in 0 until ticketsArr.length()) {
                    val o = ticketsArr.optJSONObject(i) ?: continue
                    val parsed = parseTicketJson(o) ?: continue
                    val dupById = parsed.id in existingIds
                    val dupByDoc = parsed.documentNumber.isNotBlank() &&
                        (parsed.documentNumber to parsed.isSeatReservation) in existingDocs
                    if (!dupById && !dupByDoc) {
                        currentTickets.add(parsed)
                        existingIds.add(parsed.id)
                        if (parsed.documentNumber.isNotBlank()) {
                            existingDocs.add(parsed.documentNumber to parsed.isSeatReservation)
                        }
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

    private fun parseAllPdfPagesFromFile(
        file: File,
        rawPdfBytes: ByteArray? = null
    ): List<TicketImportOutcome> {
        val pdfText = rawPdfBytes?.let { PdfTextExtractor.extractText(it) }.orEmpty()
        val fast = renderAndParsePdf(
            file = file,
            targetW = 2600f,
            renderMode = PdfRenderer.Page.RENDER_MODE_FOR_PRINT,
            deepFallback = false,
            pdfTextHint = pdfText
        )
        if (fast.isNotEmpty()) return fast

        // Fallback 1: extract raw embedded images straight from PDF bytes (bypasses PdfRenderer scaling/blur)
        if (rawPdfBytes != null) {
            val flateBarcodes = PdfTextExtractor.extractSquareFlateBarcodeImages(rawPdfBytes)
            if (flateBarcodes.isNotEmpty()) {
                val flateOutcomes = ArrayList<TicketImportOutcome>()
                val seenKeys = HashSet<String>()
                for (img in flateBarcodes) {
                    val pad = 16
                    val padded = Bitmap.createBitmap(img.width + pad * 2, img.height + pad * 2, Bitmap.Config.ARGB_8888)
                    try {
                        Canvas(padded).drawColor(Color.WHITE)
                        padded.setPixels(img.argbPixels, 0, img.width, pad, pad, img.width, img.height)
                        val found = parseAllAndSaveBitmap(padded, deepFallback = false, pdfTextHint = pdfText)
                            .ifEmpty { parseAllAndSaveBitmap(padded, deepFallback = true, pdfTextHint = pdfText) }
                        for (outcome in found) {
                            val key = outcome.ticket.documentNumber.ifBlank { outcome.ticket.id }
                            if (seenKeys.add(key)) {
                                flateOutcomes.add(outcome)
                            }
                        }
                    } finally {
                        padded.recycle()
                    }
                }
                if (flateOutcomes.isNotEmpty()) return flateOutcomes
            }

            val embeddedJpegs = TicketImportFallbackHelper.extractEmbeddedJpegsFromPdf(rawPdfBytes)
            if (embeddedJpegs.isNotEmpty()) {
                val jpegOutcomes = ArrayList<TicketImportOutcome>()
                val seenKeys = HashSet<String>()
                for (jpegBytes in embeddedJpegs) {
                    val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: continue
                    try {
                        for (outcome in parseAllAndSaveBitmap(bmp, deepFallback = true, pdfTextHint = pdfText)) {
                            val key = outcome.ticket.documentNumber.ifBlank { outcome.ticket.id }
                            if (seenKeys.add(key)) {
                                jpegOutcomes.add(outcome)
                            }
                        }
                    } finally {
                        bmp.recycle()
                    }
                }
                if (jpegOutcomes.isNotEmpty()) return jpegOutcomes
            }
        }

        // Fallback 2: alternative PdfRenderer resolutions and deep crop/rotation passes
        val profiles = listOf(
            3400f to PdfRenderer.Page.RENDER_MODE_FOR_PRINT,
            1800f to PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        )
        for ((targetW, mode) in profiles) {
            val res = renderAndParsePdf(
                file = file,
                targetW = targetW,
                renderMode = mode,
                deepFallback = true,
                pdfTextHint = pdfText
            )
            if (res.isNotEmpty()) return res
        }
        return emptyList()
    }

    private fun renderAndParsePdf(
        file: File,
        targetW: Float,
        renderMode: Int,
        deepFallback: Boolean,
        pdfTextHint: String = ""
    ): List<TicketImportOutcome> {
        val allSaved = ArrayList<TicketImportOutcome>()
        val seenDocNumbers = HashSet<String>()
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pageCount = renderer.pageCount.coerceAtMost(20)
                    for (pageIdx in 0 until pageCount) {
                        val bmp = renderer.openPage(pageIdx).use { page ->
                            val scale = (targetW / page.width.coerceAtLeast(1)).coerceIn(2.0f, 5.0f)
                            val w = (page.width * scale).toInt()
                            val h = (page.height * scale).toInt()
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { canvasBmp ->
                                Canvas(canvasBmp).drawColor(Color.WHITE)
                                page.render(canvasBmp, null, null, renderMode)
                            }
                        }
                        try {
                            val pageTickets = parseAllAndSaveBitmap(
                                bmp,
                                deepFallback = deepFallback,
                                pdfTextHint = pdfTextHint
                            )
                            for (o in pageTickets) {
                                val key = o.ticket.documentNumber.ifBlank { o.ticket.id }
                                if (seenDocNumbers.add(key)) {
                                    allSaved.add(o)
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

    suspend fun listPendingImports(): List<PendingTicketImport> = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            pruneAndReadPendingLocked()
        }
    }

    suspend fun retryPendingImport(pendingId: String): TicketImportBatchResult = withContext(Dispatchers.IO) {
        val target = synchronized(ioLock) {
            pruneAndReadPendingLocked().firstOrNull { it.id == pendingId }
        } ?: return@withContext TicketImportBatchResult(emptyList(), null)

        val file = File(pendingDir, target.fileName)
        if (!file.isFile) {
            discardPendingImport(pendingId)
            return@withContext TicketImportBatchResult(emptyList(), null)
        }
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null) {
            discardPendingImport(pendingId)
            return@withContext TicketImportBatchResult(emptyList(), null)
        }

        val res = importBytesDetailed(bytes, source = target.source, savePendingOnFailure = false)
        synchronized(ioLock) {
            val current = pruneAndReadPendingLocked().toMutableList()
            if (res.outcomes.isNotEmpty()) {
                current.removeAll { it.id == pendingId }
                runCatching { file.delete() }
            } else {
                val now = System.currentTimeMillis()
                for (i in current.indices) {
                    if (current[i].id == pendingId) {
                        current[i] = current[i].copy(
                            retryCount = current[i].retryCount + 1,
                            lastAttemptMillis = now
                        )
                    }
                }
            }
            writePendingIndex(current)
        }
        res
    }

    suspend fun retryAllPendingImports(): List<TicketImportOutcome> = withContext(Dispatchers.IO) {
        val snapshot = synchronized(ioLock) { pruneAndReadPendingLocked() }
        if (snapshot.isEmpty()) return@withContext emptyList()
        val recovered = ArrayList<TicketImportOutcome>()
        for (item in snapshot) {
            val res = retryPendingImport(item.id)
            recovered.addAll(res.outcomes)
        }
        recovered
    }

    suspend fun discardPendingImport(pendingId: String) = withContext(Dispatchers.IO) {
        synchronized(ioLock) {
            val current = pruneAndReadPendingLocked().toMutableList()
            val removed = current.filter { it.id == pendingId }
            current.removeAll { it.id == pendingId }
            removed.forEach { runCatching { File(pendingDir, it.fileName).delete() } }
            writePendingIndex(current)
        }
    }

    fun getPendingImportFile(pendingId: String): Pair<File, PendingTicketImport>? = synchronized(ioLock) {
        val item = pruneAndReadPendingLocked().firstOrNull { it.id == pendingId } ?: return null
        val file = File(pendingDir, item.fileName)
        if (!file.isFile) null else (file to item)
    }

    private fun savePendingImport(
        bytes: ByteArray,
        extension: String,
        mimeType: String,
        source: String
    ): PendingTicketImport = synchronized(ioLock) {
        val now = System.currentTimeMillis()
        val sha = TicketImportFallbackHelper.sha256Hex(bytes)
        val current = pruneAndReadPendingLocked().toMutableList()
        val existingIdx = current.indexOfFirst { it.sha256 == sha && File(pendingDir, it.fileName).isFile }
        if (existingIdx >= 0) {
            val updated = current[existingIdx].copy(
                retryCount = current[existingIdx].retryCount + 1,
                lastAttemptMillis = now,
                source = source
            )
            current[existingIdx] = updated
            writePendingIndex(current)
            return updated
        }

        val id = UUID.randomUUID().toString()
        val shortStamp = java.time.Instant.ofEpochMilli(now)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("ddMMyy_HHmmss"))
        val fileName = "listok_${shortStamp}_${id.take(4)}.$extension"
        val targetFile = File(pendingDir, fileName)
        targetFile.writeBytes(bytes)

        val item = PendingTicketImport(
            id = id,
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = bytes.size.toLong(),
            createdAtMillis = now,
            retryCount = 1,
            lastAttemptMillis = now,
            source = source,
            sha256 = sha
        )
        current.add(0, item)
        while (current.size > PENDING_MAX_COUNT) {
            val dropped = current.removeAt(current.lastIndex)
            runCatching { File(pendingDir, dropped.fileName).delete() }
        }
        writePendingIndex(current)
        item
    }

    private fun pruneAndReadPendingLocked(): List<PendingTicketImport> {
        val cutoff = System.currentTimeMillis() - PENDING_MAX_AGE_MS
        val loaded = readPendingIndex()
        val kept = ArrayList<PendingTicketImport>(loaded.size)
        var changed = false
        for (item in loaded) {
            val f = File(pendingDir, item.fileName)
            if (item.createdAtMillis < cutoff || !f.isFile) {
                runCatching { f.delete() }
                changed = true
            } else {
                kept.add(item)
            }
        }
        if (changed) {
            writePendingIndex(kept)
        }
        return kept
    }

    private fun readPendingIndex(): List<PendingTicketImport> {
        if (!pendingIndexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(pendingIndexFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val fileName = o.optString("fileName")
                    val mimeType = o.optString("mimeType")
                    if (id.isBlank() || fileName.isBlank() || mimeType.isBlank()) continue
                    add(
                        PendingTicketImport(
                            id = id,
                            fileName = fileName,
                            mimeType = mimeType,
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            createdAtMillis = o.optLong("createdAtMillis", 0L),
                            retryCount = o.optInt("retryCount", 1),
                            lastAttemptMillis = o.optLong("lastAttemptMillis", 0L),
                            source = o.optString("source", "Import"),
                            sha256 = o.optString("sha256", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writePendingIndex(items: List<PendingTicketImport>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("createdAtMillis", item.createdAtMillis)
                    put("retryCount", item.retryCount)
                    put("lastAttemptMillis", item.lastAttemptMillis)
                    put("source", item.source)
                    put("sha256", item.sha256)
                }
            )
        }
        pendingIndexFile.writeText(arr.toString())
        notifyDataChanged()
    }

    companion object {
        private const val MAX_TICKET_IMPORT_BYTES = 15 * 1024 * 1024
        private const val MAX_ZIP_ENTRIES = 30
        private const val MAX_ZIP_ENTRY_BYTES = 15 * 1024 * 1024
        private const val MAX_ZIP_TOTAL_BYTES = 30 * 1024 * 1024
        private const val PENDING_MAX_AGE_MS = 7L * 24 * 60 * 60_000L
        private const val PENDING_MAX_COUNT = 10

        private val ioLock = Any()

        private val _dataVersion = MutableStateFlow(0L)
        val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

        internal fun notifyDataChanged() {
            _dataVersion.update { it + 1L }
        }
    }

    private fun parseTicketJson(o: JSONObject): StoredTicket? {
        val mSize = o.optInt("matrixSize", 0)
        val mBits = o.optString("matrixBitsBase64", "")
        val id = o.optString("id", "")
        val title = o.optString("title", "")
        val barcodeType = TicketBarcodeType.fromId(o.optString("barcodeType"))
        val carrierId = o.optString("carrierId", "zssk").ifBlank { "zssk" }
        val sizeValid = when (barcodeType) {
            TicketBarcodeType.NONE -> mSize == 0 && mBits.isBlank()
            TicketBarcodeType.QR_CODE ->
                mBits.isNotBlank() &&
                    SecurityValidators.isValidQrMatrixSize(mSize) &&
                    mBits.length <= SecurityValidators.MAX_QR_BASE64_LENGTH
            TicketBarcodeType.AZTEC ->
                mBits.isNotBlank() &&
                    SecurityValidators.isValidAztecMatrixSize(mSize) &&
                    mBits.length <= SecurityValidators.MAX_AZTEC_BASE64_LENGTH
        }
        if (id.isBlank() ||
            title.isBlank() ||
            !sizeValid
        ) {
            return null
        }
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
            validFromDisplay = SlovakDateFormat.normalizeDisplayDateTime(o.optString("validFromDisplay")),
            validToDisplay = SlovakDateFormat.normalizeDisplayDateTime(o.optString("validToDisplay")),
            departureEpochMillis = o.optLong("departureEpochMillis"),
            arrivalEpochMillis = o.optLong("arrivalEpochMillis"),
            trainsSummary = o.optString("trainsSummary"),
            travelClass = o.optString("travelClass"),
            priceDisplay = o.optString("priceDisplay"),
            passengerName = o.optString("passengerName"),
            customerCardId = o.optString("customerCardId"),
            tariff = o.optString("tariff"),
            legs = legs,
            seatNote = o.optString("seatNote"),
            frozenRoute = FrozenTicketRouteSnapshot.fromJson(o.optJSONObject("frozenRoute")),
            barcodeType = barcodeType,
            carrierId = carrierId,
            isSeatReservation = o.optBoolean("isSeatReservation", false)
        )
    }

    private fun readEncryptedOrLegacyFile(file: File): String? = synchronized(ioLock) {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText()
            val (plain, needsMigration) = LocalVaultCipher.decryptTextOrLegacy(raw)
            if (needsMigration && plain.isNotBlank()) {
                runCatching { file.writeText(LocalVaultCipher.encryptText(plain)) }
            }
            plain
        }.getOrNull()
    }

    private fun writeEncryptedFile(file: File, plainText: String) = synchronized(ioLock) {
        val encrypted = runCatching { LocalVaultCipher.encryptText(plainText) }
            .getOrElse { plainText }
        file.writeText(encrypted)
    }

    private fun readIndex(): List<StoredTicket> {
        val json = readEncryptedOrLegacyFile(indexFile) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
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
                    put("barcodeType", item.barcodeType.id)
                    put("carrierId", item.carrierId)
                    put("isSeatReservation", item.isSeatReservation)
                    item.frozenRoute?.let { put("frozenRoute", it.toJson()) }
                }
            )
        }
        writeEncryptedFile(indexFile, arr.toString())
        notifyDataChanged()
    }

    private fun readGroups(): List<TicketTripGroup> {
        val json = readEncryptedOrLegacyFile(groupsFile) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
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
        writeEncryptedFile(groupsFile, arr.toString())
        notifyDataChanged()
    }
}
