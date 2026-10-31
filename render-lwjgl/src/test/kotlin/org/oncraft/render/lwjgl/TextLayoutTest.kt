package org.oncraft.render.lwjgl

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TextLayoutTest {
    private lateinit var regular: StbFontAtlas
    private lateinit var semibold: StbFontAtlas

    @BeforeAll
    fun loadFonts() {
        regular = StbFontAtlas.load("/fonts/NotoSans-Regular.ttf")
        semibold = StbFontAtlas.load("/fonts/NotoSans-SemiBold.ttf")
    }

    @AfterAll
    fun closeFonts() {
        regular.close()
        semibold.close()
    }

    @Test
    fun `Russian and English text retains every Unicode code point`() {
        val laidOut = TextLayout().layout("Ая Ё hello", 400f, regular)

        assertEquals("Ая Ё hello".codePoints().toArray().toList(), laidOut.glyphs.map { it.codePoint })
        assertEquals(1, laidOut.lines.size)
        assertTrue(laidOut.width > 0f)
        assertTrue(laidOut.height >= regular.lineHeight(18f, 1f))
    }

    @Test
    fun `advances include font kerning between adjacent glyphs`() {
        val laidOut = TextLayout().layout("AV", 400f, regular)
        val first = laidOut.glyphs[0]
        val second = laidOut.glyphs[1]

        assertTrue(regular.kerning('A'.code, 'V'.code, 18f, 1f) < 0f)
        assertEquals(first.glyph.advance + regular.kerning('A'.code, 'V'.code, 18f, 1f), second.x)
        assertEquals(second.x + second.glyph.advance, laidOut.lines.single().width)
    }

    @Test
    fun `explicit newlines preserve empty lines`() {
        val laidOut = TextLayout().layout("one\n\ntwo", 400f, regular)

        assertEquals(listOf("one", "", "two"), laidOut.lineTexts())
        assertEquals(3, laidOut.lines.size)
    }

    @Test
    fun `word wrap uses the last whitespace instead of splitting a word`() {
        val laidOut = TextLayout().layout("alpha beta", 65f, regular)

        assertEquals(listOf("alpha", "beta"), laidOut.lineTexts())
        assertTrue(laidOut.lines.all { it.width <= 65f })
    }

    @Test
    fun `an overlong word is emergency wrapped without losing code points`() {
        val laidOut = TextLayout().layout("abcdefgh", 30f, regular)

        assertTrue(laidOut.lines.size > 1)
        assertEquals("abcdefgh", laidOut.lineTexts().joinToString(""))
        assertTrue(laidOut.lines.all { it.width <= 30f })
    }

    @Test
    fun `a surrogate pair produces one replacement glyph rather than two`() {
        val laidOut = TextLayout().layout("A😀B", 400f, regular)

        assertEquals(listOf('A'.code, 0xFFFD, 'B'.code), laidOut.glyphs.map { it.codePoint })
        assertEquals(regular.glyph(0xFFFD, 18f, 1f), laidOut.glyphs[1].glyph)
    }

    @Test
    fun `zero width still terminates and lays out every code point`() {
        val laidOut = TextLayout().layout("A😀B", 0f, regular)

        assertEquals(listOf("A", "�", "B"), laidOut.lineTexts())
        assertEquals(3, laidOut.glyphs.size)
        assertTrue(laidOut.glyphs.all { it.x.isFinite() && it.y.isFinite() })
    }

    @Test
    fun `cache key includes text width font size and scale`() {
        val layouts = TextLayout()
        val original = layouts.layout("Ая cache", 120f, regular, 18f, 1f)

        assertSame(original, layouts.layout("Ая cache", 120f, regular, 18f, 1f))
        assertNotSame(original, layouts.layout("Ая changed", 120f, regular, 18f, 1f))
        assertNotSame(original, layouts.layout("Ая cache", 121f, regular, 18f, 1f))
        assertNotSame(original, layouts.layout("Ая cache", 120f, semibold, 18f, 1f))
        assertNotSame(original, layouts.layout("Ая cache", 120f, regular, 19f, 1f))
        assertNotSame(original, layouts.layout("Ая cache", 120f, regular, 18f, 2f))
    }

    private fun LaidOutText.lineTexts(): List<String> = lines.map { line ->
        val text = glyphs.subList(line.startGlyphIndex, line.endGlyphIndex)
            .joinToString("") { String(Character.toChars(it.codePoint)) }
        text
    }
}
