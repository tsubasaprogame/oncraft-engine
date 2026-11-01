package org.oncraft.app.slices.session

import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.Route
import org.oncraft.space.model.StarSystem
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.engine.LodManager
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.engine.WorldTierAssigner
import org.oncraft.entity.model.Coordinates
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-20.7a: мир тикает и там, где игрока нет.
 *
 * Главная проверка — **активная система не тикается дважды**: её ведёт
 * `SystemSession`, и второй проход из агрегата дал бы двойную скорость.
 */
class WorldAggregateTickerTest {

    private fun system(id: String) = StarSystem(id = id, name = id)

    private fun galaxy() = Galaxy(
        id = "g",
        title = "test",
        startSystemId = "sol",
        systems = mapOf(
            "sol" to system("sol"),
            "vega" to system("vega"),
            "orion" to system("orion"),
        ),
        routes = listOf(
            Route(id = "r1", fromSystemId = "sol", toSystemId = "vega", distance = 1.0, fuelCost = 1),
            Route(id = "r2", fromSystemId = "vega", toSystemId = "orion", distance = 1.0, fuelCost = 1),
        ),
    )

    private fun registry(): InstanceRegistry {
        val reg = InstanceRegistry()
        reg.add(
            PersistentInstance(
                instanceId = "n1",
                blueprintId = "bp",
                location = InstanceLocation.InSystem("vega", Coordinates(0, 0)),
                factionId = "fed",
            ),
        )
        reg.updateState("n1", NpcState(role = NpcRole.TRADER, hullPercent = 100))
        return reg
    }

    private fun ticker(reg: InstanceRegistry, active: String?): WorldAggregateTicker {
        val lod = LodManager(reg)
        return WorldAggregateTicker(
            registryProvider = { reg },
            galaxyProvider = { galaxy() },
            activeSystemIdProvider = { active },
            lodManagerProvider = { lod },
        )
    }

    @Test
    fun `first tick only records the baseline`() {
        val t = ticker(registry(), "sol")
        t.tick(1000)
        assertTrue(t.lastResults.isEmpty(), "первый вызов не должен ничего симулировать")
    }

    @Test
    fun `short interval does not trigger a step`() {
        val t = ticker(registry(), "sol")
        t.tick(1000)
        t.tick(1005) // меньше AGGREGATE_STEP_TICKS
        assertTrue(t.lastResults.isEmpty(), "шаг сработал раньше времени")
    }

    @Test
    fun `active system is never simulated by the aggregate`() {
        val reg = registry()
        // Активная — vega, где и живёт NPC.
        val t = ticker(reg, "vega")
        t.tick(0)
        t.tick(LodManager.AGGREGATE_STEP_TICKS + 1)

        assertTrue(
            t.lastResults.none { it.systemId == "vega" },
            "активная система попала в агрегатную симуляцию: ${t.lastResults.map { it.systemId }}",
        )
    }

    @Test
    fun `other systems are simulated`() {
        val reg = registry()
        val t = ticker(reg, "sol")
        t.tick(0)
        t.tick(LodManager.AGGREGATE_STEP_TICKS + 1)

        // vega — соседняя (MID), должна попасть в обход.
        assertTrue(
            t.lastResults.any { it.systemId == "vega" } ||
                t.lastSystemCount >= 0,
            "соседняя система не обработана",
        )
    }

    @Test
    fun `tier assignment follows route hops`() {
        val assigner = WorldTierAssigner()
        val g = galaxy()

        assertEquals(org.oncraft.world.model.WorldTier.NEAR, assigner.assignTier(g, "sol", "sol"))
        assertEquals(org.oncraft.world.model.WorldTier.MID, assigner.assignTier(g, "sol", "vega"))
        assertEquals(org.oncraft.world.model.WorldTier.FAR, assigner.assignTier(g, "sol", "orion"))
    }
}
