package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StbFontAtlasTest {
    @Test
    fun `regular atlas contains Cyrillic bitmaps and normalized texture coordinates`() {
        StbFontAtlas.load("/fonts/Canada1500-Regular.ttf").use { atlas ->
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
    fun `bold atlas loads from the bundled public domain font`() {
        StbFontAtlas.load("/fonts/Canada1500-Bold.ttf").use { atlas ->
            assertTrue(atlas.glyph('Ж'.code).hasBitmap)
            assertTrue(atlas.lineHeight(18f, 1f) > 18f)
        }
    }

    @Test
    fun `font unit metrics use raw STB pixel height scale with sane line bounds`() {
        val bytes = StbFontAtlasTest::class.java.getResourceAsStream("/fonts/Canada1500-Regular.ttf")!!
            .use { it.readAllBytes() }
        val fontData = org.lwjgl.system.MemoryUtil.memAlloc(bytes.size)
        val fontInfo = org.lwjgl.stb.STBTTFontinfo.malloc()
        try {
            fontData.put(bytes).flip()
            assertTrue(org.lwjgl.stb.STBTruetype.stbtt_InitFont(fontInfo, fontData))
            org.lwjgl.system.MemoryStack.stackPush().use { stack ->
                val ascent = stack.mallocInt(1)
                val descent = stack.mallocInt(1)
                val lineGap = stack.mallocInt(1)
                org.lwjgl.stb.STBTruetype.stbtt_GetFontVMetrics(fontInfo, ascent, descent, lineGap)
                val rawScale = org.lwjgl.stb.STBTruetype.stbtt_ScaleForPixelHeight(fontInfo, 18f) * 2f
                val expectedAscent = ascent.get(0) * rawScale
                val expectedLineHeight = (ascent.get(0) - descent.get(0) + lineGap.get(0)) * rawScale * 1.45f
                val expectedKerning = org.lwjgl.stb.STBTruetype.stbtt_GetCodepointKernAdvance(
                    fontInfo,
                    'A'.code,
                    'V'.code,
                ) * rawScale

                StbFontAtlas.load("/fonts/Canada1500-Regular.ttf").use { atlas ->
                    assertEquals(expectedAscent, atlas.ascent(18f, 2f), 0.0001f)
                    assertEquals(expectedLineHeight, atlas.lineHeight(18f, 2f), 0.0001f)
                    assertEquals(expectedKerning, atlas.kerning('A'.code, 'V'.code, 18f, 2f), 0.0001f)
                    assertTrue(atlas.ascent(18f, 1f) in 8f..30f)
                    assertTrue(atlas.lineHeight(18f, 1f) in 18f..40f)
                }
            }
        } finally {
            fontInfo.free()
            org.lwjgl.system.MemoryUtil.memFree(fontData)
        }
    }

    @Test
    fun `native resources are released once and closed atlas rejects access`() {
        val atlas = StbFontAtlas.load("/fonts/Canada1500-Regular.ttf")

        atlas.close()
        atlas.close()

        assertFailsWith<IllegalStateException> { atlas.glyph('А'.code) }
        assertFailsWith<IllegalStateException> { atlas.pixels }
    }

    @Test
    fun `failed range packing finalizes pack state exactly once`() {
        val bytes = StbFontAtlasTest::class.java.getResourceAsStream("/fonts/Canada1500-Regular.ttf")!!
            .use { it.readAllBytes() }
        val fontData = org.lwjgl.system.MemoryUtil.memAlloc(bytes.size)
        val pixelData = org.lwjgl.system.MemoryUtil.memAlloc(1024 * 1024)
        try {
            fontData.put(bytes).flip()
            org.lwjgl.system.MemoryUtil.memSet(pixelData, 0)
            var packEndCalls = 0

            assertFailsWith<IllegalStateException> {
                StbFontAtlas.packGlyphs(fontData, pixelData, 4096f) { context ->
                    packEndCalls++
                    org.lwjgl.stb.STBTruetype.stbtt_PackEnd(context)
                }
            }

            assertEquals(1, packEndCalls)
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(pixelData)
            org.lwjgl.system.MemoryUtil.memFree(fontData)
        }
    }
}
