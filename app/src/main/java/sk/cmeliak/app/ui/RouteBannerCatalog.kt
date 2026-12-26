package sk.cmeliak.app.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.trip.Carrier

enum class BannerSeason {
    ANY,
    WINTER,
    SPRING_AUTUMN,
    SUMMER
}

enum class BannerTimeOfDay {
    ANY,
    DAY,
    SUNSET_TWILIGHT,
    NIGHT
}

enum class BannerTraction {
    ANY,
    DIESEL,
    ELECTRIC
}

enum class BannerServiceClass {
    LOCAL_BRANCH,
    DIESEL_LOCO,
    ELECTRIC_LOCAL,
    ELECTRIC_MAINLINE,
    EXPRESS_CORRIDOR,
    NEUTRAL
}

data class RouteBannerAsset(
    val id: String,
    @DrawableRes val drawableRes: Int,
    @StringRes val titleRes: Int,
    val title: String,
    val season: BannerSeason = BannerSeason.ANY,
    val timeOfDay: BannerTimeOfDay = BannerTimeOfDay.ANY,
    val traction: BannerTraction = BannerTraction.ANY,
    val serviceClass: BannerServiceClass = BannerServiceClass.NEUTRAL,
    val isHistoric: Boolean = false
) {
    fun localizedTitle(context: Context): String = context.getString(titleRes)
}

/**
 * Bank of stylized railway route illustrations shown in [RouteItineraryDialog].
 * Small banks rotate deterministically per trip across every asset; full banks hard-filter
 * by train service tier and traction first, then score by time of day and season.
 */
object RouteBannerCatalog {

