package org.oncraft.ui.desktop.render

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 6 / Д1: замер кадра работает.
 *
 * До этого пункта `RenderStats.frameMillis` объявлялось и читалось,
 * но **никто его не записывал** — F3 всегда показывал `FPS: 0`,
 * и любое решение о производительности принималось наугад.
 *
 * Здесь проверяется само вычисление FPS. Присваивание живёт
 * в `SystemMapView` (composable-эффект `withFrameMillis`), потому что
 * внутри `DrawScope` этот механизм недоступен.
 */
class RenderStatsFrameTest {

    @Test
    fun `frame time converts to fps`() {
        val stats = RenderStats()
        stats.frameMillis = 16.6f

        assertTrue(stats.snapshot().contains("FPS: 60"), stats.snapshot())
    }

    @Test
    fun `zero frame time does not divide by zero`() {
        // Стартовое состояние: до первого кадра времени ещё нет.
        val stats = RenderStats()

        assertTrue(stats.snapshot().contains("FPS: 0"), stats.snapshot())
    }

    @Test
    fun `snapshot includes the ship counters`() {
        val stats = RenderStats()
        stats.totalShips = 340
        stats.drawnShips = 51
        stats.culledShips = 289

        val text = stats.snapshot()

        assertTrue(text.contains("Total: 340"), text)
        assertTrue(text.contains("Rendered: 51"), text)
        assertTrue(text.contains("Culled: 289"), text)
    }

    @Test
    fun `reset clears counters but keeps frame time`() {
        val stats = RenderStats()
        stats.frameMillis = 20f
        stats.totalShips = 10

        stats.reset()

        assertTrue(stats.snapshot().contains("FPS: 50"), "Время кадра не сбрасывается")
        assertFalse(stats.snapshot().contains("Total: 10"), "Счётчики сброшены")
    }
}
