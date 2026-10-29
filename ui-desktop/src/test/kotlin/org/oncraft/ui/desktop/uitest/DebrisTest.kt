package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.theme.DEBRIS_LIFETIME_TICKS
import org.oncraft.ui.desktop.theme.DEBRIS_MAX_DRIFT
import org.oncraft.ui.desktop.theme.debrisAngle
import org.oncraft.ui.desktop.theme.debrisAt
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Разлёт оторванной детали.
 *
 * Главное свойство — **детерминизм**: направление считается от сида
 * `(tick, shipId, slotIndex)`, а не от `Random`. Иначе у хоста и гостя
 * одна и та же пушка улетит в разные стороны, и реплей разойдётся
 * с записью.
 */
class DebrisTest {

    @Test
    fun `debris is not visible before destruction`() {
        assertNull(debrisAt(destroyedAt = 100, nowTick = 99, shipId = "s", slotIndex = 0))
    }

    @Test
    fun `debris is visible right after destruction`() {
        assertNotNull(debrisAt(destroyedAt = 100, nowTick = 100, shipId = "s", slotIndex = 0))
    }

    @Test
    fun `debris disappears after lifetime`() {
        assertNull(
            debrisAt(100, 100 + DEBRIS_LIFETIME_TICKS, "s", 0),
            "деталь должна исчезнуть по истечении срока",
        )
    }

    @Test
    fun `same seed gives same direction`() {
        // Детерминизм: тот же вход — тот же полёт.
        val a = debrisAt(destroyedAt = 42, nowTick = 45, shipId = "ship-1", slotIndex = 3)
        val b = debrisAt(destroyedAt = 42, nowTick = 45, shipId = "ship-1", slotIndex = 3)
        assertEquals(a, b)
    }

    @Test
    fun `different slots fly in different directions`() {
        // Иначе оторванная геометрия слипается в одну точку.
        val a = debrisAngle(tick = 42, shipId = "ship-1", slotIndex = 0)
        val b = debrisAngle(tick = 42, shipId = "ship-1", slotIndex = 3)
        assertTrue(abs(a - b) > 0.01f, "слоты 0 и 3 полетели в одну сторону: $a / $b")
    }

    @Test
    fun `different ships fly in different directions`() {
        val a = debrisAngle(tick = 42, shipId = "alpha", slotIndex = 0)
        val b = debrisAngle(tick = 42, shipId = "beta", slotIndex = 0)
        assertTrue(abs(a - b) > 0.01f, "корабли дали одинаковый угол")
    }

    @Test
    fun `angle is always in one turn`() {
        // Угол вне 0..2π даёт случайное направление после cos/sin —
        // это была бы неочевидная лотерея вместо сида.
        (0L..200L).forEach { tick ->
            val angle = debrisAngle(tick, "ship-$tick", (tick % 7).toInt())
            assertTrue(angle >= 0f && angle < 6.2832f, "угол $angle вне круга на тике $tick")
        }
    }

    @Test
    fun `drift grows over time and stays in bounds`() {
        val early = debrisAt(0, 2, "s", 0)!!
        val late = debrisAt(0, 25, "s", 0)!!
        val earlyDist = kotlin.math.hypot(early.dx, early.dy)
        val lateDist = kotlin.math.hypot(late.dx, late.dy)
        assertTrue(lateDist > earlyDist, "деталь не ускоряется отлетать: $earlyDist -> $lateDist")
        assertTrue(
            lateDist <= DEBRIS_MAX_DRIFT + 1e-4f,
            "разлёт вышел за предел: $lateDist > $DEBRIS_MAX_DRIFT",
        )
    }

    @Test
    fun `debris fades out towards the end`() {
        val start = debrisAt(0, 0, "s", 0)!!
        val middle = debrisAt(0, DEBRIS_LIFETIME_TICKS - 5, "s", 0)!!
        assertEquals(1f, start.alpha, "в начале деталь должна быть полностью видна")
        assertTrue(middle.alpha < 0.5f, "к концу деталь должна погаснуть: ${middle.alpha}")
    }

    @Test
    fun `negative elapsed does not crash`() {
        // Защита от рассинхрона тиков: детали ещё нет, но событие уже пришло.
        assertNull(debrisAt(destroyedAt = 500, nowTick = 0, shipId = "s", slotIndex = 0))
    }
}
