package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuaErrorHandlingTest {

    @Test
    fun `syntax errors fail at load with SYNTAX`() {
        val result = runtime().load("broken", "function decide( end")

        val error = assertFailureCode(LuaScriptErrorCode.SYNTAX, result)
        assertTrue(error.message.orEmpty().contains("broken"))
    }

    @Test
    fun `runtime errors are sanitized and keep the script message`() {
        val loaded = script(
            """
            function decide()
                error("boom from script")
            end
            """.trimIndent(),
        )

        val error = assertFailureCode(
            LuaScriptErrorCode.RUNTIME,
            loaded.call("decide", host = RecordingHost()),
        )

        assertTrue(error.message.orEmpty().contains("boom from script"))
        assertFalse(error.message.orEmpty().contains("org.oncraft"))
        assertFalse(error.message.orEmpty().contains("org.luaj"))
        assertFalse(error.message.orEmpty().contains("java."))
    }

    @Test
    fun `instruction budget stops an infinite loop with BUDGET`() {
        val config = LuaScriptConfig(maxInstructions = 250)
        val loaded = script(
            """
            function decide()
                while true do
                end
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.BUDGET,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `budget also covers the top-level chunk`() {
        val config = LuaScriptConfig(maxInstructions = 100)
        val loaded = script(
            """
            while true do
            end
            function decide()
                return 1
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.BUDGET,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `forbidden global access is reported as FORBIDDEN_GLOBAL`() {
        val loaded = script("function decide() return io end")

        assertFailureCode(
            LuaScriptErrorCode.FORBIDDEN_GLOBAL,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `missing entry function is FUNCTION_NOT_FOUND`() {
        val loaded = script("function other() return 1 end")

        assertFailureCode(
            LuaScriptErrorCode.FUNCTION_NOT_FOUND,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `oversized string result is LIMIT_EXCEEDED`() {
        val config = LuaScriptConfig(maxStringLength = 16)
        val loaded = script(
            """
            function decide()
                return string.rep("x", 64)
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
    fun `oversized result table is LIMIT_EXCEEDED`() {
        val config = LuaScriptConfig(maxResultEntries = 5)
        val loaded = script(
            """
            function decide()
                return { 1, 2, 3, 4, 5, 6, 7, 8 }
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
    fun `oversized argument is INVALID_ARGUMENT`() {
        val config = LuaScriptConfig(maxStringLength = 8)
        val loaded = script("function decide(v) return v end", config = config)

        assertFailureCode(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            loaded.call(
                "decide",
                listOf(ScriptValue.Text("way too long")),
                RecordingHost(),
            ),
        )
    }

    @Test
    fun `function result is rejected with INVALID_RESULT`() {
        val loaded = script(
            """
            function decide()
                return function() return 1 end
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_RESULT,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `non-finite number result is rejected`() {
        val loaded = script(
            """
            function decide()
                return 0 / 0
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_RESULT,
            loaded.call("decide", host = RecordingHost()),
        )
    }

    @Test
    fun `too many return values are LIMIT_EXCEEDED`() {
        val config = LuaScriptConfig(maxResultEntries = 2)
        val loaded = script(
            """
            function decide()
                return 1, 2, 3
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
    fun `host tick failures become HOST_FAILED`() {
        val loaded = script("function decide() return 1 end")
        val host = object : ScriptHost {
            override fun tick(): Long = throw IllegalStateException("no tick")
            override fun snapshot(): Map<String, ScriptValue> = emptyMap()
            override fun submit(command: ScriptCommand) = Unit
        }

        assertFailureCode(
            LuaScriptErrorCode.HOST_FAILED,
            loaded.call("decide", host = host),
        )
    }

    @Test
    fun `host snapshot failures become HOST_FAILED`() {
        val loaded = script("function decide() return host.snapshot() end")
        val host = object : ScriptHost {
            override fun tick(): Long = 1L
            override fun snapshot(): Map<String, ScriptValue> =
                throw IllegalStateException("no snapshot")
            override fun submit(command: ScriptCommand) = Unit
        }

        assertFailureCode(
            LuaScriptErrorCode.HOST_FAILED,
            loaded.call("decide", host = host),
        )
    }

    @Test
    fun `host submit failures become HOST_FAILED`() {
        val loaded = script(
            """
            function decide()
                host.submit("PING")
            end
            """.trimIndent(),
            config = LuaScriptConfig(allowCommands = setOf("PING")),
        )
        val host = object : ScriptHost {
            override fun tick(): Long = 1L
            override fun snapshot(): Map<String, ScriptValue> = emptyMap()
            override fun submit(command: ScriptCommand) =
                throw IllegalStateException("sink closed")
        }

        assertFailureCode(
            LuaScriptErrorCode.HOST_FAILED,
            loaded.call("decide", host = host),
        )
    }

    @Test
    fun `blank script name is INVALID_ARGUMENT`() {
        assertFailureCode(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            runtime().load("  ", "return 1"),
        )
    }

    @Test
    fun `oversized source is LIMIT_EXCEEDED`() {
        val config = LuaScriptConfig(maxSourceLength = 8)
        assertFailureCode(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            runtime(config).load("big", "return 123456789"),
        )
    }

    @Test
    fun `load returns Result success for a valid script`() {
        val loaded = runtime().load("ok", "function decide() return 1 end")
        assertTrue(loaded is Result.Success<*>)
        assertEquals("ok", loaded.getOrThrow().name)
    }
}
