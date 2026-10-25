package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.oncraft.ui.desktop.render.SpriteSheet
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Сетка спрайт-листа и привязка кадра к тику.
 *
 * Основное требование — **детерминизм**: один и тот же тик обязан давать
 * один и тот же кадр, иначе реплей (TD-230) разойдётся с живым прогоном.
 */
class SpriteSheetTest {

    private fun sheet(width: Int, height: Int, cols: Int, rows: Int): SpriteSheet {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, width, height)
        g.dispose()
        return SpriteSheet(img.toComposeImageBitmap(), cols, rows)
    }

    @Test
    fun `frame size is image size divided by grid`() {
        val s = sheet(1024, 1024, 8, 8)
        assertEquals(128, s.frameWidth)
        assertEquals(128, s.frameHeight)
        assertEquals(64, s.totalFrames)
        assertTrue(s.isUsable)
    }

    @Test
    fun `first middle and last frame give correct offsets`() {
        val s = sheet(1024, 1024, 8, 8)

        assertEquals(IntOffset(0, 0), s.frameAt(0).first)
        assertEquals(IntSize(128, 128), s.frameAt(0).second)

        // Кадр 9 — вторая строка, вторая колонка.
        assertEquals(IntOffset(128, 128), s.frameAt(9).first)

        // Последний кадр 63 — нижний правый угол.
        assertEquals(IntOffset(896, 896), s.frameAt(63).first)
    }

    @Test
    fun `frame index wraps around`() {
        val s = sheet(1024, 1024, 8, 8)
        assertEquals(s.frameAt(0).first, s.frameAt(64).first)
        assertEquals(s.frameAt(5).first, s.frameAt(69).first)
        // Отрицательный индекс не должен уводить srcOffset в минус.
        assertEquals(s.frameAt(63).first, s.frameAt(-1).first)
    }

    @Test
    fun `frame at tick is deterministic`() {
        val s = sheet(1024, 1024, 8, 8)
        val a = s.frameAtTick(120L, ticksPerFrame = 2)
        val b = s.frameAtTick(120L, ticksPerFrame = 2)
        assertEquals(a.first, b.first)
        assertEquals(a.second, b.second)

        // 120 / 2 = 60-й кадр от начала.
        assertEquals(s.frameAt(60).first, a.first)
    }

    @Test
    fun `tick smaller than frame length keeps first frame`() {
        val s = sheet(1024, 1024, 8, 8)
        assertEquals(s.frameAt(0).first, s.frameAtTick(0L, ticksPerFrame = 4).first)
        assertEquals(s.frameAt(0).first, s.frameAtTick(3L, ticksPerFrame = 4).first)
        assertEquals(s.frameAt(1).first, s.frameAtTick(4L, ticksPerFrame = 4).first)
    }

    @Test
    fun `zero ticks per frame does not divide by zero`() {
        val s = sheet(1024, 1024, 8, 8)
        val frame = s.frameAtTick(100L, ticksPerFrame = 0)
        assertEquals(s.frameAt(0).first, frame.first)
    }

    @Test
    fun `wrong grid is reported as unusable`() {
        // 10 колонок на 7 пикселей: на кадр приходится 0px ширины.
        val s = sheet(7, 7, 10, 10)
        assertFalse(s.isUsable, "неверная сетка должна распознаваться")
        // И не должна падать при запросе кадра.
        assertEquals(IntSize(0, 0), s.frameAt(0).second)
    }

    @Test
    fun `one pixel remainder per frame stays usable`() {
        // 1000 / 3 = 333 + 1 в остатке — допустимый случай упаковщика.
        val s = sheet(1000, 1000, 3, 3)
        assertTrue(s.isUsable, "остаток в 1 пиксель не должен ломать лист")
    }

    @Test
    fun `zero columns does not crash`() {
        val s = sheet(100, 100, 0, 0)
        assertFalse(s.isUsable)
        assertEquals(IntSize(0, 0), s.frameAt(3).second)
    }
}
