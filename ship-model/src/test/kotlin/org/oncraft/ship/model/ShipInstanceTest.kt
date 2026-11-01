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
    fun `takeDamage with shield reduction keeps hull intact at zero percent`() {
        // Решение 2026-10-24: щит — редукция, а не пул. Без редукции урон идёт в корпус.
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            maxHullHp = 100,
        )
        val after = s.takeDamage(30)
        assertEquals(70, after.hullHp, "30 урона без редукции — в корпус")
    }

    @Test
    fun `takeDamage respects shield reduction percent`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            maxHullHp = 100,
            stats = mapOf("shieldReduction" to 50),
        )
        val after = s.takeDamage(50)
        assertEquals(75, after.hullHp, "50% редукции от 50 = 25 в корпус")
    }

    @Test
    fun `takeDamage applies hull armor after shield`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            maxHullHp = 100,
            stats = mapOf("shieldReduction" to 10, "hullArmor" to 2),
        )
        val after = s.takeDamage(100)
        assertEquals(12, after.hullHp, "100 → 90 (щит) → 88 (броня) → 12 HP")
    }

    @Test
    fun `takeDamage cannot heal by reduction`() {
        val s = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 10,
            maxHullHp = 10,
            stats = mapOf("shieldReduction" to 50, "hullArmor" to 100),
        )
        val after = s.takeDamage(5)
        assertEquals(10, after.hullHp, "броня и щит не лечат: урон не уходит в минус")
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
