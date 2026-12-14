package sk.cmeliak.app.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class AppUiStyle(val key: String, val label: String) {
    MATERIAL_YOU("material", "Material You"),
    MATERIAL_AMOLED("material_amoled", "AMOLED"),
    ONE_UI("oneui", "One UI 9");

    companion object {
        private const val PREFS = "cmeliak_ui_prefs"
        private const val KEY_STYLE = "ui_style"
        private const val KEY_SHOW_HEADER_ZSSK_BUTTON = "show_header_zssk_button"
        private const val KEY_SHOW_WEBSHOP_TAB = "show_webshop_tab"
        private const val KEY_SHOW_PER_LEG_ALARM_BUTTONS = "show_per_leg_alarm_buttons"
        private const val KEY_SHOW_STATION_NAVIGATION_BUTTONS = "show_station_navigation_buttons"
        private const val KEY_SHOW_ALIGHTING_CONNECTIONS = "show_alighting_connections"

        fun load(context: Context): AppUiStyle {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STYLE, MATERIAL_YOU.key)
            return entries.firstOrNull { it.key == saved } ?: MATERIAL_YOU
        }

        fun save(context: Context, style: AppUiStyle) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STYLE, style.key)
                .apply()
        }

        fun isShowHeaderZsskButton(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_HEADER_ZSSK_BUTTON, true)

        fun setShowHeaderZsskButton(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_HEADER_ZSSK_BUTTON, enabled)
                .apply()
        }

        fun isShowWebShopTab(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_WEBSHOP_TAB, true)

        fun setShowWebShopTab(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_WEBSHOP_TAB, enabled)
                .apply()
        }

        fun isShowPerLegAlarmButtons(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_PER_LEG_ALARM_BUTTONS, true)

        fun setShowPerLegAlarmButtons(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_PER_LEG_ALARM_BUTTONS, enabled)
                .apply()
        }

        fun isShowStationNavigationButtons(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_STATION_NAVIGATION_BUTTONS, true)

        fun setShowStationNavigationButtons(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_STATION_NAVIGATION_BUTTONS, enabled)
                .apply()
        }

        fun isShowAlightingConnections(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_ALIGHTING_CONNECTIONS, true)

        fun setShowAlightingConnections(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_ALIGHTING_CONNECTIONS, enabled)
                .apply()
        }
    }
}

val LocalAppUiStyle = compositionLocalOf { AppUiStyle.MATERIAL_YOU }

/**
 * APK-verified One UI 9 color palette tokens extracted from Samsung Clock, Health, and SmartThings.
 */
object OneUiColorTokens {
    val DARK_BACKGROUND = Color(0xFF010102)
    val DARK_SURFACE = Color(0xFF17171A)
    val DARK_SURFACE_BRIGHT = Color(0xFF252528)
    val DARK_SURFACE_BRIGHTEST = Color(0xFF3A3A3D)
    val LIGHT_BACKGROUND = Color(0xFFF1F1F3)
    val LIGHT_SURFACE = Color(0xFFFCFCFF)
    val LIGHT_SURFACE_HIGH = Color(0xFFE9E9EC)
    val LIGHT_OUTLINE_LOW = Color(0xFFE4E4E7)

    val PRIMARY_BLUE = Color(0xFF387AFF)
    val PRIMARY_BLUE_DARK_HIGH = Color(0xFF578FFF)
    val PRIMARY_BLUE_LIGHT_HIGH = Color(0xFF2E65D4)
    val ERROR_DARK = Color(0xFFF56962)
    val ERROR_LIGHT = Color(0xFFD93E36)
    val BADGE_ORANGE = Color(0xFFE65B17)
    val FLOATING_BLUR_TINT_DARK = Color(0x1AFFFFFF)

    val STATE_PRESSED_DARK = Color(0x33FFFFFF)
    val STATE_PRESSED_LIGHT = Color(0x1A000000)
    val STATE_SELECTED_DARK = Color(0x1AFFFFFF)
    val STATE_SELECTED_LIGHT = Color(0x1A000000)
    val TONE_ON_TONE_HIGH_DARK = Color(0x26FCFCFF)
    val TONE_ON_TONE_HIGH_LIGHT = Color(0x1A17171A)

    fun floatingChrome(isDark: Boolean): Color =
        if (isDark) DARK_SURFACE_BRIGHT else LIGHT_SURFACE
}

/**
 * Verified SESL Bezier easing curves for One UI 9 popups, switches, and recoil release animations.
 */
object OneUiMotionTokens {
    val EASING_ELASTIC_POPUP = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)
    val EASING_RECOIL_RELEASE = CubicBezierEasing(0.17f, 0.17f, 0.67f, 1f)
    val EASING_SINE_IN_70 = CubicBezierEasing(0.7f, 0f, 0.83f, 0.83f)
    val EASING_SINE_OUT_70 = CubicBezierEasing(0.17f, 0.17f, 0.3f, 1f)
}

private val CmeliakGreen = Color(0xFF1B4332)
private val CmeliakGreenLight = Color(0xFF52B788)
private val CmeliakYellow = Color(0xFFFFB703)
private val CmeliakAmber = Color(0xFFFB8500)

