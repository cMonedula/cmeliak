package sk.cmeliak.app.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CmeliakLoadingPaletteTest {

    @Test
    fun resolveCmeliakLoadingPalette_preservesFixedUndercarriageAndWheelColors() {
        val light = resolveCmeliakLoadingPalette(
            lightColorScheme(
                primary = Color(0xFF1B5E20),
                primaryContainer = Color(0xFFA5D6A7),
                tertiary = Color(0xFFC62828),
                tertiaryContainer = Color(0xFFFFCDD2)
            )
        )
        val dark = resolveCmeliakLoadingPalette(
            darkColorScheme(
                primary = Color(0xFF8AB4F8),
                primaryContainer = Color(0xFF1A4B8C),
                onPrimaryContainer = Color(0xFFD2E3FC),
                tertiary = Color(0xFFF28B82),
                tertiaryContainer = Color(0xFF8C1D18)
            )
        )

        listOf(light, dark).forEach { palette ->
            assertEquals(Color(0xFF22292E), palette.batteryBox)
            assertEquals(Color(0xFF2E353B), palette.bogieFrame)
            assertEquals(Color(0xFFB0B9C2), palette.wheelRim)
            assertEquals(Color(0xFF1C2226), palette.wheelHub)
            assertEquals(Color(0xFF8D99AE), palette.bufferSteel)
            assertEquals(Color(0xFFCBD4DC), palette.airHorn)
            assertEquals(Color(0xFF122128), palette.windowGlass)
            assertEquals(Color(0xFF5B8A9C), palette.windowGlare)
            assertEquals(Color(0xFFFFF5C0), palette.headlight)
        }
    }

    @Test
    fun resolveCmeliakLoadingPalette_adaptsLiveryDynamicallyFromColorScheme() {
        val blueScheme = darkColorScheme(
            primary = Color(0xFF387AFF),
            primaryContainer = Color(0xFF163B8A),
            onPrimaryContainer = Color(0xFFD9E6FF),
            tertiary = Color(0xFFFF7A59),
            tertiaryContainer = Color(0xFF7A2410),
            background = Color(0xFF010102)
        )
        val greenScheme = darkColorScheme(
            primary = Color(0xFF52B788),
            primaryContainer = Color(0xFF1B4332),
            onPrimaryContainer = Color(0xFFD8F3DC),
            tertiary = Color(0xFFE65B17),
            tertiaryContainer = Color(0xFF5C2204),
            background = Color(0xFF010102)
        )
        val lightScheme = lightColorScheme(
            primary = Color(0xFF0F7D4A),
            primaryContainer = Color(0xFFD8F3DC),
            tertiary = Color(0xFFD8321E),
            background = Color(0xFFF1F1F3)
        )

        val bluePalette = resolveCmeliakLoadingPalette(blueScheme)
        val greenPalette = resolveCmeliakLoadingPalette(greenScheme)
        val lightPalette = resolveCmeliakLoadingPalette(lightScheme)

        assertNotEquals(bluePalette.hoodMain, greenPalette.hoodMain)
        assertNotEquals(bluePalette.stripe, greenPalette.stripe)
        assertNotEquals(bluePalette.frameMain, greenPalette.frameMain)
        assertNotEquals(bluePalette.handrail, greenPalette.handrail)

        assertTrue(bluePalette.stripe.luminance() > bluePalette.hoodMain.luminance())
        assertTrue(greenPalette.stripe.luminance() > greenPalette.hoodMain.luminance())
        assertTrue(lightPalette.stripe.luminance() > lightPalette.hoodMain.luminance())
    }
}
