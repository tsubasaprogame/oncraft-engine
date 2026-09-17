package org.oncraft.blueprint.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BlueprintValidationTest {

    @Test
    fun `EntityBlueprint with empty id throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            EntityBlueprint(
                id = "",
                kind = BlueprintKind.NPC
            )
        }
    }

    @Test
    fun `EntityBlueprint with blank id throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            EntityBlueprint(
                id = "   ",
                kind = BlueprintKind.NPC
            )
        }
    }

    @Test
    fun `SHIP blueprint without ship throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            EntityBlueprint(
                id = "test",
                kind = BlueprintKind.SHIP
            )
        }
    }

    @Test
    fun `SHIP blueprint with ship is OK`() {
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template")
        )
        assertNotNull(bp)
        assertTrue(bp.hasShip)
    }

    @Test
    fun `NPC blueprint without ship is OK`() {
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC
        )
        assertNotNull(bp)
        assertFalse(bp.hasShip)
    }

    @Test
    fun `LootEntry chance greater than 1 throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            LootEntry(
                templateId = "credits",
                chance = 1.5
            )
        }
    }

    @Test
    fun `LootEntry chance less than 0 throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            LootEntry(
                templateId = "credits",
                chance = -0.1
            )
        }
    }

    @Test
    fun `LootEntry chance zero is OK`() {
        val entry = LootEntry(templateId = "credits", chance = 0.0)
        assertEquals(0.0, entry.chance)
    }

    @Test
    fun `LootEntry chance one is OK`() {
        val entry = LootEntry(templateId = "credits", chance = 1.0)
        assertEquals(1.0, entry.chance)
    }

    @Test
    fun `computed properties correct`() {
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template"),
            pilot = PilotBlueprint("npc_template"),
            inventory = listOf(ItemRef("item1")),
            loot = listOf(LootEntry("loot1"))
        )
        assertTrue(bp.hasShip)
        assertTrue(bp.hasPilot)
        assertTrue(bp.hasLoot)
        assertTrue(bp.hasInventory)
    }

    @Test
    fun `computed properties false when empty`() {
        val bp = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC
        )
        assertFalse(bp.hasShip)
        assertFalse(bp.hasPilot)
        assertFalse(bp.hasLoot)
        assertFalse(bp.hasInventory)
    }
}
