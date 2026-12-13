package sk.cmeliak.app.tickets

import android.content.Context
import sk.cmeliak.app.R

enum class TicketCountdownKind {
    IMMINENT,
    UPCOMING,
    IN_PROGRESS
}

data class TicketCountdownBadge(
    val text: String,
    val kind: TicketCountdownKind,
    val delayNote: String? = null
)

data class TicketCountdownStrings(
    val departingNow: String,
    val departingInMin: (Long) -> String,
    val departingInHours: (Long) -> String,
    val departingInHoursMin: (Long, Long) -> String,
    val arrivingNow: String,
    val arrivingInMin: (Long) -> String,
    val arrivingInHours: (Long) -> String,
    val arrivingInHoursMin: (Long, Long) -> String,
    val onBoardNow: String
) {
    companion object {
        val SK = TicketCountdownStrings(
            departingNow = "Odchádza teraz",
            departingInMin = { m -> "Odchod o $m min" },
            departingInHours = { h -> "Odchod o $h h" },
            departingInHoursMin = { h, m -> "Odchod o $h h $m min" },
            arrivingNow = "Príchod teraz",
            arrivingInMin = { m -> "Príchod o $m min" },
            arrivingInHours = { h -> "Príchod o $h h" },
            arrivingInHoursMin = { h, m -> "Príchod o $h h $m min" },
            onBoardNow = "Práve na ceste"
        )

        fun fromContext(context: Context): TicketCountdownStrings = TicketCountdownStrings(
            departingNow = context.getString(R.string.countdown_departing_now),
            departingInMin = { m -> context.getString(R.string.countdown_departing_in_min, m.toInt()) },
            departingInHours = { h -> context.getString(R.string.countdown_departing_in_h, h.toInt()) },
            departingInHoursMin = { h, m ->
                context.getString(R.string.countdown_departing_in_h_min, h.toInt(), m.toInt())
            },
            arrivingNow = context.getString(R.string.countdown_arriving_now),
            arrivingInMin = { m -> context.getString(R.string.countdown_arriving_in_min, m.toInt()) },
            arrivingInHours = { h -> context.getString(R.string.countdown_arriving_in_h, h.toInt()) },
            arrivingInHoursMin = { h, m ->
                context.getString(R.string.countdown_arriving_in_h_min, h.toInt(), m.toInt())
            },
            onBoardNow = context.getString(R.string.countdown_on_board_now)
        )
    }
}

/**
 * Formats a concise countdown badge only when departure is within 6 hours or the trip is active.
 */
object TicketCountdownFormatter {

    const val MAX_UPCOMING_COUNTDOWN_MINUTES = 360L
    const val MAX_ARRIVAL_COUNTDOWN_MINUTES = 180L

    fun format(
        departureEpochMillis: Long,
        arrivalEpochMillis: Long,
        nowMs: Long,
        activeDelayMinutes: Int = 0,
        isArchived: Boolean = false,
        strings: TicketCountdownStrings = TicketCountdownStrings.SK
    ): TicketCountdownBadge? {
        if (isArchived || departureEpochMillis <= 0L) return null
        val clampedDelay = activeDelayMinutes.coerceAtLeast(0)
        val delayMs = clampedDelay * 60_000L
        val effectiveDepMs = departureEpochMillis + delayMs
        val effectiveArrMs = if (arrivalEpochMillis > departureEpochMillis) arrivalEpochMillis + delayMs else 0L
        val delayNote = if (clampedDelay > 0) "+$clampedDelay min" else null

        if (nowMs < effectiveDepMs) {
            val diffMs = effectiveDepMs - nowMs
            if (diffMs < 60_000L) {
                return TicketCountdownBadge(
                    text = strings.departingNow,
                    kind = TicketCountdownKind.IMMINENT,
                    delayNote = delayNote
                )
            }
            val minsLeft = (diffMs + 30_000L) / 60_000L
            if (minsLeft > MAX_UPCOMING_COUNTDOWN_MINUTES) return null
            val text = formatLeadText(
                minutes = minsLeft,
                onMin = strings.departingInMin,
                onHours = strings.departingInHours,
                onHoursMin = strings.departingInHoursMin
            )
            val kind = if (minsLeft <= 30L) TicketCountdownKind.IMMINENT else TicketCountdownKind.UPCOMING
            return TicketCountdownBadge(text = text, kind = kind, delayNote = delayNote)
        }

        if (effectiveArrMs > 0L && nowMs < effectiveArrMs) {
            val remMs = effectiveArrMs - nowMs
            val remMins = (remMs + 30_000L) / 60_000L
            val text = when {
                remMins <= 1L -> strings.arrivingNow
                remMins <= MAX_ARRIVAL_COUNTDOWN_MINUTES -> formatLeadText(
                    minutes = remMins,
                    onMin = strings.arrivingInMin,
                    onHours = strings.arrivingInHours,
                    onHoursMin = strings.arrivingInHoursMin
                )
                else -> strings.onBoardNow
            }
            return TicketCountdownBadge(
                text = text,
                kind = TicketCountdownKind.IN_PROGRESS,
                delayNote = delayNote
            )
        }

        return null
    }

    private fun formatLeadText(
        minutes: Long,
        onMin: (Long) -> String,
        onHours: (Long) -> String,
        onHoursMin: (Long, Long) -> String
    ): String {
        if (minutes < 60L) return onMin(minutes)
        val h = minutes / 60L
        val m = minutes % 60L
        return if (m == 0L) onHours(h) else onHoursMin(h, m)
    }
}
