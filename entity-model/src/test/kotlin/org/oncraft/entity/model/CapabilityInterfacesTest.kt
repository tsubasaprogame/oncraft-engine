package org.oncraft.entity.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CapabilityInterfacesTest {

    @Test
    fun `attackerAnonymousWorks`() {
        val attacker = object : Attacker {
            override val id: String = "a"
            override val name: String = "Goblin"
            override val attackPower: Int = 10
            override val attackRange: Int = 1
        }
        assertEquals("a", attacker.id)
        assertEquals(10, attacker.attackPower)
        assertEquals(1, attacker.attackRange)
    }

    @Test
    fun `movableAnonymousWorks`() {
        val movable = object : Movable {
            override val id: String = "m"
            override val name: String = "Hero"
            override val coordinates: Coordinates = Coordinates(0, 0)
            override val speed: Int = 5
        }
        assertEquals("m", movable.id)
        assertEquals(5, movable.speed)
        assertEquals(0, movable.coordinates.x)
    }

    @Test
    fun `hasStatsUnknownReturnsZero`() {
        val entity = object : HasStats {
            override val id: String = "s"
            override val name: String = "Warrior"
            override val stats: Map<String, Int> = mapOf("strength" to 15)
        }
        assertEquals(0, entity.stat("unknown"))
    }

    @Test
    fun `hasStatsReturnsValue`() {
        val entity = object : HasStats {
            override val id: String = "s"
            override val name: String = "Warrior"
            override val stats: Map<String, Int> = mapOf("strength" to 15, "agility" to 8)
        }
        assertEquals(15, entity.stat("strength"))
        assertEquals(8, entity.stat("agility"))
    }

    @Test
    fun `typedReturnsCorrectEntityType`() {
        val typed = object : Typed {
            override val id: String = "t"
            override val name: String = "Test"
            override val type: EntityType = EntityType.SHIP
        }
        assertEquals(EntityType.SHIP, typed.type)
    }
}
