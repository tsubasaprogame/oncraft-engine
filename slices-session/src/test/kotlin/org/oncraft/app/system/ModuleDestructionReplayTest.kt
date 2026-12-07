package org.oncraft.app.system

import kotlinx.coroutines.runBlocking
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.slices.session.ModuleWearApplier
import org.oncraft.app.slices.session.playerModuleDurability
import org.oncraft.blueprint.model.DamageType
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.combat.model.AiProfile
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.ModuleDestroyedEvent
import org.oncraft.event.model.ModulesWorn
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ModuleDestructionReplayTest {
    @Test
    fun `live combat and repeated replay destroy the same module exactly once`() = runBlocking {
        val live = Fixture()
        live.session.startCombat(ENEMY_ID).getOrThrow()
        live.session.startTurn().getOrThrow()
        live.session.tick(1).getOrThrow()
        live.session.tick(3).getOrThrow()

        val shot = live.weaponFired.single()
        assertEquals(ENEMY_ID, shot.shooterId)
        assertEquals(PLAYER_ID, shot.targetId)
        assertEquals(LASER_ID, shot.weaponId)

        val originalLog = live.session.commandLog.snapshot()
        assertEquals(
            listOf(CommandKind.COMBAT_START, CommandKind.TURN_START, CommandKind.MODULE_DESTROYED),
            originalLog.map { it.kind },
        )
        val firstReplay = replay(originalLog, live.session.state.tick)
        val secondReplay = replay(originalLog, live.session.state.tick)

        assertEquals(originalLog, live.session.commandLog.snapshot())
        listOf(live, firstReplay, secondReplay).forEach { it.assertSingleDestruction() }
        assertParity(live, firstReplay)
        assertParity(firstReplay, secondReplay)
    }

    private fun replay(commands: List<LoggedCommand>, targetTick: Long): Fixture {
        val fixture = Fixture()
        val result = fixture.session.replayCommands(commands, targetTick)
        assertEquals(0, result.skipped)
        assertEquals(targetTick, result.finalTick)
        return fixture
    }

    private suspend fun assertParity(expected: Fixture, actual: Fixture) {
        assertEquals(expected.session.state, actual.session.state)
        assertEquals(expected.player().inventory, actual.player().inventory)
        assertEquals(expected.destroyed.map { it.fact() }, actual.destroyed.map { it.fact() })
        assertEquals(expected.markerFacts(), actual.markerFacts())
    }

    private suspend fun Fixture.assertSingleDestruction() {
        val player = player()
        assertEquals(1, player.inventory.slots.size)
        assertEquals(0, player.inventory.find(MODULE_INSTANCE_ID)?.durability)

        val event = destroyed.single()
        assertEquals(
            DestructionFact(
                shipId = PLAYER_ID,
                moduleId = MODULE_TEMPLATE_ID,
                slotIndex = MODULE_SLOT_INDEX,
                tick = 0L,
            ),
            event.fact(),
        )
        val marker = session.commandLog.snapshot().single { it.kind == CommandKind.MODULE_DESTROYED }
        assertEquals(event.tick, marker.tick)
        assertEquals(PLAYER_ID, marker.playerId)
        val payload = assertNotNull(CommandPayload.decode(marker.payload, ModuleDestroyedEvent::class.java))
        assertEquals(event, payload)
    }

    private fun Fixture.markerFacts(): List<MarkerFact> =
        session.commandLog.snapshot()
            .filter { it.kind == CommandKind.MODULE_DESTROYED }
            .map { marker ->
                val event = assertNotNull(
                    CommandPayload.decode(marker.payload, ModuleDestroyedEvent::class.java)
                )
                MarkerFact(marker.tick, marker.sequence, marker.playerId, event.fact())
            }

    private fun ModuleDestroyedEvent.fact() = DestructionFact(shipId, moduleId, slotIndex, tick)

    private data class DestructionFact(
        val shipId: String,
        val moduleId: String,
        val slotIndex: Int,
        val tick: Long,
    )

    private data class MarkerFact(
        val tick: Long,
        val sequence: Long,
        val playerId: String,
        val destruction: DestructionFact,
    )

    private class Fixture {
        val bus = InMemoryEventBus()
        val engine = PlayerEngine(PLAYER_ID, initialPlayer(), bus)
        val destroyed = mutableListOf<ModuleDestroyedEvent>()
        val weaponFired = mutableListOf<org.oncraft.event.model.WeaponFiredEvent>()
        val session: SystemSession

        init {
            bus.subscribe { event ->
                if (event is ModuleDestroyedEvent) destroyed += event
                if (event is org.oncraft.event.model.WeaponFiredEvent) weaponFired += event
            }
            val commandLog = CommandLog()
            val applier = ModuleWearApplier(engine, bus, commandLog)
            bus.subscribe("modules.worn") { event ->
                if (event is ModulesWorn) runBlocking { applier.apply(event) }
            }
            val durability = playerModuleDurability(engine)
            session = SystemSession(
                map = systemMap(),
                playerShipId = PLAYER_ID,
                initialState = initialSystemState(),
                eventBus = bus,
                commandLog = commandLog,
                moduleDurability = durability,
            )
            session.weaponResolver = ModuleWeaponResolver(
                moduleRegistry = moduleRegistry(),
                instanceTemplateId = { instanceId ->
                    runBlocking { player().inventory.find(instanceId)?.templateId }
                },
                instanceDurability = durability,
            )
            session.aiProfileResolver = {
                AiProfile(id = "pirate", name = "Pirate", aggression = 1.0)
            }
            session.isHostile = { attacker, defender -> attacker == "pirates" && defender == "player" }
        }

        suspend fun player(): PlayerState.Active = engine.current().getOrThrow() as PlayerState.Active
    }

    companion object {
        private const val PLAYER_ID = "player"
        private const val ENEMY_ID = "enemy"
        private const val LASER_ID = "laser_mk1"
        private const val MODULE_TEMPLATE_ID = "shield_mk1"
        private const val MODULE_INSTANCE_ID = "shield-instance"
        private const val MODULE_SLOT_INDEX = 3

        private fun systemMap() = StarSystem(
            id = "system",
            name = "Test",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
        )

        private fun initialSystemState() = SystemState(
            systemId = "system",
            ships = listOf(playerShip(), enemyShip()).associateBy { it.shipId },
        )

        private fun initialPlayer() = PlayerState.Active(
            playerId = PLAYER_ID,
            inventory = Inventory.EMPTY.putInstalled(
                ItemInstance.single(MODULE_INSTANCE_ID, MODULE_TEMPLATE_ID).copy(durability = 1)
            ),
            ship = playerShip().ship,
        )

        private fun playerShip() = ShipInSpace(
            shipId = PLAYER_ID,
            ship = ShipInstance(
                id = PLAYER_ID,
                templateId = "hull_mk1",
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                slots = listOf(
                    Slot(
                        type = SlotType.SHIELD,
                        index = MODULE_SLOT_INDEX,
                        moduleId = MODULE_TEMPLATE_ID,
                        moduleInstanceId = MODULE_INSTANCE_ID,
                    ),
                ),
            ),
            coordinates = Coordinates(0, 0),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.PLAYER_MANUAL,
            faction = "player",
        )

        private fun enemyShip() = ShipInSpace(
            shipId = ENEMY_ID,
            ship = ShipInstance(
                id = ENEMY_ID,
                templateId = "hull_mk1",
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                slots = listOf(Slot(type = SlotType.WEAPON, index = 0, moduleId = LASER_ID)),
            ),
            coordinates = Coordinates(50, 0),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "pirates",
        )

        private fun moduleRegistry() = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = LASER_ID,
                    name = "Laser Mk1",
                    type = SlotType.WEAPON,
                    energyCost = 1,
                    weaponSpec = WeaponSpec(
                        damage = 8,
                        range = 200,
                        fireRate = 1,
                        initiative = 5,
                        damageType = DamageType.ENERGY,
                    ),
                ),
            )
        }
    }
}
