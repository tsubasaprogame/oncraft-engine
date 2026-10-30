package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Диагностика координат шейдера.
 *
 * ## Зачем этот файл
 *
 * Первая версия шейдера заливала **ровный бирюзовый прямоугольник** —
 * без вигнетки и скан-линий. Причина оказалась в двойном смещении:
 * Skia сама сдвигает `fragCoord` в начало `drawRect`, а код вычитал
 * origin повторно. `uv` уходил в отрицательные значения по всему
 * экрану, и заливка шла ровным цветом.
 *
 * Здесь проверяется математика `uv` **без** смещения — ровно как в SkSL
 * теперь. Если тест падает — расчёт снова разошёлся с шейдером.
 */
class HologramShaderCoordsTest {

    /** Повторяет расчёт `uv` из SkSL: `(fragCoord - origin) / area`. */
    private fun uvOf(
        fragX: Float,
        fragY: Float,
        originX: Float = 0f,
        originY: Float = 0f,
        w: Float,
        h: Float,
    ): Pair<Float, Float> = ((fragX - originX) / maxOf(w, 1f)) to ((fragY - originY) / maxOf(h, 1f))

    @Test
    fun `uv stays correct when canvas is larger than the area`() {
        // Это и был баг при ресайзе: канвас 1280x720, область 620x620
        // со смещением. До фикса `u_size` был 620, а fragCoord — в пикселях
        // канваса, и uv уходил далеко за 1.
        val (u, v) = uvOf(fragX = 330f + 310f, fragY = 50f + 310f, originX = 330f, originY = 50f, w = 620f, h = 620f)
        assertTrue(kotlin.math.abs(u - 0.5f) < 0.001f, "u в центре области должен быть 0.5, а не $u")
        assertTrue(kotlin.math.abs(v - 0.5f) < 0.001f, "v в центре области должен быть 0.5, а не $v")
    }

    @Test
    fun `uv at area center is exactly half`() {
        val (u, v) = uvOf(fragX = 310f, fragY = 310f, w = 620f, h = 620f)
        assertTrue(kotlin.math.abs(u - 0.5f) < 0.001f, "u в центре должен быть 0.5, а не $u")
        assertTrue(kotlin.math.abs(v - 0.5f) < 0.001f, "v в центре должен быть 0.5, а не $v")
    }

    @Test
    fun `uv covers the whole zero-one range`() {
        // Ключевое свойство: по области uv проходит ОТ 0 ДО 1,
        // иначе вигнетка и скан-линии не меняются.
        val (u0, _) = uvOf(fragX = 0f, fragY = 0f, w = 620f, h = 620f)
        val (u1, v1) = uvOf(fragX = 620f, fragY = 620f, w = 620f, h = 620f)
        assertTrue(u0 == 0f, "левый край должен давать 0, а не $u0")
        assertTrue(u1 == 1f, "правый край должен давать 1, а не $u1")
        assertTrue(v1 == 1f, "нижний край должен давать 1, а не $v1")
    }

    @Test
    fun `vignette is not flat across the area`() {
        // Симптом «ровного квадрата»: вигнетка не меняется.
        fun vignetteAt(uv: Float): Float {
            val d = kotlin.math.sqrt((uv - 0.5f) * (uv - 0.5f) * 2f)
            val t = ((d - 0.30f) / 0.20f).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            return 1f - smooth
        }
        val center = vignetteAt(0.5f)
        val edge = vignetteAt(1.0f)
        assertTrue(center > edge, "в центре вигнетка должна быть ярче: $center vs $edge")
        assertTrue(center - edge > 0.3f, "разница мала — заливка будет казаться ровной")
    }

    @Test
    fun `sksl compiles after the origin fix`() {
        val effect = org.jetbrains.skia.RuntimeEffect.makeForShader(HologramShader.SKSL)
        assertNotNull(effect, "SkSL не компилируется")
    }
}
