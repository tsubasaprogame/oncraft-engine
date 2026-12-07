package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ItemSource
import org.oncraft.activity.model.QuestCommand
import org.oncraft.activity.model.QuestInventory
import org.oncraft.activity.model.QuestQuery
import org.oncraft.activity.model.QueryType
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 4a, этап 1: примитивы квеста ([QuestPrimitives]).
 *
 * Главное, что здесь проверяется:
 * 1. **Проверки не мутируют** внешние источники — иначе квест мог бы
 *    менять инвентарь игрока в обход `PlayerDialogueActionApplier`.
 * 2. **Команды идемпотентны** — повторная награда невозможна.
 * 3. **Кэш проверок** пишется на шаг и не мешает следующему.
 */
class QuestPrimitivesTest {

    // ── CheckItem ───────────────────────────────────────────────────────

    @Test
    fun `check item on empty quest inventory is false`() {
        val query = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.QUEST)
        assertEquals(0, QuestPrimitives.evaluate(query, emptyMap()))
    }

    @Test
    fun `check item after grant is true`() {
        val query = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.QUEST)
        val stats = QuestInventory.grant(emptyMap(), "laser", 2)
        assertEquals(2, QuestPrimitives.evaluate(query, stats))
    }

    @Test
    fun `check item reads player inventory through the injected function`() {
        val query = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.PLAYER)
        val value = QuestPrimitives.evaluate(
            query = query,
            questStats = emptyMap(),
            playerItems = { id -> if (id == "laser") 7 else 0 },
        )
        assertEquals(7, value)
    }

    @Test
    fun `check item does not mutate player inventory`() {
        // Проверка — read-only. Считаем вызовы: функция только читает.
        var readCount = 0
        val query = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.PLAYER)

        QuestPrimitives.evaluate(query, emptyMap(), playerItems = { readCount++; 3 })

        assertEquals(1, readCount, "одно чтение, без записи")
    }

    @Test
    fun `check ship item returns zero when ship source is not wired`() {
        // Источник корабля подключается на этапе UI/слотов. До тех пор — 0,
        // не исключение: квест просто не пройдёт шаг.
        val query = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.SHIP)
        assertEquals(0, QuestPrimitives.evaluate(query, emptyMap()))
    }

    // ── CheckShipStat / CheckPlayerResource ─────────────────────────────

    @Test
    fun `check ship stat reads through the injected function`() {
        val query = QuestQuery(QueryType.CHECK_SHIP_STAT, statId = "maxHullHp")
        val value = QuestPrimitives.evaluate(
            query = query,
            questStats = emptyMap(),
            shipStat = { id -> if (id == "maxHullHp") 200 else 0 },
        )
        assertEquals(200, value)
    }

    @Test
    fun `check ship stat returns zero when ship is absent`() {
        val query = QuestQuery(QueryType.CHECK_SHIP_STAT, statId = "maxHullHp")
        assertEquals(0, QuestPrimitives.evaluate(query, emptyMap()), "нет корабля — 0, не исключение")
    }

    @Test
    fun `check player resource reads through the injected function`() {
        val query = QuestQuery(QueryType.CHECK_PLAYER_RESOURCE, resourceId = "credits")
        val value = QuestPrimitives.evaluate(
            query = query,
            questStats = emptyMap(),
            playerResource = { id -> if (id == "credits") 1000 else 0 },
        )
        assertEquals(1000, value)
    }

    @Test
    fun `check player resource does not mutate player state`() {
        var reads = 0
        val query = QuestQuery(QueryType.CHECK_PLAYER_RESOURCE, resourceId = "credits")
        QuestPrimitives.evaluate(query, emptyMap(), playerResource = { reads++; 500 })
        assertEquals(1, reads)
    }

    // ── Кэш ─────────────────────────────────────────────────────────────

    @Test
    fun `cache stores value on first evaluation`() {
        val query = QuestQuery(QueryType.CHECK_PLAYER_RESOURCE, resourceId = "credits")
        val (value, stats) = QuestPrimitives.evaluateCached(
            query = query,
            stepId = "s1",
            questStats = emptyMap(),
            playerResource = { 1000 },
        )

        assertEquals(1000, value)
        assertEquals(1000, QuestPrimitives.cached(stats, "s1", query))
    }

    @Test
    fun `cache is reused on the same step`() {
        val query = QuestQuery(QueryType.CHECK_PLAYER_RESOURCE, resourceId = "credits")
        val (_, stats) = QuestPrimitives.evaluateCached(
            query, "s1", emptyMap(), playerResource = { 1000 },
        )

        // Меняем «мир»: кэш должен вернуть прежнее значение на том же шаге.
        var calls = 0
        val (second, afterSecond) = QuestPrimitives.evaluateCached(
            query, "s1", stats, playerResource = { calls++; 500 },
        )

        assertEquals(1000, second, "на том же шаге берётся кэш")
        assertEquals(0, calls, "функция источника не вызывалась")
        assertEquals(stats, afterSecond, "мапа не переписана повторно")
    }

    @Test
    fun `cache is separate per step`() {
        val query = QuestQuery(QueryType.CHECK_PLAYER_RESOURCE, resourceId = "credits")
        val (_, s1) = QuestPrimitives.evaluateCached(query, "s1", emptyMap(), playerResource = { 1000 })
        val (valueS2, _) = QuestPrimitives.evaluateCached(query, "s2", s1, playerResource = { 500 })

        assertEquals(500, valueS2, "новый шаг — новый расчёт")
    }

    // ── Команды: идемпотентность ────────────────────────────────────────

    @Test
    fun `grant command applies once`() {
        val cmd = QuestCommand.GrantQuestItem("c1", "laser", 5)
        val (after1, applied1) = QuestPrimitives.applyCommand(cmd, "s1", emptyMap())
        assertTrue(applied1)
        assertEquals(5, QuestInventory.count(after1, "laser"))

        val (after2, applied2) = QuestPrimitives.applyCommand(cmd, "s1", after1)
        assertTrue(!applied2, "повтор — no-op")
        assertEquals(5, QuestInventory.count(after2, "laser"), "награда не удвоилась")
    }

    @Test
    fun `take command applies once and never goes negative`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 2)
        val cmd = QuestCommand.TakeQuestItem("t1", "laser", 10)

        val (after1, applied1) = QuestPrimitives.applyCommand(cmd, "s1", stats)
        assertTrue(applied1)
        assertEquals(0, QuestInventory.count(after1, "laser"), "не ушло в минус")

        val (after2, applied2) = QuestPrimitives.applyCommand(cmd, "s1", after1)
        assertTrue(!applied2)
        assertEquals(0, QuestInventory.count(after2, "laser"))
    }

    @Test
    fun `same command id on different steps applies twice`() {
        val cmd = QuestCommand.GrantQuestItem("c1", "laser", 5)
        val (s1, _) = QuestPrimitives.applyCommand(cmd, "s1", emptyMap())
        val (s2, applied) = QuestPrimitives.applyCommand(cmd, "s2", s1)

        assertTrue(applied)
        assertEquals(10, QuestInventory.count(s2, "laser"))
    }

    @Test
    fun `command does not touch player or ship inventories`() {
        // Команда квеста мутирует только `questStats`. Внешние функции
        // здесь вообще не передаются — проверяем, что сигнатура их не требует.
        val cmd = QuestCommand.GrantQuestItem("c1", "laser", 1)
        val (stats, applied) = QuestPrimitives.applyCommand(cmd, "s1", emptyMap())
        assertTrue(applied)
        assertEquals(1, QuestInventory.count(stats, "laser"))
    }

    // ── Детерминизм ─────────────────────────────────────────────────────

    @Test
    fun `two runs produce identical quest stats`() {
        fun run(): Map<String, Int> {
            var stats: Map<String, Int> = emptyMap()
            stats = QuestPrimitives.applyCommand(
                QuestCommand.GrantQuestItem("c1", "laser", 3), "s1", stats,
            ).first
            stats = QuestPrimitives.applyCommand(
                QuestCommand.GrantQuestItem("c2", "missile", 1), "s1", stats,
            ).first
            stats = QuestPrimitives.applyCommand(
                QuestCommand.TakeQuestItem("c3", "laser", 1), "s2", stats,
            ).first
            return stats
        }

        assertEquals(run(), run())
    }

    @Test
    fun `cache key is stable and independent of data class field order`() {
        val a = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.SHIP)
        val b = QuestQuery(QueryType.CHECK_ITEM, itemId = "laser", source = ItemSource.SHIP)
        assertEquals(a.cacheKey, b.cacheKey)
        assertEquals("item:ship:laser", a.cacheKey)
    }
}
