package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StbFontAtlasTest {
    @Test
    fun `regular atlas contains Cyrillic bitmaps and normalized texture coordinates`() {
        StbFontAtlas.load("/fonts/NotoSans-Regular.ttf").use { atlas ->
            assertEquals(1024, atlas.width)
            assertEquals(1024, atlas.height)
            assertEquals(1024 * 1024, atlas.pixels.remaining())

            listOf('А', 'я', 'Ё').forEach { codePoint ->
                val glyph = atlas.glyph(codePoint.code)
                assertTrue(glyph.hasBitmap, "Missing bitmap for $codePoint")
                assertTrue(glyph.advance > 0f)
                assertTrue(glyph.u0 >= 0f && glyph.u1 <= 1f)
                assertTrue(glyph.v0 >= 0f && glyph.v1 <= 1f)
                assertTrue(glyph.u1 > glyph.u0)
                assertTrue(glyph.v1 > glyph.v0)
            }
        }
    }

    @Test
    fun `semibold atlas loads from the bundled licensed font`() {
        StbFontAtlas.load("/fonts/NotoSans-SemiBold.ttf").use { atlas ->
            assertTrue(atlas.glyph('Ж'.code).hasBitmap)
            assertTrue(atlas.lineHeight(18f, 1f) > 18f)
        }
    }

    @Test
    fun `native resources are released once and closed atlas rejects access`() {
        val atlas = StbFontAtlas.load("/fonts/NotoSans-Regular.ttf")

        atlas.close()
        atlas.close()

        assertFailsWith<IllegalStateException> { atlas.glyph('А'.code) }
        assertFailsWith<IllegalStateException> { atlas.pixels }
    }
}
