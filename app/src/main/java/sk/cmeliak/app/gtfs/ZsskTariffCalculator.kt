package sk.cmeliak.app.gtfs

import android.content.Context
import androidx.annotation.StringRes
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackGraph
import sk.cmeliak.app.trip.Carrier
import java.util.Locale
import kotlin.math.roundToInt

enum class ZsskDiscountProfile(
    val id: String,
    @StringRes val shortLabelRes: Int,
    @StringRes val fullLabelRes: Int,
    val shortLabel: String,
    val fullLabel: String
) {
    STANDARD(
        "standard",
        R.string.discount_profile_standard_short,
        R.string.discount_profile_standard_full,
        "Obyčajný",
        "Obyčajné cestovné (2. tr.)"
    ),
    STUDENT_HALF(
        "student",
        R.string.discount_profile_student_short,
        R.string.discount_profile_student_full,
        "Študent / 50 %",
        "Študent / žiak / Junior / ŤZP (50 %)"
    ),
    SENIOR(
        "senior",
        R.string.discount_profile_senior_short,
        R.string.discount_profile_senior_full,
        "Senior 62+",
        "Senior 62+ / dôchodca (50 %)"
    ),
    FREE(
        "free",
        R.string.discount_profile_free_short,
        R.string.discount_profile_free_full,
        "Bezplatne 100 %",
        "Bezplatná preprava (100 % zľava)"
    );

    companion object {
        private const val PREFS_NAME = "cmeliak_tariff_prefs"
        private const val KEY_DISCOUNT = "discount_profile"

        fun fromId(id: String?): ZsskDiscountProfile =
            entries.firstOrNull { it.id == id } ?: STANDARD

        fun load(context: Context): ZsskDiscountProfile {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return fromId(prefs.getString(KEY_DISCOUNT, STANDARD.id))
        }

        fun save(context: Context, profile: ZsskDiscountProfile) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DISCOUNT, profile.id)
                .apply()
        }
    }
}

data class TariffEstimate(
    val estimatedKm: Int,
    val estimatedPriceEur: Double?,
    val isFullyZssk: Boolean,
    val hasZsskLegs: Boolean,
    val discount: ZsskDiscountProfile
) {
    fun formatChipText(): String {
        val sk = Locale.forLanguageTag("sk-SK")
        if (!hasZsskLegs || estimatedPriceEur == null) {
            return "cca $estimatedKm km"
        }
        val priceStr = String.format(sk, "%.2f €", estimatedPriceEur)
        return when {
            discount == ZsskDiscountProfile.FREE && isFullyZssk -> "0,00 € • cca $estimatedKm km"
            !isFullyZssk -> "ZSSK ~$priceStr • cca $estimatedKm km"
            else -> "~$priceStr • cca $estimatedKm km"
        }
    }

    fun formatChipText(context: Context): String {
        val locale = Locale.getDefault()
        if (!hasZsskLegs || estimatedPriceEur == null) {
            return context.getString(R.string.tariff_chip_km_only, estimatedKm)
        }
        val priceStr = if (locale.language.equals("sk", ignoreCase = true) || locale.language.equals("cs", ignoreCase = true)) {
            String.format(locale, "%.2f €", estimatedPriceEur)
        } else {
            String.format(locale, "€%.2f", estimatedPriceEur)
        }
        return when {
            discount == ZsskDiscountProfile.FREE && isFullyZssk ->
                context.getString(R.string.tariff_chip_free_full, estimatedKm)
            !isFullyZssk ->
                context.getString(R.string.tariff_chip_partial_zssk, priceStr, estimatedKm)
            else ->
                context.getString(R.string.tariff_chip_full_zssk, priceStr, estimatedKm)
        }
    }

    fun formatAccessibleDescription(): String {
        val sk = Locale.forLanguageTag("sk-SK")
        if (!hasZsskLegs || estimatedPriceEur == null) {
            return "odhadovaná vzdialenosť približne $estimatedKm kilometrov"
        }
        val priceStr = String.format(sk, "%.2f eur", estimatedPriceEur)
        return "odhadovaná cena približne $priceStr, vzdialenosť približne $estimatedKm kilometrov"
    }

    fun formatAccessibleDescription(context: Context): String {
        if (!hasZsskLegs || estimatedPriceEur == null) {
            return context.getString(R.string.tariff_a11y_km_only, estimatedKm)
        }
        return context.getString(R.string.tariff_a11y_price_km, estimatedPriceEur, estimatedKm)
    }
}

/**
 * Deterministic Slovak rail distance & ZSSK 2nd-class tariff estimator (Cenník č. 1).
 * Uses physical track polyline length along the offline OSM rail graph when available,
 * falling back to Haversine polyline length with Slovak rail track curvature factor (1.16x),
 * and piecewise ZSSK kilometer tariff interpolation.
 */
object ZsskTariffCalculator {

    private const val RAIL_TORTUOSITY_FACTOR = 1.16

