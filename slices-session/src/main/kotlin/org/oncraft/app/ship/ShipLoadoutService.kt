package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate

/**
 * INVENTORY-ROADMAP шаг 2: доменные операции над слотами корабля.
 *
 * Раньше `install` / `uninstall` / `swap` / `move` / `unlock` жили в UI-callback'ах
 * `Main.kt` (четыре почти одинаковых блока по 40 строк). Логика дублировалась,
 * и любое изменение правила (например «модуль не влез при смене корпуса»)
 * требовало правки в четырёх местах UI.
 *
 * Здесь — те же операции, но чистыми функциями:
 *  - установка резервирует существующий `ItemInstance` и хранит обе ссылки в слоте;
 *  - снятие и swap освобождают старый instance; legacy-слоты по-прежнему создают предмет;
 *  - move переносит template и instance ссылки;
 *  - unlock снимает `locked` и обнуляет `unlockCost`.
 *
 * Каждая операция возвращает [ShipEditResult] с новой парой (ship, inventory)
 * либо `null`, если операция невалидна — UI в этом случае ничего не делает,
 * как и раньше.
 */
object ShipLoadoutService {

    /** Результат операции над лоадаутом. */
    data class ShipEditResult(
        val ship: ShipInstance,
        val inventory: Inventory,
    )

    /**
     * Поставить модуль из инвентаря в пустой слот.
     *
     * Правила (перенесены из UI без изменений):
     *  - слот должен существовать, быть разблокированным и пустым;
     *  - тип модуля должен совпадать с типом слота;
     *  - уменьшение стака должно реально уменьшить inventory (иначе — отказ).
     */
    fun install(
        ship: ShipInstance,
        inventory: Inventory,
        slotIndex: Int,
        instanceId: String,
        modules: ModuleRegistry,
        dock: DockingContext = DockingContext.InFlight,
        nowMs: Long = 0,
    ): ShipEditResult? {
        if (!LoadoutRules.canEditLoadout(dock, ship)) return null

        val targetSlot = ship.slots.firstOrNull { it.index == slotIndex } ?: return null
        if (targetSlot.locked || !targetSlot.isEmpty) return null

        val item = inventory.find(instanceId) ?: return null
        val moduleBp = modules.get(item.templateId) ?: return null
        if (moduleBp.type != targetSlot.type) return null

        val initialized = inventory.initializeDurability(instanceId, moduleBp.maxDurability)
        val (newInv, detached) = initialized.detachOne(
            instanceId,
            "inst-${item.templateId}-$nowMs",
        ) ?: return null

        val newSlots = ship.slots.map {
            if (it.index == slotIndex) it.withModuleInstance(detached.id, detached.templateId) else it
        }
        return ShipEditResult(ship.copy(slots = newSlots), newInv)
    }

    /**
     * Снять модуль из слота в инвентарь.
     *
     * Instance-backed модуль освобождается без изменения identity и прочности;
     * для legacy-слота создаётся предмет, как и раньше.
     */
    fun uninstall(
        ship: ShipInstance,
        inventory: Inventory,
        slotIndex: Int,
        nowMs: Long,
        dock: DockingContext = DockingContext.InFlight,
    ): ShipEditResult? {
        if (!LoadoutRules.canEditLoadout(dock, ship)) return null
        if (!LoadoutRules.hasRoomInShip(ship, inventory, 1)) return null

        val slot = ship.slots.firstOrNull { it.index == slotIndex } ?: return null
        // HULL-слот — это сам корпус, а не модуль. Снимать его через
        // `uninstall` нельзя: `ship.hullId` остался бы прежним, и корпус
        // оказался бы одновременно на корабле и в трюме (дубль из игры).
        // Для корпуса есть отдельный путь — `removeHull` с проверкой дока.
        if (slot.type == org.oncraft.entity.model.SlotType.HULL) return null
        val instanceId = slot.moduleInstanceId
        val templateId = slot.moduleId ?: instanceId?.let { inventory.find(it)?.templateId } ?: return null

        val newInv = if (instanceId != null) {
            inventory.release(instanceId)
        } else {
            inventory.add(ItemInstance.single("inst-$templateId-$nowMs", templateId))
        }
        val newSlots = ship.slots.map {
            if (it.index == slotIndex) it.cleared() else it
        }
        return ShipEditResult(ship.copy(slots = newSlots), newInv)
    }

