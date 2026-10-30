package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Симметрия кораблей по оси X.
 *
 * ## Что чинилось
 *
 * `plate()` строит **асимметричный** срез: углы задвинуты только со стороны
 * `-x`, а `+x` остаётся острым. Когда обе плиты крыльев строились без
 * зеркалирования, они смотрели в одну сторону — корабль читался как
 * «два левых крыла» (замечание владельца).
 *
 * Теперь правая плита зеркалится через `mirrorX = true`.
 *
 * ## Что проверяется
 *
 * Не «координаты совпадают» (они и не должны), а **зеркальность формы**:
 * для каждой вершины левого крыла есть вершина справа с `x` равным `-x`.
 */
class ShipWingSymmetryTest {

    /** Все X-координаты вершин модели, отсортированные. */
    private fun xs(model: WireModel): List<Float> =
        model.vertices.map { it.x }.sorted()

    /**
     * Каждая вершина должна иметь зеркального двойника.
     *
     * Допуск нужен из-за float-арифметики: `0.34f + 0.17f` и
     * `0.34f - 0.17f` дают не идеальные значения.
     */
    private fun assertMirrored(model: WireModel, label: String) {
        val values = xs(model)
        val eps = 1e-3f
        val unmatched = values.filter { x ->
            values.none { it -> kotlin.math.abs(it + x) < eps }
        }
        assertTrue(
            unmatched.isEmpty(),
            "$label: вершины без зеркального двойника по X: $unmatched",
        )
    }

    @Test
    fun `interceptor is symmetric across X`() {
        assertMirrored(interceptorModel(detail = 12), "interceptor")
    }

    @Test
    fun `bomber is symmetric across X`() {
        assertMirrored(bomberModel(detail = 12), "bomber")
    }

    @Test
    fun `wings are wide enough to be visible from both sides`() {
        // Крыло не должно быть вырожденным: если бы правая плита
        // схлопнулась в точку, симметрия формально сохранилась бы.
        val model = interceptorModel(detail = 12)
        val leftWing = model.vertices.count { it.x < -0.15f }
        val rightWing = model.vertices.count { it.x > 0.15f }
        assertEquals(leftWing, rightWing, "число вершин слева и справа должно совпадать")
        assertTrue(leftWing > 10, "крылья должны содержать вершины: $leftWing")
    }
}
