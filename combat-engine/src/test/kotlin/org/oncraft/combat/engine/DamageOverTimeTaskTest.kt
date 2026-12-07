package org.oncraft.combat.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.DamageOverTime
import org.oncraft.system.state.DamageOverTimeResolver
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState

/**
 * TD-108b: интеграция DoT с планировщиком.
 *
 * Проверяет то, что не видно в чистой логике резолвера: когда задача
 * срабатывает, сколько раз в ход и публикует ли одно убийство.
 */
class DamageOverTimeTaskTest {

    private fun recordingBus(sink: MutableList<GameEvent>): EventBus = object : EventBus {
        override fun publish(event: GameEvent): org.oncraft.core.errors.Result<Unit> {
            sink += event
            return org.oncraft.core.errors.Result.Success(Unit)
        }

        override fun subscribe(listener: EventListener): () -> Unit = {}

        override fun subscribe(typeName: String, listener: EventListener): () -> Unit = {}

        override fun subscriberCount(): Int = 0

        override fun clear() {}
    }

    private fun state(ships: List<ShipInSpace>, tick: Long = 90L) = SystemState(
        systemId = "sol",
        tick = tick,
        ships = ships.associateBy { it.shipId },
    )

    private fun ship(id: String, hp: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "t", hullHp = hp, maxHullHp = hp),
        coordinates = Coordinates(0, 0),
    )

    private fun withBurn(s: ShipInSpace, dmg: Int = 5, ticks: Int = 3, src: String = "src") =
        DamageOverTimeResolver.applyEffect(
            s,
            DamageOverTime(type = "BURN", damagePerTick = dmg, remainingTicks = ticks, sourceShipId = src),
        )

    @Test
    @DisplayName("задача не срабатывает в середине хода")
    fun `does not fire mid-turn`() {
        val task = DamageOverTimeTask(intervalTicksParam = 90)
        val s = state(listOf(withBurn(ship("a", 100))), tick = 45L)
        val result = task.onTick(45, s) as SystemState
        assertEquals(100, result.ships.getValue("a").ship.hullHp, "на тике 45 урона нет")
    }

    @Test
    @DisplayName("задача срабатывает на границе хода")
    fun `fires at turn boundary`() {
        val task = DamageOverTimeTask(intervalTicksParam = 90)
        val s = state(listOf(withBurn(ship("a", 100))), tick = 90L)
        val result = task.onTick(90, s) as SystemState
        assertEquals(95, result.ships.getValue("a").ship.hullHp)
    }

    @Test
    @DisplayName("смерть от DoT публикует одно ShipKilledEvent")
    fun `death publishes single kill event`() {
        val events = mutableListOf<GameEvent>()
        val bus = recordingBus(events)
        val task = DamageOverTimeTask(intervalTicksParam = 90, eventBus = bus)
        val s = state(listOf(withBurn(ship("a", 3), dmg = 10, ticks = 5, src = "killer")), tick = 90L)

        val result = task.onTick(90, s) as SystemState
        assertEquals(0, result.ships.getValue("a").ship.hullHp)

        val kills = events.filterIsInstance<ShipKilledEvent>()
        assertEquals(1, kills.size, "ровно одно событие убийства")
        assertEquals("killer", kills[0].shooterId)
        assertEquals("a", kills[0].targetId)
    }

    @Test
    @DisplayName("повторный тик по трупу не даёт второго убийства")
    fun `second tick does not kill again`() {
        val events = mutableListOf<GameEvent>()
        val bus = recordingBus(events)
        val task = DamageOverTimeTask(intervalTicksParam = 90, eventBus = bus)
        var s = state(listOf(withBurn(ship("a", 3), dmg = 10, ticks = 5, src = "killer")), tick = 90L)
        s = task.onTick(90, s) as SystemState
        s = task.onTick(180, s.copy(tick = 180L)) as SystemState

        val kills = events.filterIsInstance<ShipKilledEvent>()
        assertEquals(1, kills.size, "труп второй раз не умирает")
    }

    @Test
    @DisplayName("обход кораблей детерминирован по shipId")
    fun `iteration is deterministic`() {
        val task = DamageOverTimeTask(intervalTicksParam = 90)
        // Список намеренно в обратном порядке — результат не должен зависеть.
        val s = state(
            listOf(
                withBurn(ship("z", 100)),
                withBurn(ship("a", 100)),
                withBurn(ship("m", 100)),
            ),
            tick = 90L,
        )
        val result = task.onTick(90, s) as SystemState
        assertEquals(listOf("a", "m", "z"), result.ships.keys.toList())
    }

    @Test
    @DisplayName("корабль без эффектов не страдает")
    fun `ship without effects is untouched`() {
        val task = DamageOverTimeTask(intervalTicksParam = 90)
        val s = state(listOf(ship("a", 100)), tick = 90L)
        val result = task.onTick(90, s) as SystemState
        assertEquals(100, result.ships.getValue("a").ship.hullHp)
    }

    @Test
    @DisplayName("эффект исчезает после последнего тика в задаче")
    fun `effect removed after last tick`() {
        val task = DamageOverTimeTask(intervalTicksParam = 90)
        var s = state(listOf(withBurn(ship("a", 100), ticks = 1)), tick = 90L)
        s = task.onTick(90, s) as SystemState
        assertTrue(s.ships.getValue("a").effects.isEmpty())
        assertFalse(s.ships.getValue("a").ship.hullHp == 0)
    }
}
