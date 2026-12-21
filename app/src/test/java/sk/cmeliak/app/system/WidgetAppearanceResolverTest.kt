package sk.cmeliak.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetAppearanceResolverTest {

    @Test
    fun opacityPercentMapsToSamsungAlphaAndSnapsOutOfRangeValues() {
        assertEquals(1, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(0))
        assertEquals(64, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(25))
        assertEquals(128, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(50))
        assertEquals(191, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(75))
        assertEquals(254, WidgetAppearanceResolver.opacityPercentToSamsungAlpha(100))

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
        assertEquals(254, (forcedLight.lightBgArgb ushr 24) and 0xFF)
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
}
