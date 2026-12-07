package org.oncraft.replay.log

import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 4: движок реплея.
 *
 * Проверяется поведение, от которого зависит вся реконструкция: порядок
 * применения, докрутка тиков и то, что сбой одной команды не убивает прогон.
 */
class ReplayEngineTest {

    private class Recorder : CommandExecutor {
        val executed = mutableListOf<LoggedCommand>()

        override fun execute(command: LoggedCommand): Boolean {
            executed += command
            return true
        }
    }

    private fun cmd(tick: Long, seq: Long, kind: CommandKind = CommandKind.TURN_START) =
        LoggedCommand(tick = tick, sequence = seq, playerId = "p", kind = kind, payload = "{}")

    @Test
    fun `commands are applied in tick then sequence order`() {
        val recorder = Recorder()
        val commands = listOf(cmd(12, 0), cmd(11, 1), cmd(11, 0))

        ReplayEngine.replay(10, commands, 12, tickOnce = {}, executor = recorder)

        assertEquals(listOf(11L, 11L, 12L), recorder.executed.map { it.tick })
        assertEquals(listOf(0L, 1L, 0L), recorder.executed.map { it.sequence })
    }

    @Test
    fun `ticks are advanced to reach each command`() {
        var ticks = 0L

        val result = ReplayEngine.replay(
            startTick = 0,
            commands = listOf(cmd(5, 0), cmd(9, 1)),
            targetTick = 9,
            tickOnce = { ticks++ },
            executor = Recorder(),
        )

        assertEquals(2, result.applied, "две команды, а не тики")
        assertEquals(9L, ticks, "тики докручены ровно до последней команды")
        assertEquals(9L, result.finalTick)
        assertEquals(9L, result.ticksAdvanced)
    }

    @Test
    fun `commands before the snapshot tick are skipped entirely`() {
        val recorder = Recorder()

        ReplayEngine.replay(
            startTick = 100,
            commands = listOf(cmd(50, 0), cmd(100, 1), cmd(101, 2)),
            targetTick = 101,
            tickOnce = {},
            executor = recorder,
        )

        assertEquals(
            listOf(100L, 101L),
            recorder.executed.map { it.tick },
            "команды до снапшота уже учтены в нём — повторно не применяются",
        )
    }

    @Test
    fun `target tick advances even without commands`() {
        var ticks = 0L

        val result = ReplayEngine.replay(
            startTick = 10,
            commands = emptyList(),
            targetTick = 15,
            tickOnce = { ticks++ },
            executor = Recorder(),
        )

        assertEquals(5L, ticks)
        assertEquals(0, result.applied)
        assertEquals(15L, result.finalTick)
    }

    @Test
    fun `throwing executor is counted as skipped, replay continues`() {
        val failing = object : CommandExecutor {
            var calls = 0
            override fun execute(command: LoggedCommand): Boolean {
                calls++
                if (calls == 1) throw IllegalStateException("boom")
                return true
            }
        }

        val result = ReplayEngine.replay(
            startTick = 0,
            commands = listOf(cmd(1, 0), cmd(2, 1)),
            targetTick = 2,
            tickOnce = {},
            executor = failing,
        )

        assertEquals(1, result.skipped, "сбой одной команды не убивает прогон")
        assertEquals(1, result.applied)
        assertFalse(result.isClean)
    }

    @Test
    fun `unencodable payload is skipped`() {
        val recorder = Recorder()
        val broken = LoggedCommand(
            tick = 1, sequence = 0, playerId = "p",
            kind = CommandKind.SHIP_COMMAND,
            payload = CommandPayload.UNENCODABLE,
        )

        val result = ReplayEngine.replay(0, listOf(broken), 1, {}, recorder)

        assertEquals(0, result.applied)
        assertEquals(1, result.skipped)
        assertTrue(recorder.executed.isEmpty())
    }

    @Test
    fun `clean replay reports no skips`() {
        val result = ReplayEngine.replay(
            startTick = 0,
            commands = listOf(cmd(1, 0), cmd(2, 1)),
            targetTick = 2,
            tickOnce = {},
            executor = Recorder(),
        )

        assertTrue(result.isClean)
        assertEquals(0, result.skipped)
    }
}