    val entries: List<RouteBannerAsset> = listOf(
        RouteBannerAsset(
            id = "bardotky_winter",
            drawableRes = R.drawable.banner_rail_bardotky_winter,
            titleRes = R.string.banner_bardotky_winter,
            title = "Bardotky v zime",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "persing_163",
            drawableRes = R.drawable.banner_rail_persing_163,
            titleRes = R.string.banner_persing_163,
            title = "Peršing 163 na trati",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_MAINLINE
        ),
        RouteBannerAsset(
            id = "zvolen_812",
            drawableRes = R.drawable.banner_rail_zvolen_812,
            titleRes = R.string.banner_zvolen_812,
            title = "Motorák 812 vo Zvolene",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "vectron_383",
            drawableRes = R.drawable.banner_rail_vectron_383,
            titleRes = R.string.banner_vectron_383,
            title = "Vectron 383 na koridore",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "okuliarnik_754",
            drawableRes = R.drawable.banner_rail_okuliarnik_754,
            titleRes = R.string.banner_okuliarnik_754,
            title = "Okuliarnik 754 v mrazivom ráne",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "bageta_913",
            drawableRes = R.drawable.banner_rail_bageta_913,
            titleRes = R.string.banner_bageta_913,
            title = "Bageta 913 v údolí",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "zvolen_castle_757",
            drawableRes = R.drawable.banner_rail_zvolen_castle_757,
            titleRes = R.string.banner_zvolen_castle_757,
            title = "Okuliarnik 757 pod Zvolenským zámkom",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "motorak_812_summer",
            drawableRes = R.drawable.banner_rail_812_summer,
            titleRes = R.string.banner_motorak_812_summer,
            title = "Motorák 812 v zelenej doline",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "motorak_913_stop",
            drawableRes = R.drawable.banner_rail_913_summer_stop,
            titleRes = R.string.banner_motorak_913_stop,
            title = "Motorák 913 na letnej zastávke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "gorge_frost",
            drawableRes = R.drawable.banner_rail_gorge_frost,
            titleRes = R.string.banner_gorge_frost,
            title = "Vlak v zasneženej tiesňave",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "zvolen_754_sunset",
            drawableRes = R.drawable.banner_rail_zvolen_754_sunset,
            titleRes = R.string.banner_zvolen_754_sunset,
            title = "Okuliarnik 754 pri západe slnka",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "eso_362_blue_fog_night",
            drawableRes = R.drawable.banner_rail_eso_362_fog_night,
            titleRes = R.string.banner_eso_362_blue_fog_night,
            title = "Modré Eso 362 v nočnej hmle",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_MAINLINE
        ),
        RouteBannerAsset(
            id = "zilina_eso_362_night",
            drawableRes = R.drawable.banner_rail_zilina_eso_362_night,
            titleRes = R.string.banner_zilina_eso_362_night,
            title = "Eso 362 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_MAINLINE
        ),
        RouteBannerAsset(
            id = "zilina_banan_gorila_night",
            drawableRes = R.drawable.banner_rail_zilina_banan_gorila_night,
            titleRes = R.string.banner_zilina_banan_gorila_night,
            title = "Banán 151 a Gorila 350 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "zilina_vectron_night",
            drawableRes = R.drawable.banner_rail_zilina_vectron_night,
            titleRes = R.string.banner_zilina_vectron_night,
            title = "Vectron 193 a 151 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "foggy_night_tail_lights",
            drawableRes = R.drawable.banner_rail_foggy_night_tail_lights,
            titleRes = R.string.banner_foggy_night_tail_lights,
            title = "Odchádzajúci vlak v nočnej hmle",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ANY,
            serviceClass = BannerServiceClass.NEUTRAL
        ),
        RouteBannerAsset(
            id = "eso_362_platform",
            drawableRes = R.drawable.banner_rail_eso_362_platform,
            titleRes = R.string.banner_eso_362_platform,
            title = "Eso 362 pri príchode na nástupište",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_MAINLINE
        ),
        RouteBannerAsset(
            id = "zvolen_754_dispatch",
            drawableRes = R.drawable.banner_rail_zvolen_754_dispatch,
            titleRes = R.string.banner_zvolen_754_dispatch,
            title = "Výprava Okuliarnika 754 vo Zvolene",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "zvolen_754_golden_backlight",
            drawableRes = R.drawable.banner_rail_zvolen_754_golden_backlight,
            titleRes = R.string.banner_zvolen_754_golden_backlight,
            title = "Okuliarnik 754 vo Zvolene v protisvetle",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "zvolen_754_twilight_platform",
            drawableRes = R.drawable.banner_rail_zvolen_754_twilight_platform,
            titleRes = R.string.banner_zvolen_754_twilight_platform,
            title = "Okuliarnik 754 pri súmraku vo Zvolene",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "bageta_813_meadow_curve",
            drawableRes = R.drawable.banner_rail_bageta_813_meadow_curve,
            titleRes = R.string.banner_bageta_813_meadow_curve,
            title = "Bageta 813 v letnom oblúku",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "bageta_813_village_twilight",
            drawableRes = R.drawable.banner_rail_bageta_813_village_twilight,
            titleRes = R.string.banner_bageta_813_village_twilight,
            title = "Bageta 813 pri dedinskom kostole",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "motorak_812_overgrown_rails",
            drawableRes = R.drawable.banner_rail_motorak_812_overgrown_rails,
            titleRes = R.string.banner_motorak_812_overgrown_rails,
            title = "Motorák 812 na zarastenej lokálke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "motorak_812_branch_meadow",
            drawableRes = R.drawable.banner_rail_motorak_812_branch_meadow,
            titleRes = R.string.banner_motorak_812_branch_meadow,
            title = "Motorák 812 v zlatej tráve pri zastávke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "zilina_banan_151_dusk",
            drawableRes = R.drawable.banner_rail_zilina_banan_151_dusk,
            titleRes = R.string.banner_zilina_banan_151_dusk,
            title = "Banán 151 na stanici pri súmraku",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "zehlicka_210_yard",
            drawableRes = R.drawable.banner_rail_zehlicka_210_yard,
            titleRes = R.string.banner_zehlicka_210_yard,
            title = "Modrá Žehlička 210 v stanici",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_LOCAL,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "motorak_812_overcast",
            drawableRes = R.drawable.banner_rail_motorak_812_overcast,
            titleRes = R.string.banner_motorak_812_overcast,
            title = "Motorák 812 pod zamračenou oblohou",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "okuliarnik_757_dispatcher",
            drawableRes = R.drawable.banner_rail_okuliarnik_757_dispatcher,
            titleRes = R.string.banner_okuliarnik_757_dispatcher,
            title = "Okuliarnik 757 pri výprave v zlatom svetle",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "river_bridge_express",
            drawableRes = R.drawable.banner_rail_river_bridge_express,
            titleRes = R.string.banner_river_bridge_express,
            title = "Rýchlik na riečnom moste",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "historic_zehlicka_city",
            drawableRes = R.drawable.banner_rail_historic_zehlicka_city,
            titleRes = R.string.banner_historic_zehlicka_city,
            title = "Historická Žehlička v meste",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.ELECTRIC_LOCAL,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "vectron_switches_aerial",
            drawableRes = R.drawable.banner_rail_vectron_switches_aerial,
            titleRes = R.string.banner_vectron_switches_aerial,
            title = "Vectron na koľajových výhybkách",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "vectron_peach_sunset",
            drawableRes = R.drawable.banner_rail_vectron_peach_sunset,
            titleRes = R.string.banner_vectron_peach_sunset,
            title = "Vectron pri západe slnka na nástupišti",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "okuliarnik_754_mountain_station",
            drawableRes = R.drawable.banner_rail_okuliarnik_754_mountain_station,
            titleRes = R.string.banner_okuliarnik_754_mountain_station,
            title = "Okuliarnik 754 pod letnými horami",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO
        ),
        RouteBannerAsset(
            id = "okuliarnik_753_stone_bridge",
            drawableRes = R.drawable.banner_rail_okuliarnik_753_stone_bridge,
            titleRes = R.string.banner_okuliarnik_753_stone_bridge,
            title = "Okuliarnik 753 na kamennom moste",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "zvolen_castle_812",
            drawableRes = R.drawable.banner_rail_zvolen_castle_812,
            titleRes = R.string.banner_zvolen_castle_812,
            title = "Motorák 812 pod Zvolenským zámkom",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.LOCAL_BRANCH
        ),
        RouteBannerAsset(
            id = "okuliarnik_753_rural_branch",
            drawableRes = R.drawable.banner_rail_okuliarnik_753_rural_branch,
            titleRes = R.string.banner_okuliarnik_753_rural_branch,
            title = "Okuliarnik 753 na vidieckej trati",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO,
            isHistoric = true
        ),
        RouteBannerAsset(
            id = "vectron_white_city_station",
            drawableRes = R.drawable.banner_rail_vectron_white_city_station,
            titleRes = R.string.banner_vectron_white_city_station,
            title = "Biely Vectron na mestskej stanici",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC,
            serviceClass = BannerServiceClass.EXPRESS_CORRIDOR
        ),
        RouteBannerAsset(
            id = "okuliarnik_757_night_dispatch",
            drawableRes = R.drawable.banner_rail_okuliarnik_757_night_dispatch,
            titleRes = R.string.banner_okuliarnik_757_night_dispatch,
            title = "Okuliarnik 757 pri nočnej výprave",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.DIESEL,
            serviceClass = BannerServiceClass.DIESEL_LOCO,
            isHistoric = false
        )
    )

