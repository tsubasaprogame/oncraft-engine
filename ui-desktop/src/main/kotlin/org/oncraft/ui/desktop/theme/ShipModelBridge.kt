package org.oncraft.ui.desktop.theme

import org.oncraft.entity.model.Slot
import org.oncraft.ship.model.ShipInstance

/**
 * Мост из игрового состояния в 3D-модель корабля.
 *
 * ## Зачем отдельный слой
 *
 * `Wire3D` ничего не знает про `ShipInstance`, `Slot` и `ItemInstance` —
 * там чистая геометрия, и это позволяет тестировать её без домена.
 * Здесь — ровно обратное: домен без геометрии. Смешивать не нужно.
 *
 * ## Где живёт прочность
 *
 * Слот хранит только ссылку (`moduleInstanceId`), а `durability` живёт
 * в `ItemInstance`. Поэтому резолвер передаётся снаружи — та же схема,
 * что у [LoadoutRules.isSlotBroken]. Без резолвера модуль считается
 * **целым**: лучше не показать поломку, чем показать ложную.
 */
internal object ShipModelBridge {

    /**
     * Переводит слоты корабля в список надетых модулей для [shipWithModules].
     *
     * Пустые слоты пропускаются — они и не должны давать геометрии.
     * Тип берётся из самого слота: `SlotType` слота и `ModuleBlueprint.type`
     * совпадают по контракту контента.
     *
     * @param durabilityOf резолвер `instanceId -> прочность`; `null` —
     *   все модули считаются целыми
     */
    fun modulesOf(
        ship: ShipInstance,
        durabilityOf: ((String) -> Int?)? = null,
    ): List<MountedModule> = ship.slots
        .asSequence()
        .filterNot { it.isEmpty }
        .mapNotNull { slot -> slot.toMounted(durabilityOf) }
        .toList()

    /** Один слот → модуль; `null`, если слот пуст. */
    private fun Slot.toMounted(durabilityOf: ((String) -> Int?)?): MountedModule? {
        if (isEmpty) return null
        val ratio = durabilityRatio(durabilityOf)
        return MountedModule(slotType = type, durabilityRatio = ratio)
    }

    /**
     * Доля прочности `0..1`.
     *
     * `durability` в модели — абсолютное число без максимума, поэтому
     * «сломан» определяется по нулю, а не по отношению. Для отрисовки
     * этого достаточно: важно лишь отличить «работает» от «оторвало».
     */
    private fun Slot.durabilityRatio(durabilityOf: ((String) -> Int?)?): Float {
        val id = moduleInstanceId ?: return 1f
        val durability = durabilityOf?.invoke(id) ?: return 1f
        return if (durability <= 0) 0f else 1f
    }
}
