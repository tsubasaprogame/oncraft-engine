package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.wireModel
import kotlin.test.assertTrue

/**
 * Тир меняет геометрию голограммы, а не только цвет.
 *
 * Игрок должен видеть силу модуля прямо в сетке: у Mk2 два ствола,
 * у Mk3 — три. Иначе LAS1 и LAS3 выглядят одинаково, и единственный
 * способ отличить их — открыть тултип.
 */
class WireTierTest {

    @Test
    fun `weapon gains a barrel per tier`() {
        val t1 = wireModel(SlotType.WEAPON, 1)
        val t2 = wireModel(SlotType.WEAPON, 2)
        val t3 = wireModel(SlotType.WEAPON, 3)

        assertTrue(t2.edges.size > t1.edges.size, "Mk2 должен быть сложнее Mk1")
        assertTrue(t3.edges.size > t2.edges.size, "Mk3 должен быть сложнее Mk2")
    }

    @Test
    fun `engine gains a nozzle then force rings`() {
        val t1 = wireModel(SlotType.ENGINE, 1)
        val t2 = wireModel(SlotType.ENGINE, 2)
        val t3 = wireModel(SlotType.ENGINE, 3)

        assertTrue(t2.edges.size > t1.edges.size, "Mk2: два сопла против одного")
        assertTrue(t3.edges.size > t2.edges.size, "Mk3: кольца форсажа")
    }

    @Test
    fun `shield gains rings per tier`() {
        val counts = (1..3).map { wireModel(SlotType.SHIELD, it).edges.size }
        assertTrue(counts[0] < counts[1], "Mk2: третье кольцо")
        assertTrue(counts[1] < counts[2], "Mk3: сферическая сетка")
    }

    @Test
    fun `hull gains armour plates then a turret`() {
        val t1 = wireModel(SlotType.HULL, 1)
        val t2 = wireModel(SlotType.HULL, 2)
        val t3 = wireModel(SlotType.HULL, 3)

        assertTrue(t2.edges.size > t1.edges.size, "Mk2: бронеплиты")
        assertTrue(t3.edges.size > t2.edges.size, "Mk3: башня")
    }

    @Test
    fun `tier out of range is clamped, not crashed`() {
        // Мусор в контенте не должен ронять отрисовку.
        val low = wireModel(SlotType.WEAPON, 0)
        val high = wireModel(SlotType.WEAPON, 99)
        assertTrue(low.edges.isNotEmpty())
        assertTrue(high.edges.isNotEmpty())
        // 99 зажимается до 3 — как и явная тройка.
        assertTrue(high.edges.size == wireModel(SlotType.WEAPON, 3).edges.size)
    }

    @Test
    fun `every type has geometry at every tier`() {
        SlotType.entries.forEach { type ->
            (1..3).forEach { tier ->
                val m = wireModel(type, tier)
                assertTrue(m.vertices.isNotEmpty(), "$type mk$tier: нет вершин")
                assertTrue(m.edges.isNotEmpty(), "$type mk$tier: нет рёбер")
                m.edges.forEach { e ->
                    assertTrue(
                        e.start < m.vertices.size && e.end < m.vertices.size,
                        "$type mk$tier: битое ребро",
                    )
                }
            }
        }
    }
}
