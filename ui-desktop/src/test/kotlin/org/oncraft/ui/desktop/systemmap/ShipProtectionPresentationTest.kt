package org.oncraft.ui.desktop.systemmap

import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals

class ShipProtectionPresentationTest {

    private val ship = ShipInstance(
        id = "enemy",
        templateId = "scout",
        name = "Scout",
        hullHp = 80,
        maxHullHp = 100,
        shieldHp = 50,
        maxShieldHp = 50,
        stats = mapOf("shieldReduction" to 25, "hullArmor" to 2, "armor" to 1),
    )

    @Test
    fun `combat target status contains hull and shield reduction only`() {
        assertEquals(
            "Hull 80/100  Shield 25%",
            buildCombatTargetStatus(ship),
        )
    }

    @Test
    fun `ship tooltip contains percent and keeps separate faction and distance`() {
        assertEquals(
            "Scout\nHull: 80/100\nShield: 25%\nDist: 42\nFaction: PIRATES",
            buildShipTooltipText(ship, faction = "PIRATES", dist = 42),
        )
    }

    @Test
    fun `missing shield reduction is shown as zero percent`() {
        val unshielded = ship.copy(stats = mapOf("hullArmor" to 2))

        assertEquals("Hull 80/100  Shield 0%", buildCombatTargetStatus(unshielded))
    }
}
