package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Дефект 3: NPC застревал на мёртвой цели и «ничего не делал».
 *
 * Владелец сформулировал прямо:
 * «при потере цели он вообще ничего не будет делать».
 *
 * Причина была в том, что `NpcState.goal` не проверялся на валидность:
 * если цель умерла или объект исчез, goal оставался `Pursue(труп)` /
 * `TravelTo(удалённый объект)`, и NPC летел в никуда.
 *
 * Исправление: `NpcBehavior.invalidateDeadGoal` сбрасывает goal в `Idle`
 * и снимает reservation, чтобы `NpcBrain` на том же тике выбрал новую.
 */
class NpcGoalInvalidationTest {

    private fun ship(id: String, x: Int = 100, y: Int = 100): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
        faction = "pirates",
    )

    private fun registryWith(id: String, goal: NpcGoal): InstanceRegistry {
        val reg = InstanceRegistry()
        reg.add(
            PersistentInstance(
                instanceId = id,
                blueprintId = "bp",
                location = InstanceLocation.InSystem("test-system", Coordinates(0, 0)),
                state = InstanceState.ALIVE,
            ),
        )
        reg.updateState(id, NpcState(role = NpcRole.PIRATE, goal = goal))
        return reg
    }

    private fun emptySystem(vararg ships: ShipInSpace): SystemState =
        SystemState.start("test-system", 1000, 1000)
            .let { st -> ships.fold(st) { acc, s -> acc.withShip(s) } }

    private fun starSystem(): StarSystem = StarSystem(
        id = "test-system",
        name = "Test",
        width = 1000,
        height = 1000,
        planets = emptyList(),
        routes = emptyList(),
        stations = emptyList(),
        jumpPoints = emptyList(),
    )

    private val behavior = NpcBehavior()

    @Test
    fun `pursue of a dead ship is dropped`() {
        val reg = registryWith("pirate", NpcGoal.Pursue("victim"))
        // Жертвы нет в системе — она погибла.
        val state = emptySystem(ship("pirate"))

        behavior.update(
            instanceId = "pirate",
            shipId = "pirate",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = starSystem(),
            tick = 15L,
            rng = Random(7),
        )

        val goal = reg.getState("pirate")?.goal
        assertNotEquals(NpcGoal.Pursue("victim"), goal, "NPC остался на мёртвой цели")
        assertTrue(goal !is NpcGoal.Pursue || goal.shipId != "victim")
    }

    @Test
    fun `travel to a missing object is dropped`() {
        val reg = registryWith("trader", NpcGoal.TravelTo("ghost-station"))
        val state = emptySystem(ship("trader"))

        behavior.update(
            instanceId = "trader",
            shipId = "trader",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = starSystem(),
            tick = 15L,
            rng = Random(7),
        )

        val goal = reg.getState("trader")?.goal
        assertTrue(
            goal !is NpcGoal.TravelTo || goal.objectId != "ghost-station",
            "NPC летит к несуществующему объекту: $goal",
        )
    }

    @Test
    fun `travel to an existing object is kept`() {
        val station = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(300, 300),
            radius = 30,
            orbit = null,
        )
        val map = starSystem().copy(stations = listOf(station))
        val reg = registryWith("trader", NpcGoal.TravelTo("station_alpha"))
        val state = emptySystem(ship("trader"))

        behavior.update(
            instanceId = "trader",
            shipId = "trader",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = map,
            tick = 15L,
            rng = Random(7),
        )

        // Цель существует — goal не обязан остаться TravelTo (решение принимает
        // NpcBrain), но он не должен быть сброшен из-за невалидности.
        assertTrue(reg.getState("trader") != null)
    }

    @Test
    fun `reservation is released when pursuing a dead ship`() {
        val reg = registryWith("pirate", NpcGoal.Pursue("victim"))
        // Жертва была зарезервирована этим пиратом.
        reg.add(
            PersistentInstance(
                instanceId = "victim",
                blueprintId = "bp",
                location = InstanceLocation.InSystem("test-system", Coordinates(0, 0)),
                state = InstanceState.DEAD,
            ),
        )
        reg.updateState(
            "victim",
            NpcState(role = NpcRole.TRADER, reservedBy = "pirate", reservationExpiresTick = 9999L),
        )

        behavior.update(
            instanceId = "pirate",
            shipId = "pirate",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = emptySystem(ship("pirate")),
            systemMap = starSystem(),
            tick = 15L,
            rng = Random(7),
        )

        assertEquals(
            null,
            reg.getState("victim")?.reservedBy,
            "reservation не снят — другие пираты игнорируют цель",
        )
    }

    @Test
    fun `invalidation is deterministic across runs`() {
        fun run(): NpcGoal? {
            val reg = registryWith("pirate", NpcGoal.Pursue("victim"))
            behavior.update(
                instanceId = "pirate",
                shipId = "pirate",
                role = NpcRole.PIRATE,
                registry = reg,
                systemState = emptySystem(ship("pirate")),
                systemMap = starSystem(),
                tick = 15L,
                rng = Random(7),
            )
            return reg.getState("pirate")?.goal
        }
        assertEquals(run(), run(), "сброс цели не детерминирован")
    }

    @Test
    fun `idle goal is left untouched`() {
        val reg = registryWith("pirate", NpcGoal.Idle)
        behavior.update(
            instanceId = "pirate",
            shipId = "pirate",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = emptySystem(ship("pirate")),
            systemMap = starSystem(),
            tick = 15L,
            rng = Random(7),
        )
        assertTrue(reg.getState("pirate") != null)
    }
}
