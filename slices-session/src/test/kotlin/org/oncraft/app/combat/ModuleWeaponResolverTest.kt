package org.oncraft.app.combat

import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-154: тест-якорь для `ModuleWeaponResolver`.
 *
 * До этой правки резолвер читал только `slot.moduleId`, а слот, заполненный
 * из инвентаря, хранит `moduleInstanceId` (TD-52 Ф2c). Оружие, установленное
 * из инвентаря, в бою не стреляло — и любой тест на `CombatEngine.resolveFire`
 * проверял бы пустой список оружия вместо боя (см. `docs/COMBAT-ROADMAP.md` §8, §10).
 *
 * Покрытые случаи:
 *  - оружие через legacy `moduleId` попадает в `weaponsFor`;
 *  - оружие через `moduleInstanceId` + резолвер инстансов попадает в `weaponsFor`;
 *  - `moduleInstanceId` без резолвера инстансов -> слот пропускается, не падает;
 *  - `moduleInstanceId`, отсутствующий в inventory -> слот пропускается;
 *  - не-оружие в слоте (щит) -> не попадает в список;
 *  - пустой и заблокированный слоты -> не попадают в список;
 *  - `slotIndex`, `moduleId` и боевые параметры переносятся из blueprint.
 */
class ModuleWeaponResolverTest {

    // --- inventory: instanceId -> templateId (то, что SessionSlices передаёт в резолвер) ---

    private val inventory: Map<String, String> = mapOf(
        "inst-laser-1" to "laser_mk1",
        "inst-shield-1" to "shield_mk1",
        "inst-ghost-1" to "module_that_does_not_exist"
    )

    private fun instanceResolver(): (String) -> String? = { id -> inventory[id] }

    private fun registry(): ModuleRegistry = ModuleRegistry().apply {
        register(laser(moduleId = "laser_mk1", damage = 8, range = 200, initiative = 5))
        register(laser(moduleId = "laser_mk2", damage = 14, range = 260, initiative = 7))
        register(
            ModuleBlueprint(
                id = "shield_mk1",
                name = "Shield Mk I",
                type = SlotType.SHIELD,
                hp = 10,
                stats = mapOf("shieldCapacity" to 30),
                mass = 4,
                basePrice = 120
            )
        )
    }

    private fun laser(
        moduleId: String,
        damage: Int,
        range: Int,
        initiative: Int
    ) = ModuleBlueprint(
        id = moduleId,
        name = "Laser $moduleId",
        type = SlotType.WEAPON,
        hp = 5,
        energyCost = 3,
        stats = mapOf("damage" to damage, "range" to range),
        mass = 5,
        basePrice = 100,
        weaponSpec = WeaponSpec(
            damage = damage,
            range = range,
            fireRate = 1,
            projectileSpeed = 0,
            initiative = initiative,
            critSystemBias = 0.0,
            autoRetarget = false
        )
    )

    private fun ship(slots: List<Slot>): ShipInstance = ShipInstance(
        id = "test-ship",
        templateId = "scout_mk1",
        name = "Test Ship",
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 50,
        maxShieldHp = 50,
        fuel = 20.0,
        maxFuel = 20.0,
        cargoCapacity = 10,
        speed = 5,
        interactionRadius = 0,
        scannerPercent = 0,
        stats = emptyMap(),
        slots = slots
    )

    private fun weaponSlot(index: Int) = Slot(type = SlotType.WEAPON, index = index)

    // --- случаи ---

    @Test
    fun `weapon installed via legacy moduleId is resolved`() {
        val resolver = ModuleWeaponResolver(registry())
        val ship = ship(listOf(weaponSlot(0).withModule("laser_mk1")))

        val weapons = resolver.weaponsFor(ship)

        assertEquals(1, weapons.size, "legacy moduleId must yield one weapon")
        assertEquals("laser_mk1", weapons[0].moduleId)
        assertEquals(0, weapons[0].slotIndex)
        assertEquals(8, weapons[0].damage)
        assertEquals(200, weapons[0].range)
    }

    @Test
    fun `weapon installed via moduleInstanceId is resolved`() {
        val resolver = ModuleWeaponResolver(registry(), instanceResolver())
        val ship = ship(listOf(weaponSlot(3).withModuleInstance("inst-laser-1")))

        val weapons = resolver.weaponsFor(ship)

        assertEquals(1, weapons.size, "TD-154: moduleInstanceId must yield one weapon")
        assertEquals(
            "laser_mk1", weapons[0].moduleId,
            "moduleId must be the resolved templateId, not the instanceId"
        )
        assertEquals(3, weapons[0].slotIndex)
        assertEquals(8, weapons[0].damage)
        assertEquals(5, weapons[0].initiative)
    }