private val LightColors = lightColorScheme(
    primary = CmeliakGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3DC),
    onPrimaryContainer = Color(0xFF081C15),
    secondary = Color(0xFF8A5A00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE08A),
    onSecondaryContainer = Color(0xFF2B1900),
    tertiary = CmeliakAmber
)

private val DarkColors = darkColorScheme(
    primary = CmeliakGreenLight,
    onPrimary = Color(0xFF081C15),
    primaryContainer = Color(0xFF1B4332),
    onPrimaryContainer = Color(0xFFD8F3DC),
    secondary = CmeliakYellow,
    onSecondary = Color(0xFF2B1900),
    secondaryContainer = Color(0xFF5C3B00),
    onSecondaryContainer = Color(0xFFFFE08A),
    tertiary = CmeliakAmber
)

private val OneUiShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(22.dp),
    medium = RoundedCornerShape(26.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun CmeliakTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    uiStyle: AppUiStyle = AppUiStyle.MATERIAL_YOU,
    content: @Composable () -> Unit
) {
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val baseScheme = when {
        useDynamic -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    val colorScheme = when (uiStyle) {
        AppUiStyle.ONE_UI -> {
            if (darkTheme) {
                baseScheme.copy(
                    primary = if (useDynamic) baseScheme.primary else OneUiColorTokens.PRIMARY_BLUE_DARK_HIGH,
                    background = OneUiColorTokens.DARK_BACKGROUND,
                    surface = OneUiColorTokens.DARK_BACKGROUND,
                    surfaceDim = OneUiColorTokens.DARK_BACKGROUND,
                    surfaceBright = OneUiColorTokens.DARK_SURFACE_BRIGHT,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = Color(0xFF121215),
                    surfaceContainer = OneUiColorTokens.DARK_SURFACE,
                    surfaceContainerHigh = OneUiColorTokens.DARK_SURFACE_BRIGHT,
                    surfaceContainerHighest = OneUiColorTokens.DARK_SURFACE_BRIGHTEST,
                    surfaceVariant = OneUiColorTokens.DARK_SURFACE_BRIGHT,
                    outlineVariant = OneUiColorTokens.DARK_SURFACE_BRIGHTEST,
                    onBackground = OneUiColorTokens.LIGHT_SURFACE,
                    onSurface = OneUiColorTokens.LIGHT_SURFACE,
                    onSurfaceVariant = Color(0xFFA3A3A7),
                    error = OneUiColorTokens.ERROR_DARK
                )
            } else {
                baseScheme.copy(
                    primary = if (useDynamic) baseScheme.primary else OneUiColorTokens.PRIMARY_BLUE,
                    background = OneUiColorTokens.LIGHT_BACKGROUND,
                    surface = OneUiColorTokens.LIGHT_BACKGROUND,
                    surfaceDim = OneUiColorTokens.LIGHT_SURFACE_HIGH,
                    surfaceBright = OneUiColorTokens.LIGHT_SURFACE,
                    surfaceContainerLowest = OneUiColorTokens.LIGHT_SURFACE,
                    surfaceContainerLow = OneUiColorTokens.LIGHT_SURFACE,
                    surfaceContainer = OneUiColorTokens.LIGHT_SURFACE,
                    surfaceContainerHigh = OneUiColorTokens.LIGHT_SURFACE_HIGH,
                    surfaceContainerHighest = OneUiColorTokens.LIGHT_OUTLINE_LOW,
                    surfaceVariant = OneUiColorTokens.LIGHT_SURFACE_HIGH,
                    outlineVariant = OneUiColorTokens.LIGHT_OUTLINE_LOW,
                    onBackground = OneUiColorTokens.DARK_BACKGROUND,
                    onSurface = OneUiColorTokens.DARK_BACKGROUND,
                    onSurfaceVariant = Color(0xFF636368),
                    error = OneUiColorTokens.ERROR_LIGHT
                )
            }
        }
        AppUiStyle.MATERIAL_AMOLED -> {
            if (darkTheme) {
                baseScheme.copy(
                    background = Color(0xFF000000),
                    surface = Color(0xFF000000),
                    surfaceDim = Color(0xFF000000),
                    surfaceBright = Color(0xFF1E1E24),
                    surfaceContainerLowest = Color(0xFF000000),
                    surfaceContainerLow = Color(0xFF0A0A0D),
                    surfaceContainer = Color(0xFF111115),
                    surfaceContainerHigh = Color(0xFF191920),
                    surfaceContainerHighest = Color(0xFF22222A),
                    surfaceVariant = Color(0xFF18181F),
                    outlineVariant = Color(0xFF2A2A32)
                )
            } else {
                baseScheme
            }
        }
        AppUiStyle.MATERIAL_YOU -> baseScheme
    }

    val shapes = if (uiStyle == AppUiStyle.ONE_UI) OneUiShapes else MaterialTheme.shapes

    CompositionLocalProvider(LocalAppUiStyle provides uiStyle) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = shapes,
            content = content
        )
    }
}
