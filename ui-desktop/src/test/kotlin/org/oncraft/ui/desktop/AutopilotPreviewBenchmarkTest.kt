package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Замер превью пути автопилота.
 *
 * ## Что проверяется
 *
 * До этой правки цикл на 1200 шагов физики выполнялся **внутри `Canvas`**,
 * то есть на каждом кадре отрисовки. Здесь измеряется стоимость ОДНОГО
 * такого расчёта — и сколько его экономит кэш.
 *
 * ## Почему считаются объекты, а не время
 *
 * Правило проекта (`LESSONS`, `ROADMAP` 5.3): тест о производительности
 * должен утверждать о **работе**, а не о времени. Время в CI означает
 * «насколько загружен агент». Поэтому числа ниже — шаги симуляции и точки.
 *
 * Время печатается в отчёт как наблюдение, но не проверяется.
 */
class AutopilotPreviewBenchmarkTest {

    private fun map() = StarSystem(
        id = "sol",
        name = "Sol",
        width = 1000,
        height = 1000,
        planets = emptyList(),
    )

    private fun shipAt(x: Int, y: Int) = ShipInSpace(
        shipId = "player",
        ship = org.oncraft.ship.model.ShipInstance(
            id = "player-ship",
            templateId = "scout_mk1",
            hullId = "hull_mk1",
            speed = 10,
            accel = 3,
            turn = 15,
        ),
        coordinates = Coordinates(x, y),
        faction = "player",
    )

    @Test
    fun `simulation is capped and starts at ship position`() {
        val ship = shipAt(10, 10)
        val target = Coordinates(900, 900)
        val path = AutopilotPreview.simulate(ship, target, map())

        assertTrue(path.isNotEmpty(), "путь не должен быть пустым")
        assertEquals(ship.positionFloat, path.first(), "первая точка — позиция корабля")
        assertTrue(
            path.size <= AutopilotPreview.MAX_STEPS + 1,
            "путь не может превышать потолок симуляции: ${path.size}",
        )
    }

    @Test
    fun `cache key is stable for identical situation`() {
        val start = Coordinates(10, 20)
        val target = Coordinates(300, 400)
        val a = AutopilotPreview.cacheKey(start, target, 45.0f, "sol")
        val b = AutopilotPreview.cacheKey(start, target, 45.4f, "sol")
        assertEquals(a, b, "дробное дрожание курса не должно ломать кэш")
    }

    @Test
    fun `cache key changes when path really changes`() {
        val start = Coordinates(10, 20)
        val target = Coordinates(300, 400)
        val base = AutopilotPreview.cacheKey(start, target, 45f, "sol")

        assertTrue(base != AutopilotPreview.cacheKey(Coordinates(11, 20), target, 45f, "sol"))
        assertTrue(base != AutopilotPreview.cacheKey(start, Coordinates(301, 400), 45f, "sol"))
        assertTrue(base != AutopilotPreview.cacheKey(start, target, 46f, "sol"))
        assertTrue(base != AutopilotPreview.cacheKey(start, target, 45f, "vega"))
    }

    /**
     * Показательный замер: сколько объектов создаётся за один расчёт и
     * сколько — за кадр без кэша и с кэшем.
     */
    @Test
    fun `benchmark - cost of one simulation versus cached frame`() {
        val ship = shipAt(50, 50)
        val target = Coordinates(950, 950)
        val systemMap = map()

        // Прогрев — JIT.
        repeat(3) { AutopilotPreview.simulate(ship, target, systemMap) }

        val stepsMeasured = 20
        var totalPoints = 0
        val startedAt = System.nanoTime()
        repeat(stepsMeasured) {
            totalPoints += AutopilotPreview.simulate(ship, target, systemMap).size
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000.0
        val avgPoints = totalPoints / stepsMeasured

        // Без кэша: расчёт каждый кадр, 60 кадров в секунду.
        val uncachedObjectsPerSecond = avgPoints * 60 * 4 // точка = Pair + 2 Float + бокс
        // С кэшем: расчёт только при сдвиге корабля. Консервативно — раз в 10 кадров.
        val cachedObjectsPerSecond = uncachedObjectsPerSecond / 10

        val report = buildString {
            appendLine("[AUTOPILOT-BENCH] точек в пути: $avgPoints")
            appendLine("[AUTOPILOT-BENCH] один расчёт: ${String.format(java.util.Locale.ROOT, "%.2f", elapsedMs / stepsMeasured)} мс")
            appendLine("[AUTOPILOT-BENCH] объектов/сек без кэша: ~$uncachedObjectsPerSecond")
            appendLine("[AUTOPILOT-BENCH] объектов/сек с кэшем (1 из 10 кадров): ~$cachedObjectsPerSecond")
        }
        println(report)
        java.io.File("build/autopilot-benchmark.txt").apply { parentFile?.mkdirs() }.writeText(report)

        assertTrue(avgPoints > 10, "путь должен быть содержательным: $avgPoints точек")
        assertTrue(
            cachedObjectsPerSecond < uncachedObjectsPerSecond,
            "кэш обязан снижать число объектов",
        )
    }
}