    internal enum class TripServiceProfile {
        LONG_DISTANCE_EXPRESS,
        FAST_ELECTRIC,
        FAST_DIESEL,
        LOCAL_ELECTRIC,
        LOCAL_RURAL,
        UNKNOWN
    }

    private val DIESEL_CORRIDOR_TOKENS = setOf(
        "prievidza", "topolcany", "partizanske", "nitra", "lucenec", "filakovo",
        "rimavska sobota", "roznava", "plesivec", "brezno", "tisovec", "cervena skala",
        "kremnica", "horna stubna", "turcianske teplice"
    )

    private val ELECTRIC_CORRIDOR_HUBS = setOf(
        "bratislava", "pezinok", "trnava", "leopoldov", "piestany", "nove mesto nad vahom",
        "trencin", "puchov", "povazska bystrica", "zilina", "vrutky", "ruzomberok",
        "liptovsky mikulas", "poprad", "spisska nova ves", "kysak", "kosice", "presov",
        "kuty", "malacky", "senec", "galanta", "sala", "nove zamky", "sturovo", "cadca"
    )

    private val SUMMARY_KM_REGEX = Regex("""(\d+)\s*km""", RegexOption.IGNORE_CASE)

    val regularEntries: List<RouteBannerAsset> = entries.filterNot { it.isHistoric }

