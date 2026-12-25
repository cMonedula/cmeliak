package sk.cmeliak.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.ui.theme.AppUiStyle

class WidgetAppearanceResolverTest {

    @Test
    fun opacityPercentMapsToSamsungAlphaAndSnapsOutOfRangeValues() {
        assertEquals(1, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(0))
        assertEquals(64, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(25))
        assertEquals(128, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(50))
        assertEquals(191, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(75))
        assertEquals(255, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(100))
        assertEquals(0, WidgetAppearanceResolver.opacityPercentToAlpha(0, samsungBlur = false))
        assertEquals(1, WidgetAppearanceResolver.opacityPercentToAlpha(0, samsungBlur = true))
        assertEquals(255, WidgetAppearanceResolver.opacityPercentToAlpha(100, samsungBlur = false))

        assertEquals(0, WidgetAppearanceResolver.snapOpacityPercent(-20))
        assertEquals(25, WidgetAppearanceResolver.snapOpacityPercent(20))
        assertEquals(50, WidgetAppearanceResolver.snapOpacityPercent(60))
        assertEquals(75, WidgetAppearanceResolver.snapOpacityPercent(70))
        assertEquals(100, WidgetAppearanceResolver.snapOpacityPercent(140))
    }

    @Test
    fun pureBlurUsesDarkTextAndTranslucentDarkPillsAcrossAllThemes() {
        val sys0 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.SYSTEM)
        )
        val light0 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.LIGHT)
        )
        val dark100 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.DARK)
        )

        assertEquals(1, (sys0.lightBgArgb ushr 24) and 0xFF)
        assertEquals(dark100.darkTextPrimary, sys0.lightTextPrimary)
        assertEquals(dark100.darkAccent, sys0.lightAccent)
        assertEquals(dark100.darkTextPrimary, light0.lightTextPrimary)
        assertEquals(dark100.darkAccent, light0.darkAccent)
        assertEquals(
            WidgetPillStyle.TRANSLUCENT_DARK,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.LIGHT)
            )
        )
        assertEquals(
            WidgetPillStyle.TRANSLUCENT_DARK,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.SYSTEM)
            )
        )
    }

    @Test
    fun opacity25KeepsDarkPrimaryTextWithLightBlueAccentAndTranslucentPills() {
        val light25 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 25, backgroundTheme = WidgetBackgroundTheme.LIGHT)
        )
        val sys25 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 25, backgroundTheme = WidgetBackgroundTheme.SYSTEM)
        )
        val light50 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.LIGHT)
        )
        val dark100 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.DARK)
        )

        assertEquals(light50.lightTextPrimary, light25.lightTextPrimary)
        assertEquals(dark100.darkAccent, light25.lightAccent)
        assertEquals(dark100.darkAccentMuted, light25.lightAccentMuted)
        assertEquals(dark100.darkAccent, sys25.lightAccent)
        assertEquals(
            WidgetPillStyle.TRANSLUCENT_DARK,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 25, backgroundTheme = WidgetBackgroundTheme.LIGHT)
            )
        )
        assertEquals(
            WidgetPillStyle.DARK,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 25, backgroundTheme = WidgetBackgroundTheme.DARK)
            )
        )
    }

    @Test
    fun resolveColorsFollowsSystemOrLocksLightAndDarkPalettesAtHighOpacity() {
        val sys = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.SYSTEM)
        )
        assertNotEquals(sys.lightBgArgb, sys.darkBgArgb)
        assertNotEquals(sys.lightTextPrimary, sys.darkTextPrimary)
        assertEquals(128, (sys.lightBgArgb ushr 24) and 0xFF)
        assertEquals(128, (sys.darkBgArgb ushr 24) and 0xFF)
        assertTrue((sys.lightBgArgb and 0xFFFFFF) > (sys.darkBgArgb and 0xFFFFFF))
        assertTrue((sys.lightTextPrimary and 0xFFFFFF) < (sys.darkTextPrimary and 0xFFFFFF))
        assertEquals(
            WidgetPillStyle.AUTO_SYSTEM,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.SYSTEM)
            )
        )

        val forcedLight = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.LIGHT)
        )
        assertEquals(forcedLight.lightBgArgb, forcedLight.darkBgArgb)
        assertEquals(forcedLight.lightTextPrimary, forcedLight.darkTextPrimary)
        assertEquals(255, (forcedLight.lightBgArgb ushr 24) and 0xFF)
        assertEquals(sys.lightTextPrimary, forcedLight.darkTextPrimary)
        assertEquals(
            WidgetPillStyle.LIGHT,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.LIGHT)
            )
        )

        val forcedDark = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 75, backgroundTheme = WidgetBackgroundTheme.DARK)
        )
        assertEquals(forcedDark.lightBgArgb, forcedDark.darkBgArgb)
        assertEquals(forcedDark.lightTextPrimary, forcedDark.darkTextPrimary)
        assertEquals(191, (forcedDark.lightBgArgb ushr 24) and 0xFF)
        assertEquals(sys.darkTextPrimary, forcedDark.lightTextPrimary)
        assertEquals(
            WidgetPillStyle.DARK,
            WidgetAppearanceResolver.resolvePillStyle(
                WidgetInstanceConfig(opacityPercent = 75, backgroundTheme = WidgetBackgroundTheme.DARK)
            )
        )
    }

    @Test
    fun boardingPassLayoutFlagsDefaultOffAndDoNotAffectPaletteResolution() {
        val defaultCfg = WidgetInstanceConfig()
        assertEquals(false, defaultCfg.hideCarrierButton)
        assertEquals(false, defaultCfg.largeCodeButton)
        assertEquals(false, defaultCfg.iconOnlyBottomButtons)

        val customCfg = defaultCfg.copy(
            hideCarrierButton = true,
            largeCodeButton = true,
            iconOnlyBottomButtons = true
        )
        assertEquals(
            WidgetAppearanceResolver.resolveColors(defaultCfg),
            WidgetAppearanceResolver.resolveColors(customCfg)
        )
        assertEquals(
            WidgetAppearanceResolver.resolvePillStyle(defaultCfg),
            WidgetAppearanceResolver.resolvePillStyle(customCfg)
        )
    }

    @Test
    fun oneUiAt100PercentDarkIsTrueBlackAndMaterialHonorsPlainAlpha() {
        val oneUi100 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.ONE_UI
        )
        assertEquals(0xFF000000.toInt(), oneUi100.darkBgArgb)

        val oneUi50 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.ONE_UI
        )
        assertEquals(128, (oneUi50.darkBgArgb ushr 24) and 0xFF)
        assertNotEquals(0x000000, oneUi50.darkBgArgb and 0xFFFFFF)

        val amoled0 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_AMOLED
        )
        val amoled50 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_AMOLED
        )
        val amoled100 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_AMOLED
        )
        assertEquals(0x00000000, amoled0.lightBgArgb)
        assertEquals(0x00000000, amoled0.darkBgArgb)
        assertEquals(amoled100.darkTextPrimary, amoled0.lightTextPrimary)
        assertEquals(0x80000000.toInt(), amoled50.darkBgArgb)
        assertEquals(0xFF000000.toInt(), amoled100.darkBgArgb)

        val you0 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 0, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_YOU,
            lightSurfaceRgb = 0xE2E8F0,
            darkSurfaceRgb = 0x1A202C
        )
        val you50 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 50, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_YOU,
            lightSurfaceRgb = 0xE2E8F0,
            darkSurfaceRgb = 0x1A202C
        )
        val you100 = WidgetAppearanceResolver.resolveColors(
            WidgetInstanceConfig(opacityPercent = 100, backgroundTheme = WidgetBackgroundTheme.SYSTEM),
            uiStyle = AppUiStyle.MATERIAL_YOU,
            lightSurfaceRgb = 0xE2E8F0,
            darkSurfaceRgb = 0x1A202C
        )
        assertEquals(0x00000000, you0.lightBgArgb)
        assertEquals(0x80E2E8F0.toInt(), you50.lightBgArgb)
        assertEquals(0x801A202C.toInt(), you50.darkBgArgb)
        assertEquals(0xFFE2E8F0.toInt(), you100.lightBgArgb)
        assertEquals(0xFF1A202C.toInt(), you100.darkBgArgb)
    }
}
