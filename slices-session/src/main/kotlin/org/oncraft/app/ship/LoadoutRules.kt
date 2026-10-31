package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance

/**
 * Где игрок физически находится и что ему там можно.
 *
 * Решение 2026-10-21 (уточнено): **модули можно менять где угодно**, в том числе
 * в открытом космосе. В полёте запрещена **только замена корпуса** — корпус
 * определяет сетку слотов, и перестановка на лету сломала бы сам корабль.
 */
sealed interface DockingContext {

    /** Стыковка/посадка на станцию или планету. */
    data class Docked(
        /** id станции/планеты/луны — ключ для локального инвентаря. */
        val locationId: String,
        val kind: DockingKind,
    ) : DockingContext

    /** В полёте: модули менять можно, корпус — нет. */
    data object InFlight : DockingContext

    val isDocked: Boolean get() = this is Docked
}

enum class DockingKind {
    STATION,
    PLANET,
    MOON,
}

/**
 * Правила лоадаута и инвентаря.
 *
 * Инвентарь на локации **бесконечный** — иначе при перекладывании модулей
 * можно потерять предметы. У каждой локации свой отдельный инвентарь,
 * чтобы не было конфликтов «кто владеет стаком».
 */
object LoadoutRules {

    /**
     * Можно ли менять **модули** в слотах.
     *
     * Решение 2026-10-21: место не важно — модули меняются и в космосе.
     * Ограничение одно: нужен корпус (без него нет слотов).
     * Скорость 0 больше не блокирует установку — наоборот, это повод поставить
     * двигатель и полететь.
     *
     * @return `null` — можно; иначе причина отказа.
     */
    fun editBlockReason(
        dock: DockingContext,
        ship: ShipInstance,
    ): String? = when {
        !ship.hasHull -> "ship has no hull"
        else -> null
    }

    fun canEditLoadout(dock: DockingContext, ship: ShipInstance): Boolean =
        editBlockReason(dock, ship) == null

    /**
     * Можно ли сменить корпус.
     *
     * Корпус — единственное, что завязано на место: смена пересоздаёт сетку слотов,
     * поэтому только на станции, планете или луне.
     */
    fun hullChangeBlockReason(dock: DockingContext): String? = when {
        !dock.isDocked -> "hull can be changed only at a station, planet or moon"
        else -> null
    }

    fun canChangeHull(dock: DockingContext): Boolean = hullChangeBlockReason(dock) == null

    /**
     * Можно ли взлететь/прыгнуть.
     *
     * Без корпуса — нельзя (это маяк). С нулевой скоростью — нельзя:
     * корабль не двигается без двигателя в ENGINE-слоте корпуса.
     */
    fun flightBlockReason(ship: ShipInstance): String? = when {
        !ship.hasHull -> "no hull: cannot fly"
        ship.speed <= 0 -> "speed is 0: install an engine"
        else -> null
    }

    fun canFly(ship: ShipInstance): Boolean = flightBlockReason(ship) == null

    /**
     * Хватает ли энергии реактора на установленные модули.
     *
     * Решение 2026-10-21: реактор — обычный съёмный модуль в REACTOR-слоте.
     * Он даёт `energyCapacity`, а каждый модуль требует `energyCost` за такт.
     * Без реактора энергия = 0, и оружие/щиты работать не могут.
     *
     * @return `null` — энергии хватает; иначе причина отказа
     */
    fun energyBlockReason(energyCapacity: Int, energyPerTurn: Int): String? = when {
        energyPerTurn <= 0 -> null
        energyCapacity <= 0 -> "no reactor: modules need energy to operate"
        energyPerTurn > energyCapacity ->
            "not enough energy: need $energyPerTurn, reactor gives $energyCapacity"
        else -> null
    }

    fun hasEnoughEnergy(energyCapacity: Int, energyPerTurn: Int): Boolean =
        energyBlockReason(energyCapacity, energyPerTurn) == null

    /**
     * Бюджет энергии: сколько процентов потребителей можно включить.
     *
     * Решение 2026-10-21: игрок распределяет энергию сам. Каждый включённый
     * модуль требует `energyCost * allocation / 100`. Сумма не может превысить
     * `energyCapacity` реактора — бюджет жёсткий, форсаж тоже из него.
     *
     * @param demand суммарный запрос по всем включённым модулям
     * @param capacity что даёт реактор
     * @return остаток бюджета (может быть отрицательным, если уже перегружен)
     */
    fun energyBudgetLeft(demand: Int, capacity: Int): Int = capacity - demand

