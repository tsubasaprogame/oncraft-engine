package org.oncraft.ui.desktop.render

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession

/**
 * Централизованное состояние рендера: интерполяция между тиками.
 *
 * Заменяет 5 разрозненных Compose state (tickCounter, renderAlpha, prevShips,
 * prevCelestial, lastTickTimeNanos) на один объект.
 *
 * Жизненный цикл:
 * 1. capturePrev(session) — ДО session.tick(1)
 * 2. session.tick(1)
 * 3. markTick() — сброс alpha=0, tickCounter++
 * 4. onFrame(nanos) — из withFrameNanos, alpha растёт 0..1
 *
 * Рендер читает через interpolateXxx(...) — плавные координаты.
 */
class RenderState {

    companion object {
        const val LOOK_AHEAD_TICKS: Long = 5L

        /**
         * Float-позиция корабля на текущий момент.
         */
        fun shipFloatPosition(ship: org.oncraft.system.state.ShipInSpace): Pair<Float, Float> =
            Pair(
                (ship.coordinates.x + ship.fractionalAccum.vx).toFloat(),
                (ship.coordinates.y + ship.fractionalAccum.vy).toFloat()
            )
    }

    var tickCounter: Int by mutableStateOf(0)
        private set

    // prev-координаты меняются редко — но если их читает рендер, тоже должны быть State
    var prevShips: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())
        private set
    var prevCelestial: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())
        private set
    private var lastTickNanos: Long = 0L  // используется для currentAlpha()

    /**
     * alpha в момент вызова. Не хранится — считается от текущего времени.
     * Вызывается из рендера (60 FPS) — свежее значение каждый кадр.
     */
    fun currentAlpha(): Float {
        if (lastTickNanos == 0L) return 0f
        val dt = System.nanoTime() - lastTickNanos
        val maxDt = org.oncraft.tick.model.TickConfig.LOGIC_INTERVAL_NANOS
        return (dt.toFloat() / maxDt.toFloat()).coerceIn(0f, 1f)
    }


    fun capturePrev(session: FlightSession) {
        prevShips = session.state.ships.mapValues { (_, s) ->
            Pair(
                (s.coordinates.x + s.fractionalAccum.vx).toFloat(),
                (s.coordinates.y + s.fractionalAccum.vy).toFloat()
            )
        }
        val tick = session.state.tick
        val celestial = mutableMapOf<String, Pair<Float, Float>>()
        session.map.planets.forEach { p ->
            celestial[p.id] = p.positionAtFloat(tick)
            p.moons.forEach { m ->
                celestial["moon:${m.id}"] = p.positionOfMoonFloat(m, tick)
            }
        }
        session.map.stations.forEach { st ->
            celestial["st:${st.stationId}"] = st.positionAtFloat(tick)
        }
        prevCelestial = celestial
    }

    fun markTick(nowNanos: Long) {
        tickCounter++
        lastTickNanos = nowNanos
    }

    /**
     * Интерполирует позицию корабля. currentFloat — точная Float-позиция корабля
     * на текущий момент: coordinates + fractionalAccum.
     */
    fun interpolateShip(shipId: String, currentFloat: Pair<Float, Float>): Pair<Float, Float> {
        val prev = prevShips[shipId] ?: return currentFloat
        return Pair(
            lerp(prev.first, currentFloat.first, currentAlpha()),
            lerp(prev.second, currentFloat.second, currentAlpha())
        )
    }

    /**
     * Интерполяция позиции корабля между prev (до tick) и cur (после tick).
     * Аналогично interpolateCelestial — плавно на границе тиков.
     */
    fun interpolateShipFloat(
        shipId: String,
        currentPos: Pair<Float, Float>
    ): Pair<Float, Float> {
        val prev = prevShips[shipId] ?: return currentPos
        val ageMs = (System.nanoTime() - lastTickNanos) / 1_000_000L
        val maxAgeMs = (org.oncraft.tick.model.TickConfig.LOGIC_INTERVAL_MS * 2L)
        if (lastTickNanos == 0L || ageMs > maxAgeMs) return currentPos
        return Pair(
            lerp(prev.first, currentPos.first, currentAlpha()),
            lerp(prev.second, currentPos.second, currentAlpha())
        )
    }

    fun interpolateCelestial(id: String, currentFloat: Pair<Float, Float>): Pair<Float, Float> {
        val prev = prevCelestial[id] ?: return currentFloat
        // c.2.8 fix: если тик был давно (>2 * LOGIC_INTERVAL_MS) — пауза,
        // не интерполировать. Иначе клик в паузе перерисовывает планету
        // между prev и cur → визуальный сдвиг.
        val ageMs = (System.nanoTime() - lastTickNanos) / 1_000_000L
        val maxAgeMs = (org.oncraft.tick.model.TickConfig.LOGIC_INTERVAL_MS * 2L)
        if (lastTickNanos == 0L || ageMs > maxAgeMs) return currentFloat
        return Pair(
            lerp(prev.first, currentFloat.first, currentAlpha()),
            lerp(prev.second, currentFloat.second, currentAlpha())
        )
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = (a + (b - a) * t).toInt()

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private val lastHeadingByShip = mutableMapOf<String, Float>()

    /** Курс на предыдущем кадре — база для крена (`bankDegrees`). */
    private val prevHeadingByShip = mutableMapOf<String, Float>()

    /** Сглаженный крен: без него спрайт трясётся на каждом кадре. */
    private val smoothedBank = mutableMapOf<String, Float>()

    /**
     * Угол спрайта в градусах.
     *
     * Берётся из [heading] корабля — это его настоящий курс. Раньше угол считался
     * по вектору скорости, и при боковом сносе или торможении спрайт смотрел не туда,
     * куда летит корабль (визуальный баг «корабли не поворачиваются»).
     *
     * @param heading радианы, 0 = вправо (ось +X). Спрайт нарисован «носом вверх»,
     *   поэтому к углу добавляется 90°.
     */
    fun headingDegreesFor(shipId: String, heading: Double): Float {
        val deg = Math.toDegrees(heading).toFloat() + 90f
        lastHeadingByShip[shipId] = deg
        return deg
    }

    /**
     * Крен корпуса при повороте — псевдо-3D «закладывает вираж».
     *
     * ## Почему по разнице курса, а не по кнопке
     *
     * Игрок может поворачивать автопилотом, мышью или рулём — единого
     * источника «сейчас поворачиваю» нет. Но разница курса между
     * кадрами есть всегда, и она же — скорость поворота.
     *
     * ## Сглаживание обязательно
     *
     * `delta` — разница за **один кадр**, и она дрожит: отрисовка идёт
     * 60 раз в секунду, курс округляется до градусов, часть кадров без
     * изменений. Без сглаживания крен прыгает между кадрами — на экране
     * это выглядит как тряска, а не вираж. Поэтому идём к целевым
     * 12% за кадр (примерно 5 кадров до полного крена).
     *
     * ## Нормализация угла
     *
     * Курс — в градусах и накапливается без ограничений
     * (`720°`, `-900°`). Прямая разница дала бы скачок крена при
     * пересечении круга, поэтому нормализуем в `-180..180`.
     *
     * @return крен в градусах, `±[maxBank]` максимум
     */
    fun bankDegrees(shipId: String, headingDegrees: Float, maxBank: Float = 10f): Float {
        val prev = prevHeadingByShip.put(shipId, headingDegrees)
        if (prev == null) return 0f

        var delta = headingDegrees - prev
        while (delta > 180f) delta -= 360f
        while (delta < -180f) delta += 360f

        // Два порога, а не один:
        //  - вход: 2° за кадр — это уже осмысленный поворот, а не округление;
        //  - выход: 0.5° — гистерезис, иначе на границе крен дребезжит
        //    между «поворачиваю» и «стою».
        val absDelta = kotlin.math.abs(delta)
        val current = smoothedBank[shipId] ?: 0f
        val isTurning = if (absDelta > 2f) true else absDelta > 0.5f && kotlin.math.abs(current) > 0.01f

        val target = if (!isTurning) {
            0f
        } else {
            // Деление на 12, а не на 6: при штатном повороте (~4°/кадр)
            // выходим лишь на треть максимального крена. Полный крен —
            // только на резком манёвре.
            (delta / 12f * maxBank).coerceIn(-maxBank, maxBank)
        }

        // Сглаживание вверх медленнее, чем вниз: наклон должен набираться
        // плавно (~7 с), а возврат в ровно — быстрее, чтобы корабль
        // не ехал «на боку» после окончания виража.
        //
        // 0.009 вместо 0.045 — владелец попросил замедлить крен в пять раз:
        // при 0.045 наклон успевал набраться за 1.5 с и читался как рывок.
        val speed = if (kotlin.math.abs(target) > kotlin.math.abs(current)) 0.009f else 0.09f
        val next = current + (target - current) * speed
        smoothedBank[shipId] = next
        return next
    }

    /** Сглаженный тангаж — отдельно от крена, чтобы не дёргался вместе с ним. */
    private val smoothedPitch = mutableMapOf<String, Float>()

    /**
     * Курс на предыдущем кадре — **свой** снимок для тангажа.
     *
     * Отдельный от [prevHeadingByShip] намеренно: `bankDegrees` **перезаписывает**
     * тот снимок (`put`), и если читать его после крена — дельта всегда 0.
     * Тангаж тогда не включался бы никогда, молча.
     */
    private val prevHeadingForPitch = mutableMapOf<String, Float>()

    /**
     * «Заваливание» носа при резком развороте — псевдо-3D тангаж.
     *
     * ## Зачем отдельно от крена
     *
     * Крен показывает, что корабль **ложится на крыло**. Тангаж показывает,
     * что он **клюёт носом** — это другой манёвр (резкий поворот на месте),
     * и он должен быть заметно реже. Поэтому порочи входа здесь выше:
     * штатные 4°/кадр дают ноль, тангаж появляется только на резких манёврах.
     *
     * ## Почему знак берётся от направления разворота
     *
     * Разворот влево и вправо должны заваливать нос в противоположные
     * стороны, иначе модель «клеит» один и тот же вид на оба манёвра.
     *
     * @return тангаж в градусах, `±[maxPitch]` максимум; `0` — ровно
     */
    fun pitchDegrees(shipId: String, headingDegrees: Float, maxPitch: Float = 5f): Float {
        val prev = prevHeadingForPitch.put(shipId, headingDegrees) ?: return 0f

        var delta = headingDegrees - prev
        while (delta > 180f) delta -= 360f
        while (delta < -180f) delta += 360f

        // Порог выше, чем у крена: тангаж — только на резком манёвре.
        // При штатном повороте (~4°/кадр) дельта/10 = 0.4·maxPitch и плавно
        // угасает, но входной порог 8° оставляет тангаж нулевым.
        val absDelta = kotlin.math.abs(delta)
        val current = smoothedPitch[shipId] ?: 0f
        val target = if (absDelta <= 8f) {
            0f
        } else {
            (delta / 10f * maxPitch).coerceIn(-maxPitch, maxPitch)
        }

        // Набор медленнее возврата — как у крена: манёвр читается
        // как «завалился и выровнялся», а не как дрожание спрайта.
        val speed = if (kotlin.math.abs(target) > kotlin.math.abs(current)) 0.05f else 0.12f
        val next = current + (target - current) * speed
        smoothedPitch[shipId] = next
        return next
    }
}
