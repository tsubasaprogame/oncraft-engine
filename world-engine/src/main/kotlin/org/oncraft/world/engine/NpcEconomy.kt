package org.oncraft.world.engine

import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.PersistentInstance

/**
 * TD-79b: заглушка экономики. Вызывается при стоянке NPC в ангаре.
 *
 * Пока НЕ делает ничего — только точка расширения.
 * TODO: TD-XX economy — торговля, ремонт, погрузка, цены, прибыль.
 */
object NpcEconomy {

    /**
     * Один шаг экономики NPC в ангаре.
     * Сейчас пустой — экономики нет.
     */
    fun tick(instance: PersistentInstance, hangar: HangarLocation, tick: Long) {
        // TODO: TD-XX economy — реализовать эффекты стоянки (ремонт, погрузка, сделки).
    }
}
