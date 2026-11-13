package org.oncraft.app.system

import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.entity.model.SlotType
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.ModulesWorn
import org.oncraft.system.state.SystemState

/**
 * Износ модулей от форсажа.
 *
 * ## Почему вынесено отдельно
 *
 * Износ — единственное место в сессии, где она **не владеет** тем, что
 * меняет: прочность живёт в `ItemInstance.durability` слоя игрока.
 * Сессия только считает перегруженные слоты и публикует событие. Держать
 * эту особенность среди боя и навигации значило бы прятать её.
 *
 * ## Что считается износом
 *
 * Слот перегружен (`isOverdriven`), не пуст и это не корпус. Корпус
 * исключён намеренно: он теряет прочность от урона, и второй источник
 * износа сделал бы его состояние нечитаемым для игрока.
 */
class ModuleWearService(
    private val eventBus: EventBus?,
) {

    /**
     * Опубликовать износ за текущий тик.
     *
     * @return число изношенных модулей; 0 — изнашивать нечего
     */
    fun apply(state: SystemState, playerShipId: String, systemId: String): Int {
        val player = state.findShip(playerShipId) ?: return 0
        val worn = player.ship.slots.filter { slot ->
            !slot.isEmpty && slot.isOverdriven && slot.type != SlotType.HULL
        }
        if (worn.isEmpty()) return 0

        eventBus?.publish(
            ModulesWorn(
                eventId = "wear-$systemId-${state.tick}",
                timestampMs = EventFactory.at(state.tick),
                shipId = playerShipId,
                systemId = systemId,
                slotIndexes = worn.map { it.index },
                wearPerModule = 1,
                tick = state.tick,
            ),
        )
        return worn.size
    }
}

/**
 * Навыки пилота по блюпринту, с кэшем.
 *
 * ## Зачем кэш
 *
 * Блюпринты перебираются линейно, а навыки спрашиваются на каждом тике
 * для каждого корабля с пилотом. Кэш живёт столько же, сколько сессия:
 * блюпринты в ней не меняются.
 *
 * Пустая мапа означает «пилота нет или блюпринт не найден» — тогда решения
 * ИИ работают без бонусов. Это нормальное состояние, а не ошибка.
 */
class PilotSkills(
    private val registry: BlueprintRegistry,
) {
    private val cache = mutableMapOf<String, Map<String, Int>>()

    fun forBlueprint(blueprintId: String): Map<String, Int> =
        cache.getOrPut(blueprintId) {
            registry.all()
                .firstOrNull { it.id == blueprintId }
                ?.pilot
                ?.skills
                ?: emptyMap()
        }
}
