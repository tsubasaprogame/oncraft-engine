package org.oncraft.character.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CharacterInstanceTest {

    @Test
    fun `create with all fields`() {
        val c = CharacterInstance(
            id = "c1",
            templateId = "warrior",
            name = "Warrior",
            hp = 150,
            maxHp = 150,
            level = 5,
            xp = 1000L,
            attackPower = 10,
            attackRange = 2,
            coordinates = org.oncraft.entity.model.Coordinates(3, 4),
            speed = 6,
            stats = mapOf("strength" to 8, "agility" to 6)
        )
        assertEquals("c1", c.id)
        assertEquals("warrior", c.templateId)
        assertEquals("Warrior", c.name)
        assertEquals(150, c.hp)
        assertEquals(150, c.maxHp)
        assertEquals(5, c.level)
        assertEquals(1000L, c.xp)
        assertEquals(10, c.attackPower)
        assertEquals(2, c.attackRange)
        assertEquals(6, c.speed)
        assertEquals(mapOf("strength" to 8, "agility" to 6), c.stats)
    }

    @Test
    fun `defaults`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals("Unnamed", c.name)
        assertEquals(100, c.hp)
        assertEquals(100, c.maxHp)
        assertEquals(1, c.level)
        assertEquals(0L, c.xp)
        assertEquals(5, c.attackPower)
        assertEquals(1, c.attackRange)
        assertEquals(5, c.speed)
        assertTrue(c.stats.isEmpty())
    }

    @Test
    fun `takeDamage reduces hp`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 100)
        val after = c.takeDamage(30)
        assertEquals(70, after.hp)
        assertEquals(100, c.hp) // immutable
    }

    @Test
    fun `takeDamage exceeds hp sets hp to 0`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 10)
        val after = c.takeDamage(50)
        assertEquals(0, after.hp)
    }

    @Test
    fun `takeDamage negative throws`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertThrows(IllegalArgumentException::class.java) {
            c.takeDamage(-1)
        }
    }

    @Test
    fun `heal increases hp`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 50, maxHp = 100)
        val after = c.heal(20)
        assertEquals(70, after.hp)
    }

    @Test
    fun `heal above maxHp caps at maxHp`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 90, maxHp = 100)
        val after = c.heal(50)
        assertEquals(100, after.hp)
    }

    @Test
    fun `heal negative throws`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertThrows(IllegalArgumentException::class.java) {
            c.heal(-1)
        }
    }

    @Test
    fun `isAlive true when hp positive`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 1)
        assertTrue(c.isAlive)
    }

    @Test
    fun `isAlive false when hp == 0`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", hp = 0)
        assertFalse(c.isAlive)
    }

    @Test
    fun `move changes coordinates`() {
        val c = CharacterInstance(
            id = "c1",
            templateId = "warrior",
            coordinates = org.oncraft.entity.model.Coordinates(0, 0)
        )
        val after = c.move(3, 4)
        assertEquals(3, after.coordinates.x)
        assertEquals(4, after.coordinates.y)
    }

    @Test
    fun `gainXp increases xp`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior", xp = 100L)
        val after = c.gainXp(50L)
        assertEquals(150L, after.xp)
    }

    @Test
    fun `gainXp negative throws`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertThrows(IllegalArgumentException::class.java) {
            c.gainXp(-1L)
        }
    }

    @Test
    fun `type is CHARACTER`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals(org.oncraft.entity.model.EntityType.CHARACTER, c.type)
    }

    @Test
    fun `stat returns value from stats`() {
        val c = CharacterInstance(
            id = "c1",
            templateId = "warrior",
            stats = mapOf("strength" to 8)
        )
        assertEquals(8, c.stat("strength"))
    }

    @Test
    fun `stat unknown returns 0`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals(0, c.stat("unknown"))
    }

    @Test
    fun `level default is 1`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals(1, c.level)
    }

    @Test
    fun `xp default is 0`() {
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals(0L, c.xp)
    }
}
