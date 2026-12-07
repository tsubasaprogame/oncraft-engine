package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

/**
 * TD-79b-anim: тесты alpha-анимации посадки/вылета.
 * Landing — по дистанции (КР2-стиль), Takeoff — по тикам (fade-in).
 */
class ShipPhaseAlphaTest {

    @Test
    fun `shipAlphaLanding 0 at surface, 0 point 5 at half, 1 far`() {
        assertEquals(0f, ShipPhaseAlpha.shipAlphaLanding(0.0))
        assertEquals(0.5f, ShipPhaseAlpha.shipAlphaLanding(15.0))
        assertEquals(1f, ShipPhaseAlpha.shipAlphaLanding(30.0))
        assertEquals(1f, ShipPhaseAlpha.shipAlphaLanding(50.0))
    }

    @Test
    fun `shipAlphaLanding clamps beyond fade distance`() {
        assertEquals(1f, ShipPhaseAlpha.shipAlphaLanding(999.0))
        assertEquals(0f, ShipPhaseAlpha.shipAlphaLanding(-5.0).coerceAtLeast(0f))
    }

    @Test
    fun `shipAlphaTakeoff fades in over first half`() {
        // В начале — 0 (скрыт), к половине фазы — 1 (полностью виден).
        assertEquals(0f, ShipPhaseAlpha.shipAlphaTakeoff(100, 100, 30))
        assertEquals(1f, ShipPhaseAlpha.shipAlphaTakeoff(115, 100, 30))
        assertEquals(1f, ShipPhaseAlpha.shipAlphaTakeoff(130, 100, 30))
    }

    @Test
    fun `player landing and takeoff unchanged`() {
        // Игрок: progress-based, без изменений.
        assertEquals(1f, ShipPhaseAlpha.landing(0f))
        assertEquals(0f, ShipPhaseAlpha.landing(1f))
        assertEquals(0f, ShipPhaseAlpha.takeoff(0f))
        assertEquals(1f, ShipPhaseAlpha.takeoff(1f))
    }

    @Test
    fun `combined landing fade reaches 0 at end regardless of distance`() {
        // TD-79b phase 2.1: min(byDist, byProgress) — к концу фазы alpha = 0,
        // даже если корабль не долетел (progress = 1).
        assertEquals(0f, ShipPhaseAlpha.shipAlphaLandingFade(physDist = 100.0, progress = 1.0))
        // В середине фазы, ещё далеко — ограничивает progress.
        assertEquals(0.5f, ShipPhaseAlpha.shipAlphaLandingFade(physDist = 100.0, progress = 0.5))
        // Близко к поверхности — ограничивает дистанция.
        assertEquals(0.5f, ShipPhaseAlpha.shipAlphaLandingFade(physDist = 15.0, progress = 0.0))
        // Оба велики — alpha = 1.
        assertEquals(1f, ShipPhaseAlpha.shipAlphaLandingFade(physDist = 100.0, progress = 0.0))
    }
}
