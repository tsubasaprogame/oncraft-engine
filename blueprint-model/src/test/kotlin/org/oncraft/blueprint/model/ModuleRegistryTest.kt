package org.oncraft.blueprint.model

import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModuleRegistryTest {

    private fun weapon(id: String = "laser_mk1") = ModuleBlueprint(
        id = id,
        name = "Laser",
        type = SlotType.WEAPON,
        weaponSpec = WeaponSpec(damage = 8, range = 40, initiative = 5)
    )

    private fun shield(id: String = "shield_mk1") = ModuleBlueprint(
        id = id,
        name = "Shield",
        type = SlotType.SHIELD
    )

    @Test
    fun `register and get by id`() {
        val reg = ModuleRegistry()
        reg.register(weapon())
        assertNotNull(reg.get("laser_mk1"))
        assertEquals("Laser", reg.get("laser_mk1")!!.name)
    }

    @Test
    fun `get missing returns null`() {
        val reg = ModuleRegistry()
        assertNull(reg.get("nope"))
    }

    @Test
    fun `require missing returns failure`() {
        val reg = ModuleRegistry()
        val result = reg.require("nope")
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun `require existing returns success`() {
        val reg = ModuleRegistry()
        reg.register(weapon())
        val result = reg.require("laser_mk1")
        assertTrue(result is org.oncraft.core.errors.Result.Success)
    }

    @Test
    fun `register same id overwrites`() {
        val reg = ModuleRegistry()
        reg.register(weapon(id = "x"))
        reg.register(weapon(id = "x").copy(name = "Updated"))
        assertEquals("Updated", reg.get("x")!!.name)
        assertEquals(1, reg.size())
    }

    @Test
    fun `byType filters correctly`() {
        val reg = ModuleRegistry()
        reg.register(weapon("w1"))
        reg.register(weapon("w2"))
        reg.register(shield("s1"))
        assertEquals(2, reg.byType(SlotType.WEAPON).size)
        assertEquals(1, reg.byType(SlotType.SHIELD).size)
        assertEquals(0, reg.byType(SlotType.ENGINE).size)
    }

    @Test
    fun `all returns everything`() {
        val reg = ModuleRegistry()
        reg.register(weapon("w1"))
        reg.register(shield("s1"))
        assertEquals(2, reg.all().size)
    }

    @Test
    fun `clear empties registry`() {
        val reg = ModuleRegistry()
        reg.register(weapon())
        reg.clear()
        assertEquals(0, reg.size())
    }
}
