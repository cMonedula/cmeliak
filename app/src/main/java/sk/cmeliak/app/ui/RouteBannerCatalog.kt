package sk.cmeliak.app.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import sk.cmeliak.app.R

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

data class RouteBannerAsset(
    val id: String,
    @DrawableRes val drawableRes: Int,
    @StringRes val titleRes: Int,
    val title: String,
    val season: BannerSeason = BannerSeason.ANY,
    val timeOfDay: BannerTimeOfDay = BannerTimeOfDay.ANY,
    val traction: BannerTraction = BannerTraction.ANY
) {
    fun localizedTitle(context: Context): String = context.getString(titleRes)
}

/**
 * Bank of stylized railway route illustrations shown in [RouteItineraryDialog].
 * Small banks rotate deterministically per trip across every asset; once 5+ illustrations
 * are present, trips automatically prefer matching season, daylight, and traction.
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
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "persing_163",
            drawableRes = R.drawable.banner_rail_persing_163,
            titleRes = R.string.banner_persing_163,
            title = "Peršing 163 na trati",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zvolen_812",
            drawableRes = R.drawable.banner_rail_zvolen_812,
            titleRes = R.string.banner_zvolen_812,
            title = "Motorák 812 vo Zvolene",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "vectron_383",
            drawableRes = R.drawable.banner_rail_vectron_383,
            titleRes = R.string.banner_vectron_383,
            title = "Vectron 383 na koridore",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "okuliarnik_754",
            drawableRes = R.drawable.banner_rail_okuliarnik_754,
            titleRes = R.string.banner_okuliarnik_754,
            title = "Okuliarnik 754 v mrazivom ráne",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "bageta_913",
            drawableRes = R.drawable.banner_rail_bageta_913,
            titleRes = R.string.banner_bageta_913,
            title = "Bageta 913 v údolí",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "zvolen_castle_757",
            drawableRes = R.drawable.banner_rail_zvolen_castle_757,
            titleRes = R.string.banner_zvolen_castle_757,
            title = "Okuliarnik 757 pod Zvolenským zámkom",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "motorak_812_summer",
            drawableRes = R.drawable.banner_rail_812_summer,
            titleRes = R.string.banner_motorak_812_summer,
            title = "Motorák 812 v zelenej doline",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "motorak_913_stop",
            drawableRes = R.drawable.banner_rail_913_summer_stop,
            titleRes = R.string.banner_motorak_913_stop,
            title = "Motorák 913 na letnej zastávke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "gorge_frost",
            drawableRes = R.drawable.banner_rail_gorge_frost,
            titleRes = R.string.banner_gorge_frost,
            title = "Vlak v zasneženej tiesňave",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "zvolen_754_sunset",
            drawableRes = R.drawable.banner_rail_zvolen_754_sunset,
            titleRes = R.string.banner_zvolen_754_sunset,
            title = "Okuliarnik 754 pri západe slnka",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "eso_362_blue_fog_night",
            drawableRes = R.drawable.banner_rail_eso_362_fog_night,
            titleRes = R.string.banner_eso_362_blue_fog_night,
            title = "Modré Eso 362 v nočnej hmle",
            season = BannerSeason.WINTER,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zilina_eso_362_night",
            drawableRes = R.drawable.banner_rail_zilina_eso_362_night,
            titleRes = R.string.banner_zilina_eso_362_night,
            title = "Eso 362 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zilina_banan_gorila_night",
            drawableRes = R.drawable.banner_rail_zilina_banan_gorila_night,
            titleRes = R.string.banner_zilina_banan_gorila_night,
            title = "Banán 151 a Gorila 350 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zilina_vectron_night",
            drawableRes = R.drawable.banner_rail_zilina_vectron_night,
            titleRes = R.string.banner_zilina_vectron_night,
            title = "Vectron 193 a 151 v nočnej Žiline",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "foggy_night_tail_lights",
            drawableRes = R.drawable.banner_rail_foggy_night_tail_lights,
            titleRes = R.string.banner_foggy_night_tail_lights,
            title = "Odchádzajúci vlak v nočnej hmle",
            season = BannerSeason.ANY,
            timeOfDay = BannerTimeOfDay.NIGHT,
            traction = BannerTraction.ANY
        ),
        RouteBannerAsset(
            id = "eso_362_platform",
            drawableRes = R.drawable.banner_rail_eso_362_platform,
            titleRes = R.string.banner_eso_362_platform,
            title = "Eso 362 pri príchode na nástupište",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zvolen_754_dispatch",
            drawableRes = R.drawable.banner_rail_zvolen_754_dispatch,
            titleRes = R.string.banner_zvolen_754_dispatch,
            title = "Výprava Okuliarnika 754 vo Zvolene",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "zvolen_754_golden_backlight",
            drawableRes = R.drawable.banner_rail_zvolen_754_golden_backlight,
            titleRes = R.string.banner_zvolen_754_golden_backlight,
            title = "Okuliarnik 754 vo Zvolene v protisvetle",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "zvolen_754_twilight_platform",
            drawableRes = R.drawable.banner_rail_zvolen_754_twilight_platform,
            titleRes = R.string.banner_zvolen_754_twilight_platform,
            title = "Okuliarnik 754 pri súmraku vo Zvolene",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "bageta_813_meadow_curve",
            drawableRes = R.drawable.banner_rail_bageta_813_meadow_curve,
            titleRes = R.string.banner_bageta_813_meadow_curve,
            title = "Bageta 813 v letnom oblúku",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "bageta_813_village_twilight",
            drawableRes = R.drawable.banner_rail_bageta_813_village_twilight,
            titleRes = R.string.banner_bageta_813_village_twilight,
            title = "Bageta 813 pri dedinskom kostole",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "motorak_812_overgrown_rails",
            drawableRes = R.drawable.banner_rail_motorak_812_overgrown_rails,
            titleRes = R.string.banner_motorak_812_overgrown_rails,
            title = "Motorák 812 na zarastenej lokálke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "motorak_812_branch_meadow",
            drawableRes = R.drawable.banner_rail_motorak_812_branch_meadow,
            titleRes = R.string.banner_motorak_812_branch_meadow,
            title = "Motorák 812 v zlatej tráve pri zastávke",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "zilina_banan_151_dusk",
            drawableRes = R.drawable.banner_rail_zilina_banan_151_dusk,
            titleRes = R.string.banner_zilina_banan_151_dusk,
            title = "Banán 151 na stanici pri súmraku",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "zehlicka_210_yard",
            drawableRes = R.drawable.banner_rail_zehlicka_210_yard,
            titleRes = R.string.banner_zehlicka_210_yard,
            title = "Modrá Žehlička 210 v stanici",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "motorak_812_overcast",
            drawableRes = R.drawable.banner_rail_motorak_812_overcast,
            titleRes = R.string.banner_motorak_812_overcast,
            title = "Motorák 812 pod zamračenou oblohou",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "okuliarnik_757_dispatcher",
            drawableRes = R.drawable.banner_rail_okuliarnik_757_dispatcher,
            titleRes = R.string.banner_okuliarnik_757_dispatcher,
            title = "Okuliarnik 757 pri výprave v zlatom svetle",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.DIESEL
        ),
        RouteBannerAsset(
            id = "river_bridge_express",
            drawableRes = R.drawable.banner_rail_river_bridge_express,
            titleRes = R.string.banner_river_bridge_express,
            title = "Rýchlik na riečnom moste",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "historic_zehlicka_city",
            drawableRes = R.drawable.banner_rail_historic_zehlicka_city,
            titleRes = R.string.banner_historic_zehlicka_city,
            title = "Historická Žehlička v meste",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "vectron_switches_aerial",
            drawableRes = R.drawable.banner_rail_vectron_switches_aerial,
            titleRes = R.string.banner_vectron_switches_aerial,
            title = "Vectron na koľajových výhybkách",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "vectron_peach_sunset",
            drawableRes = R.drawable.banner_rail_vectron_peach_sunset,
            titleRes = R.string.banner_vectron_peach_sunset,
            title = "Vectron pri západe slnka na nástupišti",
            season = BannerSeason.SPRING_AUTUMN,
            timeOfDay = BannerTimeOfDay.SUNSET_TWILIGHT,
            traction = BannerTraction.ELECTRIC
        ),
        RouteBannerAsset(
            id = "okuliarnik_754_mountain_station",
            drawableRes = R.drawable.banner_rail_okuliarnik_754_mountain_station,
            titleRes = R.string.banner_okuliarnik_754_mountain_station,
            title = "Okuliarnik 754 pod letnými horami",
            season = BannerSeason.SUMMER,
            timeOfDay = BannerTimeOfDay.DAY,
            traction = BannerTraction.DIESEL
        )
    )

    fun selectBanner(model: ItineraryModel): RouteBannerAsset =
        selectBannerFromPool(model, entries)

    internal fun selectBannerFromPool(
        model: ItineraryModel,
        pool: List<RouteBannerAsset>
    ): RouteBannerAsset {
        require(pool.isNotEmpty()) { "Route banner pool must not be empty" }

        val firstTrain = model.legs.firstOrNull()?.trainCode?.trim().orEmpty()
        val seed = "${model.routeTitle.trim()}|${model.tripDate}|$firstTrain"
        val hash = stableHash(seed)

        if (pool.size <= 4) {
            val idx = Math.floorMod(hash, pool.size)
            return pool[idx]
        }

        val tripSeason = seasonForMonth(model.tripDate.monthValue)
        val tripHour = parseDepartureHour(model) ?: model.arrivalHour
        val tripTime = timeOfDayForHour(tripHour)
        val tripTraction = tractionHintForTrainCode(firstTrain)

        val scored = pool.map { asset ->
            var score = 0
            if (asset.season == tripSeason || asset.season == BannerSeason.ANY) score += 3
            if (asset.timeOfDay == tripTime || asset.timeOfDay == BannerTimeOfDay.ANY) {
                score += 3
            } else if (tripTime == BannerTimeOfDay.NIGHT && asset.timeOfDay == BannerTimeOfDay.SUNSET_TWILIGHT) {
                score += 1
            }
            if (tripTraction != BannerTraction.ANY && asset.traction == tripTraction) score += 1
            asset to score
        }
        val maxScore = scored.maxOf { it.second }
        val topCandidates = scored
            .filter { it.second >= maxScore - 1 }
            .map { it.first }

        val idx = Math.floorMod(hash, topCandidates.size)
        return topCandidates[idx]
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

    private fun parseDepartureHour(model: ItineraryModel): Int? {
        val raw = model.legs.firstOrNull()?.depTime?.trim().orEmpty()
        val colonIdx = raw.indexOf(':')
        if (colonIdx <= 0) return null
        return raw.substring(0, colonIdx).toIntOrNull()?.coerceIn(0, 23)
    }

    private fun timeOfDayForHour(hour: Int): BannerTimeOfDay = when (hour) {
        in 7..15 -> BannerTimeOfDay.DAY
        in 16..19, in 5..6 -> BannerTimeOfDay.SUNSET_TWILIGHT
        else -> BannerTimeOfDay.NIGHT
    }

    private fun tractionHintForTrainCode(trainCode: String): BannerTraction {
        val upper = trainCode.uppercase()
        return when {
            upper.startsWith("SC") ||
                upper.startsWith("IC") ||
                upper.startsWith("EC") ||
                upper.startsWith("EN") ||
                upper.startsWith("EX") ||
                upper.startsWith("REX") ||
                upper.startsWith("RR") ||
                upper.startsWith("R ") -> BannerTraction.ELECTRIC
            upper.startsWith("OS") -> BannerTraction.DIESEL
            else -> BannerTraction.ANY
        }
    }
}