    /**
     * Заменить модуль в занятом слоте на другой из инвентаря.
     *
     * Сначала резервируется новый instance, затем освобождается старый.
     * При неудаче резервирования операция отменяется целиком.
     */
    fun swap(
        ship: ShipInstance,
        inventory: Inventory,
        slotIndex: Int,
        newInstanceId: String,
        nowMs: Long,
        modules: ModuleRegistry,
        dock: DockingContext = DockingContext.InFlight,
    ): ShipEditResult? {
        if (!LoadoutRules.canEditLoadout(dock, ship)) return null

        val slot = ship.slots.firstOrNull { it.index == slotIndex } ?: return null
        val oldInstanceId = slot.moduleInstanceId
        val oldTemplateId = slot.moduleId
            ?: oldInstanceId?.let { inventory.find(it)?.templateId }
            ?: return null
        val newItem = inventory.find(newInstanceId) ?: return null

        val initialized = modules.get(newItem.templateId)?.let { blueprint ->
            inventory.initializeDurability(newInstanceId, blueprint.maxDurability)
        } ?: inventory
        val (detachedInv, detached) = initialized.detachOne(
            newInstanceId,
            "inst-${newItem.templateId}-$nowMs-swap",
        ) ?: return null
        val newInv = if (oldInstanceId != null) {
            detachedInv.release(oldInstanceId)
        } else {
            detachedInv.add(ItemInstance.single("inst-$oldTemplateId-$nowMs", oldTemplateId))
        }

        val newSlots = ship.slots.map {
            if (it.index == slotIndex) it.withModuleInstance(detached.id, detached.templateId) else it
        }
        return ShipEditResult(ship.copy(slots = newSlots), newInv)
    }

    /**
     * Переместить модуль между слотами внутри корабля.
     *
     * Если целевой слот пуст — перенос; если занят — обмен модулями.
     * Обе ссылки модуля переносятся вместе; инвентарь не меняется.
     */
    fun moveModule(
        ship: ShipInstance,
        fromIndex: Int,
        toIndex: Int,
        dock: DockingContext = DockingContext.InFlight,
    ): ShipInstance? {
        if (!LoadoutRules.canEditLoadout(dock, ship)) return null

        val fromSlot = ship.slots.firstOrNull { it.index == fromIndex } ?: return null
        val toSlot = ship.slots.firstOrNull { it.index == toIndex } ?: return null
        if (fromSlot.isEmpty) return null

        val newSlots = if (toSlot.isEmpty) {
            ship.slots.map {
                when (it.index) {
                    fromIndex -> it.cleared()
                    toIndex -> it.copy(
                        moduleId = fromSlot.moduleId,
                        moduleInstanceId = fromSlot.moduleInstanceId,
                    )
                    else -> it
                }
            }
        } else {
            ship.slots.map {
                when (it.index) {
                    fromIndex -> it.copy(
                        moduleId = toSlot.moduleId,
                        moduleInstanceId = toSlot.moduleInstanceId,
                    )
                    toIndex -> it.copy(
                        moduleId = fromSlot.moduleId,
                        moduleInstanceId = fromSlot.moduleInstanceId,
                    )
                    else -> it
                }
            }
        }
        return ship.copy(slots = newSlots)
    }

