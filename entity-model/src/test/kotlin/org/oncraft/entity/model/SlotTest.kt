package org.oncraft.entity.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlotTest {

    @Test
    fun `empty slot has null moduleId`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
        assertEquals(null, slot.moduleId)
        assertTrue(slot.isEmpty)
    }

    @Test
    fun `slot with moduleId is not empty`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1")
        assertEquals("laser_mk1", slot.moduleId)
        assertFalse(slot.isEmpty)
    }

    @Test
    fun `blank moduleId treated as empty`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0, moduleId = "   ")
        assertTrue(slot.isEmpty)
    }

    @Test
    fun `unlocked slot is usable`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0, locked = false)
        assertTrue(slot.isUsable)
    }

    @Test
    fun `locked slot is not usable`() {
        val slot = Slot(
            type = SlotType.WEAPON, index = 0,
            locked = true, unlockCost = 500L
        )
        assertFalse(slot.isUsable)
        assertEquals(500L, slot.unlockCost)
    }

    @Test
    fun `withModule installs into unlocked slot`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
        val result = slot.withModule("laser_mk1")
        assertEquals("laser_mk1", result.moduleId)
        assertEquals(0, result.index)
        assertEquals(SlotType.WEAPON, result.type)
    }

    @Test
    fun `withModule rejects blank moduleId`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
        assertFailsWith<IllegalArgumentException> {
            slot.withModule("")
        }
    }

    @Test
    fun `withModule rejects locked slot`() {
        val slot = Slot(
            type = SlotType.WEAPON, index = 0,
            locked = true, unlockCost = 500L
        )
        assertFailsWith<IllegalArgumentException> {
            slot.withModule("laser_mk1")
        }
    }

    @Test
    fun `withModuleInstance keeps template cache unless replacement is provided`() {
        val linked = Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1")
            .withModuleInstance("instance-1")
        assertEquals("instance-1", linked.moduleInstanceId)
        assertEquals("laser_mk1", linked.moduleId)

        val replaced = linked.withModuleInstance("instance-2", "laser_mk2")
        assertEquals("instance-2", replaced.moduleInstanceId)
        assertEquals("laser_mk2", replaced.moduleId)
    }

    @Test
    fun `cleared removes moduleId but keeps metadata`() {
        val slot = Slot(
            type = SlotType.WEAPON, index = 0,
            x = 3, y = 4, locked = true, unlockCost = 500L,
            moduleId = "laser_mk1"
        )
        val result = slot.cleared()
        assertEquals(null, result.moduleId)
        assertEquals(3, result.x)
        assertEquals(4, result.y)
        assertTrue(result.locked)
        assertEquals(500L, result.unlockCost)
    }
}
