package org.oncraft.world.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-20.7a задача 0.4: обратная запись `dematerialize`.
 *
 * Главная проверка — мир **не забывает** то, что произошло в активной системе:
 * урон, смерть, груз. До этой задачи при выходе дескрипторы оставались
 * с прежними значениями, и вернувшийся игрок видел целых пиратов.
 */
class LodDematerializeTest {

    private fun registry() = InstanceRegistry()

    private fun InstanceRegistry.addNpc(
        id: String,
        systemId: String = "sol",
        role: NpcRole = NpcRole.TRADER,
        hull: Int = 100,
    ): InstanceRegistry {
        add(
            PersistentInstance(
                instanceId = id,
                blueprintId = "bp",
                location = InstanceLocation.InSystem(systemId, Coordinates(0, 0)),
                factionId = "fed",
            ),
        )
        updateState(id, NpcState(role = role, hullPercent = hull))
        return this
    }

    /** Корабль в системе: id совпадает с instanceId, чтобы dematerialize его нашёл. */
    private fun ship(shipId: String, hull: Int, maxHull: Int = 100): ShipInSpace =
        ShipInSpace(
            shipId = shipId,
            ship = ShipInstance(
                id = shipId,
                templateId = "bp",
                name = "test",
                hullHp = hull,
                maxHullHp = maxHull,
            ),
            coordinates = Coordinates(0, 0),
        )

    private fun state(vararg ships: ShipInSpace): SystemState =
        SystemState(systemId = "sol", ships = ships.associateBy { it.shipId })

    @Test
    fun `damaged hull is written back as percent`() {
        val reg = registry().addNpc("n1", hull = 100)
        val lod = LodManager(reg)

        val written = lod.dematerialize("sol", state(ship("n1", hull = 50)))

        assertEquals(1, written)
        assertEquals(50, reg.getState("n1")?.hullPercent)
    }

    @Test
    fun `percent is integer and truncates toward zero`() {
        val reg = registry().addNpc("n1", hull = 100)
        val lod = LodManager(reg)

        // 33 / 100 -> 33%; 67 / 100 -> 67% (без плавающей погрешности)
        lod.dematerialize("sol", state(ship("n1", hull = 33)))
        assertEquals(33, reg.getState("n1")?.hullPercent)

        lod.dematerialize("sol", state(ship("n1", hull = 67)))
        assertEquals(67, reg.getState("n1")?.hullPercent)
    }

    @Test
    fun `cargo and credits are preserved`() {
        val reg = registry().addNpc("n1")
        reg.updateState("n1", NpcState(role = NpcRole.TRADER, cargo = mapOf("ore" to 7), credits = 420))
        val lod = LodManager(reg)

        lod.dematerialize("sol", state(ship("n1", hull = 80)))

        val after = reg.getState("n1")!!
        assertEquals(mapOf("ore" to 7), after.cargo)
        assertEquals(420, after.credits)
        assertEquals(80, after.hullPercent)
    }

    @Test
    fun `dead ship marks instance dead and keeps zero percent`() {
        val reg = registry().addNpc("n1", hull = 40)
        val lod = LodManager(reg)

        lod.dematerialize("sol", state(ship("n1", hull = 0)))

        assertEquals(0, reg.getState("n1")?.hullPercent)
        assertEquals(InstanceState.DEAD, reg.byId("n1")?.state)
    }

    @Test
    fun `round trip dematerialize then descriptor keeps values`() {
        val reg = registry().addNpc("n1", hull = 100)
        val lod = LodManager(reg)

        lod.dematerialize("sol", state(ship("n1", hull = 45, maxHull = 90)))

        // 45 / 90 = 50%
        val descriptor = lod.descriptorsFor("sol").single()
        assertEquals(50, descriptor.hullPercent)
        assertTrue(descriptor.isAlive)
    }

    @Test
    fun `persons in transit are not touched`() {
        val reg = registry()
        reg.addNpc("n1")
        // NPC в перелёте: его нет в SystemState, процент не должен обнулиться.
        reg.add(
            PersistentInstance(
                instanceId = "traveler",
                blueprintId = "bp",
                location = InstanceLocation.InTransit(
                    fromSystemId = "sol",
                    toSystemId = "vega",
                    arrivalTick = 500,
                ),
                factionId = "fed",
            ),
        )
        reg.updateState("traveler", NpcState(hullPercent = 70))

        val lod = LodManager(reg)
        lod.dematerialize("sol", state(ship("n1", hull = 10)))

        assertEquals(70, reg.getState("traveler")?.hullPercent, "перелётный NPC не должен меняться")
    }

    @Test
    fun `unknown ships in state are ignored`() {
        val reg = registry().addNpc("n1")
        val lod = LodManager(reg)

        // Корабль игрока и прочие не-NPC в реестре отсутствуют — просто пропускаем.
        val written = lod.dematerialize("sol", state(ship("n1", hull = 60), ship("player", hull = 90)))

        assertEquals(1, written)
        assertEquals(60, reg.getState("n1")?.hullPercent)
    }

    @Test
    fun `dematerialize is deterministic across runs`() {
        // ВАЖНО: порядок вставки в разных прогонах РАЗНЫЙ. Если обход идёт
        // в порядке Map, набор дескрипторов может отличаться порядком — именно
        // из-за этого тест должен падать при удалении сортировки.
        fun run(reverse: Boolean): List<Pair<String, Int>> {
            val reg = registry()
            val order = if (reverse) listOf("c", "b", "a") else listOf("a", "b", "c")
            order.forEach { reg.addNpc(it, hull = 100) }
            val lod = LodManager(reg)
            val ships = if (reverse) {
                state(ship("c", 90), ship("b", 60), ship("a", 30))
            } else {
                state(ship("a", 30), ship("b", 60), ship("c", 90))
            }
            lod.dematerialize("sol", ships)
            return lod.descriptorsFor("sol").map { it.instanceId to it.hullPercent }
        }

        assertEquals(run(false), run(true), "два прогона дали разный набор дескрипторов")
    }

    @Test
    fun `blank system id writes nothing`() {
        val reg = registry().addNpc("n1", hull = 100)
        val lod = LodManager(reg)

        val written = lod.dematerialize("", state(ship("n1", hull = 5)))

        assertEquals(0, written)
        assertEquals(100, reg.getState("n1")?.hullPercent)
    }

    @Test
    fun `zero max hull does not divide by zero`() {
        val reg = registry().addNpc("n1", hull = 100)
        val lod = LodManager(reg)

        lod.dematerialize("sol", state(ship("n1", hull = 0, maxHull = 0)))

        assertEquals(0, reg.getState("n1")?.hullPercent)
    }
}
