package org.oncraft.ui.desktop.render

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.entity.model.Coordinates
import org.oncraft.ui.cli.FlightSession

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
    }

    var tickCounter: Int by mutableStateOf(0)
        private set

    var alpha: Float by mutableStateOf(0f)
        private set

    // prev-координаты меняются редко — но если их читает рендер, тоже должны быть State
    var prevShips: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())
        private set
    var prevCelestial: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())
        private set
    private var lastTickNanos: Long = 0L  // не читается рендером — обычный var

    fun capturePrev(session: FlightSession) {
        prevShips = session.state.ships.mapValues { (_, s) ->
            Pair(s.coordinates.x.toFloat(), s.coordinates.y.toFloat())
        }
        val tick = session.state.tick
        val renderTick = tick + LOOK_AHEAD_TICKS
        val celestial = mutableMapOf<String, Pair<Float, Float>>()
        session.map.planets.forEach { p ->
            celestial[p.id] = p.positionAtFloat(renderTick)
            p.moons.forEach { m ->
                celestial["moon:${m.id}"] = p.positionOfMoonFloat(m, renderTick)
            }
        }
        session.map.stations.forEach { st ->
            celestial["st:${st.stationId}"] = Pair(
                st.positionAt(renderTick).x.toFloat(),
                st.positionAt(renderTick).y.toFloat()
            )
        }
        prevCelestial = celestial
    }

    fun markTick(nowNanos: Long) {
        tickCounter++
        lastTickNanos = nowNanos
        alpha = 0f
    }

    fun onFrame(frameNanos: Long) {
        if (lastTickNanos == 0L) return
        val since = frameNanos - lastTickNanos
        alpha = (since.toFloat() / org.oncraft.tick.model.TickConfig.LOGIC_INTERVAL_NANOS.toFloat())
            .coerceIn(0f, 1f)
    }

    fun interpolateShip(shipId: String, current: Coordinates): Pair<Float, Float> {
        val curPair = Pair(current.x.toFloat(), current.y.toFloat())
        val prev = prevShips[shipId] ?: return curPair
        return Pair(
            lerp(prev.first, curPair.first, alpha),
            lerp(prev.second, curPair.second, alpha)
        )
    }

    fun interpolateCelestial(id: String, currentFloat: Pair<Float, Float>): Pair<Float, Float> {
        val prev = prevCelestial[id] ?: return currentFloat
        return Pair(
            lerp(prev.first, currentFloat.first, alpha),
            lerp(prev.second, currentFloat.second, alpha)
        )
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = (a + (b - a) * t).toInt()

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
