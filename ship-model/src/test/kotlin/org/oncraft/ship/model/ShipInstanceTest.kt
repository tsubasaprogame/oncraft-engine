package org.oncraft.ship.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShipInstanceTest {

    @Test
    fun `create with all fields`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            name = "Freighter",
            hullHp = 200,
            maxHullHp = 200,
            shieldHp = 100,
            maxShieldHp = 100,
            fuel = 50.0,
            maxFuel = 50.0,
            cargoCapacity = 20,
            speed = 8,
            stats = mapOf("power" to 10)
        )
        assertEquals("s1", s.id)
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
    fun `defaults`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertEquals("Unnamed Ship", s.name)
        assertEquals(100, s.hullHp)
        assertEquals(100, s.maxHullHp)
        assertEquals(50, s.shieldHp)
        assertEquals(50, s.maxShieldHp)
        assertEquals(20.0, s.fuel)
        assertEquals(20.0, s.maxFuel)
        assertEquals(10, s.cargoCapacity)
        assertEquals(5, s.speed)
        assertTrue(s.stats.isEmpty())
    }

    @Test
    fun `takeDamage absorbed by shield`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50
        )
        val after = s.takeDamage(30)
        assertEquals(100, after.hullHp)
        assertEquals(20, after.shieldHp)
    }

    @Test
    fun `takeDamage exceeds shield damages hull`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 30,
            maxShieldHp = 30
        )
        val after = s.takeDamage(50)
        assertEquals(0, after.shieldHp)
        assertEquals(80, after.hullHp)
    }

    @Test
    fun `takeDamage exceeds shield and hull`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 10,
            maxHullHp = 10,
            shieldHp = 20,
            maxShieldHp = 20
        )
        val after = s.takeDamage(50)
        assertEquals(0, after.shieldHp)
        assertEquals(0, after.hullHp)
    }

    @Test
    fun `takeDamage negative throws`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertThrows(IllegalArgumentException::class.java) {
            s.takeDamage(-1)
        }
    }

    @Test
    fun `repairHull increases hull`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 50,
            maxHullHp = 100
        )
        val after = s.repairHull(20)
        assertEquals(70, after.hullHp)
    }

    @Test
    fun `repairHull above max caps`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 90,
            maxHullHp = 100
        )
        val after = s.repairHull(50)
        assertEquals(100, after.hullHp)
    }

    @Test
    fun `repairHull negative throws`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertThrows(IllegalArgumentException::class.java) {
            s.repairHull(-1)
        }
    }

    @Test
    fun `rechargeShield increases shield`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            shieldHp = 30,
            maxShieldHp = 50
        )
        val after = s.rechargeShield(20)
        assertEquals(50, after.shieldHp)
    }

    @Test
    fun `rechargeShield above max caps`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            shieldHp = 45,
            maxShieldHp = 50
        )
        val after = s.rechargeShield(20)
        assertEquals(50, after.shieldHp)
    }

    @Test
    fun `rechargeShield negative throws`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertThrows(IllegalArgumentException::class.java) {
            s.rechargeShield(-1)
        }
    }

    @Test
    fun `spendFuel reduces fuel`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            fuel = 20.0,
            maxFuel = 20.0
        )
        val after = s.spendFuel(5.0)
        assertEquals(15.0, after.fuel)
    }

    @Test
    fun `spendFuel exceeds fuel throws`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            fuel = 10.0,
            maxFuel = 20.0
        )
        assertThrows(IllegalArgumentException::class.java) {
            s.spendFuel(15.0)
        }
    }

    @Test
    fun `spendFuel negative throws`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertThrows(IllegalArgumentException::class.java) {
            s.spendFuel(-1.0)
        }
    }

    @Test
    fun `refuel increases fuel`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            fuel = 10.0,
            maxFuel = 20.0
        )
        val after = s.refuel(5.0)
        assertEquals(15.0, after.fuel)
    }

    @Test
    fun `refuel above max caps`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            fuel = 18.0,
            maxFuel = 20.0
        )
        val after = s.refuel(10.0)
        assertEquals(20.0, after.fuel)
    }

    @Test
    fun `refuel negative throws`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertThrows(IllegalArgumentException::class.java) {
            s.refuel(-1.0)
        }
    }

    @Test
    fun `isAlive true when hull positive`() {
        val s = ShipInstance(id = "s1", templateId = "freighter", hullHp = 1)
        assertTrue(s.isAlive)
    }

    @Test
    fun `isAlive false when hull is 0`() {
        val s = ShipInstance(id = "s1", templateId = "freighter", hullHp = 0)
        assertFalse(s.isAlive)
    }

    @Test
    fun `hasShield true when shield positive`() {
        val s = ShipInstance(id = "s1", templateId = "freighter", shieldHp = 1)
        assertTrue(s.hasShield)
    }

    @Test
    fun `hasShield false when shield is 0`() {
        val s = ShipInstance(id = "s1", templateId = "freighter", shieldHp = 0)
        assertFalse(s.hasShield)
    }

    @Test
    fun `type is SHIP`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertEquals(org.oncraft.entity.model.EntityType.SHIP, s.type)
    }

    @Test
    fun `fuel default is 20`() {
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertEquals(20.0, s.fuel)
    }

    @Test
    fun `immutability`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            shieldHp = 0
        )
        val after = s.takeDamage(30)
        assertEquals(100, s.hullHp)
        assertEquals(70, after.hullHp)
    }
}
