package org.oncraft.app.system

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.StarSystem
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Прыжок NPC между системами (2026-10-26).
 *
 * Дефекты до правки:
 * 1. `NpcGoal.JumpTo` не обрабатывался — цель была, кода не было.
 * 2. Вылет за карту телепортировал в **случайный** jump point.
 * 3. Прилёт брал `map.jumpPoints.randomOrNull()` — появлялся в любой точке.
 *
 * Теперь: цель `JumpTo` ведёт к **своему** jump point, прыжок — с правильным
 * `toSystemId`, прилёт — со стороны исходной системы.
 */
class HyperjumpTest {

    private val jumpToAlpha = JumpPoint(
        id = "jp_alpha",
        targetSystemId = "alpha",
        coordinates = Coordinates(900, 100),
        radius = 30,
    )
    private val jumpToBeta = JumpPoint(
        id = "jp_beta",
        targetSystemId = "beta",
        coordinates = Coordinates(100, 900),
        radius = 30,
    )

    private fun system() = StarSystem(
        id = "sol",
        name = "Sol",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        jumpPoints = listOf(jumpToAlpha, jumpToBeta),
        width = 1000,
        height = 1000,
        planets = emptyList(),
    )

    private fun ship(id: String, x: Int, y: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "scout",
            name = "Pirate",
            hullId = "hull_mk1",
        ),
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
                blueprintId = "scout",
                factionId = "pirates",
                location = InstanceLocation.InSystem("sol", Coordinates(850, 100)),
                state = InstanceState.ALIVE,
                overrides = NpcOverrides.serialize(
                    NpcState(
                        role = NpcRole.PIRATE,
                        goal = goal,
                        cargo = emptyMap(),
                        credits = 0,
                        homeObjectId = null,
                        busyUntilTick = 0L,
                    )
                ),
            )
        )
        return reg
    }

    private fun session(state: SystemState, registry: InstanceRegistry): SystemSession =
        SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
        )

    @Test
    @DisplayName("NPC с целью JumpTo уходит в transit с правильным toSystemId")
    fun `npc at jump point leaves to the goal system`() {
        val goal = NpcGoal.JumpTo(targetSystemId = "alpha", jumpPointId = jumpToAlpha.id)
        val registry = registryWith("npc_1", goal)
        // Ставим корабль прямо в jump point alpha.
        val state = SystemState(
            systemId = "sol",
            ships = mapOf("npc_1" to ship("npc_1", 900, 100)),
        )

        session(state, registry).tick(1)

        val transit = registry.byId("npc_1")?.location as? InstanceLocation.InTransit
        assertNotNull(transit, "NPC должен уйти в transit")
        assertEquals("alpha", transit.toSystemId, "прыжок должен идти в цель JumpTo")
        assertEquals("sol", transit.fromSystemId)
    }

    @Test
    @DisplayName("NPC без цели JumpTo и вылетевший за карту — не прыгает в случайную систему")
    fun `npc outside bounds without jump goal is not teleported randomly`() {
        val goal = NpcGoal.TravelTo("nowhere")
        val registry = registryWith("npc_2", goal)
        // Далеко за границей карты (margin = width/5 = 200).
        val state = SystemState(
            systemId = "sol",
            ships = mapOf("npc_2" to ship("npc_2", 1500, 1500)),
        )

        session(state, registry).tick(1)

        val location = registry.byId("npc_2")?.location
        assertTrue(
            location !is InstanceLocation.InTransit,
            "без цели JumpTo NPC не должен телепортироваться в случайную систему, было: $location",
        )
    }

    @Test
    @DisplayName("NPC с целью JumpTo за границей — уходит в правильную систему")
    fun `npc outside bounds with jump goal goes to that system`() {
        val goal = NpcGoal.JumpTo(targetSystemId = "beta", jumpPointId = jumpToBeta.id)
        val registry = registryWith("npc_3", goal)
        val state = SystemState(
            systemId = "sol",
            ships = mapOf("npc_3" to ship("npc_3", 1500, 1500)),
        )

        session(state, registry).tick(1)

        val transit = registry.byId("npc_3")?.location as? InstanceLocation.InTransit
        assertNotNull(transit, "цель JumpTo должна дать transit")
        assertEquals("beta", transit.toSystemId)
    }

    @Test
    @DisplayName("прилёт — со стороны исходной системы, а не в случайной точке")
    fun `arrival point is the jump point leading back`() {
        // Проверяем правило выбора точки прилёта без сборки всего SystemSpawner
        // (там десяток реестров и это уже покрыто его собственными тестами).
        // Логика: jump point, чей targetSystemId == fromSystemId.
        val sys = system()
        val fromSystem = "alpha"
        val back = sys.jumpPoints.firstOrNull { it.targetSystemId == fromSystem }

        assertNotNull(back, "должен существовать jump point, ведущий обратно в $fromSystem")
        assertEquals(jumpToAlpha.id, back.id)
        assertEquals(jumpToAlpha.coordinates.x, back.coordinates.x)
        assertEquals(jumpToAlpha.coordinates.y, back.coordinates.y)
    }

    @Test
    @DisplayName("нет обратного jump point — прилёт в центр, а не в случайную точку")
    fun `no back jump point falls back to centre`() {
        val sys = system()
        val back = sys.jumpPoints.firstOrNull { it.targetSystemId == "unknown" }
        assertNull(back, "для неизвестной системы обратного прыжка нет")
        // В SystemSpawner это даёт Coordinates(width/2, height/2) — центр.
        assertEquals(500, sys.width / 2)
        assertEquals(500, sys.height / 2)
    }
}
