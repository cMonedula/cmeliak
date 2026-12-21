package sk.cmeliak.app.system

import android.content.Context
import kotlin.math.abs

enum class WidgetBackgroundTheme(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(raw: String?): WidgetBackgroundTheme =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

enum class WidgetPillStyle {
    AUTO_SYSTEM,
    LIGHT,
    DARK,
    TRANSLUCENT_DARK
}

data class WidgetInstanceConfig(
    val opacityPercent: Int = 50,
    val backgroundTheme: WidgetBackgroundTheme = WidgetBackgroundTheme.SYSTEM,
    val customOriginStopName: String = "",
    val customDestStopName: String = "",
    val customStationName: String = ""
)

data class ResolvedWidgetColors(
    val lightBgArgb: Int,
    val darkBgArgb: Int,
    val lightTextPrimary: Int,
    val darkTextPrimary: Int,
    val lightTextSecondary: Int,
    val darkTextSecondary: Int,
    val lightAccent: Int,
    val darkAccent: Int,
    val lightAccentMuted: Int,
    val darkAccentMuted: Int,
    val lightDivider: Int,
    val darkDivider: Int
)

object WidgetAppearanceResolver {
    val OPACITY_STEPS: List<Int> = listOf(0, 25, 50, 75, 100)

    private const val LIGHT_BG_RGB = 0xFCFCFF
    private const val DARK_BG_RGB = 0x0D0F14

    private val LIGHT_TEXT_PRIMARY = 0xFF12161C.toInt()
    private val LIGHT_TEXT_SECONDARY = 0xFF384252.toInt()
    private val LIGHT_25_TEXT_SECONDARY = 0xFF2A3240.toInt()
    private val LIGHT_ACCENT = 0xFF1246A0.toInt()
    private val LIGHT_ACCENT_MUTED = 0xFF164A9E.toInt()
    private const val LIGHT_DIVIDER = 0x24000000

    private val DARK_TEXT_PRIMARY = 0xFFF2F5FA.toInt()
    private val DARK_TEXT_SECONDARY = 0xFFD0DAE8.toInt()
    private val DARK_ACCENT = 0xFFC8DEFF.toInt()
    private val DARK_ACCENT_MUTED = 0xFFD4E5FF.toInt()
    private const val DARK_DIVIDER = 0x2EFFFFFF

    fun snapOpacityPercent(raw: Int): Int {
        val clamped = raw.coerceIn(0, 100)
        return OPACITY_STEPS.minByOrNull { abs(it - clamped) } ?: 50
    }

    /**
     * Maps user-facing 0..100 % opacity to alpha in 1..254 for Samsung One UI Home blur:
     * alpha 0 disables wallpaper blur, while 254 preserves native rounded corners.
     */
    fun opacityPercentToSamsungAlpha(opacityPercent: Int): Int =
        when (snapOpacityPercent(opacityPercent)) {
            0 -> 1
            25 -> 64
            50 -> 128
            75 -> 191
            100 -> 254
            else -> 128
        }

    fun resolvePillStyle(config: WidgetInstanceConfig): WidgetPillStyle =
        when (snapOpacityPercent(config.opacityPercent)) {
            0 -> WidgetPillStyle.TRANSLUCENT_DARK
            25 -> if (config.backgroundTheme == WidgetBackgroundTheme.DARK) {
                WidgetPillStyle.DARK
            } else {
                WidgetPillStyle.TRANSLUCENT_DARK
            }
            else -> when (config.backgroundTheme) {
                WidgetBackgroundTheme.SYSTEM -> WidgetPillStyle.AUTO_SYSTEM
                WidgetBackgroundTheme.LIGHT -> WidgetPillStyle.LIGHT
                WidgetBackgroundTheme.DARK -> WidgetPillStyle.DARK
            }
        }

    fun resolveColors(config: WidgetInstanceConfig): ResolvedWidgetColors {
        val snapped = snapOpacityPercent(config.opacityPercent)
        val alpha = opacityPercentToSamsungAlpha(snapped)
        val lightBg = (alpha shl 24) or LIGHT_BG_RGB
        val darkBg = (alpha shl 24) or DARK_BG_RGB

        // Pure blur (0 %): always behave like Dark Mode for legibility over arbitrary wallpaper.
        if (snapped == 0) {
            return ResolvedWidgetColors(
                lightBgArgb = when (config.backgroundTheme) {
                    WidgetBackgroundTheme.DARK -> darkBg
                    else -> lightBg
                },
                darkBgArgb = when (config.backgroundTheme) {
                    WidgetBackgroundTheme.LIGHT -> lightBg
                    else -> darkBg
                },
                lightTextPrimary = DARK_TEXT_PRIMARY,
                darkTextPrimary = DARK_TEXT_PRIMARY,
                lightTextSecondary = DARK_TEXT_SECONDARY,
                darkTextSecondary = DARK_TEXT_SECONDARY,
                lightAccent = DARK_ACCENT,
                darkAccent = DARK_ACCENT,
                lightAccentMuted = DARK_ACCENT_MUTED,
                darkAccentMuted = DARK_ACCENT_MUTED,
                lightDivider = DARK_DIVIDER,
                darkDivider = DARK_DIVIDER
            )
        }

        val sideLightTextPrimary = LIGHT_TEXT_PRIMARY
        val sideLightTextSecondary = if (snapped == 25) LIGHT_25_TEXT_SECONDARY else LIGHT_TEXT_SECONDARY
        // At 25 % on light blur, pair crisp dark primary text with bright light-blue accents
        // over translucent dark pills so colored labels remain legible.
        val sideLightAccent = if (snapped == 25) DARK_ACCENT else LIGHT_ACCENT
        val sideLightAccentMuted = if (snapped == 25) DARK_ACCENT_MUTED else LIGHT_ACCENT_MUTED

        return when (config.backgroundTheme) {
            WidgetBackgroundTheme.SYSTEM -> ResolvedWidgetColors(
                lightBgArgb = lightBg,
                darkBgArgb = darkBg,
                lightTextPrimary = sideLightTextPrimary,
                darkTextPrimary = DARK_TEXT_PRIMARY,
                lightTextSecondary = sideLightTextSecondary,
                darkTextSecondary = DARK_TEXT_SECONDARY,
                lightAccent = sideLightAccent,
                darkAccent = DARK_ACCENT,
                lightAccentMuted = sideLightAccentMuted,
                darkAccentMuted = DARK_ACCENT_MUTED,
                lightDivider = LIGHT_DIVIDER,
                darkDivider = DARK_DIVIDER
            )
            WidgetBackgroundTheme.LIGHT -> ResolvedWidgetColors(
                lightBgArgb = lightBg,
                darkBgArgb = lightBg,
                lightTextPrimary = sideLightTextPrimary,
                darkTextPrimary = sideLightTextPrimary,
                lightTextSecondary = sideLightTextSecondary,
                darkTextSecondary = sideLightTextSecondary,
                lightAccent = sideLightAccent,
                darkAccent = sideLightAccent,
                lightAccentMuted = sideLightAccentMuted,
                darkAccentMuted = sideLightAccentMuted,
                lightDivider = LIGHT_DIVIDER,
                darkDivider = LIGHT_DIVIDER
            )
            WidgetBackgroundTheme.DARK -> ResolvedWidgetColors(
                lightBgArgb = darkBg,
                darkBgArgb = darkBg,
                lightTextPrimary = DARK_TEXT_PRIMARY,
                darkTextPrimary = DARK_TEXT_PRIMARY,
                lightTextSecondary = DARK_TEXT_SECONDARY,
                darkTextSecondary = DARK_TEXT_SECONDARY,
                lightAccent = DARK_ACCENT,
                darkAccent = DARK_ACCENT,
                lightAccentMuted = DARK_ACCENT_MUTED,
                darkAccentMuted = DARK_ACCENT_MUTED,
                lightDivider = DARK_DIVIDER,
                darkDivider = DARK_DIVIDER
            )
        }
    }
}

object WidgetConfigStore {
    private const val PREFS = "cmeliak_widget_config"

    private fun keyOpacity(id: Int) = "opacity_$id"
    private fun keyTheme(id: Int) = "bg_theme_$id"
    private fun keyOrigin(id: Int) = "origin_$id"
    private fun keyDest(id: Int) = "dest_$id"
    private fun keyStation(id: Int) = "station_$id"

    fun load(context: Context, appWidgetId: Int): WidgetInstanceConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val opacity = WidgetAppearanceResolver.snapOpacityPercent(prefs.getInt(keyOpacity(appWidgetId), 50))
        val theme = WidgetBackgroundTheme.fromKey(prefs.getString(keyTheme(appWidgetId), WidgetBackgroundTheme.SYSTEM.key))
        return WidgetInstanceConfig(
            opacityPercent = opacity,
            backgroundTheme = theme,
            customOriginStopName = prefs.getString(keyOrigin(appWidgetId), "").orEmpty().trim(),
            customDestStopName = prefs.getString(keyDest(appWidgetId), "").orEmpty().trim(),
            customStationName = prefs.getString(keyStation(appWidgetId), "").orEmpty().trim()
        )
    }

    fun save(context: Context, appWidgetId: Int, config: WidgetInstanceConfig) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(keyOpacity(appWidgetId), WidgetAppearanceResolver.snapOpacityPercent(config.opacityPercent))
            .putString(keyTheme(appWidgetId), config.backgroundTheme.key)
            .putString(keyOrigin(appWidgetId), config.customOriginStopName.trim())
            .putString(keyDest(appWidgetId), config.customDestStopName.trim())
            .putString(keyStation(appWidgetId), config.customStationName.trim())
            .apply()
    }

    fun delete(context: Context, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (id in appWidgetIds) {
            editor.remove(keyOpacity(id))
            editor.remove(keyTheme(id))
            editor.remove(keyOrigin(id))
            editor.remove(keyDest(id))
            editor.remove(keyStation(id))
        }
        editor.apply()
    }
}
