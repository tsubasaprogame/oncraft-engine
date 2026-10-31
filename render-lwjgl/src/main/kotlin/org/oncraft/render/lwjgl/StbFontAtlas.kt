package org.oncraft.render.lwjgl

import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTTPackContext
import org.lwjgl.stb.STBTTPackedchar
import org.lwjgl.stb.STBTruetype.stbtt_GetCodepointKernAdvance
import org.lwjgl.stb.STBTruetype.stbtt_GetFontVMetrics
import org.lwjgl.stb.STBTruetype.stbtt_InitFont
import org.lwjgl.stb.STBTruetype.stbtt_PackBegin
import org.lwjgl.stb.STBTruetype.stbtt_PackEnd
import org.lwjgl.stb.STBTruetype.stbtt_PackFontRange
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil.memAlloc
import org.lwjgl.system.MemoryUtil.memFree
import org.lwjgl.system.MemoryUtil.memSet
import java.nio.ByteBuffer

private const val ATLAS_SIZE = 1024
private const val REPLACEMENT_CODE_POINT = 0xFFFD

private data class BakedGlyph(
    val advance: Float,
    val xOffset: Float,
    val yOffset: Float,
    val width: Float,
    val height: Float,
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
)

data class FontGlyph(
    val codePoint: Int,
    val advance: Float,
    val xOffset: Float,
    val yOffset: Float,
    val width: Float,
    val height: Float,
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
) {
    val hasBitmap: Boolean
        get() = width > 0f && height > 0f
}

