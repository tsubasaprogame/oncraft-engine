package org.oncraft.ui.desktop.theme

import kotlin.math.abs
import kotlin.math.sin

/**
 * Деформация 3D-каркаса: волновое смещение вершин.
 *
 * ## Зачем отдельный файл
 *
 * Формула используется и в sandbox ([DeformationSandbox]), и потом — в
 * реальном рендере корабля. Пока это исследование: параметры подбираются
 * ползунками, поэтому математика должна быть **чистой функцией** без
 * Compose — иначе её нельзя проверить тестом и переиспользовать.
 *
 * ## Модель деформации
 *
 * Смещение по оси Y каждой вершины:
 * ```
 * offset = sin(time * frequency + x * phase) * amplitude * lever
 * ```
 *
 * Где `lever` — множитель от [pivot], который определяет, **где** каркас
 * гнётся сильнее:
 *
 * - [DeformPivot.ROOT] — гнётся весь, равномерно (флаг развевается);
 * - [DeformPivot.NOSE] — сильнее у носа, у кормы ноль (корабль «клюёт»);
 * - [DeformPivot.CENTER] — сильнее в середине, концы стабильны (изгиб бруса).
 *
 * Последний параметр — [phase] — определяет «частоту» волны вдоль корпуса:
 * при `phase = 0` все вершины качаются синхронно, при большом значении
 * по корпусу бежит волна.
 *
 * @param vertices исходный каркас в условных единицах модели
 * @param time текущее время в секундах (в игре — `tick / LOGIC_HZ`)
 * @param amplitude сила изгиба, в тех же единицах, что и `vertices`
 * @param frequency скорость колебания, рад/сек
 * @param phase множитель частоты вдоль оси X
 * @param pivot где каркас гнётся сильнее
 */
internal fun deform(
    vertices: List<Vertex3D>,
    time: Float,
    amplitude: Float,
    frequency: Float,
    phase: Float,
    pivot: DeformPivot = DeformPivot.ROOT,
): List<Vertex3D> {
    if (vertices.isEmpty() || amplitude == 0f) return vertices
    return vertices.map { v ->
        val lever = pivot.leverAt(v.x)
        val wave = sin(time * frequency + v.x * phase)
        v.copy(y = v.y + wave * amplitude * lever)
    }
}

/**
 * Где каркас гнётся сильнее.
 *
 * `leverAt` возвращает множитель 0..1 по координате X вершины. Модели в
 * `Wire3D` строятся в диапазоне примерно −0.5..0.5, нос — это `+x`
 * (пушки смотрят вперёд), корма — `−x`.
 */
internal enum class DeformPivot {
    /** Гнётся весь корпус равномерно: волна идёт от кормы к носу. */
    ROOT {
        override fun leverAt(x: Float): Float = 1f
    },

    /** Сильнее у носа (`+x`), у кормы почти ноль. */
    NOSE {
        override fun leverAt(x: Float): Float = ((x + 0.5f).coerceIn(0f, 1f))
    },

    /** Сильнее в середине, концы стабильны — изгиб как у балки. */
    CENTER {
        override fun leverAt(x: Float): Float {
            // 1 в центре, 0 на концах: 1 - |2x|
            val norm = (x * 2f).coerceIn(-1f, 1f)
            return 1f - abs(norm)
        }
    },

    /** Сильнее у кормы (`−x`), нос стабилен — «провисание» хвоста. */
    TAIL {
        override fun leverAt(x: Float): Float = ((0.5f - x).coerceIn(0f, 1f))
    },
    ;

    /** Множитель смещения для вершины с координатой [x]. */
    abstract fun leverAt(x: Float): Float
}