    /**
     * Можно ли поднять энергию слота на [step] процентов.
     *
     * Учитывает полный бюджет корабля: если повышение выведет сумму за предел
     * реактора, операция запрещена.
     *
     * Считаем разницу двух полных `demandOf`, а не «прирост на шаг»:
     * при шаге 10% и стоимости 2 модуль с 100% даёт 2, а с 110% — тоже 2
     * (округление вниз), то есть шаг может не дать расхода. Сравнение
     * «до и после» ловит именно тот случай, когда бюджет реально растёт.
     *
     * @param slots все слоты корабля
     * @param capacity энергия реактора
     */
    fun canRaiseAllocation(
        slots: List<org.oncraft.entity.model.Slot>,
        slotIndex: Int,
        step: Int,
        energyCostOf: (String) -> Int,
        capacity: Int,
    ): Boolean {
        val target = slots.firstOrNull { it.index == slotIndex } ?: return false
        if (!target.enabled) return false
        val newAllocation = target.energyAllocation + step
        if (newAllocation > org.oncraft.entity.model.Slot.MAX_ALLOCATION) return false

        val before = demandOfTenths(slots, energyCostOf)
        val after = demandOfTenths(
            slots.map { if (it.index == slotIndex) it.withAllocation(newAllocation) else it },
            energyCostOf,
        )
        return after <= capacity * org.oncraft.entity.model.Slot.ENERGY_SCALE
    }

    /**
     * Суммарный запрос энергии по всем включённым модулям, **в десятых долях**.
     *
     * Целочисленное деление `cost * allocation / 100` теряло дробную часть:
     * модуль с cost 1 при 90% давал 0 (0.9 → 0), и бюджет не менялся вообще.
     * Поэтому считаем с масштабом [Slot.ENERGY_SCALE]: 9 → 9.0, 8.9 → 89.
     * В UI делить обратно.
     */
    fun demandOfTenths(
        slots: List<org.oncraft.entity.model.Slot>,
        energyCostOf: (String) -> Int,
    ): Int = slots
        .filter { it.isOperating }
        .sumOf { slot ->
            energyCost(slot, energyCostOf) * slot.energyAllocation * org.oncraft.entity.model.Slot.ENERGY_SCALE / 100
        }

    /** Суммарный запрос энергии в целых единицах (округление вниз). */
    fun demandOf(
        slots: List<org.oncraft.entity.model.Slot>,
        energyCostOf: (String) -> Int,
    ): Int = demandOfTenths(slots, energyCostOf) / org.oncraft.entity.model.Slot.ENERGY_SCALE

    /** Отформатировать бюджет в человекочитаемый вид: 9 — целое, 8.9 — с дробью. */
    fun formatEnergy(tenths: Int): String {
        val whole = tenths / org.oncraft.entity.model.Slot.ENERGY_SCALE
        val frac = tenths % org.oncraft.entity.model.Slot.ENERGY_SCALE
        return if (frac == 0) "$whole" else "$whole.$frac"
    }

    private fun energyCost(
        slot: org.oncraft.entity.model.Slot,
        energyCostOf: (String) -> Int,
    ): Int {
        val templateId = slot.moduleId ?: return 0
        return energyCostOf(templateId)
    }

    /**
     * Износ модуля за один такт.
     *
     * Решение 2026-10-21: износ идёт **только при форсаже** (`allocation > 100`).
     * При недокорме модуль работает слабее, но не изнашивается — это выбор игрока
     * сэкономить энергию, и наказывать его износом было бы странно.
     *
     * Сила износа пропорциональна перегрузу: при 150% — половина от `wearRate`,
     * при 200% — полный `wearRate`.
     *
     * @return сколько единиц прочности теряется за такт (0 — не изнашивается)
     */
    private const val WEAR_START = 100

    /**
     * Сломан ли модуль в слоте по прочности инстанса (0 — сломан).
     *
     * Прочность живёт в `ItemInstance.durability`, слот хранит только ссылку,
     * поэтому нужен резолвер `instanceId -> durability`. Без резолвера слот
     * считается целым: лучше не показать поломку, чем показать ложную.
     */
    fun isSlotBroken(
        slot: Slot,
        instanceDurability: ((String) -> Int?)? = null,
    ): Boolean {
        if (slot.isEmpty) return false
        val id = slot.moduleInstanceId ?: return false
        val durability = instanceDurability?.invoke(id) ?: return false
        return isBroken(durability)
    }

