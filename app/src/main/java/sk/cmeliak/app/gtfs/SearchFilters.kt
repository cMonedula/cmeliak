package sk.cmeliak.app.gtfs

import androidx.annotation.StringRes
import sk.cmeliak.app.R as AppR
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class TrainCategory(
    @StringRes val titleRes: Int,
    val titleSk: String,
    val codeLabel: String,
    @StringRes val codeLabelRes: Int? = null
) {
    OS(AppR.string.train_cat_os, "Osobný vlak", "Os"),
    R(AppR.string.train_cat_r, "Rýchlik", "R / Zr"),
    RR(AppR.string.train_cat_rr, "Regionálny rýchlik", "RR / RRR"),
    REX(AppR.string.train_cat_rex, "Regionálny expres", "REX"),
    EX(AppR.string.train_cat_ex, "Expres", "Ex"),
    IC(AppR.string.train_cat_ic, "InterCity", "IC"),
    SC(AppR.string.train_cat_sc, "SuperCity", "SC"),
    EC(AppR.string.train_cat_ec, "EuroCity", "EC"),
    EN(AppR.string.train_cat_en, "EuroNight", "EN"),
    OTHER(AppR.string.train_cat_other, "Ostatné (RJ, LE, rj, rjx)", "Ostatné", AppR.string.train_cat_other_code);

    companion object {
        fun fromTrip(trip: TripInfo): TrainCategory {
            val raw = trip.route.shortName.ifBlank { trip.shortName }.trim()
            val prefix = raw.substringBefore(' ').trim().uppercase()
            return when (prefix) {
                "OS" -> OS
                "R", "ZR" -> R
                "RR", "RRR" -> RR
                "REX" -> REX
                "EX" -> EX
                "IC" -> IC
                "SC" -> SC
                "EC" -> EC
                "EN" -> EN
                else -> OTHER
            }
        }
    }
}

data class SearchFilterOptions(
    val directOnly: Boolean = false,
    val maxTransfers: Int = 4,
    val minTransferMinutes: Int = 3,
    val maxTransferMinutes: Int = 180,
    val allowWalkTransfers: Boolean = true,
    val maxWalkMeters: Int = 600,
    val exactStopsOnly: Boolean = false,
    val wheelchairOnly: Boolean = false,
    val allowedCategories: Set<TrainCategory> = TrainCategory.entries.toSet()
) {
    val effectiveDirectOnly: Boolean
        get() = directOnly || maxTransfers <= 0

    val effectiveMaxTransfers: Int
        get() = if (directOnly) 0 else maxTransfers.coerceIn(0, 4)

    val effectiveMaxWalkMeters: Int
        get() = if (allowWalkTransfers) maxWalkMeters.coerceIn(0, 1400) else 0

    val effectiveMinTransferSec: Int
        get() = minTransferMinutes.coerceIn(1, 120) * 60

    val effectiveMaxTransferSec: Int
        get() = maxTransferMinutes.coerceAtLeast(minTransferMinutes).coerceIn(5, 720) * 60

    fun isTripAllowed(trip: TripInfo): Boolean {
        if (wheelchairOnly && !trip.wheelchairAccessible) return false
        return TrainCategory.fromTrip(trip) in allowedCategories
    }

    fun countActiveAdvancedFilters(returnTripEnabled: Boolean): Int {
        var count = 0
        if (directOnly || maxTransfers != 4) count++
        if (minTransferMinutes != 3 || maxTransferMinutes != 180) count++
        if (!allowWalkTransfers || maxWalkMeters != 600) count++
        if (exactStopsOnly) count++
        if (wheelchairOnly) count++
        if (allowedCategories.size < TrainCategory.entries.size) count++
        if (returnTripEnabled) count++
        return count
    }

    companion object {
        val WALK_STEPS_METERS = listOf(200, 400, 600, 800, 1000, 1200, 1400)
        val MIN_TRANSFER_PRESETS = listOf(2, 3, 5, 10, 15, 20, 30)
        val MAX_TRANSFER_PRESETS = listOf(15, 30, 60, 120, 180, 360)
    }
}

object FavoriteRouteOrdering {
    /**
     * Sorts saved favorite routes closest-first relative to [userLat]/[userLon] and flips
     * `(a, b)` -> `(b, a)` when destination [b] is meaningfully (> 500 m) closer than [a].
     */
    fun sortAndOrientForLocation(
        routes: List<Pair<Stop, Stop>>,
        userLat: Double,
        userLon: Double
    ): List<Pair<Stop, Stop>> {
        if (routes.isEmpty() || (userLat == 0.0 && userLon == 0.0)) return routes
        data class OrientedRoute(val pair: Pair<Stop, Stop>, val distMeters: Int)

        val mapped = routes.map { (a, b) ->
            val hasA = a.lat != 0.0 && a.lon != 0.0
            val hasB = b.lat != 0.0 && b.lon != 0.0
            if (!hasA || !hasB) {
                OrientedRoute(a to b, Int.MAX_VALUE)
            } else {
                val distA = haversineMeters(userLat, userLon, a.lat, a.lon)
                val distB = haversineMeters(userLat, userLon, b.lat, b.lon)
                if (distB + 500 < distA) {
                    OrientedRoute(b to a, distB)
                } else {
                    OrientedRoute(a to b, distA)
                }
            }
        }
        return mapped
            .sortedBy { it.distMeters }
            .map { it.pair }
            .distinctBy { it.first.id to it.second.id }
    }
}

object JourneyPaginationHelper {

    fun journeySignature(journey: Journey): String {
        val legsPart = journey.legs.joinToString("|") { leg ->
            when (leg) {
                is JourneyLeg.TrainLeg -> "T:${leg.fromStop.id}-${leg.toStop.id}:${leg.trainLabel}"
                is JourneyLeg.WalkLeg -> "W:${leg.fromStop.id}-${leg.toStop.id}:${leg.distanceMeters}"
            }
        }
        return "${journey.date}|${journey.depSec}|${journey.arrSec}|$legsPart"
    }

    fun mergeAndSort(
        existing: List<Journey>,
        incoming: List<Journey>,
        maxTotal: Int = 24,
        keepLatest: Boolean = false
    ): List<Journey> {
        val seen = HashSet<String>(existing.size + incoming.size)
        val merged = ArrayList<Journey>(existing.size + incoming.size)
        for (j in existing) {
            if (seen.add(journeySignature(j))) merged.add(j)
        }
        for (j in incoming) {
            if (seen.add(journeySignature(j))) merged.add(j)
        }
        val sorted = merged.sortedWith(
            compareBy<Journey> { it.date }
                .thenBy { it.depSec }
                .thenBy { it.arrSec }
        )
        if (sorted.size <= maxTotal) return sorted
        return if (keepLatest) sorted.takeLast(maxTotal) else sorted.take(maxTotal)
    }

    fun isWithinNextDayRolloverWindow(
        searchDate: LocalDate,
        searchTimeSec: Int,
        candidateDate: LocalDate,
        candidateDepSec: Int,
        maxWaitHours: Int = 18
    ): Boolean {
        if (ChronoUnit.DAYS.between(searchDate, candidateDate) != 1L) return false
        val waitSec = (86400 - searchTimeSec) + candidateDepSec
        return waitSec in 1..(maxWaitHours * 3600)
    }
}
