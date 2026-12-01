package sk.cmeliak.app.gtfs

enum class TrainCategory(
    val titleSk: String,
    val codeLabel: String
) {
    OS("Osobný vlak", "Os"),
    R("Rýchlik", "R / Zr"),
    RR("Regionálny rýchlik", "RR / RRR"),
    REX("Regionálny expres", "REX"),
    EX("Expres", "Ex"),
    IC("InterCity", "IC"),
    SC("SuperCity", "SC"),
    EC("EuroCity", "EC"),
    EN("EuroNight", "EN"),
    OTHER("Ostatné (RJ, LE, rj, rjx)", "Ostatné");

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
