package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.JumpPoint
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
import kotlin.math.absoluteValue
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Дефект 3: NPC застревал на мёртвой цели и «ничего не делал».
 *
 * Владелец: «при потере цели он вообще ничего не будет делать».
 *
 * Причина: `NpcState.goal` не проверялся на валидность. Живой `ShipInSpace`
 * NPC продолжал лететь к трупу или к удалённому объекту.
 *
 * ## Как устроены проверки
 *
 * Часть тестов — на чистую функцию `objectExists` (проверка объекта карты),
 * часть — на `NpcBehavior.update` с проверкой снятия reservation, потому что
 * `decideNextGoal` в том же тике перезаписывает goal и «съедает» следы сброса.
 * Reservation — единственный наблюдаемый снаружи след того, что инвалидация
 * действительно произошла.
 */
class NpcGoalInvalidationTest {

    private fun ship(id: String, controller: ControllerType): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(100, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
        faction = "pirates",
    )

    private fun registryWith(vararg roles: Pair<String, NpcRole>): InstanceRegistry {
        val reg = InstanceRegistry()
        for ((id, role) in roles) {
            reg.add(
                PersistentInstance(
                    instanceId = id,
                    blueprintId = "bp",
                    location = InstanceLocation.InSystem("test-system", Coordinates(0, 0)),
                    state = InstanceState.ALIVE,
                ),
            )
            reg.updateState(id, NpcState(role = role, goal = NpcGoal.Idle))
        }
        return reg
    }

    private fun emptySystem(): StarSystem = StarSystem(
        id = "test-system",
        name = "Test",
        width = 2000,
        height = 2000,
    )

    private fun tick15(instanceId: String): Long {
        val offset = instanceId.hashCode().toLong().absoluteValue
        for (t in 0L..15L) if ((t + offset) % 15L == 0L) return t
        return 0L
    }

    // --- objectExists: чистая проверка существования объекта карты ---

