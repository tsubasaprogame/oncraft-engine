package org.oncraft.ship.model

import org.oncraft.template.model.ShipTemplate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShipFactoryTest {

    @Test
    fun `create from template`() {
        val template = ShipTemplate(
            id = "freighter",
            name = "Freighter",
            hullHp = 200,
            shieldHp = 100,
            maxFuel = 50,
            cargoCapacity = 20,
            speed = 8,
            stats = mapOf("power" to 10)
        )
        val s = ShipFactory.create(template)
        assertEquals("freighter", s.templateId)
        assertEquals("Freighter", s.name)
        assertEquals(200, s.hullHp)
        assertEquals(200, s.maxHullHp)
        assertEquals(100, s.shieldHp)
        assertEquals(100, s.maxShieldHp)
        assertEquals(50.0, s.fuel)
        assertEquals(50.0, s.maxFuel)
        assertEquals(20, s.cargoCapacity)
        assertEquals(8, s.speed)
        assertEquals(mapOf("power" to 10), s.stats)
    }

    @Test
    fun `create with customName`() {
        val template = ShipTemplate(
            id = "freighter",
            name = "Freighter",
            hullHp = 100
        )
        val s = ShipFactory.create(template, customName = "Корабль")
        assertEquals("Корабль", s.name)
    }

    @Test
    fun `create fuel equals template maxFuel as Double`() {
        val template = ShipTemplate(
            id = "fighter",
            name = "Fighter",
            maxFuel = 20
        )
        val s = ShipFactory.create(template)
        assertEquals(20.0, s.fuel)
        assertEquals(20.0, s.maxFuel)
    }

    @Test
    fun `newId returns unique values`() {
        val ids = (1..100).map { ShipFactory.newId() }
        assertEquals(100, ids.toSet().size)
    }
}
