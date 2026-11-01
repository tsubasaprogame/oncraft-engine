package org.oncraft.combat.engine

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Бросок на попадание — детерминированный.
 *
 * Главное свойство: **один и тот же вход всегда даёт один и тот же исход**.
 * Иначе реплей разойдётся с записью, и заметят это только по несовпавшему
 * финалу боя — то есть слишком поздно.
 */
class HitRollTest {

    @Test
    fun `full accuracy always hits`() {
        // Старый контент и все существующие тесты рассчитывают на попадание.
        (0L..200L).forEach { tick ->
            assertTrue(
                HitRoll.hits(100, tick, "shooter", 0, "target"),
                "100% промохнулось на тике $tick",
            )
        }
    }

    @Test
    fun `minimum accuracy misses sometimes`() {
        // 1% не может попадать всегда — иначе промахов не будет вовсе.
        val hits = (0L..999L).count { tick -> HitRoll.hits(1, tick, "s", 0, "t") }
        assertTrue(hits < 100, "1% попал $hits раз из 1000 — бросок не работает")
    }

    @Test
    fun `same input gives same result`() {
        // Детерминизм: тот же выстрел — тот же исход.
        (0L..50L).forEach { tick ->
            val a = HitRoll.hits(50, tick, "ship-1", 2, "ship-2")
            val b = HitRoll.hits(50, tick, "ship-1", 2, "ship-2")
            assertEquals(a, b, "исход зависит от чего-то ещё на тике $tick")
        }
    }

    @Test
    fun `different slots are independent rolls`() {
        // Два оружия в одном тике не должны попадать синхронно.
        val same = (0L..200L).count { tick ->
            HitRoll.hits(50, tick, "s", 0, "t") == HitRoll.hits(50, tick, "s", 1, "t")
        }
        assertTrue(same < 200, "слоты бросают одинаково — хеш не учитывает слот")
    }

    @Test
    fun `different targets are independent rolls`() {
        val same = (0L..200L).count { tick ->
            HitRoll.hits(50, tick, "s", 0, "a") == HitRoll.hits(50, tick, "s", 0, "b")
        }
        assertTrue(same < 200, "цели бросают одинаково — хеш не учитывает цель")
    }

    @Test
    fun `different shooters are independent rolls`() {
        val same = (0L..200L).count { tick ->
            HitRoll.hits(50, tick, "alpha", 0, "t") == HitRoll.hits(50, tick, "beta", 0, "t")
        }
        assertTrue(same < 200, "стрелки бросают одинаково — хеш не учитывает стрелка")
    }

    @Test
    fun `higher accuracy hits more often`() {
        // Монотонность: больше точности — больше попаданий.
        val low = (0L..999L).count { tick -> HitRoll.hits(20, tick, "s", 0, "t") }
        val high = (0L..999L).count { tick -> HitRoll.hits(80, tick, "s", 0, "t") }
        assertTrue(high > low, "80% попал не чаще 20%: $low / $high")
    }

    @Test
    fun `out of range accuracy is clamped`() {
        // Кривое значение из контента не должно ломать бой.
        assertTrue(HitRoll.hits(0, 1, "s", 0, "t").not(), "0 не должен стать 100%")
        assertTrue(HitRoll.hits(500, 1, "s", 0, "t"), "500 должен считаться 100%")
    }

    @Test
    fun `negative tick does not crash`() {
        // Защита от рассинхрона: тик может прийти отрицательным в тестах.
        HitRoll.hits(50, -5, "s", 0, "t")
    }
}
