package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.ModuleDestroyedEvent
import org.oncraft.event.model.ModulesWorn
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.engine.PlayerEngineAPI
import org.oncraft.player.model.PlayerState
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModuleWearApplierTest {

    @Test
    fun `combat wear publishes one destruction and marker on transition to zero`() = runBlocking {
        val fixture = fixture(player(module(4, "laser", durability = 1)))

        fixture.applier.apply(wear(slotIndexes = listOf(4)))

        assertEquals(0, fixture.durability("laser"))
        fixture.assertSingleDestruction(moduleId = "laser_mk1", slotIndex = 4)
    }

    @Test
    fun `overdrive wear publishes one destruction and marker on transition to zero`() = runBlocking {
        val fixture = fixture(player(module(2, "shield", templateId = "shield_mk1", durability = 1)))

        fixture.applier.apply(wear(slotIndexes = listOf(2), wearPerModule = 1))

        assertEquals(0, fixture.durability("shield"))
        fixture.assertSingleDestruction(moduleId = "shield_mk1", slotIndex = 2)
    }

    @Test
    fun `overkill publishes destruction only once`() = runBlocking {
        val fixture = fixture(player(module(3, "laser", durability = 2)))

        fixture.applier.apply(wear(slotIndexes = listOf(3), wearPerModule = 99))

        assertEquals(0, fixture.durability("laser"))
        fixture.assertSingleDestruction(moduleId = "laser_mk1", slotIndex = 3)
    }

    @Test
    fun `two destroyed slots restore once and publish in slot order`() = runBlocking {
        val fixture = fixture(
            player(
                module(8, "right", templateId = "shield_mk1"),
                module(2, "left", templateId = "laser_mk1"),
            )
        )

        fixture.applier.apply(wear(slotIndexes = listOf(8, 2)))

        assertEquals(1, fixture.engine.restoreCalls)
        assertEquals(1L, fixture.state().version)
        assertEquals(listOf(2, 8), fixture.destroyed.map { it.slotIndex })
        assertEquals(listOf("laser_mk1", "shield_mk1"), fixture.destroyed.map { it.moduleId })
        val markers = fixture.log.snapshot()
        assertEquals(2, markers.size)
        markers.forEachIndexed { index, marker ->
            assertEquals(CommandKind.MODULE_DESTROYED, marker.kind)
            assertEquals(42L, marker.tick)
            assertEquals(fixture.destroyed[index], CommandPayload.decode(marker.payload, ModuleDestroyedEvent::class.java))
        }
    }

    @Test
    fun `repeat wear at zero does not restore publish or append again`() = runBlocking {
        val fixture = fixture(player(module(1, "laser", durability = 1)))
        val event = wear(slotIndexes = listOf(1))

        fixture.applier.apply(event)
        fixture.applier.apply(event.copy(eventId = "wear-repeat"))

        assertEquals(1, fixture.engine.restoreCalls)
        assertEquals(1L, fixture.state().version)
        assertEquals(1, fixture.destroyed.size)
        assertEquals(1, fixture.log.size())
    }

    @Test
    fun `null durability is a no-op`() = runBlocking {
        val fixture = fixture(player(module(1, "laser", durability = null)))

        fixture.applier.apply(wear(slotIndexes = listOf(1)))

        fixture.assertNoOp()
        assertEquals(null, fixture.durability("laser"))
    }

    @Test
    fun `missing instance is a no-op`() = runBlocking {
        val fixture = fixture(player(module(1, "missing", durability = 1), includeItems = false))

        fixture.applier.apply(wear(slotIndexes = listOf(1)))

        fixture.assertNoOp()
    }

    @Test
    fun `wear for another ship is a no-op`() = runBlocking {
        val fixture = fixture(player(module(1, "laser", durability = 1)))

        fixture.applier.apply(wear(slotIndexes = listOf(1), shipId = "other-ship"))

        fixture.assertNoOp()
        assertEquals(1, fixture.durability("laser"))
    }

    @Test
    fun `cargo and installed items outside selected slots are not worn`() = runBlocking {
        val cargo = ItemInstance.single("cargo", "laser_mk1").copy(durability = 7)
        val fixture = fixture(
            player(module(1, "installed", durability = 5), cargo = listOf(cargo))
        )

        fixture.applier.apply(wear(slotIndexes = listOf(9)))

        fixture.assertNoOp()
        assertEquals(5, fixture.durability("installed"))
        assertEquals(7, fixture.durability("cargo"))
    }

    @Test
    fun `failed restore publishes no destruction and appends no marker`() = runBlocking {
        val fixture = fixture(
            player(module(1, "laser", durability = 1)),
            failRestore = true,
        )

        fixture.applier.apply(wear(slotIndexes = listOf(1)))

        assertEquals(1, fixture.engine.restoreCalls)
        assertEquals(1, fixture.durability("laser"))
        assertEquals(0L, fixture.state().version)
        assertTrue(fixture.destroyed.isEmpty())
        assertTrue(fixture.log.snapshot().isEmpty())
    }

    private fun fixture(player: PlayerState.Active, failRestore: Boolean = false): Fixture {
        val bus = InMemoryEventBus()
        val log = CommandLog()
        val delegate = PlayerEngine("player", player)
        val engine = CountingPlayerEngine(delegate, failRestore)
        return Fixture(delegate, engine, bus, log, ModuleWearApplier(engine, bus, log))
    }

    private fun player(
        vararg modules: Pair<Slot, ItemInstance>,
        cargo: List<ItemInstance> = emptyList(),
        includeItems: Boolean = true,
    ): PlayerState.Active {
        val installed = modules.fold(Inventory.EMPTY) { inventory, (_, item) ->
            if (includeItems) inventory.putInstalled(item) else inventory
        }
        val inventory = cargo.fold(installed) { result, item -> result.add(item) }
        return PlayerState.Active(
            playerId = "player",
            inventory = inventory,
            ship = ShipInstance(
                id = "ship",
                templateId = "hull_mk1",
                slots = modules.map { it.first },
            ),
        )
    }

    private fun module(
        index: Int,
        instanceId: String,
        templateId: String = "laser_mk1",
        durability: Int? = 1,
    ): Pair<Slot, ItemInstance> =
        Slot(
            type = SlotType.WEAPON,
            index = index,
            moduleId = templateId,
            moduleInstanceId = instanceId,
        ) to ItemInstance.single(instanceId, templateId).copy(durability = durability)

    private fun wear(
        slotIndexes: List<Int>,
        wearPerModule: Int = 1,
        shipId: String = "ship",
    ) = ModulesWorn(
        eventId = "wear-1",
        timestampMs = 100L,
        shipId = shipId,
        systemId = "system",
        slotIndexes = slotIndexes,
        wearPerModule = wearPerModule,
        tick = 42L,
    )

    private class Fixture(
        private val delegate: PlayerEngine,
        val engine: CountingPlayerEngine,
        bus: InMemoryEventBus,
        val log: CommandLog,
        val applier: ModuleWearApplier,
    ) {
        val destroyed = mutableListOf<ModuleDestroyedEvent>()

        init {
            bus.subscribe("combat.module_destroyed") { event ->
                destroyed += event as ModuleDestroyedEvent
            }
        }

        suspend fun state(): PlayerState.Active = delegate.current().getOrThrow() as PlayerState.Active

        suspend fun durability(instanceId: String): Int? = state().inventory.find(instanceId)?.durability

        fun assertSingleDestruction(moduleId: String, slotIndex: Int) {
            assertEquals(1, engine.restoreCalls)
            assertEquals(1, destroyed.size)
            val event = destroyed.single()
            assertEquals("ship", event.shipId)
            assertEquals(moduleId, event.moduleId)
            assertEquals(slotIndex, event.slotIndex)
            assertEquals(42L, event.tick)
            val marker = log.snapshot().single()
            assertEquals(CommandKind.MODULE_DESTROYED, marker.kind)
            assertEquals(42L, marker.tick)
            assertEquals("player", marker.playerId)
            val payload = CommandPayload.decode(marker.payload, ModuleDestroyedEvent::class.java)
            assertNotNull(payload)
            assertEquals(event, payload)
        }

        suspend fun assertNoOp() {
            assertEquals(0, engine.restoreCalls)
            assertEquals(0L, state().version)
            assertTrue(destroyed.isEmpty())
            assertTrue(log.snapshot().isEmpty())
        }
    }

    private class CountingPlayerEngine(
        private val delegate: PlayerEngineAPI,
        private val failRestore: Boolean,
    ) : PlayerEngineAPI by delegate {
        var restoreCalls: Int = 0
            private set

        override suspend fun restore(state: PlayerState, tick: Long): Result<PlayerState> {
            restoreCalls++
            if (failRestore) {
                return Result.Failure(OnCraftError.EngineError("restore rejected"))
            }
            return delegate.restore(state, tick)
        }
    }
}
