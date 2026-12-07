package org.oncraft.entity.model

import kotlin.test.Test
import kotlin.test.assertEquals

class EntityHierarchyTest {

    @Test
    fun `Entity interface has id and name`() {
        val entity = object : Entity {
            override val id: String = "test_1"
            override val name: String = "Test Entity"
        }
        assertEquals("test_1", entity.id)
        assertEquals("Test Entity", entity.name)
    }

    @Test
    fun `LivingEntity extends Entity`() {
        val living = object : LivingEntity {
            override val id: String = "char_1"
            override val name: String = "Hero"
            override val hp: Int = 100
            override val maxHp: Int = 100
        }
        assertEquals("char_1", living.id)
        assertEquals(100, living.hp)
        assertEquals(100, living.maxHp)
    }

    @Test
    fun `Character extends LivingEntity`() {
        val character = object : Character {
            override val id: String = "char_1"
            override val name: String = "Hero"
            override val hp: Int = 80
            override val maxHp: Int = 100
            override val level: Int = 5
            override val xp: Long = 1500
        }
        assertEquals("char_1", character.id)
        assertEquals(5, character.level)
        assertEquals(1500, character.xp)
    }

    @Test
    fun `NPC extends LivingEntity`() {
        val npc = object : NPC {
            override val id: String = "npc_1"
            override val name: String = "Merchant"
            override val hp: Int = 50
            override val maxHp: Int = 50
            override val factionId: String = "traders_guild"
        }
        assertEquals("npc_1", npc.id)
        assertEquals("traders_guild", npc.factionId)
    }

    @Test
    fun `Ship has hull, shields, fuel`() {
        val ship = object : Ship {
            override val id: String = "ship_1"
            override val name: String = "Ranger"
            override val hullHp: Int = 200
            override val maxHullHp: Int = 200
            override val shieldHp: Int = 100
            override val maxShieldHp: Int = 100
            override val fuel: Double = 75.0
            override val maxFuel: Double = 100.0
        }
        assertEquals("ship_1", ship.id)
        assertEquals(200, ship.hullHp)
        assertEquals(100, ship.shieldHp)
        assertEquals(75.0, ship.fuel)
    }

    @Test
    fun `Item has description`() {
        val item = object : Item {
            override val id: String = "item_1"
            override val name: String = "Medkit"
            override val description: String = "Restores 20 HP"
        }
        assertEquals("item_1", item.id)
        assertEquals("Medkit", item.name)
        assertEquals("Restores 20 HP", item.description)
    }
}
