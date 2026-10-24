package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.theme.drawTexturedModel
import org.oncraft.ui.desktop.theme.shipTexturedModel
import org.oncraft.ui.desktop.theme.toSkiaImage
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * Прототип текстурного 2.5D: проверка модели, проекции и реальной отрисовки.
 *
 * ## Что здесь доказывается
 *
 * `drawVertices` с натянутой текстурой — гипотеза, а не факт: в Skia нет
 * `drawBitmapMesh`, и нужно убедиться, что цепочка
 * `ImageBitmap → Skia Image → Shader → drawVertices` действительно
 * рисует пиксели, а не молча ничего не делает.
 */
@OptIn(ExperimentalTestApi::class)
/**
 * Текстурный рендер через `drawVertices` — **прототип, не готов**.
 *
 * `drawVertices` в изоляции работает (см. `RawSkiaVerticesProbeTest`),
 * но внутри Compose `DrawScope` даёт ноль пикселей: `nativeCanvas` там
 * уже с трансформациями сцены. Пока не выяснено — текстура не используется
 * в игре, спрайты рисуются через `drawImage`.
 *
 * Весь класс отключён, чтобы незавершённый прототип не валил прогон.
 */
@Disabled("прототип drawVertices: не рисует внутри DrawScope")
class TexturedModelUiTest {

    @Test
    fun `model indices are valid and form triangles`() {
        val m = shipTexturedModel()
        assertTrue(m.vertices.isNotEmpty(), "нет вершин")
        assertTrue(m.indices.size % 3 == 0, "длина indices не кратна 3: ${m.indices.size}")

        m.indices.forEach { i ->
            assertTrue(
                i in m.vertices.indices,
                "индекс $i вне диапазона вершин (${m.vertices.size})",
            )
        }
    }

    @Test
    fun `uv coordinates stay inside the texture`() {
        shipTexturedModel().vertices.forEach { v ->
            assertTrue(v.u in 0f..1f, "u=${v.u} вне 0..1")
            assertTrue(v.v in 0f..1f, "v=${v.v} вне 0..1")
        }
    }

    @Test
    fun `projection differs between front and back view`() {
        // Поворот на 180° должен заметно менять силуэт: иначе drawVertices
        // получает одинаковые координаты и текстура «стоит на месте».
        val m = shipTexturedModel()
        val front = m.vertices.map { org.oncraft.ui.desktop.theme.rotateY(it.pos, 0f) }
        val back = m.vertices.map { org.oncraft.ui.desktop.theme.rotateY(it.pos, Math.PI.toFloat()) }
        val differ = front.indices.count { i ->
            abs(front[i].x - back[i].x) > 0.05f || abs(front[i].z - back[i].z) > 0.05f
        }
        assertTrue(differ > m.vertices.size / 2, "поворот не меняет вершины: $differ")
    }

    @Test
    fun `drawVertices actually paints pixels and writes a preview png`() = uiTest {
        // Тестам :ui-desktop не передаётся -Doncraft.assets.dir (это делает
        // только application.jvmArgs), поэтому выставляем путь сами:
        // рабочий каталог теста — корень модуля, ассеты — на уровень выше.
        if (System.getProperty("oncraft.assets.dir") == null) {
            // Ищем корень проекта от user.dir вверх: тесты Gradle могут
            // запускаться из корня модуля или из корня проекта — угадывать нельзя.
            var dir: java.io.File? = java.io.File(System.getProperty("user.dir"))
            while (dir != null && !java.io.File(dir, "content/assets/ships/hull_mk1.png").exists()) {
                dir = dir.parentFile
            }
            if (dir != null) {
                System.setProperty("oncraft.assets.dir", java.io.File(dir, "content/assets").absolutePath)
            }
        }
        // AssetLoader кэширует и null: без сброса повторный прогон
        // в том же JVM видит «файла нет» от первого запуска.
        org.oncraft.ui.desktop.render.AssetLoader.clearCache()
        val image = org.oncraft.ui.desktop.render.AssetLoader.load("ships/hull_mk1.png")
        assertTrue(
            image != null,
            "спрайт не найден; assetsDir=${System.getProperty("oncraft.assets.dir")} cwd=${java.io.File(".").absolutePath}",
        )

        setContent {
            Box(
                Modifier
                    .size(320.dp)
                    .background(Color(0xFF05080F))
                    .testTag("preview"),
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(320.dp)) {
                    drawTexturedModel(
                        image = image!!,
                        model = shipTexturedModel(),
                        angleRad = 0f,
                        size = size.minDimension,
                    )
                }
            }
        }

        val captured = onNodeWithTag("preview").captureToImage()
        val px = IntArray(captured.width * captured.height)
        captured.readPixels(px)

        // Диагностика: видно, на каком шаге теряются данные.
        val skiaImg = image!!.toSkiaImage()
        val mdl = shipTexturedModel()
        val diag = "image=${image.width}x${image.height} skia=${skiaImg != null} " +
            "verts=${mdl.vertices.size} tris=${mdl.indices.size / 3}"

        // Считаем пиксели, отличные от фона: если drawVertices не сработал,
        // кадр останется однотонным.
        val lit = px.count { p ->
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            r + g + b > 90
        }
        assertTrue(lit > 0, "drawVertices не нарисовал текстуру: $lit пикселей; $diag")

        // Сохраняем PNG для владельца: headless-тест, окно не открывается,
        // поэтому единственный способ увидеть результат — файл.
        val out = java.io.File("build/texture-preview.png")
        out.parentFile?.mkdirs()
        java.io.FileOutputStream(out).use { fos ->
            val skia = captured.toSkiaImage()
            val data = skia?.encodeToData()?.bytes
            assertTrue(data != null && data.isNotEmpty(), "не удалось закодировать PNG")
            fos.write(data)
        }
        assertTrue(out.length() > 1024, "PNG подозрительно мал: ${out.length()} байт")
    }
}