    // Official ZSSK 2nd-class ordinary fare reference table (km -> EUR)
    private val TARIFF_TABLE_2ND_CLASS: List<Pair<Int, Double>> = listOf(
        1 to 0.50,
        5 to 0.50,
        10 to 0.75,
        15 to 1.00,
        20 to 1.25,
        25 to 1.50,
        30 to 1.75,
        35 to 2.00,
        40 to 2.25,
        45 to 2.50,
        50 to 2.75,
        60 to 3.25,
        70 to 3.75,
        80 to 4.25,
        90 to 4.75,
        100 to 5.25,
        120 to 6.06,
        150 to 7.25,
        200 to 9.25,
        250 to 11.20,
        300 to 13.05,
        350 to 14.85,
        400 to 16.55,
        450 to 18.10,
        500 to 19.65
    )

    internal fun estimateRailMetersForLeg(
        leg: JourneyLeg.TrainLeg,
        railGraph: RailTrackGraph? = null
    ): Double {
        val orderedStops = ArrayList<Stop>(leg.intermediateStops.size + 2)
        orderedStops.add(leg.fromStop)
        for (st in leg.intermediateStops) {
            orderedStops.add(st.stop)
        }
        if (leg.intermediateStops.lastOrNull()?.stop?.id != leg.toStop.id) {
            orderedStops.add(leg.toStop)
        }
        val validStops = orderedStops.filter { it.lat != 0.0 && it.lon != 0.0 }
        var meters = 0.0
        for (i in 0 until validStops.lastIndex) {
            val a = validStops[i]
            val b = validStops[i + 1]
            if (a.id == b.id) continue
            val trackMeters = railGraph?.routeSegmentDistanceMeters(a.lat, a.lon, b.lat, b.lon)
            meters += trackMeters ?: (haversineMeters(a.lat, a.lon, b.lat, b.lon) * RAIL_TORTUOSITY_FACTOR)
        }
        return meters
    }

    fun estimateRailKmForLeg(
        leg: JourneyLeg.TrainLeg,
        railGraph: RailTrackGraph? = null
    ): Int {
        val km = (estimateRailMetersForLeg(leg, railGraph) / 1000.0).roundToInt()
        return km.coerceAtLeast(1)
    }

    fun estimateStandardPriceEur(km: Int): Double {
        val d = km.coerceAtLeast(1)
        if (d <= TARIFF_TABLE_2ND_CLASS.first().first) return TARIFF_TABLE_2ND_CLASS.first().second
        val last = TARIFF_TABLE_2ND_CLASS.last()
        if (d >= last.first) {
            val extra = (d - last.first) * 0.036
            return roundToFiveCents(last.second + extra)
        }
        for (i in 0 until TARIFF_TABLE_2ND_CLASS.lastIndex) {
            val (k0, p0) = TARIFF_TABLE_2ND_CLASS[i]
            val (k1, p1) = TARIFF_TABLE_2ND_CLASS[i + 1]
            if (d in k0..k1) {
                if (k1 == k0) return p0
                val t = (d - k0).toDouble() / (k1 - k0).toDouble()
                return roundToFiveCents(p0 + t * (p1 - p0))
            }
        }
        return last.second
    }

    fun estimatePriceEur(km: Int, discount: ZsskDiscountProfile): Double {
        val standard = estimateStandardPriceEur(km)
        return when (discount) {
            ZsskDiscountProfile.STANDARD -> standard
            ZsskDiscountProfile.STUDENT_HALF, ZsskDiscountProfile.SENIOR -> {
                // Round half-fare down/nearest cent cleanly
                ((standard * 50.0).roundToInt()) / 100.0
            }
            ZsskDiscountProfile.FREE -> 0.0
        }
    }

    fun estimateForJourney(
        journey: Journey,
        discount: ZsskDiscountProfile,
        railGraph: RailTrackGraph? = null
    ): TariffEstimate {
        val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
        if (trainLegs.isEmpty()) {
            return TariffEstimate(1, null, isFullyZssk = false, hasZsskLegs = false, discount = discount)
        }
        var totalMeters = 0.0
        var zsskMeters = 0.0
        var zsskLegs = 0
        for (leg in trainLegs) {
            val legMeters = estimateRailMetersForLeg(leg, railGraph)
            totalMeters += legMeters
            val carrier = Carrier.detect(leg.trip.route, leg.trainLabel, leg.trip.headsign)
            if (carrier == Carrier.ZSSK) {
                zsskMeters += legMeters
                zsskLegs++
            }
        }
        val totalKm = (totalMeters / 1000.0).roundToInt().coerceAtLeast(1)
        val zsskKm = (zsskMeters / 1000.0).roundToInt().coerceAtLeast(1)
        val hasZssk = zsskLegs > 0
        val fullyZssk = zsskLegs == trainLegs.size
        val price = if (hasZssk) estimatePriceEur(zsskKm, discount) else null
        return TariffEstimate(
            estimatedKm = totalKm,
            estimatedPriceEur = price,
            isFullyZssk = fullyZssk,
            hasZsskLegs = hasZssk,
            discount = discount
        )
    }

    private fun roundToFiveCents(value: Double): Double {
        return ((value * 20.0).roundToInt()) / 20.0
    }
}
