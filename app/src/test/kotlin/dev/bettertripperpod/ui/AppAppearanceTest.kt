package dev.bettertripperpod.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAppearanceTest {
    @Test
    fun restoresKnownIdsAndDefaultsUnknownSettingsIndependently() {
        assertEquals(AppAppearance(), AppAppearance.fromIds(null, "other"))
        assertEquals(AppAppearance(AppearanceMode.LIGHT, AppPalette.DEFAULT), AppAppearance.fromIds("light", "other"))
        assertEquals(AppAppearance(AppearanceMode.SYSTEM, AppPalette.SLATE), AppAppearance.fromIds("other", "slate"))
        assertEquals(AppAppearance(AppearanceMode.DARK, AppPalette.HIGH_CONTRAST), AppAppearance.fromIds("dark", "high-contrast"))
    }

    @Test
    fun systemModeFollowsTheSystemAndOverridesStayExplicit() {
        assertFalse(AppearanceMode.SYSTEM.isDark(false))
        assertTrue(AppearanceMode.SYSTEM.isDark(true))
        assertFalse(AppearanceMode.LIGHT.isDark(true))
        assertTrue(AppearanceMode.DARK.isDark(false))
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
