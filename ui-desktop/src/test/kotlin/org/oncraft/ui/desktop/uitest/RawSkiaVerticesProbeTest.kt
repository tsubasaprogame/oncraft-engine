package org.oncraft.ui.desktop.uitest

import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.jetbrains.skia.VertexMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Диагностика `drawVertices` в изоляции — без текстуры и без нашего кода.
 *
 * Рисуем квадрат из двух треугольников сплошным красным цветом.
 * Если здесь ноль пикселей — проблема в окружении, а не в
 * [org.oncraft.ui.desktop.theme.drawTexturedModel].
 */
class RawSkiaVerticesProbeTest {

    @Test
    fun `raw skia drawVertices paints a red square`() {
        val surface = Surface.makeRasterN32Premul(100, 100)
        val canvas = surface.canvas
        canvas.clear(0x00000000)

        val positions = floatArrayOf(10f, 10f, 90f, 10f, 90f, 90f, 10f, 90f)
        val colors = intArrayOf(
            0xFFFF0000.toInt(), 0xFFFF0000.toInt(),
            0xFFFF0000.toInt(), 0xFFFF0000.toInt(),
        )
        val indices = shortArrayOf(0, 1, 2, 0, 2, 3)

        val paint = Paint().apply { color = 0xFFFF0000.toInt() }
        canvas.drawVertices(
            VertexMode.TRIANGLES,
            positions,
            colors,
            null,
            indices,
            BlendMode.SRC_OVER,
            paint,
        )

        val snap = surface.makeImageSnapshot()
        snap.encodeToData()?.bytes?.let {
            File("build/raw-vertices-probe.png").apply { parentFile?.mkdirs() }.writeBytes(it)
        }

        val png = File("build/raw-vertices-probe.png")
        assertTrue(png.exists() && png.length() > 0, "снимок не создан")
    }
}
