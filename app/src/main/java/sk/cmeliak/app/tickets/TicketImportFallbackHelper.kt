package sk.cmeliak.app.tickets

import java.security.MessageDigest

enum class TicketImportAction {
    ADDED,
    AZTEC_REGENERATED,
    UPDATED_WITH_DIFFS,
    UNCHANGED_VERIFIED
}

data class TicketImportOutcome(
    val ticket: StoredTicket,
    val action: TicketImportAction,
    val changedFields: List<String> = emptyList()
)

data class PendingTicketImport(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val createdAtMillis: Long,
    val retryCount: Int,
    val lastAttemptMillis: Long,
    val source: String,
    val sha256: String = ""
)

data class TicketImportBatchResult(
    val outcomes: List<TicketImportOutcome>,
    val savedPendingFile: PendingTicketImport? = null
)

object TicketImportFallbackHelper {

    /**
     * Merges a newly extracted Aztec ticket into an existing [StoredTicket] matched by its
     * document number (TČ). Preserves identity (`id`, `addedAtMillis`, `seatNote`) and any
     * non-blank stored metadata when the incoming field is blank, while always regenerating the
     * Aztec bit matrix and recording changed fields.
     */
    fun mergeWithExistingByDocNumber(
        existing: StoredTicket,
        extracted: ExtractedAztecTicket
    ): TicketImportOutcome {
        val incoming = extracted.data
        val changedFields = ArrayList<String>()

        val aztecChanged = existing.matrixSize != extracted.matrixSize ||
            existing.matrixBitsBase64 != extracted.matrixBitsBase64 ||
            existing.barcodeType != extracted.barcodeType
        val codeLabel = if (extracted.barcodeType == TicketBarcodeType.QR_CODE) "QR kód" else "Aztec kód"
        if (aztecChanged) {
            changedFields.add(codeLabel)
        }

        fun pickString(oldVal: String, newVal: String, label: String?): String {
            val trimmedNew = newVal.trim()
            if (trimmedNew.isBlank()) return oldVal
            if (trimmedNew != oldVal) {
                if (label != null && label !in changedFields) {
                    changedFields.add(label)
                }
            }
            return trimmedNew
        }

        fun pickEpoch(oldVal: Long, newVal: Long, label: String): Long {
            if (newVal <= 0L) return oldVal
            if (newVal != oldVal && label !in changedFields) {
                changedFields.add(label)
            }
            return newVal
        }

        val mergedOrigin = pickString(existing.origin, incoming.origin, "trasa")
        val mergedDestination = pickString(existing.destination, incoming.destination, "trasa")
        val mergedTitle = if (incoming.origin.isNotBlank() || incoming.destination.isNotBlank()) {
            val candidate = incoming.displayTitle
            if (candidate.isNotBlank()) candidate else existing.title
        } else {
            existing.title
        }

        val mergedValidFrom = pickString(existing.validFromDisplay, incoming.validFromDisplay, "platnosť")
        val mergedValidTo = pickString(existing.validToDisplay, incoming.validToDisplay, "platnosť")
        val mergedDepEpoch = pickEpoch(existing.departureEpochMillis, incoming.departureEpochMillis, "platnosť")
        val mergedArrEpoch = pickEpoch(existing.arrivalEpochMillis, incoming.arrivalEpochMillis, "platnosť")
        val mergedTrains = pickString(existing.trainsSummary, incoming.trainsSummary, "vlaky")
        val mergedClass = pickString(existing.travelClass, incoming.travelClass, "trieda")
        val mergedPrice = pickString(existing.priceDisplay, incoming.priceDisplay, "cena")
        val mergedPassenger = pickString(existing.passengerName, incoming.passengerName, "cestujúci")
        val mergedCard = pickString(existing.customerCardId, incoming.customerCardId, "preukaz")
        val mergedTariff = pickString(existing.tariff, incoming.tariff, "tarifa")
        val mergedLegs = if (incoming.legs.isNotEmpty()) {
            if (incoming.legs != existing.legs && "úseky" !in changedFields) {
                changedFields.add("úseky")
            }
            incoming.legs
        } else {
            existing.legs
        }

        val routeChanged = "trasa" in changedFields || "úseky" in changedFields
        val mergedTicket = existing.copy(
            title = mergedTitle,
            matrixSize = extracted.matrixSize,
            matrixBitsBase64 = extracted.matrixBitsBase64,
            barcodeType = extracted.barcodeType,
            carrierId = incoming.carrierId.ifBlank { existing.carrierId },
            seatNote = existing.seatNote.ifBlank { incoming.seatNote },
            documentNumber = existing.documentNumber.trim().ifBlank { incoming.documentNumber.trim() },
            origin = mergedOrigin,
            destination = mergedDestination,
            validFromDisplay = mergedValidFrom,
            validToDisplay = mergedValidTo,
            departureEpochMillis = mergedDepEpoch,
            arrivalEpochMillis = mergedArrEpoch,
            trainsSummary = mergedTrains,
            travelClass = mergedClass,
            priceDisplay = mergedPrice,
            passengerName = mergedPassenger,
            customerCardId = mergedCard,
            tariff = mergedTariff,
            legs = mergedLegs,
            isSeatReservation = existing.isSeatReservation || incoming.isSeatReservation,
            frozenRoute = if (routeChanged) null else existing.frozenRoute
        )

        val action = when {
            changedFields.isEmpty() -> TicketImportAction.UNCHANGED_VERIFIED
            changedFields.size == 1 && changedFields[0] == codeLabel -> TicketImportAction.AZTEC_REGENERATED
            else -> TicketImportAction.UPDATED_WITH_DIFFS
        }

        return TicketImportOutcome(
            ticket = mergedTicket,
            action = action,
            changedFields = changedFields
        )
    }