    @Test
    fun `moduleInstanceId without instance resolver is skipped and does not crash`() {
        val resolver = ModuleWeaponResolver(registry())
        val ship = ship(listOf(weaponSlot(0).withModuleInstance("inst-laser-1")))

        val weapons = resolver.weaponsFor(ship)

        assertTrue(
            weapons.isEmpty(),
            "legacy mode (no instance resolver) must skip inventory slots, not guess a template"
        )
    }

    @Test
    fun `moduleInstanceId with unknown instance is skipped`() {
        val resolver = ModuleWeaponResolver(registry(), instanceResolver())
        val ship = ship(listOf(weaponSlot(0).withModuleInstance("inst-unknown")))

        assertTrue(
            resolver.weaponsFor(ship).isEmpty(),
            "instance missing from inventory must be skipped"
        )
    }

    @Test
    fun `instance resolved to non-existent blueprint is skipped`() {
        val resolver = ModuleWeaponResolver(registry(), instanceResolver())
        val ship = ship(listOf(weaponSlot(0).withModuleInstance("inst-ghost-1")))

        assertTrue(
            resolver.weaponsFor(ship).isEmpty(),
            "instance resolving to a template absent from ModuleRegistry must be skipped"
        )
    }

    @Test
    fun `non-weapon module is not returned`() {
        val resolver = ModuleWeaponResolver(registry(), instanceResolver())
        val ship = ship(
            listOf(
                Slot(type = SlotType.SHIELD, index = 0).withModule("shield_mk1"),
                Slot(type = SlotType.SHIELD, index = 1).withModuleInstance("inst-shield-1")
            )
        )

        assertTrue(
            resolver.weaponsFor(ship).isEmpty(),
            "shield modules must never appear in weaponsFor"
        )
    }

    @Test
    fun `empty and locked slots are not returned`() {
        val resolver = ModuleWeaponResolver(registry())
        val empty = weaponSlot(0)
        val lockedEmpty = Slot(type = SlotType.WEAPON, index = 1, locked = true)
        val ship = ship(listOf(empty, lockedEmpty))

        assertTrue(
            resolver.weaponsFor(ship).isEmpty(),
            "empty slots carry no templateId and must be skipped"
        )
    }

    @Test
    fun `mixed loadout returns only weapons with matching slot indexes`() {
        val resolver = ModuleWeaponResolver(registry(), instanceResolver())
        val ship = ship(
            listOf(
                weaponSlot(0).withModule("laser_mk1"),
                Slot(type = SlotType.SHIELD, index = 1).withModule("shield_mk1"),
                weaponSlot(2).withModuleInstance("inst-laser-1"),
                weaponSlot(3),
                // тот же шаблон, но другой инстанс: резолвер не должен кешировать по moduleId
                weaponSlot(4).withModule("laser_mk2")
            )
        )

        val weapons = resolver.weaponsFor(ship)

        assertEquals(3, weapons.size, "two legacy/module + one instance weapon")
        assertEquals(listOf(0, 2, 4), weapons.map { it.slotIndex })

        val bySlot = weapons.associateBy { it.slotIndex }
        assertEquals(8, bySlot.getValue(0).damage)
        assertEquals(8, bySlot.getValue(2).damage, "instance slot must resolve to laser_mk1")
        assertEquals(14, bySlot.getValue(4).damage, "laser_mk2 stats must come from its own blueprint")
        assertEquals(7, bySlot.getValue(4).initiative)
    }

    @Test
    fun `module knockback stat is explicit and defaults to zero`() {
        val registry = registry().apply {
            register(
                laser(moduleId = "knockback", damage = 1, range = 200, initiative = 0).copy(
                    stats = mapOf("knockback" to 9),
                ),
            )
        }
        val ship = ship(
            listOf(
                weaponSlot(0).withModule("laser_mk1"),
                weaponSlot(1).withModule("knockback"),
            ),
        )

        val weapons = ModuleWeaponResolver(registry).weaponsFor(ship).associateBy { it.slotIndex }

        assertEquals(0f, weapons.getValue(0).knockback)
        assertEquals(9f, weapons.getValue(1).knockback)
    }
}
