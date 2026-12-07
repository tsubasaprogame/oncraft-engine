package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.ShipBlueprint
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Регрессия 2026-10-25: владелец видел в stderr `despawned (left bounds)`
 * и не понимал, куда девается корабль. Домен обязан сообщать об этом в UI.
 */
class TransferNoticeTest {

    private val collected = mutableListOf<Triple<String, String?, Long>>()

    private fun system() = StarSystem(
        id = "sol", name = "Sol", width = 1000, height = 1000,
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        jumpPoints = listOf(
            JumpPoint(
                id = "jp_sirius",
                targetSystemId = "sirius",
                coordinates = Coordinates(990, 500),
                radius = 20,
            )
        ),
    )

    private fun blueprints() = BlueprintRegistry().apply {
        register(
            EntityBlueprint(
                id = "bp_npc",
                kind = BlueprintKind.SHIP,
                behavior = "trader",
                ship = ShipBlueprint(templateId = "scout"),
            )
        )
    }

    private fun templates() = TemplateRegistry().apply {
        register(
            ShipTemplate(
                id = "scout", name = "Scout", description = "",
                hullHp = 100, shieldHp = 0, maxFuel = 20,
                cargoCapacity = 50, speed = 2,
            )
        )
    }

    private fun ship(id: String, x: Int, y: Int) = ShipInSpace(
        shipId = id,
        ship = org.oncraft.ship.model.ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_TRADER,
        faction = "traders",
    )

    private fun session(
        registry: InstanceRegistry,
        ships: Map<String, ShipInSpace>,
    ): SystemSession {
        val spawner = SystemSpawner(
            blueprints = blueprints(),
            spawner = BlueprintSpawner(
                templates = templates(),
                moduleRegistry = ModuleRegistry(),
                hullRegistry = HullRegistry(),
            ),
            instances = registry,
            hullRegistry = HullRegistry(),
            moduleRegistry = ModuleRegistry(),
            templateRegistry = templates(),
        )
        val s = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol", tick = 0, ships = ships),
            instanceRegistry = registry,
            systemSpawner = spawner,
            blueprintRegistry = blueprints(),
        )
        s.setTransferNoticeSink { id, dest, tick -> collected += Triple(id, dest, tick) }
        return s
    }

    private fun registryWith(id: String, role: NpcRole): InstanceRegistry =
        InstanceRegistry().apply {
            add(
                PersistentInstance(
                    instanceId = id,
                    blueprintId = "bp_npc",
                    location = InstanceLocation.InSystem("sol", Coordinates(0, 0)),
                    state = InstanceState.ALIVE,
                )
            )
            updateState(id, NpcState(role = role, goal = NpcGoal.Idle))
        }

    @Test
    fun `jump through jump point publishes notice with destination`() {
        val reg = registryWith("npc_1", NpcRole.TRADER)
        // Корабль ровно в зоне прыжка → уходит в transit.
        val s = session(reg, mapOf("player" to ship("player", 100, 100), "npc_1" to ship("npc_1", 990, 500)))

        s.startTurn()
        s.tick(1)

        val notice = collected.firstOrNull { it.first == "npc_1" }
        assertTrue(notice != null, "должно быть уведомление о прыжке, получили: $collected")
        assertEquals("sirius", notice!!.second, "цель прыжка должна попасть в уведомление")
    }

    @Test
    fun `despawn outside bounds publishes notice with null destination`() {
        val reg = registryWith("npc_2", NpcRole.TRADER)
        // Далеко за границей карты (margin = width/5 = 200), цель не JumpTo.
        val s = session(reg, mapOf("player" to ship("player", 500, 500), "npc_2" to ship("npc_2", -500, -500)))

        s.startTurn()
        s.tick(1)

        val notice = collected.firstOrNull { it.first == "npc_2" }
        assertTrue(notice != null, "деспавн должен давать уведомление, получили: $collected")
        assertNull(notice!!.second, "у деспавна нет целевой системы")
    }

    @Test
    fun `no notice for the player ship`() {
        val reg = InstanceRegistry()
        val s = session(reg, mapOf("player" to ship("player", -500, -500)))

        s.startTurn()
        s.tick(1)

        assertTrue(collected.none { it.first == "player" }, "игрок не уходит в transit и не деспавнится")
    }

    @Test
    fun `deterministic - same input yields same notices`() {
        fun run(): List<String> {
            collected.clear()
            val reg = registryWith("npc_3", NpcRole.TRADER)
            val s = session(reg, mapOf("player" to ship("player", 100, 100), "npc_3" to ship("npc_3", 990, 500)))
            s.startTurn()
            s.tick(1)
            return collected.map { "${it.first}:${it.second}" }
        }
        assertEquals(run(), run(), "детерминизм: одинаковый вход — одинаковые уведомления")
    }
}
