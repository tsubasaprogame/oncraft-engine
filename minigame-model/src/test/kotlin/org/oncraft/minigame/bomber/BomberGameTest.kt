package org.oncraft.minigame.bomber

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.minigame.model.MinigameOutcome

/**
 * SR2 «Бомбер»: правила из конфига, а не из кода.
 *
 * Это доказательство выразимости: если карта, ветер, боезапас и hazard
 * выражены данными, то и остальные квесты SR2 выражаются без правки `.kt`.
 */
class BomberGameTest {

    /** Карта 2x2: каждый сектор принимает свой тип урона. */
    private fun smallConfig(
        ammo: Map<String, Int> = mapOf("poison" to 4),
        hazard: List<HazardCell> = emptyList(),
        noDoubleHit: Boolean = true,
    ) = BomberConfig(
        grid = listOf(
            listOf(listOf("poison"), listOf("poison")),
            listOf(listOf("poison"), listOf("poison")),
        ),
        ammo = ammo,
        windDriftBand = listOf(
            WindBand(min = 1, max = 5, driftMin = 0, driftMax = 0),
            WindBand(min = 6, max = 12, driftMin = 1, driftMax = 1),
            WindBand(min = 13, max = 20, driftMin = 2, driftMax = 2),
        ),
        hazardCells = hazard,
        noDoubleHit = noDoubleHit,
        startX = 0,
        startY = 0,
        seedSalt = 7L,
    )

    // ── 1. Диапазоны сноса ветром ────────────────────────────────────────

    @Test
    fun `wind bands map speed to drift`() {
        val config = smallConfig()

        assertEquals(0..0, config.driftFor(1))
        assertEquals(0..0, config.driftFor(5))
        assertEquals(1..1, config.driftFor(6), "SR2: 6-7 даёт снос 0-1, здесь упрощённо 1")
        assertEquals(1..1, config.driftFor(12))
        assertEquals(2..2, config.driftFor(20))
    }

    @Test
    fun `speed above all bands uses the last one`() {
        val config = smallConfig()
        assertEquals(2..2, config.driftFor(99), "Скорость вне шкалы не должна падать")
    }

    // ── 2. Детерминизм ветра ─────────────────────────────────────────────

    @Test
    fun `same seed gives the same wind sequence`() {
        val config = smallConfig()
        val first = (0L..5L).map { BomberGame.windAt(config, config.seedSalt, it) }
        val second = (0L..5L).map { BomberGame.windAt(config, config.seedSalt, it) }

        assertEquals(first, second, "Ветер обязан быть воспроизводимым")
    }

    @Test
    fun `wind stays inside the declared bands`() {
        val config = smallConfig()
        val min = config.windDriftBand.first().min
        val max = config.windDriftBand.last().max

        (0L..30L).forEach {
            val wind = BomberGame.windAt(config, config.seedSalt, it)
            assertTrue(wind in min..max, "Ветер $wind вне шкалы $min..$max")
        }
    }

    @Test
    fun `different seeds give different wind sequences`() {
        val config = smallConfig()
        val a = (0L..10L).map { BomberGame.windAt(config, 1L, it) }
        val b = (0L..10L).map { BomberGame.windAt(config, 999L, it) }

        assertFalse(a == b, "Разные seed не должны давать одинаковую последовательность")
    }

    // ── 3. Выстрелы и разрушение ─────────────────────────────────────────

    @Test
    fun `shot with the right damage type destroys the sector`() {
        val config = smallConfig()
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Shoot("poison"), config)

