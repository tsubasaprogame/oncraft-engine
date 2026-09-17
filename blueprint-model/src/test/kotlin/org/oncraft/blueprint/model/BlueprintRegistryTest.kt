package org.oncraft.blueprint.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BlueprintRegistryTest {

    @Test
    fun `register and get`() {
        val registry = BlueprintRegistry()
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC
        )
        registry.register(bp)
        assertEquals(bp, registry.get("test"))
    }

    @Test
    fun `get unknown returns null`() {
        val registry = BlueprintRegistry()
        assertNull(registry.get("unknown"))
    }

    @Test
    fun `require returns Failure for unknown`() {
        val registry = BlueprintRegistry()
        val result = registry.require("unknown")
        assertTrue(result.isFailure())
    }

    @Test
    fun `require returns Success for known`() {
        val registry = BlueprintRegistry()
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC
        )
        registry.register(bp)
        val result = registry.require("test")
        assertTrue(result.isSuccess())
        assertEquals(bp, (result as org.oncraft.core.errors.Result.Success<EntityBlueprint>).value)
    }

    @Test
    fun `byKind filters correctly`() {
        val registry = BlueprintRegistry()
        registry.register(EntityBlueprint(id = "npc1", kind = BlueprintKind.NPC))
        registry.register(EntityBlueprint(id = "ship1", kind = BlueprintKind.SHIP, ship = ShipBlueprint("s")))
        registry.register(EntityBlueprint(id = "npc2", kind = BlueprintKind.NPC))

        val npcs = registry.byKind(BlueprintKind.NPC)
        val ships = registry.byKind(BlueprintKind.SHIP)

        assertEquals(2, npcs.size)
        assertEquals(1, ships.size)
    }

    @Test
    fun `byFaction filters correctly`() {
        val registry = BlueprintRegistry()
        registry.register(EntityBlueprint(id = "a", kind = BlueprintKind.NPC, faction = "pirates"))
        registry.register(EntityBlueprint(id = "b", kind = BlueprintKind.NPC, faction = "traders"))
        registry.register(EntityBlueprint(id = "c", kind = BlueprintKind.NPC, faction = "pirates"))

        val pirates = registry.byFaction("pirates")
        assertEquals(2, pirates.size)
    }

    @Test
    fun `size returns correct count`() {
        val registry = BlueprintRegistry()
        assertEquals(0, registry.size())
        registry.register(EntityBlueprint(id = "a", kind = BlueprintKind.NPC))
        assertEquals(1, registry.size())
        registry.register(EntityBlueprint(id = "b", kind = BlueprintKind.SHIP, ship = ShipBlueprint("s")))
        assertEquals(2, registry.size())
    }

    @Test
    fun `all returns all blueprints`() {
        val registry = BlueprintRegistry()
        registry.register(EntityBlueprint(id = "a", kind = BlueprintKind.NPC))
        registry.register(EntityBlueprint(id = "b", kind = BlueprintKind.SHIP, ship = ShipBlueprint("s")))
        registry.register(EntityBlueprint(id = "c", kind = BlueprintKind.STATION))
        assertEquals(3, registry.all().size)
    }

    @Test
    fun `clear removes all blueprints`() {
        val registry = BlueprintRegistry()
        registry.register(EntityBlueprint(id = "a", kind = BlueprintKind.NPC))
        registry.register(EntityBlueprint(id = "b", kind = BlueprintKind.SHIP, ship = ShipBlueprint("s")))
        registry.clear()
        assertEquals(0, registry.size())
        assertTrue(registry.all().isEmpty())
    }
}
