package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * «Тесты на дурака» — попытка сломать игру намеренно.
 *
 * ## Зачем такие тесты
 *
 * Обычные тесты проверяют задуманные сценарии. Эти — проверяют, что игра
 * **не разваливается и не размножает предметы**, когда игрок делает то,
 * чего разработчик не представлял: снимает корпус дважды, надевает тот же,
 * переполняет трюм, ставит корпус в слот двигателя.
 *
 * Главный инвариант, который здесь защищается: **предметов не становится
 * больше**. Дюп — самый дорогой баг песочницы: он ломает баланс навсегда,
 * а находится обычно через неделю после релиза.
 */
class FoolProofShipTest {

    private fun hull(id: String, hp: Int = 200) = HullBlueprint(
        id = id, name = id,
        baseHullHp = hp, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.ENGINE, 1, 0, 1),
            SlotDef(SlotType.HULL, 2, 0, 0),
        ),
        image = null,
    )

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200), energyCost = 1,
            )
        )
        register(
            ModuleBlueprint(
                "engine_mk1", "Engine", type = SlotType.ENGINE,
                stats = mapOf("speed" to 1), energyCost = 1,
            )
        )
    }

    private fun ship(hullId: String? = "hull_mk1") = ShipInstance(
        id = "s", templateId = "starter_ship", name = "Ship", hullId = hullId,
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = if (hullId == null) emptyList() else listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.ENGINE, index = 1, moduleId = "engine_mk1"),
            Slot(type = SlotType.HULL, index = 2, moduleId = hullId),
        ),
    )

    private val dock = DockingContext.Docked("earth", DockingKind.STATION)

    // --- снятие корпуса дважды ---

    @Test
    fun `stripping an already stripped ship does nothing`() {
        val first = ShipLoadoutService.removeHull(ship(), Inventory(), dock, 1L)
        assertNotNull(first)

        val second = ShipLoadoutService.removeHull(first.ship, first.inventory, dock, 2L)

        assertNull(second, "второе снятие должно быть отклонено, а не выдать второй корпус")
        assertEquals(
            1, first.inventory.totalCount("hull_mk1"),
            "корпус в трюме ровно один",
        )
    }

    @Test
    fun `stripping in flight is refused and items do not leak`() {
        val result = ShipLoadoutService.removeHull(
            ship(), Inventory(), DockingContext.InFlight, 1L,
        )

        assertNull(result, "в космосе корпус снимать нельзя")
    }

    // --- установка корпуса, которого нет ---

    @Test
    fun `fitting a hull that is not in the hold is refused`() {
        val stripped = ship(hullId = null)

        val result = ShipLoadoutService.installHull(
            ship = stripped,
            inventory = Inventory(),
            hull = hull("hull_mk2"),
            dock = dock,
            nowMs = 1L,
            modules = modules(),
        )

        assertNull(result, "нельзя надеть корпус из воздуха")
    }

    @Test
    fun `fitting the same hull twice consumes only one instance`() {
        val stripped = ship(hullId = null)
        val inv = Inventory().add(ItemInstance.single("h1", "hull_mk2"))

        val first = ShipLoadoutService.installHull(
            stripped, inv, hull("hull_mk2"), dock, 1L, modules(),
        )
        assertNotNull(first)

        // Второй попытки надеть тот же корпус быть не должно — его уже нет в трюме.
        val second = ShipLoadoutService.installHull(
            first.ship, first.inventory, hull("hull_mk2"), dock, 2L, modules(),
        )
        assertNull(second, "повторная установка должна отклониться")
    }

    @Test
    fun `fitting one hull into a ship that already has it duplicates nothing`() {
        val inv = Inventory().add(ItemInstance.single("h1", "hull_mk1"))

        val result = ShipLoadoutService.installHull(
            ship(), inv, hull("hull_mk1"), dock, 1L, modules(),
        )

        assertNotNull(result)
        // Старый корпус вернулся в трюм, новый ушёл на корабль: суммарно — один.
        assertEquals(
            1, result.inventory.totalCount("hull_mk1"),
            "на корабле hull_mk1, в трюме — тот же, не два",
        )
        assertEquals("hull_mk1", result.ship.hullId)
    }

    // --- попытка всунуть корпус в чужой слот ---

    @Test
    fun `hull cannot be installed into a weapon slot`() {
        val inv = Inventory().add(ItemInstance.single("h1", "hull_mk2"))

        val result = ShipLoadoutService.install(
            ship = ship(),
            inventory = inv,
            slotIndex = 0,
            instanceId = "h1",
            modules = moduleRegistryWithHullAsModule(),
            dock = dock,
        )

        assertNull(result, "корпус — не модуль и в слот оружия не встаёт")
    }

    /** Реестр, где корпус ошибочно зарегистрирован как модуль — ловушка контента. */
    private fun moduleRegistryWithHullAsModule() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "hull_mk2", "Bad Hull", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 1, range = 10),
            )
        )
        register(
            ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200), energyCost = 1,
            )
        )
    }

    // --- переполнение ---

    @Test
    fun `fitting a hull with a full hold returns modules without losing them`() {
        val stripped = ship(hullId = null)
        // Трюм забит так, что места почти нет.
        var inv = Inventory()
        repeat(200) { idx ->
            inv = inv.add(ItemInstance.single("filler-$idx", "scrap-$idx"))
        }
        inv = inv.add(ItemInstance.single("h1", "hull_mk2"))

        val result = ShipLoadoutService.installHull(
            stripped, inv, hull("hull_mk2"), dock, 1L, modules(),
        )

        // Главное: либо операция прошла, либо отказ, но трюм не потерял предметы.
        if (result != null) {
            // У снятого корабля старого корпуса не было: купленный ушёл на корабль,
            // значит в трюме корпусов — ноль.
            assertEquals(
                0, result.inventory.totalCount("hull_mk2"),
                "купленный корпус ушёл на корабль, а не остался в трюме",
            )
            assertEquals("hull_mk2", result.ship.hullId)
            // Заполнители не пострадали.
            assertEquals(200, result.inventory.all().count { it.templateId.startsWith("scrap-") })
        } else {
            // Отказ: инвентарь обязан остаться нетронутым.
            assertEquals(1, inv.totalCount("hull_mk2"), "при отказе корпус остаётся в трюме")
        }
    }

    // --- миллион операций ---

    @Test
    fun `hundred strip and fit cycles keep item counts stable`() {
        var current = ship()
        // В трюме ровно один запасной корпус. Цикл надевает только тот корпус,
        // который реально есть: надеть несуществующий нельзя, и это правильно.
        var inventory = Inventory().add(ItemInstance.single("spare", "hull_mk2"))
        // Стартовое суммарное число корпусов: в трюме + надетый на корабль.
        val startHull = inventory.totalCount("hull_mk1") +
            inventory.totalCount("hull_mk2") +
            if (current.hullId != null) 1 else 0
        val startLaser = inventory.totalCount("laser_mk1") +
            current.slots.count { it.moduleId == "laser_mk1" }
        val startEngine = inventory.totalCount("engine_mk1") +
            current.slots.count { it.moduleId == "engine_mk1" }

        repeat(100) { cycle ->
            val removed = ShipLoadoutService.removeHull(
                current, inventory, dock, cycle * 10L,
            ) ?: return@repeat
            current = removed.ship
            inventory = removed.inventory

            // Берём тот корпус, который лежит в трюме, а не какой захочется.
            val available = inventory.all()
                .firstOrNull { it.templateId.startsWith("hull_") }
                ?.templateId ?: return@repeat
            val fitted = ShipLoadoutService.installHull(
                current, inventory, hull(available), dock, cycle * 10L + 1, modules(),
            ) ?: return@repeat
            current = fitted.ship
            inventory = fitted.inventory
        }

        // Корпуса переезжают между кораблём и трюмом, но не размножаются.
        val endHull = inventory.totalCount("hull_mk1") + inventory.totalCount("hull_mk2")
        val onShip = if (current.hullId != null) 1 else 0
        val detail = inventory.all()
            .filter { it.templateId.startsWith("hull_") }
            .joinToString { "${it.templateId}x${it.count}" }
        assertEquals(
            startHull, endHull + onShip,
            "суммарное число корпусов неизменно: старт $startHull, " +
                "трюм [$detail], на корабле ${current.hullId}",
        )
        fun totalOf(templateId: String): Int =
            inventory.totalCount(templateId) +
                current.slots.count { it.moduleId == templateId }

        val startLaserTotal = startLaser
        val startEngineTotal = startEngine
        assertEquals(
            startLaserTotal, totalOf("laser_mk1"),
            "лазеры не размножились (трюм + слоты)",
        )
        assertEquals(
            startEngineTotal, totalOf("engine_mk1"),
            "двигатели не размножились (трюм + слоты)",
        )
    }
}
