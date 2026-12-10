package org.oncraft.script.game

import org.junit.jupiter.api.Test
import org.oncraft.script.game.demo.LuaGameDemo
import org.oncraft.script.game.demo.LuaGameDemoCli
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LuaGameDemoTest {

    @Test
    fun `120 tick demo is deterministic for the same script seed and tick count`() {
        val first = LuaGameDemo.run(120, 3, LuaGameDemo.DEFAULT_SEED).getOrThrow()
        val second = LuaGameDemo.run(120, 3, LuaGameDemo.DEFAULT_SEED).getOrThrow()

        assertEquals(120L, first.finalTick)
        assertEquals(3, first.playerIds.size)
        assertEquals(first.checksum, second.checksum)
        assertEquals(first.stateChecksum, second.stateChecksum)
        assertEquals(first.state, second.state)
        assertEquals(first.callCount, second.callCount)
        assertEquals(first.commandCount, second.commandCount)
        assertEquals(first.samples, second.samples)
        assertTrue(first.commandCount > 0)
    }

    @Test
    fun `a different tick count produces a different expected state`() {
        val short = LuaGameDemo.run(119, 3, LuaGameDemo.DEFAULT_SEED).getOrThrow()
        val full = LuaGameDemo.run(120, 3, LuaGameDemo.DEFAULT_SEED).getOrThrow()

        assertEquals(119L, short.finalTick)
        assertEquals(120L, full.finalTick)
        assertNotEquals(short.checksum, full.checksum)
        assertNotEquals(short.state, full.state)
        assertTrue(full.samples.isNotEmpty())
    }

    @Test
    fun `demo state remains finite and bounded near the arena`() {
        val report = LuaGameDemo.run(120, 3, LuaGameDemo.DEFAULT_SEED).getOrThrow()

        report.final.state.let { state ->
            assertTrue(state.startsWith("{\"tick\":120,"))
        }
        org.oncraft.net.mode.NetworkWorldState
            .parse(report.final.state)
            .getOrThrow()
            .players
            .forEach { player ->
                assertTrue(player.x.isFinite() && player.y.isFinite())
                assertTrue(kotlin.math.abs(player.x) < 100.0)
                assertTrue(kotlin.math.abs(player.y) < 100.0)
            }
    }

    @Test
    fun `cli smoke mode executes the same run twice and exits zero`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = LuaGameDemoCli(PrintStream(out), PrintStream(err))
            .run(arrayOf("--ticks", "120", "--smoke"))

        assertEquals(0, code, err.toString())
        val text = out.toString()
        assertTrue(text.contains("lua-game-demo: scriptVersion=sha256:"))
        assertTrue(text.contains("lua-game-demo: configVersion=sha256:"))
        assertTrue(text.contains("lua-game-demo: smoke deterministic checksums match"))
        assertTrue(text.contains("lua-game-demo: ok"))
    }

    @Test
    fun `cli rejects an out of range tick count`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = LuaGameDemoCli(PrintStream(out), PrintStream(err))
            .run(arrayOf("--ticks", "-1"))

        assertEquals(LuaGameDemoCli.EXIT_USAGE, code)
        assertTrue(err.toString().contains("--ticks must be in"))
    }

    @Test
    fun `demo rejects invalid player counts`() {
        assertEquals(
            LuaWorldErrorCode.CONFIG_INVALID,
            failureCode(LuaGameDemo.run(1, 0, 1L)),
        )
        assertEquals(
            LuaWorldErrorCode.CONFIG_INVALID,
            failureCode(LuaGameDemo.run(1, 9, 1L)),
        )
        assertTrue(LuaGameDemo.run(0, 2, 1L).isSuccess())
    }
}