    @Test
    fun `objectExists finds stations`() {
        val map = emptySystem().copy(
            stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(5, 5))),
        )
        assertTrue(NpcBehavior.objectExists(map, "station-1"))
        assertFalse(NpcBehavior.objectExists(map, "station-ghost"))
    }

    @Test
    fun `objectExists finds jump points by id and target system`() {
        val map = emptySystem().copy(
            jumpPoints = listOf(
                JumpPoint(id = "jp-1", coordinates = Coordinates(0, 0), targetSystemId = "alpha"),
            ),
        )
        assertTrue(NpcBehavior.objectExists(map, "jp-1"), "jump point не найден по id")
        assertTrue(NpcBehavior.objectExists(map, "alpha"), "jump point не найден по targetSystemId")
        assertFalse(NpcBehavior.objectExists(map, "nowhere"))
    }

    @Test
    fun `objectExists returns false on empty map`() {
        assertFalse(NpcBehavior.objectExists(emptySystem(), "anything"))
    }

    // --- Поведение: reservation снимается при потере цели ---

    @Test
    fun `reservation is released when the pursued ship is gone`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "victim" to NpcRole.TRADER,
        )
        reg.updateState(
            "pirate-1",
            reg.getState("pirate-1")!!.copy(goal = NpcGoal.Pursue("victim", untilTick = 9999L)),
        )
        reg.updateState(
            "victim",
            reg.getState("victim")!!.copy(reservedBy = "pirate-1", reservationExpiresTick = 9999L),
        )

        // Жертвы нет в системе — она погибла.
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE)),
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
            tick = tick15("pirate-1"),
            rng = Random(1),
        )

        assertEquals(
            null,
            reg.getState("victim")?.reservedBy,
            "reservation не снят — другие пираты будут игнорировать цель",
        )
    }

    @Test
    fun `reservation survives when the pursued ship is alive`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "victim" to NpcRole.TRADER,
        )
        reg.updateState(
            "pirate-1",
            reg.getState("pirate-1")!!.copy(goal = NpcGoal.Pursue("victim", untilTick = 9999L)),
        )
        reg.updateState(
            "victim",
            reg.getState("victim")!!.copy(reservedBy = "pirate-1", reservationExpiresTick = 9999L),
        )

        val victim = ship("victim", ControllerType.AI_TRADER).copy(coordinates = Coordinates(200, 100))
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE),
                "victim" to victim,
            ),
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
            tick = tick15("pirate-1"),
            rng = Random(1),
        )

        assertEquals(
            "pirate-1",
            reg.getState("victim")?.reservedBy,
            "живая цель потеряла reservation — другой пират начнёт дублировать погоню",
        )
    }

    @Test
    fun `invalidation is deterministic across runs`() {
        fun run(): String? {
            val reg = registryWith(
                "pirate-1" to NpcRole.PIRATE,
                "victim" to NpcRole.TRADER,
            )
            reg.updateState(
                "pirate-1",
                reg.getState("pirate-1")!!.copy(goal = NpcGoal.Pursue("victim", untilTick = 9999L)),
            )
            reg.updateState(
                "victim",
                reg.getState("victim")!!.copy(reservedBy = "pirate-1", reservationExpiresTick = 9999L),
            )
            val state = SystemState(
                systemId = "test-system",
                ships = mapOf("pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE)),
            )
            NpcBehavior.update(
                instanceId = "pirate-1",
                shipId = "pirate-1",
                role = NpcRole.PIRATE,
                registry = reg,
                systemState = state,
                systemMap = emptySystem(),
                tick = tick15("pirate-1"),
                rng = Random(1),
            )
            return reg.getState("victim")?.reservedBy
        }
        assertEquals(run(), run(), "сброс цели не детерминирован")
    }

    // --- Прямые проверки invalidateDeadGoal ---
    //
    // Через полный `update()` след сброса теряется: `decideNextGoal` в том же
    // тике выбирает новую цель и перезаписывает goal. Поэтому проверяем
    // хелпер напрямую — именно он и есть фикс.

    @Test
    fun `invalidate clears pursue of a missing ship`() {
        val reg = registryWith("pirate-1" to NpcRole.PIRATE)
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE)),
        )
        val goal = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Pursue("ghost", untilTick = 9999L))

        val result = NpcBehavior.invalidateDeadGoal(
            instanceId = "pirate-1",
            state = goal,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
        )

        assertTrue(result != null, "мёртвая цель не сброшена")
        assertEquals(NpcGoal.Idle, result!!.goal)
        assertEquals(NpcGoal.Idle, reg.getState("pirate-1")?.goal, "сброс не записан в registry")
    }

    @Test
    fun `invalidate keeps goal when the target is alive`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "victim" to NpcRole.TRADER,
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE),
                "victim" to ship("victim", ControllerType.AI_TRADER),
            ),
        )
        val goal = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Pursue("victim", untilTick = 9999L))
        reg.updateState("pirate-1", goal)

        val result = NpcBehavior.invalidateDeadGoal(
            instanceId = "pirate-1",
            state = goal,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
        )

        assertEquals(null, result, "живая цель ошибочно признана мёртвой")
    }

    @Test
    fun `invalidate clears travel to a missing station`() {
        val reg = registryWith("trader-1" to NpcRole.TRADER)
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("trader-1" to ship("trader-1", ControllerType.AI_TRADER)),
        )
        val goal = NpcState(role = NpcRole.TRADER, goal = NpcGoal.TravelTo("ghost-station"))

        val result = NpcBehavior.invalidateDeadGoal(
            instanceId = "trader-1",
            state = goal,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
        )

        assertTrue(result != null, "цель к удалённому объекту не сброшена")
        assertEquals(NpcGoal.Idle, result!!.goal)
    }

    @Test
    fun `invalidate clears lastWaypointGoal so a fresh path is built`() {
        val reg = registryWith("pirate-1" to NpcRole.PIRATE)
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("pirate-1" to ship("pirate-1", ControllerType.AI_PIRATE)),
        )
        val deadGoal = NpcGoal.Pursue("ghost", untilTick = 9999L)
        val goal = NpcState(
            role = NpcRole.PIRATE,
            goal = deadGoal,
            lastWaypointGoal = deadGoal,
            isFleeing = true,
        )

        val result = NpcBehavior.invalidateDeadGoal(
            instanceId = "pirate-1",
            state = goal,
            registry = reg,
            systemState = state,
            systemMap = emptySystem(),
        )

        assertTrue(result != null)
        assertEquals(null, result!!.lastWaypointGoal, "старый waypoint не сброшен — NPC полетит по старому пути")
        assertEquals(false, result.isFleeing, "флаг паники остался")
    }
}
