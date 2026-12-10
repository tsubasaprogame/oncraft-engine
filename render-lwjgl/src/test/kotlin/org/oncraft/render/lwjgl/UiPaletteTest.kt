package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class UiPaletteTest {
    @Test
    fun `dark and light roles match the specified themed colors`() {
        val dark = UiPalette.forTheme(UiTheme.DARK)
        val light = UiPalette.forTheme(UiTheme.LIGHT)

        assertEquals(0xFF080D14, dark.window.argb)
        assertEquals(0xFFF5F2EA, light.panel.argb)
        assertEquals(0xFF48C4D6, dark.accent.argb)
        assertEquals(0xFF006F7B, light.accent.argb)
        assertEquals(0xFFE06C75, dark.danger.argb)
        assertEquals(0xFFA93F4B, light.danger.argb)
        assertNotEquals(dark.panel, light.panel)
    }

    @Test
    fun `primary secondary accent and danger text meet WCAG AA on panels`() {
        UiTheme.entries.map(UiPalette::forTheme).forEach { palette ->
            assertTrue(palette.text.contrastRatio(palette.panel) >= 4.5)
            assertTrue(palette.textSecondary.contrastRatio(palette.panel) >= 4.5)
            assertTrue(palette.accent.contrastRatio(palette.panel) >= 4.5)
            assertTrue(palette.danger.contrastRatio(palette.panel) >= 4.5)
        }
    }

    @Test
    fun `hover and focus remain visible against choices in both themes`() {
        UiTheme.entries.map(UiPalette::forTheme).forEach { palette ->
            assertNotEquals(palette.choice, palette.choiceHover)
            assertTrue(palette.choice.contrastRatio(palette.choiceHover) >= 1.10)
            assertTrue(palette.focus.contrastRatio(palette.choiceHover) >= 3.0)
        }
    }

    @Test
    fun `relative luminance handles black white and srgb linearization`() {
        assertEquals(0.0, UiColor(0xFF000000).relativeLuminance())
        assertEquals(1.0, UiColor(0xFFFFFFFF).relativeLuminance())
        assertEquals(4.6895, UiColor(0xFF777777).contrastRatio(UiColor(0xFF000000)), 0.001)
    }
}
