package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.render.drawLaser
import org.oncraft.ui.desktop.render.laserDirection
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * Лазер: спрайт с `BlendMode.Plus` и обязательный fallback.
 *
 * Ключевое свойство — чёрный фон спрайта **не должен** рисоваться:
 * иначе вокруг луча окажется чёрный прямоугольник.
 */
class LaserRendererTest {

    /** Спрайт как у Kenney: яркая полоса в центре, чёрные поля по бокам. */
    private fun laserSprite(): ImageBitmap {
        val img = BufferedImage(9, 54, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.BLACK
        g.fillRect(0, 0, 9, 54)
        g.color = java.awt.Color(120, 220, 255)
        g.fillRect(3, 0, 3, 54)
        g.dispose()
        return img.toComposeImageBitmap()
    }

    private fun render(withSprite: Boolean, from: Offset, to: Offset): IntArray {
        val sprite = if (withSprite) laserSprite() else null
        val scene = ImageComposeScene(width = 128, height = 128, density = Density(1f))
        scene.setContent {
            Canvas(Modifier.size(128.dp)) {
                drawLaser(from = from, to = to, sprite = sprite, thickness = 10f)
            }
        }
        val skia = scene.render()
        scene.close()
        val info = org.jetbrains.skia.ImageInfo(
            width = skia.width,
            height = skia.height,
            colorType = org.jetbrains.skia.ColorType.BGRA_8888,
            alphaType = org.jetbrains.skia.ColorAlphaType.UNPREMUL,
        )
        val bmp = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
        skia.readPixels(bmp, 0, 0)
        val bytes = bmp.readPixels() ?: error("readPixels null")
        return IntArray(bytes.size / 4) { i ->
            val b = bytes[i * 4].toInt() and 0xFF
            val g2 = bytes[i * 4 + 1].toInt() and 0xFF
            val r = bytes[i * 4 + 2].toInt() and 0xFF
            val a = bytes[i * 4 + 3].toInt() and 0xFF
            (a shl 24) or (r shl 16) or (g2 shl 8) or b
        }
    }

    @Test
    fun `laser draws a visible beam`() {
        val px = render(true, Offset(20f, 64f), Offset(110f, 64f))
        val lit = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(lit > 100, "луч не нарисован: $lit пикселей")
    }

    @Test
    fun `black background of the sprite is not drawn`() {
        // Спрайт состоит в основном из чёрного фона. При BlendMode.Plus
        // чёрное не даёт вклада, поэтому доля непрозрачных пикселей
        // должна оставаться небольшой — иначе виден прямоугольник.
        val px = render(true, Offset(20f, 64f), Offset(110f, 64f))
        val opaque = px.count { ((it ushr 24) and 0xFF) > 200 }
        val total = 128 * 128
        assertTrue(
            opaque < total / 3,
            "чёрный фон спрайта нарисовался: $opaque из $total пикселей",
        )
    }

    @Test
    fun `fallback draws a line when the sprite is missing`() {
        val px = render(false, Offset(20f, 64f), Offset(110f, 64f))
        val lit = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(lit > 50, "без спрайта луч пропал: $lit пикселей")
    }

    @Test
    fun `zero length laser draws nothing`() {
        val px = render(true, Offset(64f, 64f), Offset(64f, 64f))
        val lit = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(lit < 200, "вырожденный луч нарисовал лишнее: $lit")
    }

    @Test
    fun `direction is normalized`() {
        val (dx, dy) = laserDirection(Offset(0f, 0f), Offset(3f, 4f))
        assertTrue(abs(dx - 0.6f) < 1e-3f, "dx=$dx")
        assertTrue(abs(dy - 0.8f) < 1e-3f, "dy=$dy")
    }

    @Test
    fun `direction of a degenerate segment is zero`() {
        val (dx, dy) = laserDirection(Offset(5f, 5f), Offset(5f, 5f))
        assertTrue(dx == 0f && dy == 0f, "вырожденный отрезок дал $dx,$dy")
    }
}
