package sk.cmeliak.app.ui.theme

import android.content.Context
import android.os.Build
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
    }
}

val LocalAppUiStyle = compositionLocalOf { AppUiStyle.MATERIAL_YOU }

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
    small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(26.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun CmeliakTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    uiStyle: AppUiStyle = AppUiStyle.MATERIAL_YOU,
    content: @Composable () -> Unit
) {
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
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
                    background = Color(0xFF000000),
                    surface = Color(0xFF000000),
                    surfaceDim = Color(0xFF000000),
                    surfaceBright = Color(0xFF222228),
                    surfaceContainerLowest = Color(0xFF000000),
                    surfaceContainerLow = Color(0xFF121215),
                    surfaceContainer = Color(0xFF17171B),
                    surfaceContainerHigh = Color(0xFF222228),
                    surfaceContainerHighest = Color(0xFF2D2D35),
                    surfaceVariant = Color(0xFF1E1E24),
                    outlineVariant = Color(0xFF2C2C32)
                )
            } else {
                baseScheme.copy(
                    background = Color(0xFFF6F6F8),
                    surface = Color(0xFFF6F6F8),
                    surfaceDim = Color(0xFFEBEBF0),
                    surfaceBright = Color(0xFFFFFFFF),
                    surfaceContainerLowest = Color(0xFFFFFFFF),
                    surfaceContainerLow = Color(0xFFFFFFFF),
                    surfaceContainer = Color(0xFFFFFFFF),
                    surfaceContainerHigh = Color(0xFFECECF0),
                    surfaceContainerHighest = Color(0xFFE2E2E8),
                    surfaceVariant = Color(0xFFECECF0),
                    outlineVariant = Color(0xFFE0E0E6)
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