    /**
     * Разблокировать слот (трата кредитов — ответственность вызывающего).
     *
     * Здесь только изменение слота: `locked = false`, `unlockCost = null`.
     */
    fun unlockSlot(
        ship: ShipInstance,
        slotIndex: Int,
        dock: DockingContext = DockingContext.InFlight,
    ): ShipInstance? {
        if (!LoadoutRules.canEditLoadout(dock, ship)) return null

        val slot = ship.slots.firstOrNull { it.index == slotIndex } ?: return null
        // Слот уже открыт — операции нет.
        if (!slot.locked) return null

        val newSlots = ship.slots.map { s ->
            if (s.index == slotIndex) s.copy(locked = false, unlockCost = null) else s
        }
        return ship.copy(slots = newSlots)
    }

    /**
     * Снять корпус с корабля.
     *
     * Решение 2026-10-21: корпус можно менять **только** на станции/планете/луне
     * (`LoadoutRules.canChangeHull`) — он пересоздаёт сетку слотов.
     *
     * Снятие возвращает в инвентарь **все** модули из слотов: без корпуса слотов нет,
     * и держать модули негде. Сам корпус становится предметом в трюме.
     *
     * @return `null`, если снимать нельзя (полёт) или корпуса нет
     */
    fun removeHull(
        ship: ShipInstance,
        inventory: Inventory,
        dock: DockingContext,
        nowMs: Long,
    ): ShipEditResult? {
        if (!LoadoutRules.canChangeHull(dock)) return null
        val hullId = ship.hullId ?: return null

        // Все модули со слотов — в инвентарь. Иначе они исчезнут вместе с сеткой.
        var inv = inventory
        ship.slots.filter { it.type != org.oncraft.entity.model.SlotType.HULL }
            .forEachIndexed { idx, slot ->
                val instanceId = slot.moduleInstanceId
                val moduleId = slot.moduleId
                    ?: instanceId?.let { inv.find(it)?.templateId }
                    ?: return@forEachIndexed
                inv = if (instanceId != null) {
                    inv.release(instanceId)
                } else {
                    inv.add(ItemInstance.single("inst-$moduleId-$nowMs-$idx", moduleId))
                }
            }

        return ShipEditResult(
            ship = ship.copy(
                hullId = null,
                slots = emptyList(),
                maxHullHp = 0,
                maxShieldHp = 0,
                speed = 0,
                mass = 0,
                massFactor = 0f,
                cargoCapacity = 0,
            ),
            inventory = inv.add(ItemInstance.single("inst-$hullId-$nowMs", hullId)),
        )
    }