    /**
     * Износ модуля за такт при форсаже (решение 2026-10-21).
     *
     * Изнашивается только превышение 100%: недокорм — осознанная экономия,
     * наказывать её износом было бы ошибкой. 150% — половина `wearRate`,
     * 200% — полный.
     */
    fun wearPerTick(
        slot: org.oncraft.entity.model.Slot,
        wearRate: Int,
    ): Int {
        if (!slot.isOperating || !slot.isOverdriven) return 0
        if (wearRate <= 0) return 0
        val overdrive = slot.energyAllocation - org.oncraft.entity.model.Slot.DEFAULT_ALLOCATION
        // 100 — полный диапазон форсажа (100% -> 200%).
        return (wearRate * overdrive) / org.oncraft.entity.model.Slot.DEFAULT_ALLOCATION
    }

    /**
     * Сломан ли модуль: прочность на нуле.
     *
     * Сломанный модуль остаётся в слоте, но не работает и помечается красным
     * в интерфейсе (решение 2026-10-21).
     */
    fun isBroken(remainingDurability: Int?): Boolean =
        remainingDurability != null && remainingDurability <= 0

    /**
     * Вместимость инвентаря для корабля.
     *
     * Корпус определяет предел массы: без корпуса вместимость 0.
     * `null` = бесконечный инвентарь локации.
     */
    fun shipCapacity(ship: ShipInstance): Int = if (ship.hasHull) ship.cargoCapacity else 0

    /**
     * Хватит ли места в инвентаре корабля под [additional] единиц.
     *
     * Нужно при переносе модуля с локации на корабль: локации бесконечны,
     * корабль — нет.
     */
    fun hasRoomInShip(ship: ShipInstance, inventory: Inventory, additional: Int): Boolean {
        val capacity = shipCapacity(ship)
        if (capacity <= 0) return false
        val used = inventory.all().sumOf { it.count }
        return used + additional <= capacity
    }

    /**
     * Перенос предмета между инвентарями (корабль ↔ локация).
     *
     * Решение 2026-10-21: два инвентаря на локации — свой (корабля) и локации;
     * игрок перетаскивает в обе стороны. Источник и приёмник передаются явно,
     * чтобы не было двойного владения одним стаком.
     *
     * Правила:
     *  - на локации можно брать/класть только при стыковке;
     *  - в инвентарь корабля — только если есть место (предел массы корпуса);
     *  - инвентарь локации бесконечный.
     *
     * @return `null`, если операция невалидна — вызывающий ничего не применяет.
     */
    fun transferToShip(
        ship: ShipInstance,
        shipInventory: Inventory,
        locationInventory: Inventory,
        instanceId: String,
        count: Int = 1,
        nowMs: Long,
    ): Pair<Inventory, Inventory>? {
        if (count <= 0) return null
        val item = locationInventory.find(instanceId) ?: return null
        if (locationInventory.isInstalled(instanceId)) return null
        if (item.count < count) return null
        if (!hasRoomInShip(ship, shipInventory, count)) return null

        val reduced = locationInventory.reduceInstance(instanceId, count)
        if (!changed(locationInventory, reduced, instanceId)) return null

        val newShipInv = shipInventory.add(item.copy(id = newInstanceId(item, count, nowMs), count = count))
        return newShipInv to reduced
    }

    /**
     * Перенос предмета с корабля на локацию (инвентарь локации — бесконечный).
     *
     * @return `null`, если операция невалидна.
     */
    fun transferToLocation(
        shipInventory: Inventory,
        locationInventory: Inventory,
        instanceId: String,
        count: Int = 1,
        nowMs: Long,
    ): Pair<Inventory, Inventory>? {
        if (count <= 0) return null
        val item = shipInventory.find(instanceId) ?: return null
        if (shipInventory.isInstalled(instanceId)) return null
        if (item.count < count) return null

        val reduced = shipInventory.reduceInstance(instanceId, count)
        if (!changed(shipInventory, reduced, instanceId)) return null

        val newLocationInv = locationInventory.add(
            item.copy(id = newInstanceId(item, count, nowMs), count = count)
        )
        return reduced to newLocationInv
    }

    /** Уникальный id для вынимаемой части стака. */
    private fun newInstanceId(item: org.oncraft.item.model.ItemInstance, count: Int, nowMs: Long): String =
        if (item.count == count) item.id
        else "${item.id}-take-$nowMs"

    private fun changed(before: Inventory, after: Inventory, instanceId: String): Boolean =
        before.slots.size != after.slots.size ||
            before.slots[instanceId]?.count != after.slots[instanceId]?.count
}
