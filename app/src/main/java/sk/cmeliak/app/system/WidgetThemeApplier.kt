package sk.cmeliak.app.system

import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.widget.RemoteViews
import sk.cmeliak.app.R
import sk.cmeliak.app.ui.theme.AppUiStyle

object WidgetThemeApplier {
    fun apply(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
        rootId: Int = android.R.id.background,
        pillIds: IntArray = IntArray(0),
        textPrimaryIds: IntArray = IntArray(0),
        textSecondaryIds: IntArray = IntArray(0),
        accentTextIds: IntArray = IntArray(0),
        accentMutedTextIds: IntArray = IntArray(0),
        iconTintIds: IntArray = IntArray(0),
        dividerIds: IntArray = IntArray(0)
    ): WidgetInstanceConfig {
        val style = AppUiStyle.load(context)
        val config = WidgetConfigStore.load(context, appWidgetId)
        val snapped = WidgetAppearanceResolver.snapOpacityPercent(config.opacityPercent)
        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

        val fallbackBgRes = when (style) {
            AppUiStyle.ONE_UI -> R.drawable.widget_bg_oneui
            AppUiStyle.MATERIAL_AMOLED -> R.drawable.widget_bg_amoled
            AppUiStyle.MATERIAL_YOU -> R.drawable.widget_bg
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dynamicLightRgb = if (style == AppUiStyle.MATERIAL_YOU) {
                runCatching { context.getColor(android.R.color.system_neutral1_100) and 0xFFFFFF }.getOrNull()
            } else null
            val dynamicDarkRgb = if (style == AppUiStyle.MATERIAL_YOU) {
                runCatching { context.getColor(android.R.color.system_neutral1_900) and 0xFFFFFF }.getOrNull()
            } else null
            val colors = WidgetAppearanceResolver.resolveColors(
                config = config,
                uiStyle = style,
                lightSurfaceRgb = dynamicLightRgb,
                darkSurfaceRgb = dynamicDarkRgb
            )

            if (style == AppUiStyle.ONE_UI && isSamsung && snapped < 100) {
                // Day/night-aware semi-transparent ColorDrawable (alpha 1..191) so One UI Home
                // applies wallpaper blur AND swaps light/dark tint instantly with system theme.
                views.setColorInt(rootId, "setBackgroundColor", colors.lightBgArgb, colors.darkBgArgb)
            } else {
                // Rounded tintable shape for One UI 100 % (true black, zero blur) and Material
                // alpha transparency (0..100 %, no blur).
                views.setInt(rootId, "setBackgroundResource", R.drawable.widget_bg_tintable)
                views.setColorStateList(
                    rootId,
                    "setBackgroundTintList",
                    ColorStateList.valueOf(colors.lightBgArgb),
                    ColorStateList.valueOf(colors.darkBgArgb)
                )
            }

            if (style == AppUiStyle.ONE_UI || config.backgroundTheme != WidgetBackgroundTheme.SYSTEM || snapped <= 25) {
                for (id in textPrimaryIds) {
                    views.setColorInt(id, "setTextColor", colors.lightTextPrimary, colors.darkTextPrimary)
                }
                for (id in textSecondaryIds) {
                    views.setColorInt(id, "setTextColor", colors.lightTextSecondary, colors.darkTextSecondary)
                }
                for (id in accentTextIds) {
                    views.setColorInt(id, "setTextColor", colors.lightAccent, colors.darkAccent)
                }
                for (id in accentMutedTextIds) {
                    views.setColorInt(id, "setTextColor", colors.lightAccentMuted, colors.darkAccentMuted)
                }
                for (id in iconTintIds) {
                    views.setColorInt(id, "setColorFilter", colors.lightAccent, colors.darkAccent)
                }
                for (id in dividerIds) {
                    views.setColorInt(id, "setBackgroundColor", colors.lightDivider, colors.darkDivider)
                }
            }
        } else {
            views.setInt(rootId, "setBackgroundResource", fallbackBgRes)
        }

        val pillRes = if (style == AppUiStyle.ONE_UI || snapped <= 25 || config.backgroundTheme != WidgetBackgroundTheme.SYSTEM) {
            when (WidgetAppearanceResolver.resolvePillStyle(config)) {
                WidgetPillStyle.AUTO_SYSTEM -> R.drawable.widget_pill_bg_oneui
                WidgetPillStyle.LIGHT -> R.drawable.widget_pill_bg_oneui_light
                WidgetPillStyle.DARK -> R.drawable.widget_pill_bg_oneui_dark
                WidgetPillStyle.TRANSLUCENT_DARK -> R.drawable.widget_pill_bg_oneui_translucent
            }
        } else {
            R.drawable.widget_pill_bg
        }
        for (pillId in pillIds) {
            views.setInt(pillId, "setBackgroundResource", pillRes)
        }

        return config
    }
}