    val historicEntries: List<RouteBannerAsset> = entries.filter { it.isHistoric }

    private val HISTORIC_KEYWORDS = listOf(
        "nostalg", "historick", "parny", "kometa", "trojca", "albatros", "papagaj"
    )

    private val HISTORIC_AGENCY_TOKENS = listOf(
        "zmsr", "vvuz", "trez", "historick"
    )

    private val ELECTRIC_HISTORIC_KEYWORDS = listOf(
        "elektrick", "kometa", "trojca", "tez", "zehlicka", "trez", "bobina", "e499", "emu"
    )

    private val SPECIAL_HISTORIC_PREFIX_REGEX = Regex("""^\s*(?:MOs|MR|MEx|MSp)\b""", RegexOption.IGNORE_CASE)

    internal fun isHistoricItinerary(model: ItineraryModel): Boolean {
        for (leg in model.legs) {
            val trainNorm = normalizeSk("${leg.trainCode} ${leg.trainName}")
            val agencyNorm = normalizeSk(leg.agencyName)
            val isRegularKzcS34 = leg.carrier == Carrier.KZC &&
                (trainNorm.contains("s34") || trainNorm.contains("s 34"))
            if (leg.carrier.isHistoric && !isRegularKzcS34) return true
            if (HISTORIC_AGENCY_TOKENS.any { agencyNorm.contains(it) }) return true
            val isRegularMainlineCarrier = leg.carrier == Carrier.ZSSK ||
                leg.carrier == Carrier.CD ||
                leg.carrier == Carrier.REGIOJET ||
                leg.carrier == Carrier.LEO_EXPRESS ||
                leg.carrier == Carrier.ARRIVA
            if (SPECIAL_HISTORIC_PREFIX_REGEX.containsMatchIn(leg.trainCode) && !isRegularMainlineCarrier) {
                return true
            }
            if (HISTORIC_KEYWORDS.any { trainNorm.contains(it) }) return true
        }
        return false
    }

