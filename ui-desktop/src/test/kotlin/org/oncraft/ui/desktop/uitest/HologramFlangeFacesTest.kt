package org.oncraft.ui.desktop.uitest

import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.buildFrame
import org.oncraft.ui.desktop.theme.wireModel
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Грани фланца — плоского кольца с толщиной.
 *
 * `flange` — единственный «плоский» примитив, у которого есть
 * `rInner..rOuter`. У `ring` одна окружность, заливать нечего,
 * поэтому щит и сканер остаются каркасом.
 *
 * Главный риск — **сдвиг индексов**: грань фланца должна лежать
 * внутри своей части, иначе заливка уедет по вершинам соседних деталей
 * и это будет невидимо на 96dp.
 */
class HologramFlangeFacesTest {

    private fun facesOf(type: SlotType, tier: Int = 1) = wireModel(type, tier = tier).faces

    @Test
    fun `engine flange is filled`() {
        // У двигателя фланец — вторая часть (индекс 1).
        assertTrue(facesOf(SlotType.ENGINE).isNotEmpty(), "у двигателя должны быть грани")
    }

    @Test
    fun `all engine face indexes stay inside the model`() {
        val model = wireModel(SlotType.ENGINE, tier = 1)
        model.faces.forEach { f ->
            f.vertices.forEach { v ->
                assertTrue(
                    v in model.vertices.indices,
                    "индекс грани $v вышел за ${model.vertices.size} вершин",
                )
            }
        }
    }

    @Test
    fun `shield stays unfilled`() {
        // У щита только кольца без толщины — граней нет by design.
        assertTrue(facesOf(SlotType.SHIELD).isEmpty(), "у щита нечего заливать")
    }

    @Test
    fun `flange faces are quads`() {
        // Кольцо-полоса — всегда четырёхугольники.
        //
        // Отбираем именно фланцевые: у граней цилиндра и конуса
        // нормаль радиальная (`z == 0`), у фланца — по Z. Торцы
        // тел вращения — многоугольники (12 вершин) с нормалью по Z,
        // поэтому фильтруем ещё и по числу вершин.
        val flange = facesOf(SlotType.ENGINE).filter {
            kotlin.math.abs(it.normal.z) > 0.9f && it.vertices.size != 12
        }
        assertTrue(flange.isNotEmpty(), "граней фланца не найдено")
        flange.forEach { f ->
            assertTrue(f.vertices.size == 4, "грань фланца не квад: ${f.vertices.size} вершин")
        }
    }

    @Test
    fun `flange culling keeps part of faces`() {
        // Страж от «все нормали смотрят от камеры»: тогда заливки не видно.
        val frame = buildFrame(
            model = wireModel(SlotType.ENGINE, tier = 1),
            size = 96f,
            inset = 0.08f,
            angleRad = 0.6f,
        )
        assertTrue(frame.faces.isNotEmpty(), "culling отсеял все грани — знак нормали перевёрнут")
        assertTrue(
            frame.faces.size <= 200,
            "грани не отсеиваются вовсе: ${frame.faces.size}",
        )
    }
}
