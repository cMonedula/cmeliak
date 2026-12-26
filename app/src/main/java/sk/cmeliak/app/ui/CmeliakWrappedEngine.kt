package sk.cmeliak.app.ui

import android.content.Context
import androidx.annotation.StringRes
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.StationNameMatcher
import sk.cmeliak.app.gtfs.haversineMeters
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.gtfs.parseGtfsTimeToSec
import sk.cmeliak.app.tickets.HistoricTrainJsonParser
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.trip.PersonalStatEvent
import sk.cmeliak.app.trip.PersonalStatsLogic
import sk.cmeliak.app.trip.PersonalStatsSummary
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

data class WrappedPeriod(
    val id: String,
    val label: String,
    val startDate: LocalDate,
    val endDate: LocalDate
) {
    fun wrappedWindowStart(): LocalDate = endDate.minusMonths(1)

    fun wrappedWindowEnd(): LocalDate = endDate.plusMonths(1)

    fun isWrappedAvailableOn(today: LocalDate): Boolean =
        !today.isBefore(wrappedWindowStart()) && !today.isAfter(wrappedWindowEnd())

    companion object {
        fun secondSundayOfDecember(year: Int): LocalDate =
            LocalDate.of(year, Month.DECEMBER, 1)
                .with(TemporalAdjusters.dayOfWeekInMonth(2, DayOfWeek.SUNDAY))

        fun forTimetableStartYear(startYear: Int): WrappedPeriod = WrappedPeriod(
            id = "gvd_${startYear}_${startYear + 1}",
            label = "GVD $startYear/${startYear + 1}",
            startDate = secondSundayOfDecember(startYear),
            endDate = secondSundayOfDecember(startYear + 1).minusDays(1)
        )

        val GVD_2025_2026 = forTimetableStartYear(2025)
        val GVD_2026_2027 = forTimetableStartYear(2026)
        val ALL_PERIODS: List<WrappedPeriod> = listOf(GVD_2025_2026, GVD_2026_2027)

        fun currentTimetable(today: LocalDate = LocalDate.now()): WrappedPeriod {
            val changeDate = secondSundayOfDecember(today.year)
            val startYear = if (!today.isBefore(changeDate)) today.year else today.year - 1
            return forTimetableStartYear(startYear)
        }

        /**
         * Returns the GVD period whose Wrapped summary is currently open
         * (1 month before the timetable ends through 1 month after it ends), or null outside that window.
         */
        fun activeWrappedPeriod(today: LocalDate = LocalDate.now()): WrappedPeriod? =
            listOf(
                forTimetableStartYear(today.year - 1),
                forTimetableStartYear(today.year - 2),
                forTimetableStartYear(today.year)
            ).firstOrNull { it.isWrappedAvailableOn(today) }

        fun defaultPeriod(today: LocalDate = LocalDate.now()): WrappedPeriod =
            activeWrappedPeriod(today) ?: currentTimetable(today)
    }
}

data class RankedStatItem(
    val label: String,
    val count: Int,
    val subtitle: String = ""
)

data class WrappedJourneyHighlight(
    val routeTitle: String,
    val date: LocalDate,
    val distanceKm: Int,
    val totalMinutes: Int,
    val onTrainMinutes: Int,
    val waitingMinutes: Int,
    val trainSummary: String
)

data class WeekdayTravelStat(
    val dayOfWeek: DayOfWeek,
    val shortLabel: String,
    val fullLabel: String,
    val journeyCount: Int
)

data class MonthlyTravelStat(
    val yearMonth: YearMonth,
    val shortLabel: String,
    val fullLabel: String,
    val journeyCount: Int,
    val distanceKm: Int
)

data class RecordDayStat(
    val date: LocalDate,
    val journeyCount: Int,
    val distanceKm: Int
)

enum class TimeOfDayBucket(
    val label: String,
    val personaLabel: String,
    @StringRes val labelRes: Int,
    @StringRes val shortLabelRes: Int,
    @StringRes val personaLabelRes: Int
) {
    MORNING(
        "Ráno (5–11)",
        "Ranné vtáča",
        R.string.wrapped_tod_morning,
        R.string.wrapped_tod_morning_short,
        R.string.wrapped_persona_morning
    ),
    DAY(
        "Deň (11–17)",
        "Denný cestovateľ",
        R.string.wrapped_tod_day,
        R.string.wrapped_tod_day_short,
        R.string.wrapped_persona_day
    ),
    EVENING(
        "Večer (17–22)",
        "Večerný jazdec",
        R.string.wrapped_tod_evening,
        R.string.wrapped_tod_evening_short,
        R.string.wrapped_persona_evening
    ),
    NIGHT(
        "Noc (22–5)",
        "Nočná sova",
        R.string.wrapped_tod_night,
        R.string.wrapped_tod_night_short,
        R.string.wrapped_persona_night
    )
}

data class TimeOfDayStat(
    val bucket: TimeOfDayBucket,
    val journeyCount: Int
)

data class ClockExtremeStat(
    val timeDisplay: String,
    val date: LocalDate,
    val stationName: String,
    val trainCode: String
)

data class GeoExtremeStation(
    val name: String,
    val lat: Double,
    val lon: Double
)

data class GeoExtremes(
    val north: GeoExtremeStation,
    val south: GeoExtremeStation,
    val west: GeoExtremeStation,
    val east: GeoExtremeStation
)

data class LongestLayoverStat(
    val stationName: String,
    val waitMinutes: Int,
    val date: LocalDate,
    val routeTitle: String
)

data class SpendingSummary(
    val totalEur: Double = 0.0,
    val totalCzk: Double = 0.0,
    val freeTicketsCount: Int = 0,
    val paidTicketsCount: Int = 0
) {
    val hasAnyData: Boolean
        get() = paidTicketsCount > 0 || freeTicketsCount > 0 || totalEur > 0.0 || totalCzk > 0.0
}

data class CmeliakWrappedStats(
    val period: WrappedPeriod,
    val totalJourneys: Int,
    val totalTickets: Int,
    val totalKm: Int,
    val co2SavedKg: Double,
    val totalTravelMinutes: Int,
    val onTrainMinutes: Int,
    val waitingMinutes: Int,
    val topStations: List<RankedStatItem>,
    val topTrains: List<RankedStatItem>,
    val longestJourney: WrappedJourneyHighlight?,
    val shortestJourney: WrappedJourneyHighlight?,
    val weekdayStats: List<WeekdayTravelStat>,
    val busiestWeekday: WeekdayTravelStat?,
    val personalStats: PersonalStatsSummary,
    val routePolylines: List<List<Pair<Double, Double>>>,
    val monthlyStats: List<MonthlyTravelStat> = emptyList(),
    val busiestMonth: MonthlyTravelStat? = null,
    val recordDay: RecordDayStat? = null,
    val timeOfDayStats: List<TimeOfDayStat> = emptyList(),
    val dominantTimeOfDay: TimeOfDayStat? = null,
    val earliestDeparture: ClockExtremeStat? = null,
    val latestArrival: ClockExtremeStat? = null,
    val uniqueStationsCount: Int = 0,
    val geoExtremes: GeoExtremes? = null,
    val trainCategoryBreakdown: List<RankedStatItem> = emptyList(),
    val carrierBreakdown: List<RankedStatItem> = emptyList(),
    val travelClassBreakdown: List<RankedStatItem> = emptyList(),
    val directJourneysCount: Int = 0,
    val transferJourneysCount: Int = 0,
    val totalTransfersCount: Int = 0,
    val longestLayover: LongestLayoverStat? = null,
    val avgJourneyKm: Int = 0,
    val avgSpeedKmh: Int? = null,
    val crossBorderJourneysCount: Int = 0,
    val visitedCountries: List<String> = emptyList(),
    val spending: SpendingSummary = SpendingSummary()
)

