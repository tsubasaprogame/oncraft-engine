package org.oncraft.ui.desktop.theme

import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6: стоимость отрисовки голограммы в **вызовах**, а не в миллисекундах.
 *
 * ## Почему не время
 *
 * Ровно тот урок, что уже получен на LOD: `captureFrame()` включает
 * растеризацию Skia, и разница между 16 примитивами и одним в нём тонет.
 * Замер времени в CI говорит «насколько загружен агент», а не
 * «насколько дорог кадр».
 *
 * Считать надо **работу**: сколько вызовов `drawLine` и `drawPath`
 * сделает рендер. Это детерминировано и не флакует.
 *
 * ## Зачем это нужно
 *
 * Решение «включать ли заливку граней в сетке 24 слотов» зависит
 * от одной цифры. Пока её нет, включение — догадка.
 * См. `docs/3D-ROADMAP.md` §5.
 */
internal object HologramCost {

    /**
     * Сколько вызовов отрисовки стоит одна голограмма.
     *
     * @param type тип слота
     * @param tier тир 1..3
     * @param hovered включено ли свечение (два дополнительных прохода)
     * @param withFaces рисовать ли заливку граней
     */
    fun opsFor(type: SlotType, tier: Int, hovered: Boolean, withFaces: Boolean): Int {
        val model = wireModel(type, tier)

        // Рёбра: база — одно `drawLine` на ребро.
        var ops = model.edges.size

        // Ореол теперь всегда: без наведения — слабый, с ним — яркий.
        ops += model.edges.size

        // Средний слой — только при наведении.
        if (hovered) ops += model.edges.size

        // Узлы в вершинах — по одному `drawCircle`.
        ops += model.vertices.size

        // Заливка: одно `drawPath` на видимую грань.
        // После culling видна часть граней; число зависит от угла,
        // поэтому берётся значение при нулевом повороте.
        if (withFaces) {
            ops += buildFrame(model, angleRad = 0f, size = 96f).faces.size
        }

        return ops
    }

    /** Стоимость всей сетки слотов. */
    fun gridOps(
        slots: List<Pair<SlotType, Int>>,
        hoveredIndex: Int? = null,
        withFaces: Boolean = false,
    ): Int = slots.withIndex().sumOf { (index, slot) ->
        opsFor(
            type = slot.first,
            tier = slot.second,
            hovered = hoveredIndex == index,
            withFaces = withFaces,
        )
    }
}
