package org.oncraft.space.model

import org.oncraft.entity.model.Coordinates
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Зоны гиперпрыжка на границе системы, направленные к целевой системе.
 *
 * ## Зачем
 *
 * Раньше координаты jump point были произвольными числами в JSON. Игрок
 * не понимал, почему «прыжок на Сириус» стоит слева, а Сириус на карте
 * галактики — справа внизу.
 *
 * Владелец: «смотреть, в какой стороне она находится на галактической карте,
 * и рисовать эту зону (дугу) на границе, после последней планеты».
 *
 * ## Модель
 *
 * Зона лежит на **границе карты системы** (радиус `min(width, height) / 2`
 * от центра), в направлении вектора «текущая система → целевая система»
 * по `galaxyCoordinates`. Ширина дуги — [ARC_HALF_WIDTH_DEGREES].
 *
 * ## Приоритет данных
 *
 * Если в JSON у jump point заданы координаты — они **не перетираются**:
 * контент может расставить зоны вручную (например, чтобы избежать наложения
 * на планету). Вычисление — фолбэк для авторов контента.
 */
object JumpZoneGeometry {

    /** Полуширина дуги зоны: ±30° — сектор шириной 60°. */
    const val ARC_HALF_WIDTH_DEGREES: Double = 30.0

    /**
     * Радиус, на котором живут зоны: **на границе карты**, а не в её середине.
     *
     * На единицу меньше половины стороны: центр зоны остаётся внутри карты,
     * и `contains()` для корабля у края не отсекает его.
     */
    fun borderRadius(system: StarSystem): Double =
        (minOf(system.width, system.height) / 2.0) - 1.0

    /** Центр карты — точка отсчёта для направлений. */
    fun center(system: StarSystem): Coordinates =
        Coordinates(system.width / 2, system.height / 2)

    /**
     * Угол направления на целевую систему в координатах карты, радианы.
     *
     * Ось Y инвертирована: `galaxyCoordinates` растёт вверх, а координаты
     * карты — вниз. Без инверсии «север» галактики оказался бы «югом» системы.
     */
    fun angleTowards(from: StarSystem, to: StarSystem): Double {
        val dx = to.galaxyCoordinates.x - from.galaxyCoordinates.x
        val dy = to.galaxyCoordinates.y - from.galaxyCoordinates.y
        return if (dx == 0.0 && dy == 0.0) {
            // Системы в одной точке карты — направление не определено.
            // Возвращаем 0 (восток): детерминированно, а не случайно.
            0.0
        } else {
            atan2(-dy, dx)
        }
    }

    /**
     * Координата центра зоны на границе карты в заданном направлении.
     *
     * @param angleRad угол в радианах, 0 — восток, растёт против часовой
     *   стрелки в экранных координатах (то есть вверх по Y)
     */
    fun pointOnBorder(system: StarSystem, angleRad: Double): Coordinates {
        val c = center(system)
        val r = borderRadius(system)
        return Coordinates(
            (c.x + cos(angleRad) * r).toInt(),
            (c.y + sin(angleRad) * r).toInt(),
        )
    }

    /**
     * Лежит ли точка внутри дуги зоны.
     *
     * Проверка нужна для UI (показывать ли «в зоне прыжка») и для будущей
     * отрисовки сектора. Сама логика прыжка по-прежнему смотрит на радиус
     * от центра зоны — менять её здесь нельзя, иначе разойдутся
     * `canJump` и картинка.
     */
    fun isInsideArc(system: StarSystem, angleRad: Double, point: Coordinates): Boolean {
        val c = center(system)
        val dx = point.x - c.x
        val dy = point.y - c.y
        if (dx == 0 && dy == 0) return false
        val pointAngle = atan2(dy.toDouble(), dx.toDouble())
        var delta = Math.toDegrees(pointAngle - angleRad)
        delta = ((delta % 360) + 540) % 360 - 180 // нормализация в −180..180
        return kotlin.math.abs(delta) <= ARC_HALF_WIDTH_DEGREES
    }

    /**
     * Эффективная координата зоны для jump point.
     *
     * @return координаты из JSON, если они заданы явно; иначе вычисленная
     *   точка на границе в направлении целевой системы
     */
    fun zoneCenter(system: StarSystem, point: JumpPoint, target: StarSystem?): Coordinates {
        if (point.coordinatesExplicit) return point.coordinates
        if (target == null) return point.coordinates
        return pointOnBorder(system, angleTowards(system, target))
    }

    /** Расстояние от корабля до центра зоны — общая метрика с `canJump`. */
    fun distanceToZone(system: StarSystem, point: JumpPoint, target: StarSystem?, ship: Coordinates): Double {
        val zone = zoneCenter(system, point, target)
        return hypot((ship.x - zone.x).toDouble(), (ship.y - zone.y).toDouble())
    }

    /**
     * Лежат ли все зоны в пределах карты.
     *
     * Диагностика для контента: зона, посчитанная по границе, всегда внутри,
     * а вот **ручные** координаты из JSON могут вылезти за край. Тест
     * прогоняет все шесть систем через эту проверку.
     */
    fun zonesWithinBounds(system: StarSystem, targets: Map<String, StarSystem>): Boolean {
        val c = center(system)
        val r = borderRadius(system)
        return system.jumpPoints.all { jp ->
            val zone = zoneCenter(system, jp, targets[jp.targetSystemId])
            val d = hypot((zone.x - c.x).toDouble(), (zone.y - c.y).toDouble())
            d <= r + jp.radius
        }
    }
}
