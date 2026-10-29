package org.oncraft.ui.desktop.uitest

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.ui.desktop.theme.ShipModelBridge
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Мост `ShipInstance → MountedModule`.
 *
 * Проверяем именно **переход состояний**, а не геометрию: геометрия
 * уже покрыта `ShipLoadoutModelTest`. Здесь важно то, что домен
 * правильно сообщает «модуль оторван».
 *
 * Самая опасная ошибка — **показать оторванным целый модуль**:
 * игрок теряет единственный сигнал о том, что пора в док.
 */
class ShipModelBridgeTest {

    private fun ship(vararg slots: Slot): ShipInstance = ShipInstance(
        id = "ship-1",
        templateId = "scout",
        hullId = "hull_mk1",
    ).copy(slots = slots.toList())

    private fun slot(
        index: Int,
        type: SlotType = SlotType.WEAPON,
        instanceId: String? = "item-$index",
    ) = Slot(
        type = type,
        index = index,
        moduleId = if (instanceId == null) null else "laser_mk1",
        moduleInstanceId = instanceId,
    )

    @Test
    fun `empty slots produce no modules`() {
        val modules = ShipModelBridge.modulesOf(ship(emptySlot(0), emptySlot(1)))
        assertTrue(modules.isEmpty(), "пустые слоты не должны давать модулей: $modules")
    }

    @Test
    fun `filled slots become modules`() {
        val modules = ShipModelBridge.modulesOf(ship(slot(0), slot(1, SlotType.ENGINE)))
        assertEquals(2, modules.size)
        assertEquals(SlotType.WEAPON, modules[0].slotType)
        assertEquals(SlotType.ENGINE, modules[1].slotType)
    }

    @Test
    fun `slot type is taken from the slot itself`() {
        // Тип берём из слота, а не из blueprint: у слота он уже есть.
        val modules = ShipModelBridge.modulesOf(
            ship(slot(0, SlotType.REACTOR), slot(1, SlotType.SHIELD)),
        )
        assertEquals(listOf(SlotType.REACTOR, SlotType.SHIELD), modules.map { it.slotType })
    }

    @Test
    fun `zero durability tears the module off`() {
        val modules = ShipModelBridge.modulesOf(ship(slot(0))) { 0 }
        assertEquals(0f, modules.single().durabilityRatio, "прочность 0 должна давать отрыв")
    }

    @Test
    fun `positive durability keeps the module`() {
        val modules = ShipModelBridge.modulesOf(ship(slot(0))) { 42 }
        assertEquals(1f, modules.single().durabilityRatio)
    }

    @Test
    fun `no resolver means intact not broken`() {
        // Лучше не показать поломку, чем показать ложную —
        // та же политика, что у LoadoutRules.isSlotBroken.
        val modules = ShipModelBridge.modulesOf(ship(slot(0)), durabilityOf = null)
        assertEquals(1f, modules.single().durabilityRatio)
    }

    @Test
    fun `unknown instance id means intact`() {
        // Резолвер не знает этот инстанс — не повод объявлять отрыв.
        val modules = ShipModelBridge.modulesOf(ship(slot(0))) { null }
        assertEquals(1f, modules.single().durabilityRatio)
    }

    @Test
    fun `slot without instance id is intact`() {
        // Старые сейвы: только moduleId, без instanceId.
        // Считать такой модуль оторванным — потерять геометрию на ровном месте.
        val legacy = Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1")
        val modules = ShipModelBridge.modulesOf(ship(legacy)) { 0 }
        assertEquals(1f, modules.single().durabilityRatio, "legacy-слот не должен считаться оторванным")
    }

    @Test
    fun `mixed durability tears only the broken one`() {
        val s = ship(slot(0, instanceId = "a"), slot(1, instanceId = "b"))
        val modules = ShipModelBridge.modulesOf(s) { id -> if (id == "a") 0 else 50 }
        assertEquals(0f, modules[0].durabilityRatio)
        assertEquals(1f, modules[1].durabilityRatio)
    }

    @Test
    fun `empty and filled slots mix correctly`() {
        val s = ship(emptySlot(0), slot(1), emptySlot(2))
        assertEquals(1, ShipModelBridge.modulesOf(s).size)
    }

    private fun emptySlot(index: Int) = Slot(type = SlotType.WEAPON, index = index)
}
