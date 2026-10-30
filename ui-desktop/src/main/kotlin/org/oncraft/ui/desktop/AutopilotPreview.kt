package org.oncraft.ui.desktop

import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace

/**
 * Путь автопилота для превью линии на карте системы.
 *
 * ## Зачем вынесено из `Canvas`
 *
 * Раньше цикл симуляции выполнялся **в теле `Canvas`**, то есть на каждом
 * кадре отрисовки. При включённом автопилоте это до **1200 шагов физики**
 * за кадр: каждый шаг создаёт новый `ShipInSpace` через `copy`, плюс
 * `Coordinates`, `Velocity` и `Pair<Float, Float>`.
 *
 * При 60 FPS — порядка 300 000 объектов в секунду только на превью линии.
 *
 * ## Почему кэш корректен
 *
 * Путь зависит только от `(стартовая позиция, цель, карта, текущий курс)`.
 * Пока корабль летит к той же цели и не сдвинулся существенно, путь
 * **не меняется** — его достаточно посчитать один раз.
 *
 * ## Ограничение
 *
 * Считается по целочисленной сетке (`Coordinates`), поэтому микродвижение
 * внутри клетки путь не меняет. Это осознанно: линия рисуется толщиной
 * 1.5px, и дрожание на доли клетки игрок не увидит.
 */
object AutopilotPreview {

    /** Потолок симуляции: 1200 тиков = 40 боевых ходов. */
    const val MAX_STEPS = 1200

    /**
     * Ключ кэша: меняется только когда путь действительно другой.
     *
     * `courseDeg` округлён до градуса — это убирает пересчёт от
     * дробного дрожания курса, не влияя на видимую линию.
     */
    fun cacheKey(
        start: Coordinates,
        target: Coordinates,
        courseDeg: Float,
        mapId: String,
    ): String = "${mapId}|${start.x},${start.y}|${target.x},${target.y}|${courseDeg.toInt()}"

    /**
     * Симулировать путь автопилота.
     *
     * @return точки пути в мировых float-координатах; первая — позиция корабля
     */
    fun simulate(
        ship: ShipInSpace,
        target: Coordinates,
        map: StarSystem,
        flightEngine: FlightEngine = FlightEngine(),
    ): List<Pair<Float, Float>> {
        var simShip = ship.copy(
            targetCoordinates = target,
            targetFloatX = target.x.toFloat(),
            targetFloatY = target.y.toFloat(),
        )
        val points = ArrayList<Pair<Float, Float>>(64)
        points += simShip.positionFloat
        for (step in 0 until MAX_STEPS) {
            simShip = flightEngine.autopilotTick(simShip, map)
            simShip = simShip.copy(
                coordinates = Coordinates(
                    simShip.coordinates.x + simShip.velocity.vx.toInt(),
                    simShip.coordinates.y + simShip.velocity.vy.toInt(),
                ),
                fractionalAccum = org.oncraft.system.state.Velocity(
                    simShip.fractionalAccum.vx + (simShip.velocity.vx - simShip.velocity.vx.toInt()),
                    simShip.fractionalAccum.vy + (simShip.velocity.vy - simShip.velocity.vy.toInt()),
                ),
            )
            points += simShip.positionFloat
            if (simShip.targetCoordinates == null) break
        }
        return points
    }
}
