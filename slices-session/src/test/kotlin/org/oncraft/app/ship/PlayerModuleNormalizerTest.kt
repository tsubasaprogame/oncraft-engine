package org.oncraft.app.ship

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import org.oncraft.app.source.FilePlayerSource
import org.oncraft.core.errors.Result
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.nio.file.Path

class PlayerModuleNormalizerTest {
    @TempDir
    lateinit var tempDir: Path

    private val modules = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1",
                name = "Laser",
                type = SlotType.WEAPON,
                hp = 25,
                weaponSpec = WeaponSpec(damage = 5, range = 100),
            ),
        )
    }

    private fun legacyShip() = ShipInstance(
        id = "ship-1",
        templateId = "starter_ship",
        name = "Starter",
        hullId = "hull_mk1",
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.HULL, index = 1, moduleId = "hull_mk1"),
        ),
    )

    @Test
    fun `legacy ship gets deterministic durable instance without available cargo duplicate`() {
        val normalized = normalizePlayerModules(
            PlayerState.Active(playerId = "p", ship = legacyShip()),
            modules,
        )

        val slot = normalized.activeShip!!.slots.first()
        assertEquals("ship-1:module:0", slot.moduleInstanceId)
        assertEquals("laser_mk1", slot.moduleId)
        assertEquals(25, normalized.inventory.find("ship-1:module:0")?.durability)
        assertTrue(normalized.inventory.isInstalled("ship-1:module:0"))
        assertEquals(0, normalized.inventory.totalCount("laser_mk1"))
        assertEquals(1, normalized.inventory.slots.size)
    }

    @Test
    fun `save round trip and repeated normalization do not create a second item`() {
        val normalized = normalizePlayerModules(
            PlayerState.Active(playerId = "p", ship = legacyShip()),
            modules,
        )
        val source = FilePlayerSource(tempDir)
        val restored = runBlocking {
            assertTrue(source.save(normalized) is Result.Success)
            ((source.load() as Result.Success).value as PlayerState.Active)
        }
        val normalizedAgain = normalizePlayerModules(restored, modules)

        assertEquals(1, normalizedAgain.inventory.slots.size)
        assertEquals(normalized.inventory, normalizedAgain.inventory)
        assertEquals(normalized.activeShip?.slots, normalizedAgain.activeShip?.slots)
    }
}
