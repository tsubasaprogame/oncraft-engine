package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class LuaGameplayExampleTest {

    private val decisionScript = """
        -- A tiny gameplay decision script.
        -- Reads the host snapshot, consults the current tick and submits at most one command.
        function decide(ctx)
            local tick = host.tick()
            local state = host.snapshot()
            local threat = ctx.threat or state.threat or 0

            if threat >= 2 then
                host.submit("ALERT", { level = "high", source = "lua" })
                print("alert tick=" .. tick .. " threat=" .. threat)
                return { action = "alert", tick = tick }
            end

            print("idle tick=" .. tick .. " threat=" .. threat)
            return { action = "idle", tick = tick }
        end
    """.trimIndent()

    @Test
    fun `dangerous threat produces the exact expected value log and command`() {
        val loaded = script(
            decisionScript,
            config = LuaScriptConfig(allowCommands = setOf("ALERT")),
            seed = 42L,
        )
        val host = RecordingHost(
            currentTick = 10L,
            state = mapOf("threat" to ScriptValue.Integer(2L)),
        )

        val result = loaded.callOrThrow(
            "decide",
            listOf(
                ScriptValue.MapValue(
                    mapOf("threat" to ScriptValue.Integer(2L)),
                ),
            ),
            host,
        )

        assertEquals(
            ScriptValue.MapValue(
                mapOf(
                    "action" to ScriptValue.Text("alert"),
                    "tick" to ScriptValue.Integer(10L),
                ),
            ),
            result.value,
        )
        assertEquals(listOf("alert tick=10 threat=2"), result.logs)
        assertEquals(
            listOf(
                ScriptCommand(
                    "ALERT",
                    linkedMapOf("level" to "high", "source" to "lua"),
                ),
            ),
            result.commands,
        )
        assertEquals(result.commands, host.submitted)
    }

    @Test
    fun `low threat produces the idle branch and no commands`() {
        val loaded = script(
            decisionScript,
            config = LuaScriptConfig(allowCommands = setOf("ALERT")),
        )
        val host = RecordingHost(
            currentTick = 11L,
            state = mapOf("threat" to ScriptValue.Integer(0L)),
        )

        val result = loaded.callOrThrow(
            "decide",
            listOf(
                ScriptValue.MapValue(
                    mapOf("threat" to ScriptValue.Integer(0L)),
                ),
            ),
            host,
        )

        assertEquals(
            ScriptValue.MapValue(
                mapOf(
                    "action" to ScriptValue.Text("idle"),
                    "tick" to ScriptValue.Integer(11L),
                ),
            ),
            result.value,
        )
        assertEquals(listOf("idle tick=11 threat=0"), result.logs)
        assertEquals(emptyList<ScriptCommand>(), result.commands)
        assertEquals(emptyList<ScriptCommand>(), host.submitted)
    }

    @Test
    fun `the example is replay-stable across fresh runtimes`() {
        val arguments = listOf(
            ScriptValue.MapValue(mapOf("threat" to ScriptValue.Integer(2L))),
        )
        val first = script(
            decisionScript,
            config = LuaScriptConfig(allowCommands = setOf("ALERT")),
            seed = 5L,
        ).callOrThrow("decide", arguments, RecordingHost(10L))
        val second = script(
            decisionScript,
            config = LuaScriptConfig(allowCommands = setOf("ALERT")),
            seed = 5L,
        ).callOrThrow("decide", arguments, RecordingHost(10L))

        assertEquals(first.value, second.value)
        assertEquals(first.logs, second.logs)
        assertEquals(first.commands, second.commands)
    }
}
