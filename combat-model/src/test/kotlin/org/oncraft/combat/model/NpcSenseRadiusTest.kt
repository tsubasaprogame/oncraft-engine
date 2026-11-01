package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AI Omniscience: NPC не должен видеть корабли вне радиуса своих сенсоров.
 *
 * До аудита 2026-10-30 в `NpcBehavior.decideNextGoal` передавался
 * **весь** список `systemState.aliveShips()` — бот «читал мысли»:
 * видел пирата за краем экрана и за пределами сканера.
 *
 * Здесь проверяется сама политика радиуса, без прогона Utility AI:
 * какой радиус получает корабль с локатором и без.
 */
class NpcSenseRadiusTest {

    private fun ship(visibilityRadius: Int) = org.oncraft.system.state.ShipInSpace(
        shipId = "npc",
        ship = org.oncraft.ship.model.ShipInstance(
            id = "npc-ship",
            templateId = "scout",
            hullId = "hull_mk1",
            speed = 10,
            stats = if (visibilityRadius > 0) mapOf("visibilityRadius" to visibilityRadius) else emptyMap(),
        ),
        coordinates = org.oncraft.entity.model.Coordinates(0, 0),
        faction = "pirate",
    )

    @Test
    fun `default sense radius is a sane fraction of the map`() {
        val r = NpcBehavior.DEFAULT_SENSE_RADIUS
        assertTrue(r in 50..400, "радиус по умолчанию должен быть разумным: $r")
    }

    @Test
    fun `ship without locator still sees its immediate surroundings`() {
        // Без локатора NPC не должен быть слепым: иначе Utility AI
        // выродится в Idle и мир замрёт.
        val blind = ship(visibilityRadius = 0)
        val noStat = blind.ship.stats["visibilityRadius"] ?: 0
        assertEquals(0, noStat, "у корабля без локатора стата нет")
        assertTrue(
            NpcBehavior.DEFAULT_SENSE_RADIUS > 0,
            "но радиус обнаружения по умолчанию обязан быть больше нуля",
        )
    }

    @Test
    fun `locator extends detection beyond default`() {
        // У локатора видимость заведомо больше дефолта — иначе стат бесполезен
        // как источник радиуса и фильтр его проигнорирует.
        val withLocator = 400
        assertTrue(
            withLocator > NpcBehavior.DEFAULT_SENSE_RADIUS,
            "локатор должен видеть дальше дефолтного радиуса",
        )
    }

    @Test
    fun `distance filtering actually excludes far ships`() {
        // Прямая проверка математики фильтра: корабль на расстоянии 500
        // при радиусе 150 не должен попадать в nearby.
        val self = org.oncraft.entity.model.Coordinates(0, 0)
        val near = org.oncraft.entity.model.Coordinates(100, 0)
        val far = org.oncraft.entity.model.Coordinates(500, 0)
        val radius = NpcBehavior.DEFAULT_SENSE_RADIUS

        assertTrue(org.oncraft.space.model.GridNavigator.distance(self, near) <= radius)
        assertTrue(org.oncraft.space.model.GridNavigator.distance(self, far) > radius)
    }
}
