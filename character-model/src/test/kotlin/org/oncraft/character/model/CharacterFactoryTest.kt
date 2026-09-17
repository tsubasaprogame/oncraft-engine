package org.oncraft.character.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.template.model.CharacterTemplate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CharacterFactoryTest {

    @Test
    fun `create from template`() {
        val template = CharacterTemplate(
            id = "warrior",
            name = "Warrior",
            hp = 150,
            attackPower = 10,
            attackRange = 2,
            speed = 6,
            stats = mapOf("strength" to 8)
        )
        val c = CharacterFactory.create(template)
        assertEquals("warrior", c.templateId)
        assertEquals("Warrior", c.name)
        assertEquals(150, c.hp)
        assertEquals(150, c.maxHp)
        assertEquals(1, c.level)
        assertEquals(0L, c.xp)
        assertEquals(10, c.attackPower)
        assertEquals(2, c.attackRange)
        assertEquals(6, c.speed)
        assertEquals(mapOf("strength" to 8), c.stats)
    }

    @Test
    fun `create with customName`() {
        val template = CharacterTemplate(
            id = "warrior",
            name = "Warrior",
            hp = 100
        )
        val c = CharacterFactory.create(template, customName = "Воин")
        assertEquals("Воин", c.name)
    }

    @Test
    fun `create with coordinates`() {
        val template = CharacterTemplate(
            id = "warrior",
            name = "Warrior",
            hp = 100
        )
        val coords = Coordinates(5, 10)
        val c = CharacterFactory.create(template, coordinates = coords)
        assertEquals(5, c.coordinates.x)
        assertEquals(10, c.coordinates.y)
    }

    @Test
    fun `newId returns unique values`() {
        val ids = (1..100).map { CharacterFactory.newId() }
        assertEquals(100, ids.toSet().size)
    }
}
