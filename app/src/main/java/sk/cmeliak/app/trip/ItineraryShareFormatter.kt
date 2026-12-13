package sk.cmeliak.app.trip

import android.content.Context
import androidx.annotation.StringRes
import sk.cmeliak.app.R
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryLegModel
import sk.cmeliak.app.ui.ItineraryModel

enum class ItineraryShareFormat(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
    val label: String,
    val description: String
) {
    COMPACT(
        R.string.share_fmt_compact_label,
        R.string.share_fmt_compact_desc,
        "Stručný",
        "Krátka správa do SMS alebo chatu"
    ),
    DETAILED(
        R.string.share_fmt_detailed_label,
        R.string.share_fmt_detailed_desc,
        "Detailný rozpis",
        "Vlaky, časy, prestupy a vzdialenosť"
    ),
    MARKDOWN(
        R.string.share_fmt_markdown_label,
        R.string.share_fmt_markdown_desc,
        "Markdown",
        "Formát do poznámok a na Discord"
    )
}

data class ItineraryShareStrings(
    val delaySuffix: (Int) -> String,
    val trainsPrefix: String,
    val transferWait: (String, Int) -> String,
    val transferPlain: (String) -> String,
    val currentDelay: (Int) -> String,
    val summaryLabel: String,
    val durationHm: (Int, Int) -> String,
    val durationM: (Int) -> String,
    val breakWait: (String, String) -> String = { st, dur -> "Prestávka v stanici $st: $dur" },
    val breakPlain: (String) -> String = { st -> "Prestávka v stanici $st" }
) {
    companion object {
        val SK = ItineraryShareStrings(
            delaySuffix = { d -> "+$d min meškanie" },
            trainsPrefix = "Vlaky: ",
            transferWait = { st, w -> "Prestup v stanici $st: $w min" },
            transferPlain = { st -> "Prestup v stanici $st" },
            currentDelay = { d -> "Aktuálne meškanie: +$d min" },
            summaryLabel = "Súhrn:",
            durationHm = { h, m -> "$h h $m min" },
            durationM = { m -> "$m min" },
            breakWait = { st, dur -> "Prestávka v stanici $st: $dur" },
            breakPlain = { st -> "Prestávka v stanici $st" }
        )

        fun fromContext(context: Context): ItineraryShareStrings = ItineraryShareStrings(
            delaySuffix = { d -> context.getString(R.string.share_delay_suffix, d) },
            trainsPrefix = context.getString(R.string.share_trains_prefix),
            transferWait = { st, w -> context.getString(R.string.share_transfer_wait, st, w) },
            transferPlain = { st -> context.getString(R.string.share_transfer_plain, st) },
            currentDelay = { d -> context.getString(R.string.share_current_delay, d) },
            summaryLabel = context.getString(R.string.share_summary_label),
            durationHm = { h, m -> context.getString(R.string.share_duration_hm, h, m) },
            durationM = { m -> context.getString(R.string.share_duration_m, m) },
            breakWait = { st, dur -> context.getString(R.string.share_break_wait, st, dur) },
            breakPlain = { st -> context.getString(R.string.share_break_plain, st) }
        )
    }
}

object ItineraryShareFormatter {

    fun format(
        model: ItineraryModel,
        format: ItineraryShareFormat,
        delayMinutes: Int = 0,
        strings: ItineraryShareStrings = ItineraryShareStrings.SK
    ): String {
        val clampedDelay = delayMinutes.coerceAtLeast(0)
        val firstDep = model.legs.firstOrNull()?.depTime.orEmpty()
        val lastArr = model.legs.lastOrNull()?.arrTime.orEmpty()
        val timeRange = if (firstDep.isNotBlank() && lastArr.isNotBlank()) "$firstDep → $lastArr" else ""
        val delaySuffix = if (clampedDelay > 0) strings.delaySuffix(clampedDelay) else ""
        val summaryParts = listOf(model.summaryLeft, model.summaryRight, delaySuffix)
            .map { it.trim() }
            .filter { it.isNotBlank() }

        return when (format) {
            ItineraryShareFormat.COMPACT -> formatCompact(model, timeRange, summaryParts, strings)
            ItineraryShareFormat.DETAILED -> formatDetailed(model, timeRange, summaryParts, clampedDelay, strings)
            ItineraryShareFormat.MARKDOWN -> formatMarkdown(model, timeRange, summaryParts, clampedDelay, strings)
        }
    }

