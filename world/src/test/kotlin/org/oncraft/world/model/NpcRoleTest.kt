package org.oncraft.world.model

import org.junit.jupiter.api.Test
import org.oncraft.system.state.ControllerType
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NpcRoleTest {

    @Test
    fun `fromBehavior парсит строки case-insensitive`() {
        assertEquals(NpcRole.TRADER, NpcRole.fromBehavior("trader"))
        assertEquals(NpcRole.TRADER, NpcRole.fromBehavior("TRADER"))
        assertEquals(NpcRole.TRADER, NpcRole.fromBehavior("Trader"))
        assertEquals(NpcRole.PATROL, NpcRole.fromBehavior("patrol"))
        assertEquals(NpcRole.PIRATE, NpcRole.fromBehavior("pirate"))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromBehavior("civilian"))
    }

    @Test
    fun `fromBehavior возвращает CIVILIAN для null`() {
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromBehavior(null))
    }

    @Test
    fun `fromBehavior маппит blueprint-алиасы в роли`() {
        // TD-79a: blueprint.behavior — свободная строка (`defensive`, `aggressive`,
        // `idle`), а valueOf() падал на них → все патрульные становились CIVILIAN.
        assertEquals(NpcRole.PATROL, NpcRole.fromBehavior("defensive"))
        assertEquals(NpcRole.PATROL, NpcRole.fromBehavior("guard"))
        assertEquals(NpcRole.PIRATE, NpcRole.fromBehavior("aggressive"))
        assertEquals(NpcRole.PIRATE, NpcRole.fromBehavior("raider"))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromBehavior("idle"))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromBehavior("hauler"))
        assertEquals(NpcRole.ALLY, NpcRole.fromBehavior("escort"))
        assertEquals(NpcRole.ALLY, NpcRole.fromBehavior("ally"))
        assertEquals(NpcRole.RANGER, NpcRole.fromBehavior("scout"))
        assertEquals(NpcRole.RANGER, NpcRole.fromBehavior("ranger"))
    }

    @Test
    fun `fromBehavior не логирует для известных алиасов`() {
        var logged: String? = null
        val role = NpcRole.fromBehavior("defensive") { logged = it }

        assertEquals(NpcRole.PATROL, role)
        assertNull(logged, "Known alias must not trigger unknown-behavior logging")
    }

    @Test
    fun `fromBehavior возвращает CIVILIAN для unknown + логирует`() {
        var logged: String? = null
        val role = NpcRole.fromBehavior("space_pirate_999") { logged = it }
        
        assertEquals(NpcRole.CIVILIAN, role)
        assertEquals("space_pirate_999", logged)
    }

    @Test
    fun `toControllerType маппит все роли`() {
        assertEquals(ControllerType.AI_TRADER, NpcRole.TRADER.toControllerType())
        assertEquals(ControllerType.AI_PATROL, NpcRole.PATROL.toControllerType())
        assertEquals(ControllerType.AI_PIRATE, NpcRole.PIRATE.toControllerType())
        assertEquals(ControllerType.AI_CIVILIAN, NpcRole.CIVILIAN.toControllerType())
        assertEquals(ControllerType.AI_CIVILIAN, NpcRole.ALLY.toControllerType())
        assertEquals(ControllerType.AI_CIVILIAN, NpcRole.RANGER.toControllerType())
    }

    @Test
    fun `fromControllerType маппит обратно`() {
        assertEquals(NpcRole.TRADER, NpcRole.fromControllerType(ControllerType.AI_TRADER))
        assertEquals(NpcRole.PATROL, NpcRole.fromControllerType(ControllerType.AI_PATROL))
        assertEquals(NpcRole.PIRATE, NpcRole.fromControllerType(ControllerType.AI_PIRATE))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromControllerType(ControllerType.AI_CIVILIAN))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromControllerType(ControllerType.PLAYER_MANUAL))
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromControllerType(ControllerType.SCRIPT))
    }
}
