package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.render.BenchmarkShip
import org.oncraft.ui.desktop.render.ShipLodBenchmark
import java.io.File

/**
 * Где LOD перестаёт спасать: зависимость времени кадра от числа кораблей.
 *
 * ## Зачем отдельный тест
 *
 * Замер на 1000 кораблях даёт один факт: «не влезает». Для решения
 * «нужен ли OpenGL» нужна **кривая**: при каком числе кораблей кадр
 * выходит за 16.6 мс. В игре одновременно бывает 10–30 кораблей,
 * 1000 — сценарий стратегии, которого сейчас нет.
 *
 * Результат пишется в `build/lod-curve.md`.
 */
@OptIn(ExperimentalTestApi::class)
class ShipLodCurveTest {

    private fun measure(count: Int, useLod: Boolean): Double {
        val ships = List(count) { i ->
            // Доли экрана: центр — 0.5. Три кольца так, чтобы на каждом
            // уровне LOD было около трети кораблей.
            val ring = i % 3
            val idx = i / 3
            val perRing = (count + 2) / 3
            val t = (idx + 0.5f) / perRing
        // Полуразмеры viewport в долях: ширину и высоту нормируем отдельно,
        // чтобы кольца были круглыми в пикселях.
        val radius = when (ring) {
            0 -> 0.20f + 0.45f * kotlin.math.sqrt(t)  // внутри экрана → FULL
            1 -> 0.70f + 0.20f * kotlin.math.sqrt(t)  // на краю → SPRITE
            else -> 1.00f + 0.40f * kotlin.math.sqrt(t) // за краем → DOT
        }
            val angle = idx * 2.39996f
            BenchmarkShip(
                id = "s$i",
                x = 0.5f + kotlin.math.cos(angle) * radius,
                y = 0.5f + kotlin.math.sin(angle) * radius,
            )
        }
        var ms = 0.0
        uiTest {
            setContent {
                ShipLodBenchmark(
                    ships = ships,
                    useLod = useLod,
                    modifier = Modifier.size(1280.dp, 720.dp),
                )
            }
            repeat(5) { captureFrame() }
            val t0 = System.nanoTime()
            repeat(15) { captureFrame() }
            ms = (System.nanoTime() - t0) / 1_000_000.0 / 15.0
        }
        return ms
    }

    @Test
    fun `frame time curve across ship counts`() {
        val counts = listOf(24, 50, 100, 250, 500, 1000)
        val budget = 16.6

        val rows = counts.map { n ->
            val noLod = measure(n, useLod = false)
            val withLod = measure(n, useLod = true)
            n to (noLod to withLod)
        }

        val report = buildString {
            appendLine("# Кривая времени кадра: LOD и куллинг")
            appendLine()
            appendLine("Бюджет 60 fps = ${budget} мс/кадр.")
            appendLine()
            appendLine("| Кораблей | Без LOD, мс | С LOD, мс | Ускорение | LOD в бюджете |")
            appendLine("|---:|---:|---:|---:|---|")
            rows.forEach { (n, pair) ->
                val (noLod, withLod) = pair
                val accel = if (withLod > 0) noLod / withLod else 0.0
                val ok = if (withLod <= budget) "да" else "нет"
                appendLine(
                    "| $n | ${"%.2f".format(noLod)} | ${"%.2f".format(withLod)} | " +
                        "${"%.1f".format(accel)}x | $ok |",
                )
            }
            appendLine()
            val maxOk = rows.filter { it.second.second <= budget }.maxOfOrNull { it.first }
            appendLine(
                if (maxOk != null) {
                    "**Порог: до $maxOk кораблей кадр укладывается в бюджет с LOD.**"
                } else {
                    "**Ни одно из замеренных значений не уложилось в бюджет.**"
                },
            )
        }

        File("build/lod-curve.md").apply { parentFile?.mkdirs() }.writeText(report)
    }
}
