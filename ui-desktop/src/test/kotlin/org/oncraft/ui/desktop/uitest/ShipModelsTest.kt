package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.theme.bomberModel
import org.oncraft.ui.desktop.theme.detailForIconSize
import org.oncraft.ui.desktop.theme.interceptorModel
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Корабли из примитивов `Wire3D` — истребитель и бомбардировщик.
 *
 * Проверяем не красоту, а **валидность геометрии**: битый индекс ребра
 * рисует линию в пустоту, и заметить это на 96dp невозможно —
 * модель просто выглядит «чуть неправильно».
 */
class ShipModelsTest {

    private val ships = listOf(
        "interceptor" to interceptorModel(),
        "bomber" to bomberModel(),
    )

    @Test
    fun `ship models are not empty`() {
        ships.forEach { (name, model) ->
            assertTrue(model.vertices.size > 40, "$name: слишком мало вершин (${model.vertices.size})")
            assertTrue(model.edges.size > 40, "$name: слишком мало рёбер (${model.edges.size})")
        }
    }

    @Test
    fun `all edge indexes are inside the model`() {
        ships.forEach { (name, model) ->
            model.edges.forEach { e ->
                assertTrue(
                    e.start in model.vertices.indices && e.end in model.vertices.indices,
                    "$name: ребро ${e.start}->${e.end} выходит за ${model.vertices.size} вершин",
                )
            }
        }
    }

    @Test
    fun `no edge points to itself`() {
        // Ребро с одинаковыми концами — нулевая линия: невидима, но занимает вызов.
        ships.forEach { (name, model) ->
            assertTrue(model.edges.none { it.start == it.end }, "$name: есть вырожденное ребро")
        }
    }

    @Test
    fun `ships are roughly symmetric in X`() {
        // Оба корабля должны быть симметричны: иначе силуэт читается как «кривой»,
        // а это самый заметный дефект на маленькой иконке.
        ships.forEach { (name, model) ->
            val maxX = model.vertices.maxOf { it.x }
            val minX = model.vertices.minOf { it.x }
            assertTrue(
                kotlin.math.abs(maxX + minX) < 0.35f,
                "$name: несимметричен по X (min=$minX, max=$maxX)",
            )
        }
    }

    @Test
    fun `detail changes vertex count`() {
        // Число сегментов должно реально влиять на геометрию.
        val coarse = interceptorModel(detail = 8)
        val fine = interceptorModel(detail = 14)
        assertTrue(fine.vertices.size > coarse.vertices.size, "detail не влияет на истребитель")

        val coarseBomber = bomberModel(detail = 8)
        val fineBomber = bomberModel(detail = 14)
        assertTrue(fineBomber.vertices.size > coarseBomber.vertices.size, "detail не влияет на бомбер")
    }

    @Test
    fun `detail for icon size is monotonic`() {
        assertTrue(detailForIconSize(40f) < detailForIconSize(70f))
        assertTrue(detailForIconSize(70f) < detailForIconSize(96f))
        assertEquals(14, detailForIconSize(96f))
    }

    @Test
    fun `both ships differ from each other`() {
        // Защита от копипасты: если модели случайно одинаковые, стенд
        // покажет один и тот же корабль под двумя кнопками.
        val a = interceptorModel()
        val b = bomberModel()
        assertTrue(a.vertices.size != b.vertices.size, "модели совпали по числу вершин")
    }
}