class StbFontAtlas private constructor(
    private val fontData: ByteBuffer,
    private val pixelData: ByteBuffer,
    private val fontInfo: STBTTFontinfo,
    private val glyphs: Map<Int, BakedGlyph>,
    private val bakedSize: Float,
    private val ascent: Int,
    private val descent: Int,
    private val lineGap: Int,
) : AutoCloseable {
    val width: Int = ATLAS_SIZE
    val height: Int = ATLAS_SIZE
    private var open = true

    val pixels: ByteBuffer
        get() {
            checkOpen()
            return pixelData.asReadOnlyBuffer()
        }

    fun glyph(codePoint: Int, sizePx: Float = bakedSize, scale: Float = 1f): FontGlyph {
        checkOpen()
        val resolvedCodePoint = if (codePoint in glyphs) codePoint else REPLACEMENT_CODE_POINT
        val baked = glyphs.getValue(resolvedCodePoint)
        val factor = metricFactor(sizePx, scale)
        return FontGlyph(
            codePoint = resolvedCodePoint,
            advance = baked.advance * factor,
            xOffset = baked.xOffset * factor,
            yOffset = baked.yOffset * factor,
            width = baked.width * factor,
            height = baked.height * factor,
            u0 = baked.u0,
            v0 = baked.v0,
            u1 = baked.u1,
            v1 = baked.v1,
        )
    }

    fun kerning(leftCodePoint: Int, rightCodePoint: Int, sizePx: Float, scale: Float): Float {
        checkOpen()
        val left = if (leftCodePoint in glyphs) leftCodePoint else REPLACEMENT_CODE_POINT
        val right = if (rightCodePoint in glyphs) rightCodePoint else REPLACEMENT_CODE_POINT
        return stbtt_GetCodepointKernAdvance(fontInfo, left, right) * metricFactor(sizePx, scale)
    }

    fun ascent(sizePx: Float, scale: Float): Float {
        checkOpen()
        return ascent * metricFactor(sizePx, scale)
    }

    fun lineHeight(sizePx: Float, scale: Float): Float {
        checkOpen()
        return (ascent - descent + lineGap) * metricFactor(sizePx, scale) * LINE_HEIGHT_FACTOR
    }

    override fun close() {
        if (!open) return
        open = false
        fontInfo.free()
        memFree(fontData)
        memFree(pixelData)
    }

    private fun metricFactor(sizePx: Float, scale: Float): Float {
        require(sizePx.isFinite() && sizePx > 0f) { "Font size must be finite and positive" }
        require(scale.isFinite() && scale > 0f) { "Font scale must be finite and positive" }
        return sizePx * scale / bakedSize
    }

    private fun checkOpen() = check(open) { "Font atlas is closed" }

    companion object {
        private const val LINE_HEIGHT_FACTOR = 1.45f

        fun load(resourcePath: String, bakedSize: Float = 32f): StbFontAtlas {
            require(bakedSize.isFinite() && bakedSize > 0f) { "Baked size must be finite and positive" }
            val bytes = StbFontAtlas::class.java.getResourceAsStream(resourcePath)?.use { it.readAllBytes() }
                ?: throw IllegalArgumentException("Font resource not found: $resourcePath")
            val fontData = memAlloc(bytes.size)
            val pixelData = memAlloc(ATLAS_SIZE * ATLAS_SIZE)
            val fontInfo = STBTTFontinfo.malloc()
            try {
                fontData.put(bytes).flip()
                memSet(pixelData, 0)
                check(stbtt_InitFont(fontInfo, fontData)) { "Invalid TrueType font: $resourcePath" }
                val glyphs = packGlyphs(fontData, pixelData, fontInfo, bakedSize)
                MemoryStack.stackPush().use { stack ->
                    val ascent = stack.mallocInt(1)
                    val descent = stack.mallocInt(1)
                    val lineGap = stack.mallocInt(1)
                    stbtt_GetFontVMetrics(fontInfo, ascent, descent, lineGap)
                    return StbFontAtlas(
                        fontData = fontData,
                        pixelData = pixelData,
                        fontInfo = fontInfo,
                        glyphs = glyphs,
                        bakedSize = bakedSize,
                        ascent = ascent.get(0),
                        descent = descent.get(0),
                        lineGap = lineGap.get(0),
                    )
                }
            } catch (failure: Throwable) {
                fontInfo.free()
                memFree(fontData)
                memFree(pixelData)
                throw failure
            }
        }

        private fun packGlyphs(
            fontData: ByteBuffer,
            pixelData: ByteBuffer,
            fontInfo: STBTTFontinfo,
            bakedSize: Float,
        ): Map<Int, BakedGlyph> {
            val context = STBTTPackContext.malloc()
            try {
                check(stbtt_PackBegin(context, pixelData, ATLAS_SIZE, ATLAS_SIZE, 0, 1)) {
                    "Unable to initialize font atlas"
                }
                val result = linkedMapOf<Int, BakedGlyph>()
                listOf(
                    32 to 95,
                    0x0400 to 0x60,
                    0x2000 to 0x70,
                    REPLACEMENT_CODE_POINT to 1,
                ).forEach { (first, count) ->
                    val packed = STBTTPackedchar.calloc(count)
                    try {
                        check(stbtt_PackFontRange(context, fontData, 0, bakedSize, first, packed)) {
                            "Font glyphs do not fit the atlas at $first"
                        }
                        repeat(count) { index ->
                            val value = packed.get(index)
                            result[first + index] = BakedGlyph(
                                advance = value.xadvance(),
                                xOffset = value.xoff(),
                                yOffset = value.yoff(),
                                width = value.xoff2() - value.xoff(),
                                height = value.yoff2() - value.yoff(),
                                u0 = value.x0().toFloat() / ATLAS_SIZE,
                                v0 = value.y0().toFloat() / ATLAS_SIZE,
                                u1 = value.x1().toFloat() / ATLAS_SIZE,
                                v1 = value.y1().toFloat() / ATLAS_SIZE,
                            )
                        }
                    } finally {
                        packed.free()
                    }
                }
                stbtt_PackEnd(context)
                check(REPLACEMENT_CODE_POINT in result)
                return result
            } finally {
                context.free()
            }
        }
    }
}