    /**
     * Identifies whether [bytes] represent a supported ticket file format (PDF, ZIP, PNG, JPEG, WEBP)
     * and returns `(extension, mimeType)` or `null` for HTML/text error responses or tiny blobs.
     */
    fun detectSupportedFileKind(bytes: ByteArray): Pair<String, String>? {
        if (bytes.size < 64) return null
        fun b(idx: Int): Int = bytes[idx].toInt() and 0xFF

        // %PDF
        if (b(0) == 0x25 && b(1) == 0x50 && b(2) == 0x44 && b(3) == 0x46) {
            return "pdf" to "application/pdf"
        }
        // PK (ZIP archive)
        if (b(0) == 0x50 && b(1) == 0x4B) {
            return "zip" to "application/zip"
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 &&
            b(4) == 0x0D && b(5) == 0x0A && b(6) == 0x1A && b(7) == 0x0A
        ) {
            return "png" to "image/png"
        }
        // JPEG: FF D8 FF
        if (b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF) {
            return "jpg" to "image/jpeg"
        }
        // WEBP: RIFF....WEBP
        if (b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
            b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50
        ) {
            return "webp" to "image/webp"
        }
        return null
    }

    /**
     * Extracts raw embedded JPEG streams directly from PDF bytes so ZSSK's crisp Aztec JPEG
     * can be decoded even if Android's PdfRenderer fails or introduces scaling blur.
     */
    fun extractEmbeddedJpegsFromPdf(pdfBytes: ByteArray, maxImages: Int = 20): List<ByteArray> {
        if (pdfBytes.size < 1024 || maxImages <= 0) return emptyList()
        val images = ArrayList<ByteArray>()
        var i = 0
        val limit = pdfBytes.size - 4
        while (i <= limit && images.size < maxImages) {
            if ((pdfBytes[i].toInt() and 0xFF) == 0xFF &&
                (pdfBytes[i + 1].toInt() and 0xFF) == 0xD8 &&
                (pdfBytes[i + 2].toInt() and 0xFF) == 0xFF
            ) {
                val endIdx = findJpegEnd(pdfBytes, i)
                if (endIdx > i) {
                    val len = endIdx - i
                    if (len in 1_024..4_000_000) {
                        images.add(pdfBytes.copyOfRange(i, endIdx))
                    }
                    i = endIdx
                    continue
                }
            }
            i++
        }
        return images
    }

    private fun findJpegEnd(data: ByteArray, soiIndex: Int): Int {
        var pos = soiIndex + 2
        val n = data.size
        var inEntropy = false
        while (pos + 1 < n) {
            if (!inEntropy) {
                if ((data[pos].toInt() and 0xFF) != 0xFF) {
                    return -1
                }
                while (pos < n && (data[pos].toInt() and 0xFF) == 0xFF) {
                    pos++
                }
                if (pos >= n) return -1
                val marker = data[pos].toInt() and 0xFF
                pos++
                when {
                    marker == 0xD9 -> return pos
                    marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8 -> Unit
                    marker == 0xDA -> {
                        if (pos + 1 >= n) return -1
                        val segLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                        if (segLen < 2 || pos + segLen > n) return -1
                        pos += segLen
                        inEntropy = true
                    }
                    else -> {
                        if (pos + 1 >= n) return -1
                        val segLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                        if (segLen < 2 || pos + segLen > n) return -1
                        pos += segLen
                    }
                }
            } else {
                val cur = data[pos].toInt() and 0xFF
                if (cur != 0xFF) {
                    pos++
                } else {
                    if (pos + 1 >= n) return -1
                    val next = data[pos + 1].toInt() and 0xFF
                    when {
                        next == 0x00 -> pos += 2
                        next == 0xFF -> pos++
                        next in 0xD0..0xD7 -> pos += 2
                        next == 0xD9 -> return pos + 2
                        else -> {
                            pos += 2
                            if (next != 0x01 && next != 0xD8) {
                                if (pos + 1 >= n) return -1
                                val segLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                                if (segLen < 2 || pos + segLen > n) return -1
                                pos += segLen
                                inEntropy = next == 0xDA
                            }
                        }
                    }
                }
            }
        }
        return -1
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }
}
