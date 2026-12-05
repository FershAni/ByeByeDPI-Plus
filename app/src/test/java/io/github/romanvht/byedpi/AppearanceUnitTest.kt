package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.utility.AppPalette
import io.github.romanvht.byedpi.utility.AppearanceConfig
import io.github.romanvht.byedpi.utility.AppearanceUtils
import io.github.romanvht.byedpi.utility.CardStyle
import io.github.romanvht.byedpi.utility.PowerButtonShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceUnitTest {

    @Test
    fun enumParsingHandlesValidAndFallbackValues() {
        assertEquals(AppPalette.EMERALD, AppPalette.fromId("emerald"))
        assertEquals(AppPalette.RUBY, AppPalette.fromId("  RUBY "))
        assertEquals(AppPalette.DYNAMIC, AppPalette.fromId("nonexistent"))
        assertEquals(AppPalette.DYNAMIC, AppPalette.fromId(null))

        assertEquals(PowerButtonShape.SQUIRCLE, PowerButtonShape.fromId("squircle"))
        assertEquals(PowerButtonShape.PILL, PowerButtonShape.fromId("PILL"))
        assertEquals(PowerButtonShape.CIRCLE, PowerButtonShape.fromId("unknown"))

        assertEquals(CardStyle.TONAL, CardStyle.fromId("tonal"))
        assertEquals(CardStyle.ELEVATED, CardStyle.fromId("elevated"))
        assertEquals(CardStyle.OUTLINED, CardStyle.fromId(""))
    }

    @Test
    fun allPalettesMapToValidThemeOverlayResources() {
        val overlays = AppPalette.entries.map { AppearanceUtils.paletteOverlayRes(it) }
        assertTrue(overlays.all { it != 0 })
        // Static palettes must have distinct overlay resource IDs
        val staticPalettes = AppPalette.entries.filter { it != AppPalette.DYNAMIC }
        val distinctOverlays = staticPalettes.map { AppearanceUtils.paletteOverlayRes(it) }.toSet()
        assertEquals(staticPalettes.size, distinctOverlays.size)
    }

    @Test
    fun themeSignatureDetectsThemeAffectingChanges() {
        val base = AppearanceConfig()
        assertNotEquals(base.themeSignature, base.copy(themeMode = "dark").themeSignature)
        assertNotEquals(base.themeSignature, base.copy(palette = AppPalette.AMBER).themeSignature)
        assertNotEquals(base.themeSignature, base.copy(amoledBlack = true).themeSignature)
        assertNotEquals(base.themeSignature, base.copy(cardStyle = CardStyle.TONAL).themeSignature)
        // Non-theme toggles (chips/pulse/shape) don't require full Activity recreate
        assertEquals(base.themeSignature, base.copy(buttonShape = PowerButtonShape.PILL).themeSignature)
        assertEquals(base.themeSignature, base.copy(showStatusChips = false, pulseHalo = false).themeSignature)
    }
}