    internal fun selectHistoricBanner(
        model: ItineraryModel,
        pool: List<RouteBannerAsset>
    ): RouteBannerAsset {
        require(pool.isNotEmpty()) { "Historic route banner pool must not be empty" }
        val domLeg = dominantLeg(model)
        val firstTrain = (domLeg?.trainCode ?: model.legs.firstOrNull()?.trainCode)?.trim().orEmpty()
        val seed = "${model.routeTitle.trim()}|${model.tripDate}|$firstTrain"
        val hash = stableHash(seed)

        val tripSeason = seasonForMonth(model.tripDate.monthValue)
        val tripHour = parseDepartureHour(domLeg?.depTime)
            ?: parseDepartureHour(model.legs.firstOrNull()?.depTime)
            ?: model.arrivalHour
        val tripTime = timeOfDayForHour(tripHour)

        val contextNorm = normalizeSk(
            buildString {
                append(model.routeTitle)
                model.legs.forEach { leg ->
                    append(' ')
                    append(leg.trainCode)
                    append(' ')
                    append(leg.trainName)
                    append(' ')
                    append(leg.agencyName)
                }
            }
        )
        val prefersElectric = model.legs.any { it.carrier == Carrier.TREZ } ||
            ELECTRIC_HISTORIC_KEYWORDS.any { contextNorm.contains(it) }

        val scored = pool.map { asset ->
            var score = 0
            if (asset.season == tripSeason) {
                score += 4
            } else if (asset.season == BannerSeason.ANY) {
                score += 2
            }
            if (asset.timeOfDay == tripTime || asset.timeOfDay == BannerTimeOfDay.ANY) {
                score += 3
            } else if (tripTime == BannerTimeOfDay.NIGHT && asset.timeOfDay == BannerTimeOfDay.SUNSET_TWILIGHT) {
                score += 1
            }
            if (prefersElectric) {
                if (asset.traction == BannerTraction.ELECTRIC) score += 3
            } else {
                if (asset.traction == BannerTraction.DIESEL) score += 1
            }
            asset to score
        }

        val maxScore = scored.maxOf { it.second }
        val exactMax = scored.filter { it.second == maxScore }.map { it.first }
        val topCandidates = if (exactMax.size >= 2) {
            exactMax
        } else {
            scored.filter { it.second >= maxScore - 1 }.map { it.first }
        }
        return topCandidates[Math.floorMod(hash, topCandidates.size)]
    }

    fun selectBanner(model: ItineraryModel): RouteBannerAsset {
        if (isHistoricItinerary(model) && historicEntries.isNotEmpty()) {
            return selectHistoricBanner(model, historicEntries)
        }
        return selectBannerFromPool(model, regularEntries)
    }

    internal fun selectBannerFromPool(
        model: ItineraryModel,
        pool: List<RouteBannerAsset>
    ): RouteBannerAsset {
        require(pool.isNotEmpty()) { "Route banner pool must not be empty" }

        val domLeg = dominantLeg(model)
        val firstTrain = (domLeg?.trainCode ?: model.legs.firstOrNull()?.trainCode)?.trim().orEmpty()
        val seed = "${model.routeTitle.trim()}|${model.tripDate}|$firstTrain"
        val hash = stableHash(seed)

        if (pool.size <= 4) {
            val idx = Math.floorMod(hash, pool.size)
            return pool[idx]
        }

        val tripSeason = seasonForMonth(model.tripDate.monthValue)
        val tripHour = parseDepartureHour(domLeg?.depTime)
            ?: parseDepartureHour(model.legs.firstOrNull()?.depTime)
            ?: model.arrivalHour
        val tripTime = timeOfDayForHour(tripHour)
        val profile = classifyTripProfile(model, domLeg)

        val classWeights = classWeightsForProfile(profile, tripTime)
        val filteredPool = if (classWeights.isNotEmpty()) {
            val matched = pool.filter { it.serviceClass in classWeights }
            if (matched.isNotEmpty()) matched else pool
        } else {
            pool
        }

        val scored = filteredPool.map { asset ->
            var score = classWeights[asset.serviceClass] ?: 0
            if (asset.timeOfDay == tripTime || asset.timeOfDay == BannerTimeOfDay.ANY) {
                score += 5
            } else if (tripTime == BannerTimeOfDay.NIGHT && asset.timeOfDay == BannerTimeOfDay.SUNSET_TWILIGHT) {
                score += 2
            }
            if (asset.season == tripSeason) {
                score += 3
            } else if (asset.season == BannerSeason.ANY) {
                score += 2
            }
            asset to score
        }

        val maxScore = scored.maxOf { it.second }
        val exactMax = scored.filter { it.second == maxScore }.map { it.first }
        val topCandidates = if (exactMax.size >= 3) {
            exactMax
        } else {
            scored.filter { it.second >= maxScore - 1 }.map { it.first }
        }

        val idx = Math.floorMod(hash, topCandidates.size)
        return topCandidates[idx]
    }

