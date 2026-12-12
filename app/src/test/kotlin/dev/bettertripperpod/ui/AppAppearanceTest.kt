package dev.bettertripperpod.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAppearanceTest {
    @Test
    fun restoresPalettesAndDefaultsUnknownOrMalformedSettings() {
        assertEquals(AppAppearance(), AppAppearance.fromSaved(emptyMap<String, Any>()))
        assertEquals(AppAppearance(), AppAppearance.fromSaved(mapOf("palette" to "other")))
        assertEquals(AppAppearance(), AppAppearance.fromSaved(mapOf("palette" to 7)))
        assertEquals(AppAppearance(AppPalette.SLATE), AppAppearance.fromSaved(mapOf("palette" to "slate")))
    }

    @Test
    fun legacyManualBrightnessIsIgnoredWithoutLosingThePalette() {
        for (mode in listOf("light", "dark", "system", "other")) {
            for (palette in AppPalette.entries) {
                assertEquals(AppAppearance(palette), AppAppearance.fromSaved(mapOf("mode" to mode, "palette" to palette.id)))
            }
        }
    }

    @Test
    fun primaryAndSurfaceTextPassNormalTextContrastInEachPalette() {
        for (palette in AppPalette.entries) {
            for (dark in listOf(false, true)) {
                val colors = palette.colors(dark)
                assertContrast(palette, colors.primary, colors.onPrimary)
                assertContrast(palette, colors.surface, colors.onSurface)
                assertContrast(palette, colors.surfaceContainer, colors.onSurface)
                assertContrast(palette, colors.surfaceVariant, colors.onSurfaceVariant)
                assertContrast(palette, colors.secondaryContainer, colors.onSecondaryContainer)
            }
        }
    }

    private fun assertContrast(palette: AppPalette, background: Color, foreground: Color) {
        val light = maxOf(background.luminance(), foreground.luminance())
        val dark = minOf(background.luminance(), foreground.luminance())
        assertTrue("${palette.id} text contrast", (light + 0.05f) / (dark + 0.05f) >= 4.5f)
    }
}
