package org.oncraft.render.lwjgl

import kotlin.math.max

data class PositionedGlyph(
    val codePoint: Int,
    val glyph: FontGlyph,
    val x: Float,
    val y: Float,
)

data class TextLine(
    val startGlyphIndex: Int,
    val endGlyphIndex: Int,
    val width: Float,
    val baseline: Float,
)

data class LaidOutText(
    val glyphs: List<PositionedGlyph>,
    val lines: List<TextLine>,
    val width: Float,
    val height: Float,
)

class TextLayout(cacheCapacity: Int = 128) {
    private val cache = object : LinkedHashMap<CacheKey, LaidOutText>(cacheCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, LaidOutText>) =
            size > cacheCapacity
    }

    fun layout(
        text: String,
        widthPx: Float,
        font: StbFontAtlas,
        sizePx: Float = 18f,
        scale: Float = 1f,
    ): LaidOutText {
        require(widthPx.isFinite()) { "Layout width must be finite" }
        val key = CacheKey(text, widthPx, font, sizePx, scale)
        cache[key]?.let { return it }
        val laidOut = layoutUncached(text, widthPx.coerceAtLeast(0f), font, sizePx, scale)
        cache[key] = laidOut
        return laidOut
    }

    private fun layoutUncached(
        text: String,
        widthPx: Float,
        font: StbFontAtlas,
        sizePx: Float,
        scale: Float,
    ): LaidOutText {
        val glyphs = mutableListOf<PositionedGlyph>()
        val lines = mutableListOf<TextLine>()
        val lineHeight = font.lineHeight(sizePx, scale)
        val baselineStep = font.ascent(sizePx, scale)
        val paragraphs = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        paragraphs.forEach { paragraph ->
            val codePoints = paragraph.codePoints().toArray().map { codePoint ->
                SourceGlyph(codePoint, font.glyph(codePoint, sizePx, scale))
            }
            layoutParagraph(codePoints, widthPx, font, sizePx, scale).forEach { range ->
                val startGlyph = glyphs.size
                var x = 0f
                for (index in range.start until range.endExclusive) {
                    val current = codePoints[index]
                    if (index > range.start) {
                        x += font.kerning(
                            codePoints[index - 1].glyph.codePoint,
                            current.glyph.codePoint,
                            sizePx,
                            scale,
                        )
                    }
                    glyphs += PositionedGlyph(current.glyph.codePoint, current.glyph, x, lines.size * lineHeight + baselineStep)
                    x += current.glyph.advance
                }
                lines += TextLine(startGlyph, glyphs.size, x, lines.size * lineHeight + baselineStep)
            }
        }
        return LaidOutText(
            glyphs = glyphs,
            lines = lines,
            width = lines.maxOfOrNull { it.width } ?: 0f,
            height = max(lineHeight, lines.size * lineHeight),
        )
    }

    private fun layoutParagraph(
        codePoints: List<SourceGlyph>,
        widthPx: Float,
        font: StbFontAtlas,
        sizePx: Float,
        scale: Float,
    ): List<GlyphRange> {
        if (codePoints.isEmpty()) return listOf(GlyphRange(0, 0))
        val result = mutableListOf<GlyphRange>()
        var lineStart = 0
        while (lineStart < codePoints.size) {
            var index = lineStart
            var lineWidth = 0f
            var lastWhitespace: Int? = null
            var emitted = false
            while (index < codePoints.size) {
                val current = codePoints[index]
                val kerning = if (index == lineStart) 0f else font.kerning(
                    codePoints[index - 1].glyph.codePoint,
                    current.glyph.codePoint,
                    sizePx,
                    scale,
                )
                val candidateWidth = lineWidth + kerning + current.glyph.advance
                if (index > lineStart && candidateWidth > widthPx) {
                    val whitespace = lastWhitespace
                    if (whitespace != null && whitespace > lineStart) {
                        var end = whitespace
                        while (end > lineStart && codePoints[end - 1].sourceCodePoint.isWhitespace()) end--
                        result += GlyphRange(lineStart, end)
                        var next = whitespace + 1
                        while (next < codePoints.size && codePoints[next].sourceCodePoint.isWhitespace()) next++
                        lineStart = next
                    } else {
                        result += GlyphRange(lineStart, index)
                        lineStart = index
                    }
                    emitted = true
                    break
                }
                lineWidth = candidateWidth
                if (current.sourceCodePoint.isWhitespace()) lastWhitespace = index
                index++
            }
            if (!emitted) {
                result += GlyphRange(lineStart, codePoints.size)
                lineStart = codePoints.size
            }
        }
        return result
    }

    private fun Int.isWhitespace() = Character.isWhitespace(this)

    private data class GlyphRange(val start: Int, val endExclusive: Int)

    private data class SourceGlyph(val sourceCodePoint: Int, val glyph: FontGlyph)

    private data class CacheKey(
        val text: String,
        val widthPx: Float,
        val font: StbFontAtlas,
        val sizePx: Float,
        val scale: Float,
    )
}