    /**
     * Поставить корпус на корабль. Только в доке.
     *
     * Заменяет текущий корпус (если он есть — уходит в инвентарь) и пересоздаёт
     * сетку слотов по новому корпусу. Модули, не влезшие в новую сетку,
     * возвращаются в инвентарь — не теряются.
     */
    fun installHull(
        ship: ShipInstance,
        inventory: Inventory,
        hull: HullBlueprint,
        dock: DockingContext,
        nowMs: Long,
        modules: ModuleRegistry,
    ): ShipEditResult? {
        if (!LoadoutRules.canChangeHull(dock)) return null

        // Новый корпус сначала ЗАБИРАЕМ из трюма, иначе он остаётся там
        // и на корабле одновременно — игрок видит дубль и может продать
        // корпус, который уже стоит (баг из игры).
        //
        // Ищем первый инстанс нужного шаблона: конкретный instanceId в сервис
        // не передаётся, потому что корпуса не стакаются (canStackWith это
        // гарантирует), и шаблон однозначен.
        val hullInstance = inventory.all().firstOrNull { it.templateId == hull.id }
            ?: return null
        var inv = inventory.reduceInstance(hullInstance.id, 1)

        // Старый корпус — обратно в трюм.
        ship.hullId?.let { old ->
            inv = inv.add(ItemInstance.single("inst-$old-$nowMs", old))
        }

        // TD-22 Ф3a: передаём СТАРЫЕ слоты как источник модулей —
        // жадное сопоставление по типу живёт в `generateSlotsFromHull`.
        // Раньше здесь создавались пустые слоты нового корпуса, и модули
        // терялись до того, как алгоритм успевал их перенести: игрок не мог
        // переодеться без ручной перестановки каждого модуля.
        val oldSlots = ship.slots

        // Если корпус снимали, слотов нет вовсе — recompute нечего переносить,
        // и он вернул бы в overflow всё, что уже лежит в трюме после removeHull.
        // Поэтому при пустой сетке строим её из нового корпуса заранее.
        val baseSlots = if (oldSlots.isEmpty()) {
            hull.providesSlots.map {
                org.oncraft.entity.model.Slot(
                    type = it.type,
                    index = it.index,
                    x = it.x,
                    y = it.y,
                )
            }
        } else {
            oldSlots
        }

        val (recomputed, overflow) = ShipStatsRecomputer.recomputeWithOverflow(
            ship = ship.copy(hullId = hull.id, slots = baseSlots),
            newSlots = baseSlots,
            modules = modules,
            baseTemplate = null,
            hull = hull,
            // TD-22 Ф3a: осознанная смена корпуса игроком — переносим модули
            // в свободные слоты того же типа, а не сваливаем всё в трюм.
            greedyRemap = true,
            instanceTemplateId = { instanceId -> inventory.find(instanceId)?.templateId },
        )
        overflow.forEachIndexed { idx, module ->
            inv = if (module.instanceId != null) {
                inv.release(module.instanceId)
            } else {
                inv.add(ItemInstance.single("inst-${module.templateId}-$nowMs-$idx", module.templateId))
            }
        }
        return ShipEditResult(recomputed, inv)
    }

    /**
     * Пересчитать статы корабля после изменения слотов.
     *
     * Единая точка: раньше каждый UI-callback вызывал `recompute` сам,
     * дублируя выбор `baseTemplate` и `hull`.
     */
    fun recomputeShip(
        ship: ShipInstance,
        slots: List<Slot>,
        modules: ModuleRegistry,
        hulls: HullRegistry?,
        templateId: String,
        templates: (String) -> Any?,
        overloadMode: String,
    ): ShipInstance = ShipStatsRecomputer.recompute(
        ship = ship,
        newSlots = slots,
        modules = modules,
        // TemplateRegistry отдаёт базовый Template; нужен именно ShipTemplate.
        baseTemplate = templates(templateId) as? ShipTemplate,
        // hullId может быть null (корабль без корпуса — маяк).
        hull = ship.hullId?.let { hulls?.get(it) },
        overloadMode = overloadMode,
    )

    /**
     * Синхронизировать слоты корабля с актуальной сеткой корпуса.
     *
     * Нужно при загрузке старых сейвов: контент корпуса мог поменяться
     * (например, hull_mk1 перешёл с 7 слотов на 10 с двумя двигателями).
     * Без этого сохранённый корабль живёт со старой сеткой, и модуль
     * нельзя поставить в слот, которого по новым правилам нет.
     *
     * Модули, которым не хватило места в новой сетке, возвращаются в инвентарь.
     */
    fun syncSlotsToHull(
        ship: ShipInstance,
        hull: HullBlueprint?,
        inventory: Inventory,
        nowMs: Long,
    ): Pair<ShipInstance, Inventory> {
        if (hull == null) return ship to inventory

        val (recomputed, overflow) = ShipStatsRecomputer.recomputeWithOverflow(
            ship = ship,
            newSlots = ship.slots,
            modules = ModuleRegistry(),
            baseTemplate = null,
            hull = hull,
            instanceTemplateId = { instanceId -> inventory.find(instanceId)?.templateId },
        )

        var inv = inventory
        overflow.forEachIndexed { idx, module ->
            inv = if (module.instanceId != null) {
                inv.release(module.instanceId)
            } else {
                inv.add(ItemInstance.single("inst-${module.templateId}-$nowMs-$idx", module.templateId))
            }
        }
        return recomputed to inv
    }

}