    internal fun dominantLeg(model: ItineraryModel): ItineraryLegModel? {
        if (model.legs.isEmpty()) return null
        return model.legs.maxWithOrNull(
            compareBy<ItineraryLegModel> { it.durationMinutes ?: -1 }
                .thenBy { tierRank(it.trainCode, it.carrier) }
        )
    }

    private fun tierRank(trainCode: String, carrier: Carrier): Int {
        if (carrier == Carrier.REGIOJET || carrier == Carrier.LEO_EXPRESS) return 4
        val prefix = trainCodePrefix(trainCode)
        return when (prefix) {
            "SC", "IC", "EC", "EN", "EX", "RJ", "RJX", "LE", "NJ" -> 4
            "R", "RR", "RRR", "REX", "ZR" -> 3
            "OS" -> 1
            else -> 2
        }
    }

    private fun trainCodePrefix(trainCode: String): String {
        val m = Regex("""^\s*([A-Za-z]+)""").find(trainCode) ?: return ""
        return m.groupValues[1].uppercase()
    }

    internal fun classifyTripProfile(
        model: ItineraryModel,
        domLeg: ItineraryLegModel?
    ): TripServiceProfile {
        val carrier = domLeg?.carrier ?: Carrier.ZSSK
        if (carrier == Carrier.REGIOJET || carrier == Carrier.LEO_EXPRESS) {
            return TripServiceProfile.LONG_DISTANCE_EXPRESS
        }
        val prefix = trainCodePrefix(domLeg?.trainCode.orEmpty())
        when (prefix) {
            "SC", "IC", "EC", "EN", "EX", "RJ", "RJX", "LE", "NJ" -> {
                return TripServiceProfile.LONG_DISTANCE_EXPRESS
            }
            "R", "RR", "RRR", "REX", "ZR" -> {
                val contextText = buildRouteContextText(model, domLeg)
                val isDiesel = DIESEL_CORRIDOR_TOKENS.any { tok -> containsStationToken(contextText, tok) } ||
                    (
                        containsStationToken(contextText, "banska bystrica") &&
                            listOf("zvolen", "zilina", "vrutky", "margecany").any {
                                containsStationToken(contextText, it)
                            }
                        )
                return if (isDiesel) TripServiceProfile.FAST_DIESEL else TripServiceProfile.FAST_ELECTRIC
            }
            "OS" -> {
                val (fromEndpoint, toEndpoint) = extractEndpointsForProfile(model, domLeg)
                val bothElectricHubs = isElectricHub(fromEndpoint) && isElectricHub(toEndpoint)
                return if (bothElectricHubs) TripServiceProfile.LOCAL_ELECTRIC else TripServiceProfile.LOCAL_RURAL
            }
            else -> {
                val km = SUMMARY_KM_REGEX.find(model.summaryRight)?.groupValues?.getOrNull(1)?.toIntOrNull()
                return when {
                    km != null && km >= 120 -> TripServiceProfile.FAST_ELECTRIC
                    km != null && km in 1..45 -> TripServiceProfile.LOCAL_RURAL
                    else -> TripServiceProfile.UNKNOWN
                }
            }
        }
    }