fun formatWrappedDurationSk(minutes: Int): String {
    val safeMin = minutes.coerceAtLeast(0)
    if (safeMin < 60) return "$safeMin min"
    val hours = safeMin / 60
    val remMin = safeMin % 60
    return if (remMin == 0) "$hours h" else "$hours h $remMin min"
}

fun formatWrappedDuration(context: Context, minutes: Int): String {
    val safeMin = minutes.coerceAtLeast(0)
    if (safeMin < 60) return context.getString(R.string.wrapped_duration_m, safeMin)
    val hours = safeMin / 60
    val remMin = safeMin % 60
    return if (remMin == 0) {
        context.getString(R.string.wrapped_duration_h, hours)
    } else {
        context.getString(R.string.wrapped_duration_hm, hours, remMin)
    }
}

data class WrappedStrings(
    val weekdays: List<Triple<DayOfWeek, String, String>>,
    val months: Map<Month, Pair<String, String>>,
    val countries: Map<String, String>,
    val firstClassLabel: String,
    val secondClassLabel: String,
    val thirdClassLabel: String = "3. trieda"
) {
    fun localizeCountry(raw: String): String = countries[raw] ?: raw

    fun localizeClass(raw: String): String = when (raw) {
        "1. trieda" -> firstClassLabel
        "2. trieda" -> secondClassLabel
        "3. trieda" -> if (firstClassLabel == "1st class") "3rd class" else thirdClassLabel
        else -> raw
    }

    companion object {
        val SK = WrappedStrings(
            weekdays = listOf(
                Triple(DayOfWeek.MONDAY, "Po", "Pondelok"),
                Triple(DayOfWeek.TUESDAY, "Ut", "Utorok"),
                Triple(DayOfWeek.WEDNESDAY, "St", "Streda"),
                Triple(DayOfWeek.THURSDAY, "Št", "Štvrtok"),
                Triple(DayOfWeek.FRIDAY, "Pi", "Piatok"),
                Triple(DayOfWeek.SATURDAY, "So", "Sobota"),
                Triple(DayOfWeek.SUNDAY, "Ne", "Nedeľa")
            ),
            months = mapOf(
                Month.JANUARY to ("Jan" to "Január"),
                Month.FEBRUARY to ("Feb" to "Február"),
                Month.MARCH to ("Mar" to "Marec"),
                Month.APRIL to ("Apr" to "Apríl"),
                Month.MAY to ("Máj" to "Máj"),
                Month.JUNE to ("Jún" to "Jún"),
                Month.JULY to ("Júl" to "Júl"),
                Month.AUGUST to ("Aug" to "August"),
                Month.SEPTEMBER to ("Sep" to "September"),
                Month.OCTOBER to ("Okt" to "Október"),
                Month.NOVEMBER to ("Nov" to "November"),
                Month.DECEMBER to ("Dec" to "December")
            ),
            countries = emptyMap(),
            firstClassLabel = "1. trieda",
            secondClassLabel = "2. trieda"
        )

        val EN = WrappedStrings(
            weekdays = listOf(
                Triple(DayOfWeek.MONDAY, "Mon", "Monday"),
                Triple(DayOfWeek.TUESDAY, "Tue", "Tuesday"),
                Triple(DayOfWeek.WEDNESDAY, "Wed", "Wednesday"),
                Triple(DayOfWeek.THURSDAY, "Thu", "Thursday"),
                Triple(DayOfWeek.FRIDAY, "Fri", "Friday"),
                Triple(DayOfWeek.SATURDAY, "Sat", "Saturday"),
                Triple(DayOfWeek.SUNDAY, "Sun", "Sunday")
            ),
            months = mapOf(
                Month.JANUARY to ("Jan" to "January"),
                Month.FEBRUARY to ("Feb" to "February"),
                Month.MARCH to ("Mar" to "March"),
                Month.APRIL to ("Apr" to "April"),
                Month.MAY to ("May" to "May"),
                Month.JUNE to ("Jun" to "June"),
                Month.JULY to ("Jul" to "July"),
                Month.AUGUST to ("Aug" to "August"),
                Month.SEPTEMBER to ("Sep" to "September"),
                Month.OCTOBER to ("Oct" to "October"),
                Month.NOVEMBER to ("Nov" to "November"),
                Month.DECEMBER to ("Dec" to "December")
            ),
            countries = mapOf(
                "Slovensko" to "Slovakia",
                "Česko" to "Czechia",
                "Rakúsko" to "Austria",
                "Maďarsko" to "Hungary",
                "Poľsko" to "Poland",
                "Ukrajina" to "Ukraine",
                "Nemecko" to "Germany"
            ),
            firstClassLabel = "1st class",
            secondClassLabel = "2nd class",
            thirdClassLabel = "3rd class"
        )

        fun fromContext(context: Context): WrappedStrings = WrappedStrings(
            weekdays = listOf(
                Triple(DayOfWeek.MONDAY, context.getString(R.string.day_short_mon), context.getString(R.string.wrapped_day_full_mon)),
                Triple(DayOfWeek.TUESDAY, context.getString(R.string.day_short_tue), context.getString(R.string.wrapped_day_full_tue)),
                Triple(DayOfWeek.WEDNESDAY, context.getString(R.string.day_short_wed), context.getString(R.string.wrapped_day_full_wed)),
                Triple(DayOfWeek.THURSDAY, context.getString(R.string.day_short_thu), context.getString(R.string.wrapped_day_full_thu)),
                Triple(DayOfWeek.FRIDAY, context.getString(R.string.day_short_fri), context.getString(R.string.wrapped_day_full_fri)),
                Triple(DayOfWeek.SATURDAY, context.getString(R.string.day_short_sat), context.getString(R.string.wrapped_day_full_sat)),
                Triple(DayOfWeek.SUNDAY, context.getString(R.string.day_short_sun), context.getString(R.string.wrapped_day_full_sun))
            ),
            months = mapOf(
                Month.JANUARY to (context.getString(R.string.wrapped_month_short_1) to context.getString(R.string.wrapped_month_full_1)),
                Month.FEBRUARY to (context.getString(R.string.wrapped_month_short_2) to context.getString(R.string.wrapped_month_full_2)),
                Month.MARCH to (context.getString(R.string.wrapped_month_short_3) to context.getString(R.string.wrapped_month_full_3)),
                Month.APRIL to (context.getString(R.string.wrapped_month_short_4) to context.getString(R.string.wrapped_month_full_4)),
                Month.MAY to (context.getString(R.string.wrapped_month_short_5) to context.getString(R.string.wrapped_month_full_5)),
                Month.JUNE to (context.getString(R.string.wrapped_month_short_6) to context.getString(R.string.wrapped_month_full_6)),
                Month.JULY to (context.getString(R.string.wrapped_month_short_7) to context.getString(R.string.wrapped_month_full_7)),
                Month.AUGUST to (context.getString(R.string.wrapped_month_short_8) to context.getString(R.string.wrapped_month_full_8)),
                Month.SEPTEMBER to (context.getString(R.string.wrapped_month_short_9) to context.getString(R.string.wrapped_month_full_9)),
                Month.OCTOBER to (context.getString(R.string.wrapped_month_short_10) to context.getString(R.string.wrapped_month_full_10)),
                Month.NOVEMBER to (context.getString(R.string.wrapped_month_short_11) to context.getString(R.string.wrapped_month_full_11)),
                Month.DECEMBER to (context.getString(R.string.wrapped_month_short_12) to context.getString(R.string.wrapped_month_full_12))
            ),
            countries = mapOf(
                "Slovensko" to context.getString(R.string.wrapped_country_sk),
                "Česko" to context.getString(R.string.wrapped_country_cz),
                "Rakúsko" to context.getString(R.string.wrapped_country_at),
                "Maďarsko" to context.getString(R.string.wrapped_country_hu),
                "Poľsko" to context.getString(R.string.wrapped_country_pl),
                "Ukrajina" to context.getString(R.string.wrapped_country_ua),
                "Nemecko" to context.getString(R.string.wrapped_country_de)
            ),
            firstClassLabel = context.getString(R.string.wrapped_class_first),
            secondClassLabel = context.getString(R.string.wrapped_class_second)
        )
    }
}

