package org.oncraft.reputation.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Модель репутации с затуханием и порогами (2026-10-26).
 *
 * Тесты «на дурака»: каждая граница проверяется с обеих сторон, затухание —
 * на всех крайних случаях, включая попытку «отмыться» ожиданием.
 */
class ReputationThresholdsTest {

    // --- Пороги ---

    @Test
    fun `reputation -99 is not hostile`() {
        assertFalse(ReputationThresholds.isHostile(-99))
    }

    @Test
    fun `reputation -100 is hostile`() {
        assertTrue(ReputationThresholds.isHostile(-100))
    }

    @Test
    fun `reputation -79 keeps the market open`() {
        assertFalse(ReputationThresholds.isMarketBlocked(-79))
    }

    @Test
    fun `reputation -80 closes the market`() {
        assertTrue(ReputationThresholds.isMarketBlocked(-80))
    }

    @Test
    fun `market closes before hostility`() {
        // Порог рынка выше порога вражды: сначала отказ в торговле,
        // потом стрельба. Обратный порядок означал бы «бьют, но продают».
        assertTrue(ReputationThresholds.MARKET_BLOCK > ReputationThresholds.HOSTILE)
    }

    @Test
    fun `clamp keeps values inside the scale`() {
        assertEquals(-200, ReputationThresholds.clamp(-500))
        assertEquals(100, ReputationThresholds.clamp(500))
        assertEquals(0, ReputationThresholds.clamp(0))
    }

    // --- Затухание ---

    @Test
    fun `decay raises reputation by one per hour`() {
        assertEquals(-90, ReputationThresholds.applyDecay(-100, 10))
    }

    @Test
    fun `decay stops at the floor`() {
        // -100 после 20 часов: поднимается до -80 и дальше не идёт.
        assertEquals(-80, ReputationThresholds.applyDecay(-100, 20))
        assertEquals(-80, ReputationThresholds.applyDecay(-100, 200))
    }

    @Test
    fun `decay never goes above zero`() {
        assertEquals(0, ReputationThresholds.applyDecay(-5, 100))
    }

    @Test
    fun `decay does not raise positive reputation`() {
        assertEquals(50, ReputationThresholds.applyDecay(50, 10))
    }

    @Test
    fun `decay deep below the floor still stops at the floor`() {
        // -120 поднимается до -80 и дальше не идёт — нужно действие игрока.
        assertEquals(-80, ReputationThresholds.applyDecay(-120, 100))
        assertEquals(-80, ReputationThresholds.applyDecay(-200, 1000))
    }

    @Test
    fun `zero hours change nothing`() {
        assertEquals(-50, ReputationThresholds.applyDecay(-50, 0))
    }

    @Test
    fun `negative hours are ignored`() {
        assertEquals(-50, ReputationThresholds.applyDecay(-50, -10))
    }

    @Test
    fun `decay is deterministic`() {
        val first = ReputationThresholds.applyDecay(-100, 7)
        val second = ReputationThresholds.applyDecay(-100, 7)
        assertEquals(first, second)
    }

    @Test
    fun `hostility is removed only down to the floor`() {
        // -150 поднимается ровно до -80 и там останавливается:
        // вражда уходит (порог -100), но в нейтралитет не выходит.
        val afterManyHours = ReputationThresholds.applyDecay(-150, 10_000)
        assertEquals(-80, afterManyHours)
        assertFalse(ReputationThresholds.isHostile(afterManyHours))
        assertTrue(ReputationThresholds.isMarketBlocked(afterManyHours))
    }

    @Test
    fun `decay from exactly the floor stays at the floor`() {
        assertEquals(-80, ReputationThresholds.applyDecay(-80, 100))
    }
}