    private fun classWeightsForProfile(
        profile: TripServiceProfile,
        tripTime: BannerTimeOfDay
    ): Map<BannerServiceClass, Int> = when (profile) {
        TripServiceProfile.LONG_DISTANCE_EXPRESS -> buildMap {
            put(BannerServiceClass.EXPRESS_CORRIDOR, 4)
            put(BannerServiceClass.ELECTRIC_MAINLINE, 3)
            if (tripTime == BannerTimeOfDay.NIGHT) put(BannerServiceClass.NEUTRAL, 1)
        }
        TripServiceProfile.FAST_ELECTRIC -> buildMap {
            put(BannerServiceClass.ELECTRIC_MAINLINE, 4)
            put(BannerServiceClass.EXPRESS_CORRIDOR, 4)
            if (tripTime == BannerTimeOfDay.NIGHT) put(BannerServiceClass.NEUTRAL, 1)
        }
        TripServiceProfile.FAST_DIESEL -> buildMap {
            put(BannerServiceClass.DIESEL_LOCO, 4)
            if (tripTime == BannerTimeOfDay.NIGHT) put(BannerServiceClass.NEUTRAL, 2)
        }
        TripServiceProfile.LOCAL_ELECTRIC -> buildMap {
            put(BannerServiceClass.ELECTRIC_LOCAL, 4)
            put(BannerServiceClass.ELECTRIC_MAINLINE, 3)
            put(BannerServiceClass.LOCAL_BRANCH, 2)
            if (tripTime == BannerTimeOfDay.NIGHT) put(BannerServiceClass.NEUTRAL, 2)
        }
        TripServiceProfile.LOCAL_RURAL -> buildMap {
            put(BannerServiceClass.LOCAL_BRANCH, 4)
            put(BannerServiceClass.DIESEL_LOCO, 3)
            if (tripTime == BannerTimeOfDay.NIGHT) put(BannerServiceClass.NEUTRAL, 3)
        }
        TripServiceProfile.UNKNOWN -> emptyMap()
    }

    private fun buildRouteContextText(model: ItineraryModel, domLeg: ItineraryLegModel?): String =
        normalizeSk(
            buildString {
                append(model.routeTitle)
                if (domLeg != null) {
                    append(' ')
                    append(domLeg.fromName)
                    append(' ')
                    append(domLeg.toName)
                    append(' ')
                    append(domLeg.finalTerminal)
                    for (stop in domLeg.allStops) {
                        append(' ')
                        append(stop.name)
                    }
                }
            }
        )

    private fun extractEndpointsForProfile(model: ItineraryModel, domLeg: ItineraryLegModel?): Pair<String, String> {
        if (domLeg != null && domLeg.fromName.isNotBlank() && domLeg.toName.isNotBlank()) {
            return normalizeSk(domLeg.fromName) to normalizeSk(domLeg.toName)
        }
        val parts = model.routeTitle.split(Regex("""\s*(?:->|→|–|-)\s*"""), limit = 2)
        return if (parts.size == 2) {
            normalizeSk(parts[0]) to normalizeSk(parts[1])
        } else {
            "" to ""
        }
    }

    private fun isElectricHub(normalizedStation: String): Boolean {
        if (normalizedStation.isBlank()) return false
        return ELECTRIC_CORRIDOR_HUBS.any { hub ->
            normalizedStation == hub ||
                normalizedStation.startsWith("$hub ") ||
                containsStationToken(normalizedStation, hub)
        }
    }

    private fun containsStationToken(haystack: String, token: String): Boolean {
        if (haystack.isBlank() || token.isBlank()) return false
        return Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""").containsMatchIn(haystack)
    }

    internal fun stableHash(input: String): Int {
        var h = 0x811C9DC5.toInt()
        for (ch in input) {
            h = h xor ch.code
            h *= 0x01000193
        }
        return h and 0x7FFFFFFF
    }

    private fun seasonForMonth(month: Int): BannerSeason = when (month) {
        12, 1, 2 -> BannerSeason.WINTER
        6, 7, 8 -> BannerSeason.SUMMER
        else -> BannerSeason.SPRING_AUTUMN
    }

    private fun parseDepartureHour(depTime: String?): Int? {
        val raw = depTime?.trim().orEmpty()
        val colonIdx = raw.indexOf(':')
        if (colonIdx <= 0) return null
        return raw.substring(0, colonIdx).toIntOrNull()?.coerceIn(0, 23)
    }

    private fun timeOfDayForHour(hour: Int): BannerTimeOfDay = when (hour) {
        in 7..15 -> BannerTimeOfDay.DAY
        in 16..19, in 5..6 -> BannerTimeOfDay.SUNSET_TWILIGHT
        else -> BannerTimeOfDay.NIGHT
    }
}