object CmeliakWrappedEngine {

    val BRATISLAVA_ZONE: ZoneId = ZoneId.of("Europe/Bratislava")

    private val SK_DATE_REGEX = Regex("""(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{4})""")
    private val KM_REGEX = Regex("""Km:\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val TIME_RANGE_REGEX = Regex("""(\d{1,2}:\d{2})\s*(?:→|->|-)\s*(\d{1,2}:\d{2})""")
    private val SPACE_COLLAPSE_REGEX = Regex("""\s+""")
    private val TRAIN_CATEGORY_REGEX = Regex("""^(\p{L}{1,4})\b""")
    private val PRICE_REGEX = Regex("""(\d+(?:[.,]\d+)?)\s*(EUR|€|CZK|Kč)""", RegexOption.IGNORE_CASE)

    private val WEEKDAY_LABELS: List<Triple<DayOfWeek, String, String>> = listOf(
        Triple(DayOfWeek.MONDAY, "Po", "Pondelok"),
        Triple(DayOfWeek.TUESDAY, "Ut", "Utorok"),
        Triple(DayOfWeek.WEDNESDAY, "St", "Streda"),
        Triple(DayOfWeek.THURSDAY, "Št", "Štvrtok"),
        Triple(DayOfWeek.FRIDAY, "Pi", "Piatok"),
        Triple(DayOfWeek.SATURDAY, "So", "Sobota"),
        Triple(DayOfWeek.SUNDAY, "Ne", "Nedeľa")
    )

    private val MONTH_LABELS_SK: Map<Month, Pair<String, String>> = mapOf(
        Month.JANUARY to ("Jan" to "Január"),
        Month.FEBRUARY to ("Feb" to "Február"),
        Month.MARCH to ("Mar" to "Marec"),
        Month.APRIL to ("Apr" to "Apríl"),
        Month.MAY to ("Máj" to "Máj"),
        Month.JUNE to ("Jún" to "Jún"),
        Month.JULY to ("Júl" to "Júl"),
        Month.AUGUST to ("Aug" to "August"),
        Month.SEPTEMBER to ("Sep" to "September"),
        Month.OCTOBER to ("Okt" to "Október"),
        Month.NOVEMBER to ("Nov" to "November"),
        Month.DECEMBER to ("Dec" to "December")
    )

    internal fun extractTicketDate(ticket: StoredTicket): LocalDate? {
        if (ticket.departureEpochMillis > 0L) {
            return Instant.ofEpochMilli(ticket.departureEpochMillis)
                .atZone(BRATISLAVA_ZONE)
                .toLocalDate()
        }
        val m = SK_DATE_REGEX.find(ticket.validFromDisplay)
        if (m != null) {
            val d = m.groupValues[1].toIntOrNull()
            val mo = m.groupValues[2].toIntOrNull()
            val y = m.groupValues[3].toIntOrNull()
            if (d != null && mo != null && y != null) {
                runCatching { return LocalDate.of(y, mo, d) }
            }
        }
        if (ticket.arrivalEpochMillis > 0L) {
            return Instant.ofEpochMilli(ticket.arrivalEpochMillis)
                .atZone(BRATISLAVA_ZONE)
                .toLocalDate()
        }
        return null
    }

    private fun canonicalStationKey(rawName: String): String =
        normalizeSk(rawName).replace(".", " ").replace(SPACE_COLLAPSE_REGEX, " ").trim()

    private fun cleanTrainCode(raw: String): String =
        raw.replace(SPACE_COLLAPSE_REGEX, " ").trim()

    private fun normalizeTrainCategory(rawTrainCode: String): String? {
        val m = TRAIN_CATEGORY_REGEX.find(cleanTrainCode(rawTrainCode)) ?: return null
        val token = m.groupValues[1]
        return when (token.uppercase(Locale.ROOT)) {
            "OS" -> "Os"
            "SP" -> "Sp"
            "ZR" -> "Zr"
            "EX" -> "Ex"
            "REX" -> "REX"
            "R", "EC", "EN", "IC", "SC", "RJ", "LE", "RR", "TL", "TLX", "ECX" -> token.uppercase(Locale.ROOT)
            else -> token
        }
    }

    private val FIRST_CLASS_REGEX = Regex(
        """^(?:1\.?\s*(?:tr(?:ieda|ida)?\.?|kl(?:asse)?\.?|oszt(?:aly)?\.?|\.)?|1st(?:\s+class)?|first(?:\s+class)?|(?:prva|prvni)\s+(?:trieda|trida)|i\.?\s*(?:tr(?:ieda|ida)?\.?)|(?:class|trieda|trida)\s*1)$"""
    )
    private val SECOND_CLASS_REGEX = Regex(
        """^(?:2\.?\s*(?:tr(?:ieda|ida)?\.?|kl(?:asse)?\.?|oszt(?:aly)?\.?|\.)?|2nd(?:\s+class)?|second(?:\s+class)?|druha\s+(?:trieda|trida)|ii\.?\s*(?:tr(?:ieda|ida)?\.?)|(?:class|trieda|trida)\s*2)$"""
    )
    private val THIRD_CLASS_REGEX = Regex(
        """^(?:3\.?\s*(?:tr(?:ieda|ida)?\.?|kl(?:asse)?\.?|oszt(?:aly)?\.?|\.)?|3rd(?:\s+class)?|third(?:\s+class)?|iii\.?\s*(?:tr(?:ieda|ida)?\.?)|(?:class|trieda|trida)\s*3)$"""
    )

    internal fun normalizeTravelClass(raw: String): String? {
        val t = raw.replace(SPACE_COLLAPSE_REGEX, " ").trim()
        if (t.isBlank()) return null
        val norm = normalizeSk(t).replace(SPACE_COLLAPSE_REGEX, " ").trim()
        val noParen = StationNameMatcher.stripParenthetical(norm).trim()
        val compact = noParen.replace(Regex("""\.\s*"""), ".").trim()
        return when {
            FIRST_CLASS_REGEX.matches(noParen) || FIRST_CLASS_REGEX.matches(compact) -> "1. trieda"
            SECOND_CLASS_REGEX.matches(noParen) || SECOND_CLASS_REGEX.matches(compact) -> "2. trieda"
            THIRD_CLASS_REGEX.matches(noParen) || THIRD_CLASS_REGEX.matches(compact) -> "3. trieda"
            norm.contains("business") -> "Business"
            norm.contains("premium") -> "Premium"
            norm.contains("economy plus") || norm.contains("economy+") -> "Economy Plus"
            norm.contains("economy") -> "Economy"
            norm.contains("relax") -> "Relax"
            norm.contains("standard") || norm.contains("standart") -> "Standard"
            norm.contains("low cost") || norm.contains("lowcost") || norm.contains("low-cost") -> "Low Cost"
            norm.contains("astra") -> "Astra"
            else -> t
        }
    }

    private fun estimateTicketKm(
        rawTicket: StoredTicket,
        graph: GtfsGraph?,
        nowMs: Long
    ): Int {
        val ticket = if (graph != null &&
            rawTicket.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION
        ) {
            HistoricTrainJsonParser.enrichWithGraph(rawTicket, graph)
        } else {
            rawTicket
        }
        var ticketKm = 0
        for (leg in ticket.legs) {
            val km = KM_REGEX.find(leg.info)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (km != null) ticketKm += km
        }
        val frozenKm = ticket.frozenRoute?.estimatedKm ?: 0
        if (ticketKm == 0 && frozenKm > 0 && (ticket.isExpired(nowMs) || graph == null)) {
            ticketKm = frozenKm
        } else if (ticketKm == 0 && graph != null && ticket.origin.isNotBlank() && ticket.destination.isNotBlank()) {
            val a = graph.findBestStop(ticket.origin)
            val b = graph.findBestStop(ticket.destination)
            if (a != null && b != null) {
                ticketKm = ((haversineMeters(a.lat, a.lon, b.lat, b.lon) / 1000.0) * 1.25).roundToInt()
            }
        }
        if (ticketKm == 0 && frozenKm > 0) {
            ticketKm = frozenKm
        }
        return ticketKm.coerceAtLeast(0)
    }

    /**
     * Distance eligible for CO₂ savings calculations: excludes historic/nostalgic carriers marked
     * with `Carrier.excludesFromCo2` (`VVUŽ-ŽMSR` and Czech historic/nostalgic operators) while
     * keeping all other carriers (including `TREŽ`, `ZSSK`, `ČD`, etc.) intact.
     */
    internal fun estimateCo2EligibleTicketKm(
        rawTicket: StoredTicket,
        graph: GtfsGraph?,
        nowMs: Long
    ): Int {
        val ticket = if (graph != null &&
            rawTicket.frozenRoute?.feedVersion == HistoricTrainJsonParser.CUSTOM_FEED_VERSION
        ) {
            HistoricTrainJsonParser.enrichWithGraph(rawTicket, graph)
        } else {
            rawTicket
        }
        val frozenLegs = ticket.frozenRoute?.legs.orEmpty()
        if (frozenLegs.isNotEmpty()) {
            val historicFlags = frozenLegs.map { Carrier.fromId(it.carrierId).excludesFromCo2 }
            if (historicFlags.all { it }) return 0
            if (historicFlags.none { it }) return estimateTicketKm(ticket, graph, nowMs)
            var eligibleKm = 0
            frozenLegs.forEachIndexed { idx, frozenLeg ->
                if (!historicFlags[idx]) {
                    val infoKm = ticket.legs.getOrNull(idx)?.info?.let {
                        KM_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    }
                    eligibleKm += infoKm?.takeIf { it > 0 }
                        ?: HistoricTrainJsonParser.estimateKmFromStops(frozenLeg.stops)
                }
            }
            return eligibleKm.coerceAtLeast(0)
        }
        if (Carrier.fromId(ticket.carrierId).excludesFromCo2) return 0
        return estimateTicketKm(ticket, graph, nowMs)
    }

    private fun computeLegMinutes(depTime: String, arrTime: String): Int? {
        if (!depTime.contains(':') || !arrTime.contains(':')) return null
        val depSec = parseGtfsTimeToSec(depTime)
        val arrSec = parseGtfsTimeToSec(arrTime)
        var diffMin = (arrSec - depSec) / 60
        if (diffMin < 0 && depSec >= 16 * 3600) {
            diffMin += 24 * 60
        }
        return diffMin.takeIf { it in 1..1440 }
    }

    private fun parseClockMinutesOfDay(rawTime: String): Int? {
        if (!rawTime.contains(':')) return null
        val sec = parseGtfsTimeToSec(rawTime)
        if (sec < 0) return null
        return (sec / 60) % 1440
    }

    private fun formatClockMinutes(minOfDay: Int): String {
        val m = ((minOfDay % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    private fun classifyTimeOfDay(hour: Int): TimeOfDayBucket = when (hour) {
        in 5..10 -> TimeOfDayBucket.MORNING
        in 11..16 -> TimeOfDayBucket.DAY
        in 17..21 -> TimeOfDayBucket.EVENING
        else -> TimeOfDayBucket.NIGHT
    }

    internal fun computeTimeOfDayMinutesForInterval(
        startMinOfDay: Int,
        durationMinutes: Int?
    ): Map<TimeOfDayBucket, Int> {
        val normStart = ((startMinOfDay % 1440) + 1440) % 1440
        if (durationMinutes == null || durationMinutes <= 0) {
            return mapOf(classifyTimeOfDay(normStart / 60) to 0)
        }
        val clampedDur = durationMinutes.coerceAtMost(1440)
        val endMin = normStart + clampedDur
        val result = LinkedHashMap<TimeOfDayBucket, Int>(4)
        var cursor = normStart
        while (cursor < endMin) {
            val modMin = cursor % 1440
            val bucket = classifyTimeOfDay(modMin / 60)
            val nextHourBoundary = cursor + (60 - (modMin % 60))
            val sliceEnd = minOf(nextHourBoundary, endMin)
            result[bucket] = (result[bucket] ?: 0) + (sliceEnd - cursor)
            cursor = sliceEnd
        }
        return result
    }

    private fun pointInRing(lon: Double, lat: Double, ring: List<Pair<Double, Double>>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val xi = ring[i].first
            val yi = ring[i].second
            val xj = ring[j].first
            val yj = ring[j].second
            val intersects = ((yi > lat) != (yj > lat)) &&
                (lon < (xj - xi) * (lat - yi) / ((yj - yi).takeIf { abs(it) > 1e-12 } ?: 1e-12) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private const val BORDER_POLYGON_MARGIN_METERS = 3_000.0

    private val BORDER_NAME_MARKERS = listOf(
        "st.hr.", "st. hr.", "št. hr.", "(gr)", " gr.", "hranica", "border"
    )

    private val FOREIGN_BORDER_STOP_PREFIXES = listOf(
        "cesky tesin",
        "mosty u jablunkova",
        "horni lidec",
        "vlarsky prusmyk",
        "detmarovice",
        "dolni lutyne",
        "breclav",
        "kittsee",
        "marchegg",
        "rajka",
        "szob",
        "hidasnemeti",
        "zwardon",
        "muszyna",
        "lupkow",
        "cop",
        "chop",
        "skalite",
        "cierne pri cadci",
        "cierne-polesie",
        "brodske",
        "skalica na slovensku",
        "nova straz"
    )

    internal fun isBorderPointForVisitedCountries(
        name: String,
        isBorderPointFlag: Boolean = false
    ): Boolean {
        if (isBorderPointFlag) return true
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        if (StationNameMatcher.isSlovakBorderStationName(trimmed)) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        if (BORDER_NAME_MARKERS.any { lower.contains(it) }) return true
        val canon = StationNameMatcher.stripParenthetical(StationNameMatcher.canonicalize(trimmed))
        if (canon.isEmpty()) return false
        return FOREIGN_BORDER_STOP_PREFIXES.any { prefix ->
            canon == prefix ||
                canon.startsWith("$prefix ") ||
                canon.startsWith("$prefix-") ||
                canon.startsWith("$prefix.")
        }
    }

    internal fun countryNameFromStopId(stopId: String): String? {
        val id = stopId.trim()
        if (id.isEmpty()) return null
        if (id.startsWith("cz:", ignoreCase = true)) return "Česko"
        if (id.length < 2) return null
        return when (id.substring(0, 2)) {
            "56" -> "Slovensko"
            "54" -> "Česko"
            "81" -> "Rakúsko"
            "55" -> "Maďarsko"
            "51" -> "Poľsko"
            "22" -> "Ukrajina"
            "80" -> "Nemecko"
            "85" -> "Švajčiarsko"
            else -> null
        }
    }

    private fun distPointToSegmentMeters(
        lon: Double,
        lat: Double,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double
    ): Double {
        val cosLat = cos(Math.toRadians(lat))
        val px = lon * cosLat
        val py = lat
        val ax = x1 * cosLat
        val ay = y1
        val bx = x2 * cosLat
        val by = y2
        val dx = bx - ax
        val dy = by - ay
        val denom = dx * dx + dy * dy
        val t = if (denom <= 1e-18) 0.0 else (((px - ax) * dx + (py - ay) * dy) / denom).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return hypot(px - cx, py - cy) * 111_320.0
    }

    private fun minDistanceToRingsMeters(
        lon: Double,
        lat: Double,
        rings: List<List<Pair<Double, Double>>>
    ): Double {
        var best = Double.POSITIVE_INFINITY
        for (ring in rings) {
            val n = ring.size
            if (n < 2) continue
            for (i in 0 until n) {
                val p1 = ring[i]
                val p2 = ring[(i + 1) % n]
                val d = distPointToSegmentMeters(lon, lat, p1.first, p1.second, p2.first, p2.second)
                if (d < best) best = d
            }
        }
        return best
    }

    private fun detectCountryName(
        lat: Double,
        lon: Double,
        neighborCountries: List<CountryPolygon>
    ): String? {
        if (lat == 0.0 && lon == 0.0) return null
        val matched = neighborCountries.firstOrNull { country ->
            country.rings.any { ring -> pointInRing(lon, lat, ring) } &&
                minDistanceToRingsMeters(lon, lat, country.rings) >= BORDER_POLYGON_MARGIN_METERS
        }
        if (matched != null) return matched.name
        if (!SlovakiaBasemap.isOutsideSlovakia(lat, lon)) {
            return "Slovensko"
        }
        return null
    }

    private fun fallbackCountryForCarrier(carrier: Carrier): String? = when (carrier) {
        Carrier.CD,
        Carrier.ARRIVA,
        Carrier.GW_TRAIN,
        Carrier.KZC,
        Carrier.AZD,
        Carrier.JHMD,
        Carrier.SZD,
        Carrier.ZUBACKA,
        Carrier.RAILWAY_CAPITAL,
        Carrier.VYTOPNA_ZDICE,
        Carrier.MBM_RAIL,
        Carrier.CITY_RAIL,
        Carrier.RAIL_SYSTEM,
        Carrier.GEPARD_EXPRESS -> "Česko"
        Carrier.DB, Carrier.AGILIS -> "Nemecko"
        Carrier.PKP_IC, Carrier.KOLEJE_SLASKIE -> "Poľsko"
        Carrier.OEBB -> "Rakúsko"
        Carrier.MAV -> "Maďarsko"
        Carrier.ZSSK, Carrier.TREZ, Carrier.HISTORIC -> "Slovensko"
        Carrier.REGIOJET, Carrier.LEO_EXPRESS, Carrier.TRILEX, Carrier.EUROPEAN_SLEEPER -> null
    }

    fun compute(
        tickets: List<StoredTicket>,
        tripGroups: List<ResolvedTripGroup>,
        graph: GtfsGraph?,
        period: WrappedPeriod,
        personalEvents: List<PersonalStatEvent> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        neighborCountries: List<CountryPolygon> = emptyList(),
        strings: WrappedStrings = WrappedStrings.SK
    ): CmeliakWrappedStats {
        val travelTicketsWithDate = tickets.mapNotNull { ticket ->
            if (ticket.isSeatReservation) return@mapNotNull null
            val date = extractTicketDate(ticket) ?: return@mapNotNull null
            if (date.isBefore(period.startDate) || date.isAfter(period.endDate)) return@mapNotNull null
            ticket to date
        }

        val ticketDateById = travelTicketsWithDate.associate { it.first.id to it.second }
        val inPeriodTicketIds = ticketDateById.keys
        val groupedTicketIds = HashSet<String>()
        val journeyUnits = ArrayList<Pair<LocalDate, List<StoredTicket>>>()

        for (group in tripGroups) {
            val groupTickets = group.tickets.filter { it.id in inPeriodTicketIds }
            if (groupTickets.isNotEmpty()) {
                val sorted = groupTickets.sortedBy { it.departureEpochMillis }
                sorted.forEach { groupedTicketIds.add(it.id) }
                val firstDate = sorted.firstNotNullOfOrNull { ticketDateById[it.id] } ?: continue
                journeyUnits.add(firstDate to sorted)
            }
        }

        for ((ticket, date) in travelTicketsWithDate) {
            if (ticket.id !in groupedTicketIds) {
                journeyUnits.add(date to listOf(ticket))
            }
        }

        journeyUnits.sortWith(
            compareBy<Pair<LocalDate, List<StoredTicket>>> { it.first }
                .thenBy { it.second.firstOrNull()?.departureEpochMillis ?: 0L }
        )

        var totalKm = 0
        var co2EligibleKm = 0
        var totalOnTrainMinutes = 0
        var totalWaitingMinutes = 0
        val stationCounts = HashMap<String, Int>()
        val stationDisplayVotes = HashMap<String, HashMap<String, Int>>()
        val locatedStationsByKey = HashMap<String, GeoExtremeStation>()
        val trainCounts = HashMap<String, Int>()
        val trainNames = HashMap<String, String>()
        val categoryCounts = HashMap<String, Int>()
        val carrierCounts = HashMap<String, Int>()
        val classCounts = HashMap<String, Int>()
        val weekdayCounts = HashMap<DayOfWeek, Int>()
        val monthCounts = HashMap<YearMonth, Pair<Int, Int>>() // count to km
        val dayRecords = HashMap<LocalDate, Pair<Int, Int>>() // count to km
        val todCounts = HashMap<TimeOfDayBucket, Int>()
        val todMinutes = HashMap<TimeOfDayBucket, Int>()
        val polylines = ArrayList<List<Pair<Double, Double>>>()
        val highlights = ArrayList<WrappedJourneyHighlight>(journeyUnits.size)
        val visitedCountrySet = LinkedHashSet<String>()

        var earliestDepScore = Int.MAX_VALUE
        var earliestDepStat: ClockExtremeStat? = null
        var latestArrScore = Int.MIN_VALUE
        var latestArrStat: ClockExtremeStat? = null

        var directCount = 0
        var transferCount = 0
        var totalTransfers = 0
        var longestLayoverStat: LongestLayoverStat? = null
        var crossBorderCount = 0

        // Spending across travel tickets in period
        var totalEur = 0.0
        var totalCzk = 0.0
        var freeTickets = 0
        var paidTickets = 0
        for ((ticket, _) in travelTicketsWithDate) {
            normalizeTravelClass(ticket.travelClass)?.let { cls ->
                classCounts[cls] = (classCounts[cls] ?: 0) + 1
            }
            val priceMatch = PRICE_REGEX.find(ticket.priceDisplay)
            if (priceMatch != null) {
                val amount = priceMatch.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0
                val curr = priceMatch.groupValues[2].uppercase(Locale.ROOT)
                if (amount <= 0.001) {
                    freeTickets++
                } else {
                    paidTickets++
                    if (curr == "CZK" || curr == "KČ") {
                        totalCzk += amount
                    } else {
                        totalEur += amount
                    }
                }
            } else {
                val tariffLower = ticket.tariff.lowercase(Locale.ROOT)
                if (tariffLower.contains("100 %") || tariffLower.contains("100%") || tariffLower.contains("bezplat")) {
                    freeTickets++
                }
            }
        }

        for ((unitDate, unitTickets) in journeyUnits) {
            weekdayCounts[unitDate.dayOfWeek] = (weekdayCounts[unitDate.dayOfWeek] ?: 0) + 1

            val itinerary = ItineraryBuilder.fromTickets(unitTickets, graph, nowMs)
            var unitKm = unitTickets.sumOf { estimateTicketKm(it, graph, nowMs) }
            var unitCo2Km = unitTickets.sumOf { estimateCo2EligibleTicketKm(it, graph, nowMs) }
            if (unitKm == 0) {
                var geoMeters = 0.0
                var co2GeoMeters = 0.0
                for (leg in itinerary.legs) {
                    val activePts = leg.allStops.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    var legMeters = 0.0
                    for (i in 0 until activePts.lastIndex) {
                        legMeters += haversineMeters(
                            activePts[i].lat,
                            activePts[i].lon,
                            activePts[i + 1].lat,
                            activePts[i + 1].lon
                        )
                    }
                    geoMeters += legMeters
                    if (!leg.carrier.excludesFromCo2) {
                        co2GeoMeters += legMeters
                    }
                }
                if (geoMeters > 100.0) {
                    unitKm = ((geoMeters / 1000.0) * 1.25).roundToInt()
                }
                if (co2GeoMeters > 100.0) {
                    unitCo2Km = ((co2GeoMeters / 1000.0) * 1.25).roundToInt()
                }
            }
            totalKm += unitKm
            co2EligibleKm += unitCo2Km

            val ym = YearMonth.from(unitDate)
            val prevYm = monthCounts[ym] ?: (0 to 0)
            monthCounts[ym] = (prevYm.first + 1) to (prevYm.second + unitKm)

            val prevDay = dayRecords[unitDate] ?: (0 to 0)
            dayRecords[unitDate] = (prevDay.first + 1) to (prevDay.second + unitKm)

            var unitOnTrainMin = 0
            for (leg in itinerary.legs) {
                val explicitDur = leg.durationMinutes?.takeIf { it > 0 }
                    ?: computeLegMinutes(leg.depTime, leg.arrTime)
                if (explicitDur != null) {
                    unitOnTrainMin += explicitDur
                }
            }
            if (unitOnTrainMin == 0 && unitTickets.size == 1) {
                val t = unitTickets.first()
                val explicitInfoMatch = t.legs.firstOrNull()?.info?.let { TIME_RANGE_REGEX.find(it) }
                if (explicitInfoMatch != null) {
                    unitOnTrainMin = computeLegMinutes(
                        explicitInfoMatch.groupValues[1],
                        explicitInfoMatch.groupValues[2]
                    ) ?: 0
                } else if (t.departureEpochMillis > 0L && t.arrivalEpochMillis > t.departureEpochMillis) {
                    val epochMin = ((t.arrivalEpochMillis - t.departureEpochMillis) / 60_000L).toInt()
                    val isLikelyOpenWindow = t.carrierId.equals("zssk", ignoreCase = true) && epochMin >= 360
                    if (!isLikelyOpenWindow && epochMin in 1..720) {
                        unitOnTrainMin = epochMin
                    }
                }
            }

            val firstOrigin = unitTickets.firstOrNull()?.origin?.takeIf { it.isNotBlank() }
                ?: itinerary.legs.firstOrNull()?.fromName.orEmpty()
            val lastDest = unitTickets.lastOrNull()?.destination?.takeIf { it.isNotBlank() }
                ?: itinerary.legs.lastOrNull()?.toName.orEmpty()
            val routeTitle = if (firstOrigin.isNotBlank() && lastDest.isNotBlank()) {
                "$firstOrigin → $lastDest"
            } else {
                itinerary.routeTitle
            }

            var unitRealTransfers = 0
            var unitWaitingMin = 0
            for (i in 0 until itinerary.legs.lastIndex) {
                val leg = itinerary.legs[i]
                val next = itinerary.legs[i + 1]
                val waitMin = leg.transferWaitMinutesAfter
                    ?: ItineraryBuilder.computeTransferWaitMinutes(leg.arrTime, next.depTime)
                val isBreak = ItineraryBuilder.isBreakBetweenLegs(leg, next, waitMin)
                if (!isBreak) {
                    unitRealTransfers++
                    if (waitMin != null && waitMin in 1 until ItineraryBuilder.BREAK_THRESHOLD_MINUTES) {
                        unitWaitingMin += waitMin
                        val prevMax = longestLayoverStat
                        if (prevMax == null || waitMin > prevMax.waitMinutes) {
                            longestLayoverStat = LongestLayoverStat(
                                stationName = leg.toName.ifBlank { next.fromName },
                                waitMinutes = waitMin,
                                date = unitDate,
                                routeTitle = routeTitle
                            )
                        }
                    }
                }
            }

            if (unitRealTransfers == 0) {
                directCount++
            } else {
                transferCount++
                totalTransfers += unitRealTransfers
            }

            totalOnTrainMinutes += unitOnTrainMin
            totalWaitingMinutes += unitWaitingMin

            // Time-of-day + Earliest departure / Latest arrival
            val firstLeg = itinerary.legs.firstOrNull()
            val lastLeg = itinerary.legs.lastOrNull()
            val depMin = firstLeg?.depTime?.let(::parseClockMinutesOfDay)
                ?: unitTickets.firstOrNull()?.departureEpochMillis?.takeIf { it > 0L }?.let { ms ->
                    val lt = Instant.ofEpochMilli(ms).atZone(BRATISLAVA_ZONE).toLocalTime()
                    lt.hour * 60 + lt.minute
                }
            if (depMin != null) {
                if (depMin < earliestDepScore) {
                    earliestDepScore = depMin
                    earliestDepStat = ClockExtremeStat(
                        timeDisplay = formatClockMinutes(depMin),
                        date = unitDate,
                        stationName = firstOrigin.ifBlank { firstLeg?.fromName.orEmpty() },
                        trainCode = cleanTrainCode(firstLeg?.trainCode.orEmpty())
                    )
                }
            }

            val unitTodBuckets = LinkedHashSet<TimeOfDayBucket>()
            for (leg in itinerary.legs) {
                val legDepMin = parseClockMinutesOfDay(leg.depTime) ?: continue
                val legDur = leg.durationMinutes?.takeIf { it > 0 }
                    ?: computeLegMinutes(leg.depTime, leg.arrTime)
                val slice = computeTimeOfDayMinutesForInterval(legDepMin, legDur)
                for ((bucket, mins) in slice) {
                    unitTodBuckets += bucket
                    todMinutes[bucket] = (todMinutes[bucket] ?: 0) + mins
                }
            }
            if (unitTodBuckets.isEmpty()) {
                val fallbackSlice: Map<TimeOfDayBucket, Int>? = when {
                    unitTickets.size == 1 -> {
                        val t = unitTickets.first()
                        val explicitMatch = t.legs.firstOrNull()?.info?.let { TIME_RANGE_REGEX.find(it) }
                        when {
                            explicitMatch != null -> {
                                val sMin = parseClockMinutesOfDay(explicitMatch.groupValues[1])
                                val dur = computeLegMinutes(explicitMatch.groupValues[1], explicitMatch.groupValues[2])
                                sMin?.let { computeTimeOfDayMinutesForInterval(it, dur) }
                            }
                            t.departureEpochMillis > 0L && t.arrivalEpochMillis > t.departureEpochMillis -> {
                                val lt = Instant.ofEpochMilli(t.departureEpochMillis).atZone(BRATISLAVA_ZONE).toLocalTime()
                                val sMin = lt.hour * 60 + lt.minute
                                val epochMin = ((t.arrivalEpochMillis - t.departureEpochMillis) / 60_000L).toInt()
                                val isLikelyOpenWindow = t.carrierId.equals("zssk", ignoreCase = true) && epochMin >= 360
                                val dur = if (!isLikelyOpenWindow && epochMin in 1..720) epochMin else null
                                computeTimeOfDayMinutesForInterval(sMin, dur)
                            }
                            depMin != null -> computeTimeOfDayMinutesForInterval(depMin, null)
                            else -> null
                        }
                    }
                    depMin != null -> computeTimeOfDayMinutesForInterval(depMin, null)
                    else -> null
                }
                fallbackSlice?.forEach { (bucket, mins) ->
                    unitTodBuckets += bucket
                    todMinutes[bucket] = (todMinutes[bucket] ?: 0) + mins
                }
            }
            for (bucket in unitTodBuckets) {
                todCounts[bucket] = (todCounts[bucket] ?: 0) + 1
            }

            val arrMin = lastLeg?.arrTime?.let(::parseClockMinutesOfDay)
            if (arrMin != null) {
                val arrScore = if (depMin != null && depMin >= 16 * 60 && arrMin < 5 * 60) {
                    1440 + arrMin
                } else {
                    arrMin
                }
                if (arrScore > latestArrScore) {
                    latestArrScore = arrScore
                    latestArrStat = ClockExtremeStat(
                        timeDisplay = formatClockMinutes(arrMin),
                        date = unitDate,
                        stationName = lastDest.ifBlank { lastLeg?.toName.orEmpty() },
                        trainCode = cleanTrainCode(lastLeg?.trainCode.orEmpty())
                    )
                }
            }

            // Station frequency + geographic extremes + country visits
            val rawStationSeq = if (itinerary.legs.isNotEmpty()) {
                itinerary.legs.flatMap { listOf(it.fromName, it.toName) }
            } else {
                unitTickets.flatMap { listOf(it.origin, it.destination) }
            }
            var prevStationKey: String? = null
            for (rawName in rawStationSeq) {
                val trimmed = rawName.trim()
                if (trimmed.isBlank()) continue
                val key = canonicalStationKey(trimmed)
                if (key.isBlank() || key == prevStationKey) continue
                prevStationKey = key
                stationCounts[key] = (stationCounts[key] ?: 0) + 1
                val votes = stationDisplayVotes.getOrPut(key) { HashMap() }
                votes[trimmed] = (votes[trimmed] ?: 0) + 1
            }

            val journeyCountries = LinkedHashSet<String>()
            var journeyTouchesForeign = false

            fun inspectLocation(
                name: String,
                lat: Double,
                lon: Double,
                isBorderPoint: Boolean = false
            ) {
                if (lat == 0.0 && lon == 0.0) return
                val cleanName = name.trim()
                if (cleanName.isNotBlank()) {
                    val key = canonicalStationKey(cleanName)
                    if (key.isNotBlank() && key !in locatedStationsByKey) {
                        locatedStationsByKey[key] = GeoExtremeStation(cleanName, lat, lon)
                    }
                }
                if (isBorderPointForVisitedCountries(cleanName, isBorderPoint)) return
                val uicCountry = if (graph != null && cleanName.isNotBlank()) {
                    graph.findBestStop(cleanName)?.let { countryNameFromStopId(it.id) }
                } else null
                val country = uicCountry ?: detectCountryName(lat, lon, neighborCountries)
                if (country != null) {
                    journeyCountries.add(country)
                    if (country != "Slovensko") journeyTouchesForeign = true
                } else if (SlovakiaBasemap.isOutsideSlovakia(lat, lon)) {
                    journeyTouchesForeign = true
                }
            }

            // Trains, carriers, categories, and stop coordinates
            val unitTrainCodes = ArrayList<String>()
            if (itinerary.legs.isNotEmpty()) {
                for (leg in itinerary.legs) {
                    val code = cleanTrainCode(leg.trainCode)
                    if (code.isNotBlank()) {
                        unitTrainCodes.add(code)
                        trainCounts[code] = (trainCounts[code] ?: 0) + 1
                        if (leg.trainName.isNotBlank() && code !in trainNames) {
                            trainNames[code] = leg.trainName.trim()
                        }
                        normalizeTrainCategory(code)?.let { cat ->
                            categoryCounts[cat] = (categoryCounts[cat] ?: 0) + 1
                        }
                    }
                    val carrierLbl = leg.carrier.shortLabel
                    carrierCounts[carrierLbl] = (carrierCounts[carrierLbl] ?: 0) + 1
                    fallbackCountryForCarrier(leg.carrier)?.let { fc ->
                        if (leg.allStops.none { it.lat != 0.0 && it.lon != 0.0 }) {
                            journeyCountries.add(fc)
                        }
                        if (fc != "Slovensko") journeyTouchesForeign = true
                    }

                    val activePts = leg.allStops.filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    if (activePts.isNotEmpty()) {
                        activePts.forEach { pt -> inspectLocation(pt.name, pt.lat, pt.lon, pt.isBorderPoint) }
                    } else if (graph != null) {
                        graph.findBestStop(leg.fromName)?.let { inspectLocation(leg.fromName, it.lat, it.lon) }
                        graph.findBestStop(leg.toName)?.let { inspectLocation(leg.toName, it.lat, it.lon) }
                    }
                }
            } else {
                for (t in unitTickets) {
                    val carrier = Carrier.fromId(t.carrierId)
                    carrierCounts[carrier.shortLabel] = (carrierCounts[carrier.shortLabel] ?: 0) + 1
                    fallbackCountryForCarrier(carrier)?.let { fc ->
                        journeyCountries.add(fc)
                        if (fc != "Slovensko") journeyTouchesForeign = true
                    }
                    if (graph != null) {
                        graph.findBestStop(t.origin)?.let { inspectLocation(t.origin, it.lat, it.lon) }
                        graph.findBestStop(t.destination)?.let { inspectLocation(t.destination, it.lat, it.lon) }
                    }
                    for (leg in t.legs) {
                        val code = cleanTrainCode(leg.train)
                        if (code.isNotBlank()) {
                            unitTrainCodes.add(code)
                            trainCounts[code] = (trainCounts[code] ?: 0) + 1
                            normalizeTrainCategory(code)?.let { cat ->
                                categoryCounts[cat] = (categoryCounts[cat] ?: 0) + 1
                            }
                        }
                    }
                }
            }

            if (journeyTouchesForeign) crossBorderCount++
            visitedCountrySet.addAll(journeyCountries)

            for (leg in itinerary.legs) {
                val pts = leg.allStops
                    .filter { it.isActiveSegment && it.lat != 0.0 && it.lon != 0.0 }
                    .map { it.lat to it.lon }
                if (pts.size >= 2) polylines.add(pts)
            }

            highlights.add(
                WrappedJourneyHighlight(
                    routeTitle = routeTitle,
                    date = unitDate,
                    distanceKm = unitKm,
                    totalMinutes = unitOnTrainMin + unitWaitingMin,
                    onTrainMinutes = unitOnTrainMin,
                    waitingMinutes = unitWaitingMin,
                    trainSummary = unitTrainCodes.distinct().joinToString(" › ")
                )
            )
        }

        val topStations = stationCounts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key }
            )
            .take(5)
            .map { (key, count) ->
                val bestLabel = stationDisplayVotes[key]?.maxByOrNull { it.value }?.key ?: key
                RankedStatItem(label = bestLabel, count = count)
            }

        val topTrains = trainCounts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key }
            )
            .take(5)
            .map { (code, count) ->
                RankedStatItem(
                    label = code,
                    count = count,
                    subtitle = trainNames[code].orEmpty()
                )
            }

        val measurableForLongest = highlights.filter { it.distanceKm > 0 || it.totalMinutes > 0 }
        val longestJourney = measurableForLongest
            .maxWithOrNull(
                compareBy<WrappedJourneyHighlight> { it.distanceKm }
                    .thenBy { it.totalMinutes }
                    .thenByDescending { it.date }
            )

        val shortestPool = measurableForLongest.filter { it.distanceKm > 0 }.ifEmpty { measurableForLongest }
        val shortestJourney = if (measurableForLongest.size >= 2) {
            shortestPool.minWithOrNull(
                compareBy<WrappedJourneyHighlight> { it.distanceKm }
                    .thenBy { it.totalMinutes }
                    .thenBy { it.date }
            )
        } else {
            null
        }

        val weekdayStats = strings.weekdays.map { (dow, shortLbl, fullLbl) ->
            WeekdayTravelStat(
                dayOfWeek = dow,
                shortLabel = shortLbl,
                fullLabel = fullLbl,
                journeyCount = weekdayCounts[dow] ?: 0
            )
        }
        val busiestWeekday = weekdayStats
            .filter { it.journeyCount > 0 }
            .maxByOrNull { it.journeyCount }

        val startYm = YearMonth.from(period.startDate)
        val endYm = YearMonth.from(period.endDate)
        val monthlyList = buildList {
            var cursor = startYm
            while (!cursor.isAfter(endYm)) {
                val (cnt, km) = monthCounts[cursor] ?: (0 to 0)
                val (shortM, fullM) = strings.months[cursor.month] ?: (cursor.month.name.take(3) to cursor.month.name)
                add(
                    MonthlyTravelStat(
                        yearMonth = cursor,
                        shortLabel = shortM,
                        fullLabel = "$fullM ${cursor.year}",
                        journeyCount = cnt,
                        distanceKm = km
                    )
                )
                cursor = cursor.plusMonths(1)
            }
        }
        val busiestMonth = monthlyList
            .filter { it.journeyCount > 0 }
            .maxWithOrNull(
                compareBy<MonthlyTravelStat> { it.distanceKm }
                    .thenBy { it.journeyCount }
            )

        val recordDay = dayRecords.entries
            .filter { it.value.first > 0 }
            .maxWithOrNull(
                compareBy<Map.Entry<LocalDate, Pair<Int, Int>>> { it.value.second }
                    .thenBy { it.value.first }
                    .thenBy { it.key }
            )
            ?.let { RecordDayStat(date = it.key, journeyCount = it.value.first, distanceKm = it.value.second) }

        val todStats = TimeOfDayBucket.entries.map { bucket ->
            TimeOfDayStat(bucket = bucket, journeyCount = todCounts[bucket] ?: 0)
        }
        val dominantTod = todStats
            .filter { it.journeyCount > 0 }
            .maxWithOrNull(
                compareBy<TimeOfDayStat> { it.journeyCount }
                    .thenBy { todMinutes[it.bucket] ?: 0 }
            )

        val locatedList = locatedStationsByKey.values.toList()
        val geoExtremes = if (locatedList.size >= 2) {
            GeoExtremes(
                north = locatedList.maxBy { it.lat },
                south = locatedList.minBy { it.lat },
                west = locatedList.minBy { it.lon },
                east = locatedList.maxBy { it.lon }
            )
        } else null

        val trainCategories = categoryCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { RankedStatItem(it.key, it.value) }
        val carriers = carrierCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { RankedStatItem(it.key, it.value) }
        val travelClasses = classCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { RankedStatItem(strings.localizeClass(it.key), it.value) }

        val avgKm = if (journeyUnits.isNotEmpty()) {
            (totalKm.toDouble() / journeyUnits.size).roundToInt()
        } else 0
        val avgSpeed = if (totalKm > 0 && totalOnTrainMinutes >= 10) {
            ((totalKm * 60.0) / totalOnTrainMinutes).roundToInt()
        } else null

        val sortedCountries = buildList {
            if ("Slovensko" in visitedCountrySet) add(strings.localizeCountry("Slovensko"))
            visitedCountrySet
                .filter { it != "Slovensko" }
                .map { strings.localizeCountry(it) }
                .sorted()
                .forEach { add(it) }
        }

        val personalSummary = PersonalStatsLogic.summarize(
            events = personalEvents,
            startDate = period.startDate,
            endDate = period.endDate
        )

        return CmeliakWrappedStats(
            period = period,
            totalJourneys = journeyUnits.size,
            totalTickets = travelTicketsWithDate.size,
            totalKm = totalKm,
            co2SavedKg = co2EligibleKm * 0.145,
            totalTravelMinutes = totalOnTrainMinutes + totalWaitingMinutes,
            onTrainMinutes = totalOnTrainMinutes,
            waitingMinutes = totalWaitingMinutes,
            topStations = topStations,
            topTrains = topTrains,
            longestJourney = longestJourney,
            shortestJourney = shortestJourney,
            weekdayStats = weekdayStats,
            busiestWeekday = busiestWeekday,
            personalStats = personalSummary,
            routePolylines = polylines,
            monthlyStats = monthlyList,
            busiestMonth = busiestMonth,
            recordDay = recordDay,
            timeOfDayStats = todStats,
            dominantTimeOfDay = dominantTod,
            earliestDeparture = earliestDepStat,
            latestArrival = latestArrStat,
            uniqueStationsCount = stationCounts.size,
            geoExtremes = geoExtremes,
            trainCategoryBreakdown = trainCategories,
            carrierBreakdown = carriers,
            travelClassBreakdown = travelClasses,
            directJourneysCount = directCount,
            transferJourneysCount = transferCount,
            totalTransfersCount = totalTransfers,
            longestLayover = longestLayoverStat,
            avgJourneyKm = avgKm,
            avgSpeedKmh = avgSpeed,
            crossBorderJourneysCount = crossBorderCount,
            visitedCountries = sortedCountries,
            spending = SpendingSummary(
                totalEur = totalEur,
                totalCzk = totalCzk,
                freeTicketsCount = freeTickets,
                paidTicketsCount = paidTickets
            )
        )
    }
}
