package org.oncraft.world.model

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Абьюз-фикс: прочность корпуса должна переживать посадку в ангар.
 *
 * До 2026-10-25 `SystemSession` при посадке удалял `ShipInSpace` и **не
 * записывал** HP в `NpcState`, а `SystemSpawner.rebuildShip` лечил корабль
 * до максимума. Итог: пират с 20% HP садился в ангар и вылетал невредимым.
 *
 * Здесь проверяется формула перевода HP ↔ проценты — единая точка,
 * которой пользуются все четыре места (посадка, вылет, dematerialize,
 * материализация).
 */
class HullPercentTest {

    @Test
    fun `damaged hull converts to percent`() {
        assertEquals(30, HullPercent.fromHp(hullHp = 30, maxHullHp = 100))
        assertEquals(50, HullPercent.fromHp(hullHp = 100, maxHullHp = 200))
        // 1 HP из 200 — это 0.5%, целочисленное деление с усечением даёт 0.
        // Именно так и должно быть: процент — грубая оценка для чужой системы.
        assertEquals(0, HullPercent.fromHp(hullHp = 1, maxHullHp = 200))
        assertEquals(1, HullPercent.fromHp(hullHp = 2, maxHullHp = 200))
    }

    @Test
    fun `full hull is exactly one hundred percent`() {
        assertEquals(100, HullPercent.fromHp(hullHp = 200, maxHullHp = 200))
    }

    @Test
    fun `zero and negative hull give zero percent`() {
        assertEquals(0, HullPercent.fromHp(hullHp = 0, maxHullHp = 200))
        assertEquals(0, HullPercent.fromHp(hullHp = -50, maxHullHp = 200))
    }

    @Test
    fun `zero max hull does not divide by zero`() {
        assertEquals(0, HullPercent.fromHp(hullHp = 50, maxHullHp = 0))
        assertEquals(0, HullPercent.fromHp(hullHp = 50, maxHullHp = -10))
        assertEquals(0, HullPercent.toHp(percent = 50, maxHullHp = 0))
    }

    @Test
    fun `percent converts back to hp`() {
        assertEquals(30, HullPercent.toHp(percent = 30, maxHullHp = 100))
        assertEquals(60, HullPercent.toHp(percent = 30, maxHullHp = 200))
    }

    @Test
    fun `one percent of a damaged ship stays alive`() {
        // Округление вниз дало бы 0 → NPC превратился бы в труп прямо в ангаре.
        assertEquals(1, HullPercent.toHp(percent = 1, maxHullHp = 100))
        assertEquals(2, HullPercent.toHp(percent = 1, maxHullHp = 200))
    }

    @Test
    fun `zero percent yields zero hp`() {
        assertEquals(0, HullPercent.toHp(percent = 0, maxHullHp = 200))
        assertEquals(0, HullPercent.toHp(percent = -5, maxHullHp = 200))
    }

    @Test
    fun `percent is clamped to hundred`() {
        assertEquals(200, HullPercent.toHp(percent = 500, maxHullHp = 200))
        assertEquals(200, HullPercent.toHp(percent = 100, maxHullHp = 200))
    }

    @Test
    fun `round trip keeps the percent`() {
        // 30% от 200 = 60 HP. Обратно: 60*100/200 = 30.
        val hp = HullPercent.toHp(percent = 30, maxHullHp = 200)
        assertEquals(30, HullPercent.fromHp(hullHp = hp, maxHullHp = 200))
    }

    @Test
    fun `conversion is deterministic for equal input`() {
        // Одна и та же формула не должна зависеть от Float-погрешности:
        // реплей (TD-230) требует побитовой воспроизводимости.
        repeat(5) {
            assertEquals(37, HullPercent.fromHp(hullHp = 75, maxHullHp = 200))
        }
    }
}
