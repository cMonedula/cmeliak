package sk.cmeliak.app.gtfs

import android.content.Context
import sk.cmeliak.app.R
import java.util.Locale
import kotlin.math.abs

data class ResolvedHistoricFare(
    val currency: String,
    val isFree: Boolean,
    val matchedTier: HistoricFareTier?,
    val oneWayPrice: Double?,
    val roundTripPrice: Double?,
    val fellBackFromProfile: ZsskDiscountProfile? = null,
    val standardDiscountsApply: Boolean = false
)

/**
 * Matches user-selected discount profiles strictly against club-defined historic fares.
 * Never fabricates 50% or 100% discounts when the operator does not offer them.
 */
object HistoricFareResolver {

    fun resolve(
        fare: HistoricEventFare,
        profile: ZsskDiscountProfile
    ): ResolvedHistoricFare {
        if (fare.isFree) {
            return ResolvedHistoricFare(
                currency = fare.currency,
                isFree = true,
                matchedTier = null,
                oneWayPrice = 0.0,
                roundTripPrice = 0.0,
                fellBackFromProfile = null,
                standardDiscountsApply = fare.standardDiscountsApply
            )
        }

        val usableTiers = fare.tiers.filter {
            it.price != null || it.roundTripPrice != null || it.category == HistoricFareCategory.FREE
        }
        val adultOrFirst = usableTiers.firstOrNull { it.category == HistoricFareCategory.ADULT }
            ?: usableTiers.firstOrNull { it.category != HistoricFareCategory.FREE }
            ?: usableTiers.firstOrNull()

        fun resolvedFromTier(
            tier: HistoricFareTier?,
            fellBackFrom: ZsskDiscountProfile?
        ): ResolvedHistoricFare {
            val tierIsFree = tier?.category == HistoricFareCategory.FREE ||
                (tier?.price != null && tier.price == 0.0 && tier.roundTripPrice == null)
            return ResolvedHistoricFare(
                currency = fare.currency,
                isFree = tierIsFree,
                matchedTier = tier,
                oneWayPrice = tier?.price ?: if (tierIsFree) 0.0 else null,
                roundTripPrice = tier?.roundTripPrice,
                fellBackFromProfile = fellBackFrom,
                standardDiscountsApply = fare.standardDiscountsApply
            )
        }

        return when (profile) {
            ZsskDiscountProfile.STANDARD -> resolvedFromTier(adultOrFirst, fellBackFrom = null)
            ZsskDiscountProfile.STUDENT_HALF -> {
                val exact = usableTiers.firstOrNull { it.category == HistoricFareCategory.STUDENT }
                    ?: usableTiers.firstOrNull { it.category == HistoricFareCategory.REDUCED }
                if (exact != null) {
                    resolvedFromTier(exact, fellBackFrom = null)
                } else {
                    resolvedFromTier(adultOrFirst, fellBackFrom = ZsskDiscountProfile.STUDENT_HALF)
                }
            }
            ZsskDiscountProfile.SENIOR -> {
                val exact = usableTiers.firstOrNull { it.category == HistoricFareCategory.SENIOR }
                    ?: usableTiers.firstOrNull { it.category == HistoricFareCategory.REDUCED }
                if (exact != null) {
                    resolvedFromTier(exact, fellBackFrom = null)
                } else {
                    resolvedFromTier(adultOrFirst, fellBackFrom = ZsskDiscountProfile.SENIOR)
                }
            }
            ZsskDiscountProfile.FREE -> {
                if (fare.standardDiscountsApply) {
                    ResolvedHistoricFare(
                        currency = fare.currency,
                        isFree = true,
                        matchedTier = usableTiers.firstOrNull { it.category == HistoricFareCategory.FREE },
                        oneWayPrice = 0.0,
                        roundTripPrice = 0.0,
                        fellBackFromProfile = null,
                        standardDiscountsApply = true
                    )
                } else {
                    val fallbackTier = usableTiers.firstOrNull { it.category == HistoricFareCategory.ADULT }
                        ?: usableTiers.firstOrNull { it.category == HistoricFareCategory.REDUCED }
                        ?: adultOrFirst
                    resolvedFromTier(fallbackTier, fellBackFrom = ZsskDiscountProfile.FREE)
                }
            }
        }
    }

    fun formatAmount(
        amount: Double,
        currency: String,
        locale: Locale = Locale.getDefault()
    ): String {
        val normCur = if (currency.equals("CZK", ignoreCase = true)) "CZK" else "EUR"
        val isSkOrCs = locale.language.equals("sk", ignoreCase = true) ||
            locale.language.equals("cs", ignoreCase = true)
        return if (normCur == "CZK") {
            val isWhole = abs(amount - amount.toLong().toDouble()) < 1e-6
            val num = if (isWhole) {
                amount.toLong().toString()
            } else {
                String.format(locale, "%.2f", amount)
            }
            if (isSkOrCs) "$num Kč" else "$num CZK"
        } else {
            if (isSkOrCs) {
                String.format(locale, "%.2f €", amount)
            } else {
                String.format(locale, "€%.2f", amount)
            }
        }
    }

    fun tierDisplayLabel(context: Context, tier: HistoricFareTier): String =
        tier.label.ifBlank { context.getString(tier.category.defaultLabelRes) }

    fun findMatchingEvent(
        journey: Journey,
        eventsById: Map<String, HistoricCatalogEvent>
    ): HistoricCatalogEvent? {
        if (eventsById.isEmpty()) return null
        for (leg in journey.legs) {
            if (leg !is JourneyLeg.TrainLeg) continue
            val eventId = HistoricCatalogEvent.extractEventIdFromTripId(leg.trip.id) ?: continue
            eventsById[eventId]?.let { return it }
        }
        return null
    }
}
