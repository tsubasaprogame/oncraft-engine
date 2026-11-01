package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * 3D-ROADMAP 2.4: обтекаемый силуэт корпуса.
 *
 * ## Зачем
 *
 * Корпус из двух параллелепипедов читался как два кирпича: у судна нет
 * ни сужения к носу, ни расширения к корме. Теперь нос — усечённый конус,
 * корма — плита со срезанными углами.
 *
 * ## Что фиксируется
 *
 * Не красота, а **согласованность**: нос-конус обязан отдавать грани по
 * своей части, а индексы граней — попадать в вершины. Ошибка здесь
 * невидима в коде: заливка просто ляжет мимо.
 */
class HologramHullTest {

    @Test
    fun `hull has faces`() {
        val model = wireModel(SlotType.HULL, tier = 1)

        assertTrue(model.faces.isNotEmpty(), "Корпус должен заливаться")
    }

    @Test
    fun `hull face indices stay inside the model`() {
        (1..3).forEach { tier ->
            val model = wireModel(SlotType.HULL, tier = tier)
            model.faces.forEach { face ->
                face.vertices.forEach { v ->
                    assertTrue(
                        v in model.vertices.indices,
                        "mk$tier: индекс $v вне модели (${model.vertices.size})",
                    )
                }
            }
        }
    }

    @Test
    fun `hull nose is not a box`() {
        // Конус даёт кольца по окружности, куб — восемь вершин.
        // Если нос снова станет кубом, число вершин резко упадёт.
        val model = wireModel(SlotType.HULL, tier = 1)

        assertTrue(
            model.vertices.size > 30,
            "Ожидался конус в носу, вершин всего ${model.vertices.size}",
        )
    }

    @Test
    fun `hull faces survive culling`() {
        val model = wireModel(SlotType.HULL, tier = 2)

        val frame = buildFrame(model, angleRad = 0.6f, size = 96f)

        assertTrue(frame.faces.isNotEmpty(), "Часть граней должна смотреть на камеру")
    }
}