    private fun formatCompact(
        model: ItineraryModel,
        timeRange: String,
        summaryParts: List<String>,
        strings: ItineraryShareStrings
    ): String = buildString {
        append(model.routeTitle)
        if (model.dateDisplay.isNotBlank()) {
            append(" (${model.dateDisplay})")
        }
        val infoLine = (listOfNotNull(timeRange.takeIf { it.isNotBlank() }) + summaryParts)
            .joinToString(" • ")
        if (infoLine.isNotBlank()) {
            append('\n')
            append(infoLine)
        }
        if (model.legs.isNotEmpty()) {
            val codes = model.legs.joinToString(" → ") { it.trainCode.trim().ifBlank { it.agencyName } }
            append('\n')
            append(strings.trainsPrefix)
            append(codes)
        }
    }

    private fun formatDetailed(
        model: ItineraryModel,
        timeRange: String,
        summaryParts: List<String>,
        delayMinutes: Int,
        strings: ItineraryShareStrings
    ): String = buildString {
        append(model.routeTitle)
        if (model.dateDisplay.isNotBlank()) {
            append(" (${model.dateDisplay})")
        }
        val headerSummary = (listOfNotNull(timeRange.takeIf { it.isNotBlank() }) + summaryParts)
            .joinToString(" • ")
        if (headerSummary.isNotBlank()) {
            append('\n')
            append(headerSummary)
        }
        model.legs.forEachIndexed { idx, leg ->
            append("\n\n")
            append("${idx + 1}. ${legTitle(leg)}")
            append("\n   ${leg.depTime} ${leg.fromName} → ${leg.arrTime} ${leg.toName}")
            val meta = buildLegMeta(leg, strings)
            if (meta.isNotBlank()) {
                append("\n   $meta")
            }
            if (idx < model.legs.lastIndex) {
                append("\n   ${formatGapLine(leg, model.legs[idx + 1], strings)}")
            }
        }
        if (delayMinutes > 0) {
            append("\n\n${strings.currentDelay(delayMinutes)}")
        }
    }

    private fun formatMarkdown(
        model: ItineraryModel,
        timeRange: String,
        summaryParts: List<String>,
        delayMinutes: Int,
        strings: ItineraryShareStrings
    ): String = buildString {
        append("### ")
        append(model.routeTitle)
        if (model.dateDisplay.isNotBlank()) {
            append(" (${model.dateDisplay})")
        }
        val summaryJoined = (listOfNotNull(timeRange.takeIf { it.isNotBlank() }) + summaryParts)
            .joinToString(" • ")
        if (summaryJoined.isNotBlank()) {
            append("\n\n**${strings.summaryLabel}** ")
            append(summaryJoined)
        }
        if (model.legs.isNotEmpty()) {
            append('\n')
            model.legs.forEachIndexed { idx, leg ->
                val nameSuffix = leg.trainName.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                val agencySuffix = leg.agencyName.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                val durSuffix = formatDuration(leg.durationMinutes, strings)?.let { " ($it)" }.orEmpty()
                append("\n- **${leg.trainCode}**$nameSuffix$agencySuffix: `${leg.depTime}` ${leg.fromName} → `${leg.arrTime}` ${leg.toName}$durSuffix")
                if (idx < model.legs.lastIndex) {
                    append("\n  - *${formatGapLine(leg, model.legs[idx + 1], strings)}*")
                }
            }
        }
        if (delayMinutes > 0) {
            append("\n\n> ${strings.currentDelay(delayMinutes)}")
        }
    }

    private fun formatGapLine(
        leg: ItineraryLegModel,
        next: ItineraryLegModel,
        strings: ItineraryShareStrings
    ): String {
        val wait = leg.transferWaitMinutesAfter
        if (ItineraryBuilder.isBreakBetweenLegs(leg, next, wait)) {
            val dur = formatDuration(wait, strings)
            return if (dur != null) {
                strings.breakWait(leg.toName, dur)
            } else {
                strings.breakPlain(leg.toName)
            }
        }
        return if (wait != null) {
            strings.transferWait(leg.toName, wait)
        } else {
            strings.transferPlain(leg.toName)
        }
    }

    private fun legTitle(leg: ItineraryLegModel): String {
        val parts = listOfNotNull(
            leg.trainCode.trim().takeIf { it.isNotBlank() },
            leg.trainName.trim().takeIf { it.isNotBlank() },
            leg.agencyName.trim().takeIf { it.isNotBlank() }?.let { "($it)" }
        )
        return parts.joinToString(" ")
    }

    private fun buildLegMeta(leg: ItineraryLegModel, strings: ItineraryShareStrings): String {
        val dur = formatDuration(leg.durationMinutes, strings)
        val extra = leg.subtitleInfo.trim().takeIf { it.isNotBlank() }
        return listOfNotNull(dur, extra).joinToString(" • ")
    }

    private fun formatDuration(minutes: Int?, strings: ItineraryShareStrings): String? {
        if (minutes == null || minutes <= 0) return null
        return if (minutes >= 60) strings.durationHm(minutes / 60, minutes % 60) else strings.durationM(minutes)
    }
}
