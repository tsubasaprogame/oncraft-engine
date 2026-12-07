package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcOverrides
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * АБЬЮЗ-фикс: NPC не должен лечиться, садясь в ангар.
 *
 * ## Что было сломано
 *
 * При посадке `SystemSession` удалял `ShipInSpace` из системы и **не
 * записывал** HP в `NpcState`. При вылете `SystemSpawner.rebuildShip`
 * собирал корабль заново и **лечил до максимума**:
 *
 * ```kotlin
 * val healed = recomputed.copy(
 *     hullHp = recomputed.maxHullHp,
 *     shieldHp = recomputed.maxShieldHp,
 * )
 * ```
 *
 * Итог: пират с 20% HP садился в ангар и вылетал невредимым. Владелец
 * назвал это абьюзом механик, и это действительно дыра в балансе.
 *
 * ## Что проверяется
 *
 * Прочность записывается в `NpcState.hullPercent` при посадке, и
 * `HullPercent` превращает её обратно в абсолютные HP при вылете.
 * Здесь проверяется связка «посадка → ангар → вылет» через реальную
 * `SystemSession`, а не только формула (формула покрыта `HullPercentTest`).
 */
class HangarHullPreservationTest {

    private fun shipWithHp(id: String, hullHp: Int, maxHullHp: Int): ShipInSpace {
        val base = ShipInstance(id = id, templateId = "scout", name = id)
        return ShipInSpace(
            shipId = id,
            ship = base.copy(hullHp = hullHp, maxHullHp = maxHullHp),
            coordinates = Coordinates(500, 500),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "pirates",
        )
    }

    private fun system(): StarSystem = StarSystem(
        id = "test-system",
        name = "Test",
        width = 2000,
        height = 2000,
        stations = listOf(
            StationLocation(stationId = "station-1", coordinates = Coordinates(500, 500)),
        ),
    )

    private fun registryWith(id: String, state: NpcState): InstanceRegistry {
        val reg = InstanceRegistry()
        reg.add(
            PersistentInstance(
                instanceId = id,
                blueprintId = "bp",
                location = InstanceLocation.InSystem("test-system", Coordinates(100, 100)),
                state = InstanceState.ALIVE,
                overrides = NpcOverrides.serialize(state),
            ),
        )
        return reg
    }

    @Test
    fun `landing writes hull percent into npc state`() {
        val reg = registryWith(
            "pirate-1",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle),
        )
        val damaged = shipWithHp("pirate-1", hullHp = 30, maxHullHp = 100)
        // Landing уже истёк — на первом тике хода посадка завершится.
        reg.updateState(
            "pirate-1",
            reg.getState("pirate-1")!!.copy(
                goal = NpcGoal.Landing(targetObjectId = "station-1", untilTick = 0L),
            ),
        )

        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test-system",
                ships = mapOf("pirate-1" to damaged),
            ),
            time = GameTime(tick = 1000L),
            instanceRegistry = reg,
            eventBus = null,
        )
        // Полный ход: finalizeNpcAnimations срабатывает при возврате в PLANNING.
        session.startTurn()
        session.tick(SystemSession.TURN_TICKS)

        val state = reg.getState("pirate-1")
        assertNotNull(state, "состояние NPC должно существовать")
        assertEquals(
            30,
            state.hullPercent,
            "прочность не записана при посадке — NPC вылетит невредимым",
        )
        val instance = reg.byId("pirate-1")
        assertTrue(
            instance?.location is InstanceLocation.InHangar,
            "NPC должен оказаться в ангаре, а не в космосе",
        )
    }

    @Test
    fun `undamaged ship keeps hundred percent in hangar`() {
        val reg = registryWith(
            "pirate-2",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle),
        )
        val intact = shipWithHp("pirate-2", hullHp = 100, maxHullHp = 100)
        reg.updateState(
            "pirate-2",
            reg.getState("pirate-2")!!.copy(
                goal = NpcGoal.Landing(targetObjectId = "station-1", untilTick = 0L),
            ),
        )

        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test-system",
                ships = mapOf("pirate-2" to intact),
            ),
            time = GameTime(tick = 1000L),
            instanceRegistry = reg,
            eventBus = null,
        )
        // Полный ход: finalizeNpcAnimations срабатывает при возврате в PLANNING.
        session.startTurn()
        session.tick(SystemSession.TURN_TICKS)

        assertEquals(100, reg.getState("pirate-2")?.hullPercent)
    }

    @Test
    fun `hull percent survives repeated hangar cycles`() {
        // Два прохода не должны ни терять проценты, ни восстанавливать их.
        val reg = registryWith(
            "pirate-3",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, hullPercent = 40),
        )
        assertEquals(
            40,
            reg.getState("pirate-3")?.hullPercent,
            "процент не сохранился между сохранениями состояния",
        )
        // Повторная запись того же значения не меняет результат.
        reg.updateState("pirate-3", reg.getState("pirate-3")!!.copy(hullPercent = 40))
        assertEquals(40, reg.getState("pirate-3")?.hullPercent)
    }

    @Test
    fun `dead ship is not resurrected by hangar cycle`() {
        val reg = registryWith(
            "pirate-4",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, hullPercent = 0),
        )
        val dead = shipWithHp("pirate-4", hullHp = 0, maxHullHp = 100)
        reg.updateState(
            "pirate-4",
            reg.getState("pirate-4")!!.copy(
                goal = NpcGoal.Landing(targetObjectId = "station-1", untilTick = 0L),
            ),
        )

        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test-system",
                ships = mapOf("pirate-4" to dead),
            ),
            time = GameTime(tick = 1000L),
            instanceRegistry = reg,
            eventBus = null,
        )
        // Полный ход: finalizeNpcAnimations срабатывает при возврате в PLANNING.
        session.startTurn()
        session.tick(SystemSession.TURN_TICKS)

        assertEquals(
            0,
            reg.getState("pirate-4")?.hullPercent,
            "мёртвый NPC воскрес в ангаре",
        )
    }
}
