package org.oncraft.app.slices.session

import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionSlicesModuleDurabilityTest {
    @Test
    fun `shared resolver reads installed instance durability from player inventory`() {
        val installed = ItemInstance.single("installed", "shield_mk1").copy(durability = 7)
        val player = PlayerState.Active(
            playerId = "player",
            inventory = Inventory.EMPTY.putInstalled(installed),
        )
        val resolver = playerModuleDurability(PlayerEngine("player", player))

        assertEquals(7, resolver("installed"))
        assertNull(resolver("missing"))
    }
}
