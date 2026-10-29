package org.oncraft.ui.desktop.uitest

import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.MountedModule
import org.oncraft.ui.desktop.theme.anchorForSlot
import org.oncraft.ui.desktop.theme.shipWithModules
import org.oncraft.ui.desktop.theme.wireModel
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Корабль из слотов и отрыв модулей.
 *
 * Главное утверждение: **оторванный модуль убирает геометрию**, а не
 * добавляет эффект. Значит с отрывом кадр легче — регресса нет.
 *
 * Проверяем по индексам, а не «на глаз»: битое ребро рисует линию
 * в пустоту, и на 96dp это невидимо.
 */
class ShipLoadoutModelTest {

    private fun hull() = wireModel(SlotType.HULL, tier = 1)

    private fun modules(intact: Int, total: Int = 4) = (0 until total).map { i ->
        MountedModule(
            slotType = if (i % 2 == 0) SlotType.WEAPON else SlotType.ENGINE,
            durabilityRatio = if (i < intact) 1f else 0f,
        )
    }

    @Test
    fun `hull alone is the base model`() {
        val empty = shipWithModules(hull(), emptyList())
        assertEquals(hull().vertices.size, empty.vertices.size, "без модулей геометрия должна совпасть с корпусом")
    }

    @Test
    fun `mounted modules add geometry`() {
        val withModules = shipWithModules(hull(), modules(intact = 4))
        assertTrue(
            withModules.vertices.size > hull().vertices.size,
            "надетые модули не добавили вершин: ${withModules.vertices.size}",
        )
        assertTrue(withModules.edges.size > hull().edges.size, "надетые модули не добавили рёбер")
    }

    @Test
    fun `torn module removes geometry`() {
        // Ключевое свойство: отрыв — это минус, а не плюс.
        val all = shipWithModules(hull(), modules(intact = 4))
        val someTorn = shipWithModules(hull(), modules(intact = 2))
        val allTorn = shipWithModules(hull(), modules(intact = 0))

        assertTrue(someTorn.vertices.size < all.vertices.size, "оторванный модуль не убрал вершины")
        assertTrue(allTorn.vertices.size < someTorn.vertices.size, "полный отрыв не лёгче частичного")
        assertEquals(
            hull().vertices.size,
            allTorn.vertices.size,
            "при полном отрыве должна остаться только геометрия корпуса",
        )
    }

    @Test
    fun `torn ship has fewer draw calls`() {
        // Прямая проверка обещания «отрыв делает кадр легче».
        val all = shipWithModules(hull(), modules(intact = 4))
        val allTorn = shipWithModules(hull(), modules(intact = 0))
        assertTrue(
            allTorn.vertices.size + allTorn.edges.size < all.vertices.size + all.edges.size,
            "отрыв не уменьшил суммарную работу",
        )
    }

    @Test
    fun `all edge indexes stay inside the model`() {
        listOf(0, 2, 4).forEach { intact ->
            val model = shipWithModules(hull(), modules(intact = intact))
            model.edges.forEach { e ->
                assertTrue(
                    e.start in model.vertices.indices && e.end in model.vertices.indices,
                    "intact=$intact: ребро ${e.start}->${e.end} вне модели (${model.vertices.size})",
                )
            }
        }
    }

    @Test
    fun `anchor spreads slots along the hull`() {
        // Колонки должны идти от носа к корме, а не в одну точку.
        val first = anchorForSlot(row = 0, col = 0, cols = 5)
        val last = anchorForSlot(row = 0, col = 4, cols = 5)
        assertTrue(first.z > last.z, "колонки не разнесены по Z: ${first.z} / ${last.z}")
        assertTrue(kotlin.math.abs(first.z - last.z) > 0.5f, "колонки слишком близко")
    }

    @Test
    fun `anchor mirrors rows in X`() {
        val left = anchorForSlot(row = -1, col = 0, cols = 3)
        val right = anchorForSlot(row = 1, col = 0, cols = 3)
        assertTrue(left.x < 0f && right.x > 0f, "ряды не разнесены по бокам")
        assertTrue(kotlin.math.abs(left.x + right.x) < 1e-4f, "ряды несимметричны")
    }
}
