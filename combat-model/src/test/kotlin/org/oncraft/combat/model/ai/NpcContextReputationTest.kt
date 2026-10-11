package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertTrue
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState

class NpcContextReputationTest {
    @Test
    fun `default reputation is empty immutable snapshot`() {
        val ship = ShipInSpace(
            shipId = "npc-1",
            ship = ShipInstance(id = "ship-1", templateId = "test", name = "Test"),
            coordinates = Coordinates(0, 0),
        )
        val context = NpcContext(
            self = NpcSelf(ship, NpcState(role = NpcRole.TRADER), NpcRole.TRADER),
            system = StarSystem(id = "system", name = "System"),
            systemState = SystemState(systemId = "system"),
            nearby = emptyList(),
            tick = 0,
        )

        assertTrue(context.reputation.factionReputation.isEmpty())
        assertTrue(context.reputation.personalReputation.isEmpty())
    }
}
