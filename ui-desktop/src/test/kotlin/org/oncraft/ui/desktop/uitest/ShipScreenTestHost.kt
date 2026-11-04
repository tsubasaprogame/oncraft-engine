package org.oncraft.ui.desktop.uitest

import androidx.compose.runtime.Composable
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import org.oncraft.ui.desktop.ShipScreen

/**
 * Тестовый хост экрана корабля (TD-211).
 *
 * ## Зачем свой хост
 *
 * Настоящий вызов в `Main.kt` требует `RootSlices`, движок игрока и файловую
 * систему. Тест на снятие корпуса проверяет **один переход**: клик по гексу →
 * `onRemoveHull`. Всё остальное — шум, который делает тест хрупким.
 *
 * ## Что здесь важно
 *
 * Сетка слотов собирается по реальному шаблону `hull_mk1`: HULL в центре,
 * оружие, двигатель, реактор. Иначе тест проверял бы вёрстку несуществующего
 * корабля и не поймал бы дефект «HULL-гекс не кликается».
 */
@Composable
internal fun ShipScreenTestHost(
    canChangeHull: Boolean = false,
    onRemoveHull: () -> Unit = {},
    onInstallHull: (String) -> Unit = {},
    onUninstall: (Int) -> Unit = {},
    /** Если задан — в трюме лежит запасной корпус с этим id. */
    spareHullId: String? = null,
) {
    val modules = mapOf(
        "laser_mk1" to ModuleBlueprint(
            id = "laser_mk1", name = "Laser Mk I", type = SlotType.WEAPON,
            weaponSpec = WeaponSpec(damage = 8, range = 200),
            energyCost = 1,
        ),
        "engine_mk1" to ModuleBlueprint(
            id = "engine_mk1", name = "Engine Mk I", type = SlotType.ENGINE,
            stats = mapOf("speed" to 1), energyCost = 1,
        ),
        "reactor_mk1" to ModuleBlueprint(
            id = "reactor_mk1", name = "Reactor Mk I", type = SlotType.REACTOR,
            stats = mapOf("energyCapacity" to 15),
        ),
    )

    val ship = ShipInstance(
        id = "test-ship",
        templateId = "starter_ship",
        name = "Test Ship",
        hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        stats = mapOf("shieldReduction" to 35, "hullArmor" to 2),
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, x = -1, y = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 1, x = 1, y = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.ENGINE, index = 2, x = 0, y = 1, moduleId = "engine_mk1"),
            Slot(type = SlotType.SHIELD, index = 3, x = 0, y = -1),
            Slot(type = SlotType.HULL, index = 4, x = 0, y = 0, moduleId = "hull_mk1"),
            Slot(type = SlotType.REACTOR, index = 5, x = -1, y = 1, moduleId = "reactor_mk1"),
        ),
    )

    ShipScreen(
        ship = ship,
        modules = modules,
        inventory = Inventory()
            .add(ItemInstance.single("spare", "laser_mk1"))
            .let { inv ->
                if (spareHullId != null) inv.add(ItemInstance.single(spareHullId, "hull_mk2"))
                else inv
            },
        onUninstall = onUninstall,
        onRemoveHull = onRemoveHull,
        onInstallHull = onInstallHull,
        canChangeHull = canChangeHull,
        energyCapacity = 15,
        energyDemand = 3,
        onBack = {},
    )
}
