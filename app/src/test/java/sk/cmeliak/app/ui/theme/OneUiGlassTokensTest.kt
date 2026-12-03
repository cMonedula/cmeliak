package sk.cmeliak.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneUiGlassTokensTest {

    @Test
    fun resolveGlassFillAlpha_returnsNonBlurAlphaLadder_whenBlurDisabled() {
        assertEquals(0.92f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = false, isCompactPod = false), 0.0001f)
        assertEquals(0.88f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = false, isCompactPod = true), 0.0001f)
        assertEquals(0.92f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = false, blurEnabled = false, isCompactPod = false), 0.0001f)
        assertEquals(0.88f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = false, blurEnabled = false, isCompactPod = true), 0.0001f)
        assertEquals(0.96f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = false, tier = OneUiBlurTier.LG), 0.0001f)
        assertEquals(0.98f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = false, blurEnabled = false, tier = OneUiBlurTier.XL), 0.0001f)
    }

    @Test
    fun resolveBlurAndElevationTiers_matchApkConstants() {
        assertEquals(14f, OneUiGlassTokens.resolveBlurDp(OneUiBlurTier.SM), 0.0001f)
        assertEquals(16f, OneUiGlassTokens.resolveBlurDp(OneUiBlurTier.MD), 0.0001f)
        assertEquals(20f, OneUiGlassTokens.resolveBlurDp(OneUiBlurTier.LG), 0.0001f)
        assertEquals(24f, OneUiGlassTokens.resolveBlurDp(OneUiBlurTier.XL), 0.0001f)

        assertEquals(2f, OneUiGlassTokens.resolveElevationDp(OneUiBlurTier.SM), 0.0001f)
        assertEquals(4f, OneUiGlassTokens.resolveElevationDp(OneUiBlurTier.MD), 0.0001f)
        assertEquals(8f, OneUiGlassTokens.resolveElevationDp(OneUiBlurTier.LG), 0.0001f)
        assertEquals(16f, OneUiGlassTokens.resolveElevationDp(OneUiBlurTier.XL), 0.0001f)

        assertEquals(0.98f, OneUiRecoilPreset.LIST.pressedScale, 0.0001f)
        assertEquals(0.98f, OneUiRecoilPreset.CARD.pressedScale, 0.0001f)
        assertEquals(0.96f, OneUiRecoilPreset.BUTTON.pressedScale, 0.0001f)
        assertEquals(0.96f, OneUiRecoilPreset.ICON_BUTTON.pressedScale, 0.0001f)
        assertEquals(100, OneUiGlassTokens.RECOIL_PRESS_MS)
        assertEquals(350, OneUiGlassTokens.RECOIL_RELEASE_MS)
    }

    @Test
    fun resolveGlassFillAlpha_returnsTranslucentTokens_whenBlurEnabled() {
        assertEquals(0.24f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = true, isCompactPod = false), 0.0001f)
        assertEquals(0.36f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = false, blurEnabled = true, isCompactPod = false), 0.0001f)
        assertEquals(0.26f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = true, isCompactPod = true), 0.0001f)
        assertEquals(0.40f, OneUiGlassTokens.resolveGlassFillAlpha(isDark = false, blurEnabled = true, isCompactPod = true), 0.0001f)
        assertEquals(0.44f, OneUiGlassTokens.SHEET_BLUR_DARK_ALPHA, 0.0001f)
        assertEquals(0.58f, OneUiGlassTokens.SHEET_BLUR_LIGHT_ALPHA, 0.0001f)
    }

    @Test
    fun resolveRimBorderAlphas_keepsTopHighlightStrongerThanBottom() {
        val (darkBlurTop, darkBlurBottom) = OneUiGlassTokens.resolveRimBorderAlphas(isDark = true, blurEnabled = true)
        assertTrue(darkBlurTop > darkBlurBottom)

        val (lightBlurTop, lightBlurBottom) = OneUiGlassTokens.resolveRimBorderAlphas(isDark = false, blurEnabled = true)
        assertTrue(lightBlurTop > lightBlurBottom)

        val (darkSolidTop, darkSolidBottom) = OneUiGlassTokens.resolveRimBorderAlphas(isDark = true, blurEnabled = false)
        assertTrue(darkSolidTop > darkSolidBottom)

        val (lightSolidTop, lightSolidBottom) = OneUiGlassTokens.resolveRimBorderAlphas(isDark = false, blurEnabled = false)
        assertTrue(lightSolidTop > lightSolidBottom)
    }

    @Test
    fun snapOneUiSliderValue_snapsDiscreteStepsAndClampsOutOfRange() {
        // Walk distance slider: 200..1400 with 5 intermediate steps (6 intervals of 200m)
        assertEquals(200f, OneUiGlassTokens.snapOneUiSliderValue(-0.3f, 200f, 1400f, steps = 5), 0.01f)
        assertEquals(800f, OneUiGlassTokens.snapOneUiSliderValue(0.49f, 200f, 1400f, steps = 5), 0.01f)
        assertEquals(1000f, OneUiGlassTokens.snapOneUiSliderValue(0.65f, 200f, 1400f, steps = 5), 0.01f)
        assertEquals(1400f, OneUiGlassTokens.snapOneUiSliderValue(1.4f, 200f, 1400f, steps = 5), 0.01f)

        // Confidence slider: 25..95 with 14 intermediate steps (15 intervals of ~4.67 / snapped by caller)
        val midConfidence = OneUiGlassTokens.snapOneUiSliderValue(0.5f, 25f, 95f, steps = 14)
        assertTrue(midConfidence in 55f..65f)

        // Continuous slider when steps == 0
        assertEquals(50f, OneUiGlassTokens.snapOneUiSliderValue(0.5f, 0f, 100f, steps = 0), 0.01f)
        assertEquals(0f, OneUiGlassTokens.snapOneUiSliderValue(-1f, 0f, 100f, steps = 0), 0.01f)
        assertEquals(100f, OneUiGlassTokens.snapOneUiSliderValue(2f, 0f, 100f, steps = 0), 0.01f)
    }

    @Test
    fun isBackdropBlurActive_requiresHazeSourceOrWindowBlur_andUsesNonBlurAlphaOtherwise() {
        assertFalse(
            OneUiGlassTokens.isBackdropBlurActive(
                inAppBlurEnabled = true,
                hasHazeSource = false,
                useWindowBlurBackdrop = false,
                windowBlurEnabled = false
            )
        )
        assertTrue(
            OneUiGlassTokens.isBackdropBlurActive(
                inAppBlurEnabled = true,
                hasHazeSource = true,
                useWindowBlurBackdrop = false,
                windowBlurEnabled = false
            )
        )
        assertTrue(
            OneUiGlassTokens.isBackdropBlurActive(
                inAppBlurEnabled = true,
                hasHazeSource = false,
                useWindowBlurBackdrop = true,
                windowBlurEnabled = true
            )
        )
        assertFalse(
            OneUiGlassTokens.isBackdropBlurActive(
                inAppBlurEnabled = false,
                hasHazeSource = true,
                useWindowBlurBackdrop = true,
                windowBlurEnabled = true
            )
        )

        val fallbackBlurActive = OneUiGlassTokens.isBackdropBlurActive(
            inAppBlurEnabled = true,
            hasHazeSource = false
        )
        assertEquals(
            OneUiGlassTokens.NON_BLUR_ALPHA_MD,
            OneUiGlassTokens.resolveGlassFillAlpha(isDark = true, blurEnabled = fallbackBlurActive),
            0.0001f
        )
    }

    @Test
    fun isInAppBlurPolicyAllowed_disablesBlurInBatterySaverOrReduceTransparency() {
        assertFalse(
            OneUiGlassTokens.isInAppBlurPolicyAllowed(
                sdkInt = 30,
                reduceTransparencyEnabled = false,
                powerSaveModeEnabled = false
            )
        )
        assertFalse(
            OneUiGlassTokens.isInAppBlurPolicyAllowed(
                sdkInt = 35,
                reduceTransparencyEnabled = true,
                powerSaveModeEnabled = false
            )
        )
        assertFalse(
            OneUiGlassTokens.isInAppBlurPolicyAllowed(
                sdkInt = 35,
                reduceTransparencyEnabled = false,
                powerSaveModeEnabled = true
            )
        )
        assertTrue(
            OneUiGlassTokens.isInAppBlurPolicyAllowed(
                sdkInt = 35,
                reduceTransparencyEnabled = false,
                powerSaveModeEnabled = false
            )
        )
    }
}
