package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaCommandTest {

    @Test
    fun `allowed commands are queued and delivered in submission order with sorted payloads`() {
        val config = LuaScriptConfig(allowCommands = setOf("ALERT", "MOVE"))
        val loaded = script(
            """
            function decide()
                host.submit("ALERT", { source = "lua", level = "high" })
                host.submit("MOVE", { x = "1", y = "2" })
                host.submit("ALERT")
            end
            """.trimIndent(),
            config = config,
        )
        val host = RecordingHost()

        val result = loaded.callOrThrow("decide", host = host)

        assertEquals(
            listOf(
                ScriptCommand(
                    "ALERT",
                    linkedMapOf("level" to "high", "source" to "lua"),
                ),
                ScriptCommand("MOVE", linkedMapOf("x" to "1", "y" to "2")),
                ScriptCommand("ALERT"),
            ),
            result.commands,
        )
        assertEquals(result.commands, host.submitted)
        assertEquals(listOf("level", "source"), result.commands.first().payload.keys.toList())
    }

    @Test
    fun `command type outside the allowlist fails with COMMAND_NOT_ALLOWED and delivers nothing`() {
        val config = LuaScriptConfig(allowCommands = setOf("MOVE"))
        val loaded = script(
            """
            function decide()
                host.submit("ALERT", { level = "high" })
            end
            """.trimIndent(),
            config = config,
        )
        val host = RecordingHost()

        assertFailureCode(
            LuaScriptErrorCode.COMMAND_NOT_ALLOWED,
            loaded.call("decide", host = host),
        )
        assertTrue(host.submitted.isEmpty())
    }

    @Test
    fun `empty command allowlist rejects every command`() {
        val loaded = script(
            """
            function decide()
                host.submit("PING")
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.COMMAND_NOT_ALLOWED,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `non-string payload value is INVALID_ARGUMENT`() {
        val config = LuaScriptConfig(allowCommands = setOf("MOVE"))
        val loaded = script(
            """
            function decide()
                host.submit("MOVE", { x = 1 })
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `non-string payload key is INVALID_ARGUMENT`() {
        val config = LuaScriptConfig(allowCommands = setOf("MOVE"))
        val loaded = script(
            """
            function decide()
                host.submit("MOVE", { [1] = "x" })
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `payload must be a table`() {
        val config = LuaScriptConfig(allowCommands = setOf("MOVE"))
        val loaded = script(
            """
            function decide()
                host.submit("MOVE", "not a table")
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `payload entry limit is enforced`() {
        val config = LuaScriptConfig(
            allowCommands = setOf("MOVE"),
            maxCommandPayloadEntries = 1,
        )
        val loaded = script(
            """
            function decide()
                host.submit("MOVE", { x = "1", y = "2" })
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `command count limit is enforced`() {
        val config = LuaScriptConfig(
            allowCommands = setOf("PING"),
            maxCommandsPerCall = 1,
        )
        val loaded = script(
            """
            function decide()
                host.submit("PING")
                host.submit("PING")
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `host snapshot is copied and cannot be mutated by the script`() {
        val state = linkedMapOf<String, ScriptValue>(
            "threat" to ScriptValue.Integer(5L),
        )
        val host = RecordingHost(currentTick = 1L, state = state)
        val loaded = script(
            """
            function decide()
                local snapshot = host.snapshot()
                snapshot.threat = 0
                snapshot.extra = "injected"
                return snapshot.threat
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("decide", host = host)

        assertEquals(ScriptValue.Integer(0L), result.value)
        assertEquals(mapOf<String, ScriptValue>("threat" to ScriptValue.Integer(5L)), state)
    }

    @Test
    fun `host tick and snapshot are available to scripts`() {
        val host = RecordingHost(
            currentTick = 77L,
            state = mapOf("sector" to ScriptValue.Text("sol")),
        )
        val loaded = script(
            """
            function decide()
                local state = host.snapshot()
                return { tick = host.tick(), sector = state.sector }
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("decide", host = host)

        assertEquals(
            ScriptValue.MapValue(
                mapOf(
                    "sector" to ScriptValue.Text("sol"),
                    "tick" to ScriptValue.Integer(77L),
                ),
            ),
            result.value,
        )
        assertTrue(host.tickCalls >= 2)
        assertEquals(1, host.snapshotCalls)
    }
}
