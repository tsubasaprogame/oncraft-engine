package org.oncraft.app.system

import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ModulesWorn
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.test.Test
import kotlin.test.assertEquals

class ModuleDamageSessionTest {
    private class RecordingBus : EventBus {
        val events = mutableListOf<GameEvent>()
        override fun publish(event: GameEvent): Result<Unit> {
            events += event
            return Result.Success(Unit)
        }
        override fun subscribe(listener: EventListener): () -> Unit = {}
        override fun subscribe(typeName: String, listener: EventListener): () -> Unit = {}
        override fun subscriberCount(): Int = 0
        override fun clear() {}
    }

    @Test
    fun `combat resolution uses session module durability resolver`() {
        val target = ShipInSpace(
            shipId = "enemy",
            ship = ShipInstance(
                id = "enemy",
                templateId = "tpl",
                hullHp = 100,
                maxHullHp = 100,
                slots = listOf(
                    Slot(
                        type = SlotType.SHIELD,
                        index = 2,
                        moduleId = "shield_mk1",
                        moduleInstanceId = "shield-instance",
                    ),
                ),
            ),
            coordinates = Coordinates(10, 0),
            faction = "pirates",
        )
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "tpl"),
            coordinates = Coordinates(0, 0),
            faction = "player",
        )
        val bus = RecordingBus()
        val session = SystemSession(
            map = StarSystem(id = "sys", name = "Test"),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "sys",
                ships = listOf(player, target).associateBy { it.shipId },
            ),
            eventBus = bus,
            moduleDurability = { if (it == "shield-instance") 12 else null },
        )
        session.weaponResolver = object : WeaponResolver {
            override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = listOf(
                ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 100),
            )
        }
        session.startCombat("enemy")
        session.combatSetTarget("enemy")

        session.startTurn()
        session.tick(1)

        val worn = bus.events.filterIsInstance<ModulesWorn>().single()
        assertEquals("enemy", worn.shipId)
        assertEquals(listOf(2), worn.slotIndexes)
        assertEquals(8, worn.wearPerModule)
        assertEquals(92, session.state.findShip("enemy")!!.ship.hullHp)
    }
}
