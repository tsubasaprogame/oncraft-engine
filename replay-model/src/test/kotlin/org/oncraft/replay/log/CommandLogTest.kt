package org.oncraft.replay.log

import org.oncraft.replay.model.CommandKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 1: лог команд.
 *
 * Лог — фундамент реплея. Ошибка в нём не проявляется сразу: она даёт
 * расхождение через месяцы, когда воспроизвести баг уже невозможно.
 * Поэтому тесты проверяют не только «пишется», но и порядок, вытеснение,
 * идемпотентность и границы.
 */
class CommandLogTest {

    private fun log(max: Int = 100) = CommandLog(maxEntries = max)

    @Test
    fun `append stores the command with incrementing sequence`() {
        val log = log()

        val first = log.append(10, "p1", CommandKind.TURN_START, "{}")
        val second = log.append(10, "p1", CommandKind.COMBAT_START, "{}")

        assertEquals(0L, first.sequence)
        assertEquals(1L, second.sequence, "sequence монотонный даже в пределах одного тика")
        assertEquals(2, log.size())
    }

    @Test
    fun `sequence keeps growing across different ticks`() {
        val log = log()

        log.append(1, "p", CommandKind.TURN_START, "{}")
        log.append(5, "p", CommandKind.TURN_START, "{}")
        val third = log.append(9, "p", CommandKind.TURN_START, "{}")

        assertEquals(2L, third.sequence)
    }

    @Test
    fun `snapshot returns a copy that cannot mutate the log`() {
        val log = log()
        log.append(1, "p", CommandKind.TURN_START, "{}")

        val snapshot = log.snapshot()
        log.append(2, "p", CommandKind.COMBAT_START, "{}")

        assertEquals(1, snapshot.size, "снимок не должен меняться задним числом")
        assertEquals(2, log.size())
    }

    @Test
    fun `replayableSince returns strictly later ticks`() {
        val log = log()
        log.append(10, "p", CommandKind.TURN_START, "{}")
        log.append(11, "p", CommandKind.SHIP_COMMAND, "{}")
        log.append(12, "p", CommandKind.SHIP_COMMAND, "{}")

        val after = log.replayableSince(10)

        assertEquals(2, after.size, "команда самого тика автосейва уже в снапшоте")
        assertEquals(listOf(11L, 12L), after.map { it.tick })
    }

    @Test
    fun `replayableSince is sorted by tick then sequence`() {
        val log = log()
        // Нарочно добавляем вразнобой по тикам — порядок прихода не обязан
        // совпадать с порядком тиков в многопоточной среде.
        log.append(12, "p", CommandKind.SHIP_COMMAND, "{}")
        log.append(11, "p", CommandKind.SHIP_COMMAND, "{}")
        log.append(11, "p", CommandKind.COMBAT_TARGET, "{}")

        val replay = log.replayableSince(10)

        assertEquals(listOf(11L, 11L, 12L), replay.map { it.tick })
        assertEquals(
            listOf(1L, 2L, 0L),
            replay.map { it.sequence },
            "внутри одного тика порядок — по sequence, а не по порядку добавления",
        )
    }

    @Test
    fun `isComplete is true while nothing is dropped`() {
        val log = log(max = 3)
        log.append(1, "p", CommandKind.TURN_START, "{}")
        log.append(2, "p", CommandKind.TURN_START, "{}")

        assertTrue(log.isComplete())
        assertEquals(0L, log.dropped)
    }

    @Test
    fun `dropping old entries is reported, not silent`() {
        val log = log(max = 2)
        log.append(1, "p", CommandKind.TURN_START, "{}")
        log.append(2, "p", CommandKind.TURN_START, "{}")
        log.append(3, "p", CommandKind.TURN_START, "{}")

        assertEquals(2, log.size(), "размер ограничен")
        assertEquals(1L, log.dropped, "вытеснение зафиксировано")
        assertFalse(log.isComplete(), "реплей от начала уже невозможен")
    }

    @Test
    fun `sequence survives dropping so ordering stays comparable`() {
        val log = log(max = 1)
        log.append(1, "p", CommandKind.TURN_START, "{}")
        val last = log.append(2, "p", CommandKind.TURN_START, "{}")

        assertEquals(1L, last.sequence, "sequence не сбрасывается при вытеснении")
    }

    @Test
    fun `retainAfter trims history but keeps sequence and tail`() {
        val log = log()
        log.append(10, "p", CommandKind.TURN_START, "{}")
        log.append(20, "p", CommandKind.SHIP_COMMAND, "{}")
        log.append(30, "p", CommandKind.SHIP_COMMAND, "{}")

        log.retainAfter(10)
        val remaining = log.snapshot()

        assertEquals(2, remaining.size, "записи тика 10 и раньше удалены")
        assertEquals(listOf(20L, 30L), remaining.map { it.tick })
        assertEquals(listOf(1L, 2L), remaining.map { it.sequence }, "sequence не сброшен")
    }

    @Test
    fun `clear empties entries without resetting dropped counter`() {
        val log = log(max = 1)
        log.append(1, "p", CommandKind.TURN_START, "{}")
        log.append(2, "p", CommandKind.TURN_START, "{}")

        log.clear()

        assertEquals(0, log.size())
        assertEquals(1L, log.dropped, "история вытеснения не врёт после очистки")
    }

    @Test
    fun `blank player id is rejected`() {
        val log = log()
        val failed = runCatching { log.append(1, "  ", CommandKind.TURN_START, "{}") }.isFailure

        assertTrue(failed, "пустой playerId — ошибка программиста, а не данные")
        assertEquals(0, log.size())
    }

    @Test
    fun `negative tick is rejected`() {
        val log = log()
        val failed = runCatching { log.append(-1, "p", CommandKind.TURN_START, "{}") }.isFailure

        assertTrue(failed)
        assertEquals(0, log.size())
    }

    @Test
    fun `concurrent appends produce unique sequences`() {
        val log = log(max = 10_000)
        val threads = 8
        val perThread = 100
        val workers = (0 until threads).map {
            Thread {
                repeat(perThread) { log.append(1, "p", CommandKind.SHIP_COMMAND, "{}") }
            }
        }
        workers.forEach { it.start() }
        workers.forEach { it.join() }

        val sequences = log.snapshot().map { it.sequence }
        assertEquals(threads * perThread, sequences.size, "ни одна запись не потеряна")
        assertEquals(sequences.size, sequences.toSet().size, "sequence уникален при гонке")
    }
}
