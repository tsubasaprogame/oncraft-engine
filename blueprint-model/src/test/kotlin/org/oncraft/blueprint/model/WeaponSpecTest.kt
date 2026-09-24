package org.oncraft.blueprint.model

import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WeaponSpecTest {

    private fun spec(
        damage: Int = 8,
        range: Int = 40,
        fireRate: Int = 1,
        projectileSpeed: Int = 0,
        initiative: Int = 5,
        critSystemBias: Double = 0.0
    ): WeaponSpec = WeaponSpec(
        damage = damage,
        range = range,
        fireRate = fireRate,
        projectileSpeed = projectileSpeed,
        initiative = initiative,
        critSystemBias = critSystemBias
    )

    @Test
    fun `weapon spec valid values`() {
        val s = spec()
        assertEquals(8, s.damage)
        assertEquals(40, s.range)
        assertEquals(1, s.fireRate)
    }

    @Test
    fun `weapon spec negative damage rejected`() {
        assertFailsWith<IllegalArgumentException> {
            spec(damage = -1)
        }
    }

    @Test
    fun `weapon spec negative range rejected`() {
        assertFailsWith<IllegalArgumentException> {
            spec(range = -5)
        }
    }

    @Test
    fun `weapon spec zero fireRate rejected`() {
        assertFailsWith<IllegalArgumentException> {
            spec(fireRate = 0)
        }
    }

    @Test
    fun `weapon spec critSystemBias above one rejected`() {
        assertFailsWith<IllegalArgumentException> {
            spec(critSystemBias = 1.5)
        }
    }

    @Test
    fun `module blueprint weapon without spec rejected`() {
        assertFailsWith<IllegalArgumentException> {
            ModuleBlueprint(
                id = "broken_weapon",
                name = "Broken",
                type = SlotType.WEAPON,
                weaponSpec = null
            )
        }
    }

    @Test
    fun `module blueprint non weapon with spec rejected`() {
        assertFailsWith<IllegalArgumentException> {
            ModuleBlueprint(
                id = "wrong_shield",
                name = "Wrong",
                type = SlotType.SHIELD,
                weaponSpec = spec()
            )
        }
    }

    @Test
    fun `module blueprint weapon with spec accepted`() {
        val m = ModuleBlueprint(
            id = "ok_weapon",
            name = "OK",
            type = SlotType.WEAPON,
            weaponSpec = spec()
        )
        assertEquals(SlotType.WEAPON, m.type)
        assertEquals(8, m.weaponSpec!!.damage)
    }

    @Test
    fun `module blueprint shield without spec accepted`() {
        val m = ModuleBlueprint(
            id = "ok_shield",
            name = "OK",
            type = SlotType.SHIELD,
            weaponSpec = null
        )
        assertNull(m.weaponSpec)
    }
}
