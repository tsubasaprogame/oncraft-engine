package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaDeterminismTest {

    private val decisionScript = """
        function decide(ctx)
            local tick = host.tick()
            local state = host.snapshot()
            local threat = state.threat or 0
            if threat >= 2 then
                host.submit("ALERT", { level = "high", source = "lua" })
                print("alert tick=" .. tick .. " threat=" .. threat)
                return {
                    action = "alert",
                    tick = tick,
                    risk = math.random(1, 1000),
                    ctx = ctx.label
                }
            end
            print("wait tick=" .. tick)
            return {
                action = "wait",
                tick = tick,
                risk = math.random(1, 1000),
                ctx = ctx.label
            }
        end
    """.trimIndent()

    private val hostState = mapOf(
        "threat" to ScriptValue.Integer(3L),
        "sector" to ScriptValue.Text("sol"),
    )

    @Test
    fun `same script tick and seed produce the same value logs and commands`() {
        val config = LuaScriptConfig(allowCommands = setOf("ALERT"))
        val loaded = script(decisionScript, config = config, seed = 99L)
        val arguments = listOf(
            ScriptValue.MapValue(mapOf("label" to ScriptValue.Text("probe"))),
        )

        val first = loaded.callOrThrow(
            "decide",
            arguments,
            RecordingHost(currentTick = 500L, state = hostState),
        )
        val second = LuaScriptRuntime(config, 99L)
            .loadOrThrow("test", decisionScript)
            .callOrThrow(
                "decide",
                arguments,
                RecordingHost(currentTick = 500L, state = hostState),
            )

        assertEquals(first.value, second.value)
        assertEquals(first.logs, second.logs)
        assertEquals(first.commands, second.commands)
        assertEquals(first.instructionsExecuted, second.instructionsExecuted)
    }

    @Test
    fun `a later call does not observe globals from an earlier call`() {
        val loaded = script(
            """
            counter = 0
            function probe()
                counter = counter + 1
                return counter
            end
            """.trimIndent(),
        )

        val first = loaded.callOrThrow("probe", host = RecordingHost())
        val second = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.Integer(1L), first.value)
        assertEquals(ScriptValue.Integer(1L), second.value)
    }

    @Test
    fun `script timing comes from the host tick and not a wall clock`() {
        val loaded = script(
            """
            function probe()
                return { tick = host.tick(), nested = { tick = host.tick() } }
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost(currentTick = 123456789L))
        val map = (result.value as ScriptValue.MapValue).values
        val nested = (map["nested"] as ScriptValue.MapValue).values

        // 123456789 fits in a Lua integer, so both values stay integral.
        assertEquals(ScriptValue.Integer(123456789L), map["tick"])
        assertEquals(ScriptValue.Integer(123456789L), nested["tick"])
    }

    @Test
    fun `different seeds change the deterministic random stream`() {
        val source = """
            function probe()
                return { math.random(1, 1000000), math.random(1, 1000000) }
            end
        """.trimIndent()

        val withSeedA = script(source, seed = 1L)
            .callOrThrow("probe", host = RecordingHost(currentTick = 1L))
        val withSeedB = script(source, seed = 2L)
            .callOrThrow("probe", host = RecordingHost(currentTick = 1L))

        assertTrue(withSeedA.value != withSeedB.value)
    }
}
