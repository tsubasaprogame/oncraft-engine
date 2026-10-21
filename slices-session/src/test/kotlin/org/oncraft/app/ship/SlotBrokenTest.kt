package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Определение сломанного модуля в слоте (решение 2026-10-21).
 *
 * Прочность живёт в `ItemInstance.durability`, слот хранит только ссылку
 * `moduleInstanceId`, поэтому нужен резолвер. Без него слот считается целым:
 * лучше не показать поломку, чем показать ложную красную обводку.
 */
class SlotBrokenTest {

    private fun slot(moduleId: String? = "laser_mk1", instanceId: String? = null) =
        Slot(type = SlotType.WEAPON, index = 0).let { base ->
            when {
                instanceId != null -> base.withModuleInstance(instanceId)
                moduleId != null -> base.withModule(moduleId)
                else -> base
            }
        }

    @Test
    fun `zero durability means broken`() {
        val resolver: (String) -> Int? = { 0 }
        assertTrue(LoadoutRules.isSlotBroken(slot(instanceId = "i1"), resolver))
    }

    @Test
    fun `positive durability is not broken`() {
        val resolver: (String) -> Int? = { 3 }
        assertFalse(LoadoutRules.isSlotBroken(slot(instanceId = "i1"), resolver))
    }

    @Test
    fun `empty slot is never broken`() {
        val empty = Slot(type = SlotType.WEAPON, index = 0)
        assertFalse(LoadoutRules.isSlotBroken(empty) { 0 })
    }

    @Test
    fun `legacy moduleId slot has no durability so it is not broken`() {
        // Старые сейвы хранят moduleId, а не ссылку на инстанс — прочности нет.
        assertFalse(LoadoutRules.isSlotBroken(slot(moduleId = "laser_mk1")) { 0 })
    }

    @Test
    fun `missing resolver treats slot as intact`() {
        assertFalse(
            LoadoutRules.isSlotBroken(slot(instanceId = "i1"), instanceDurability = null),
            "без данных о прочности не показываем ложную поломку",
        )
    }

    @Test
    fun `unknown instance is treated as intact`() {
        val resolver: (String) -> Int? = { null }
        assertFalse(LoadoutRules.isSlotBroken(slot(instanceId = "gone"), resolver))
    }

    @Test
    fun `resolver sees the instance id from the slot`() {
        var seen: String? = null
        LoadoutRules.isSlotBroken(slot(instanceId = "inst-42")) { id ->
            seen = id
            5
        }
        assertTrue(seen == "inst-42", "resolver must receive moduleInstanceId")
    }
}