        assertTrue((0 to 0) in after.destroyed)
        assertEquals(3, after.ammoOf("poison"), "Снаряд потрачен")
    }

    @Test
    fun `shot with the wrong damage type spends ammo but does nothing`() {
        val config = smallConfig(ammo = mapOf("poison" to 2, "thermal" to 2))
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Shoot("thermal"), config)

        assertFalse((0 to 0) in after.destroyed, "Сектор не принял этот тип урона")
        assertEquals(1, after.ammoOf("thermal"), "Снаряд всё равно потрачен")
    }

    @Test
    fun `repeated hit on a destroyed sector does nothing`() {
        val config = smallConfig(noDoubleHit = true)
        val state = BomberGame.initial(config, 1L)

        val once = BomberGame.apply(state, BomberMove.Shoot("poison"), config)
        val twice = BomberGame.apply(once, BomberMove.Shoot("poison"), config)

        assertEquals(once.destroyed, twice.destroyed, "Повторный удар не даёт эффекта")
        assertEquals(2, twice.ammoOf("poison"), "Но снаряд всё равно тратится")
    }

    @Test
    fun `shooting without ammo changes nothing`() {
        val config = smallConfig(ammo = mapOf("poison" to 0))
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Shoot("poison"), config)

        assertEquals(state, after, "Пустой склад — ход не проходит")
    }

    // ── 4. Hazard-сектор ─────────────────────────────────────────────────

    @Test
    fun `hazard cell with the specified damage type loses instantly`() {
        val config = smallConfig(hazard = listOf(HazardCell(x = 0, y = 0, damageType = "poison")))
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Shoot("poison"), config)

        assertNotNull(after.lost, "Должна быть причина поражения")
        assertEquals(MinigameOutcome.Lose, BomberGame.outcome(after, config))
    }

    @Test
    fun `hazard with another damage type is harmless`() {
        val config = smallConfig(
            ammo = mapOf("poison" to 1, "thermal" to 1),
            hazard = listOf(HazardCell(x = 0, y = 0, damageType = "thermal")),
        )
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Shoot("poison"), config)

        assertNull(after.lost)
    }

    // ── 5. Перелёты и топливо ────────────────────────────────────────────

    @Test
    fun `move changes position and spends fuel`() {
        val config = smallConfig()
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Move(1, 0), config)

        assertEquals(1, after.x)
        assertEquals(0, after.y)
        assertEquals(state.fuel - config.moveFuel, after.fuel)
    }

    @Test
    fun `move outside the map is rejected`() {
        val config = smallConfig()
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Move(-1, 0), config)

        assertEquals(state, after, "За границу карты ходить нельзя")
    }

    @Test
    fun `non-adjacent move is rejected`() {
        val config = smallConfig()
        val state = BomberGame.initial(config, 1L)

        val after = BomberGame.apply(state, BomberMove.Move(2, 0), config)

        assertEquals(state, after, "Только соседние секторы")
    }

    // ── 6. Победа и поражение ────────────────────────────────────────────

    @Test
    fun `destroying every sector wins`() {
        val config = smallConfig(ammo = mapOf("poison" to 10))
        var state = BomberGame.initial(config, 1L)

        // Обходим карту 2x2 зигзагом.
        state = BomberGame.apply(state, BomberMove.Shoot("poison"), config)
        state = BomberGame.apply(state, BomberMove.Move(1, 0), config)
        state = BomberGame.apply(state, BomberMove.Shoot("poison"), config)
        state = BomberGame.apply(state, BomberMove.Move(0, 1), config)
        state = BomberGame.apply(state, BomberMove.Shoot("poison"), config)
        state = BomberGame.apply(state, BomberMove.Move(-1, 0), config)
        state = BomberGame.apply(state, BomberMove.Shoot("poison"), config)

        assertEquals(MinigameOutcome.Win, BomberGame.outcome(state, config))
    }

    @Test
    fun `out of ammo with nothing reachable loses`() {
        val config = smallConfig(ammo = mapOf("poison" to 0))
        val state = BomberGame.initial(config, 1L)

        assertEquals(MinigameOutcome.Lose, BomberGame.outcome(state, config))
    }

    @Test
    fun `out of ammo loses even with fuel left`() {
        // Снарядов нет — бомбить нечем. Топливо не спасает: долететь можно,
        // а цели останутся целыми. Иначе шаг квеста завис бы
        // в состоянии «игра идёт», в котором игрок ничего не может.
        val config = smallConfig(ammo = mapOf("poison" to 0))
        val state = BomberGame.initial(config, 1L).copy(fuel = 5)

        assertEquals(MinigameOutcome.Lose, BomberGame.outcome(state, config))
    }

    @Test
    fun `finished game rejects further moves`() {
        val config = smallConfig(ammo = mapOf("poison" to 0))
        val state = BomberGame.initial(config, 1L)

        assertEquals(
            emptyList<BomberMove>(),
            BomberGame.legalMoves(state, config),
            "В законченной игре ходов нет",
        )
    }

    // ── 7. Легальные ходы ────────────────────────────────────────────────

    @Test
    fun `legal moves include neighbours shots and wait`() {
        val config = smallConfig(ammo = mapOf("poison" to 2))
        val state = BomberGame.initial(config, 1L)

        val moves = BomberGame.legalMoves(state, config)

        assertTrue(moves.any { it is BomberMove.Shoot })
        assertTrue(moves.any { it is BomberMove.Wait })
        assertTrue(moves.any { it is BomberMove.Move })
        assertEquals(2, moves.count { it is BomberMove.Move }, "Из угла карты — два соседа")
    }

    @Test
    fun `no ammo means no shoot moves`() {
        val config = smallConfig(ammo = mapOf("poison" to 0))
        val state = BomberGame.initial(config, 1L)

        assertFalse(BomberGame.legalMoves(state, config).any { it is BomberMove.Shoot })
    }

    // ── 8. Конфиг как данные ─────────────────────────────────────────────

    @Test
    fun `config is loaded from json`() {
        val json = """
            {
              "grid": [[["poison"],["poison"]],[["poison"],["poison"]]],
              "ammo": { "poison": 8, "seismic": 3, "thermal": 4 },
              "windDriftBand": [
                { "min": 1, "max": 5, "driftMin": 0, "driftMax": 0 },
                { "min": 20, "max": 99, "driftMin": 2, "driftMax": 3 }
              ],
              "hazardCells": [{ "x": 1, "y": 1, "damageType": "seismic" }],
              "noDoubleHit": true,
              "startX": 0,
              "startY": 0
            }
        """.trimIndent()
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val config = mapper.readValue(json, BomberConfig::class.java)

        assertEquals(2, config.width)
        assertEquals(2, config.height)
        assertEquals(8, config.ammo["poison"])
        assertEquals(3, config.ammo["seismic"])
        assertEquals(2..3, config.driftFor(50), "Диапазон сноса берётся из JSON")
        assertTrue(config.isHazard(1, 1, "seismic"))
    }

    @Test
    fun `invalid config is rejected`() {
        assertTrue(
            runCatching {
                BomberConfig(grid = emptyList(), windDriftBand = listOf(WindBand(1, 5)))
            }.isFailure,
            "Пустая карта — ошибка конфига",
        )
        assertTrue(
            runCatching { WindBand(min = 5, max = 1) }.isFailure,
            "min > max — ошибка конфига",
        )
    }
}
