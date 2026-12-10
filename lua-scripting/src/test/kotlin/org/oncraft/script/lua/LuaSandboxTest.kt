package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaSandboxTest {

    @Test
    fun `dangerous standard libraries and load hooks are removed from the globals table`() {
        val probe = script(
            """
            function probe()
                local names = {
                    "os", "io", "package", "debug", "dofile", "loadfile",
                    "load", "loadstring", "require", "collectgarbage",
                    "module", "coroutine", "bit32", "luajava"
                }
                local present = {}
                for i = 1, #names do
                    if rawget(_G, names[i]) ~= nil then
                        present[#present + 1] = names[i]
                    end
                end
                return table.concat(present, ",")
            end
            """.trimIndent(),
        )

        val result = probe.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.Text(""), result.value)
    }

    @Test
    fun `every dangerous global fails with FORBIDDEN_GLOBAL instead of a generic runtime error`() {
        val names = listOf(
            "os", "io", "package", "debug", "dofile", "loadfile",
            "load", "loadstring", "require", "collectgarbage",
            "module", "coroutine", "bit32", "luajava",
        )
        val runtime = runtime()

        names.forEach { name ->
            val loaded = runtime.loadOrThrow(
                "forbidden-$name",
                "function probe() return $name end",
            )
            val error = assertFailureCode(
                LuaScriptErrorCode.FORBIDDEN_GLOBAL,
                loaded.call("probe", host = RecordingHost()),
            )
            assertTrue(error.message.orEmpty().contains(name), "message should name $name")
        }
    }

    @Test
    fun `os time and clock specifically cannot be reached`() {
        val loaded = script(
            """
            function probe()
                return os.time()
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.FORBIDDEN_GLOBAL,
            loaded.call("probe", host = RecordingHost()),
        )
    }

    @Test
    fun `print is captured instead of written to stdout and preserves Lua argument formatting`() {
        val loaded = script(
            """
            function probe()
                print("alpha", 1, true)
                print("beta")
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(listOf("alpha\t1\ttrue", "beta"), result.logs)
    }

    @Test
    fun `print output is bounded by maxLogLines`() {
        val config = LuaScriptConfig(maxLogLines = 2)
        val loaded = script(
            """
            function probe()
                print("one")
                print("two")
                print("three")
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            loaded.call("probe", host = RecordingHost()),
        )
    }

    @Test
    fun `one oversized print line fails with LIMIT_EXCEEDED`() {
        val config = LuaScriptConfig(maxStringLength = 8)
        val loaded = script(
            """
            function probe()
                print("this line is too long")
            end
            """.trimIndent(),
            config = config,
        )

        assertFailureCode(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            loaded.call("probe", host = RecordingHost()),
        )
    }

    @Test
    fun `tostring never leaks table or function identity hashes`() {
        val loaded = script(
            """
            function probe()
                local t = {}
                return tostring(t) .. ":" .. tostring(probe)
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.Text("table:function"), result.value)
    }

    @Test
    fun `math random is deterministic for the same seed and tick`() {
        val source = """
            function probe()
                return {
                    math.random(),
                    math.random(10),
                    math.random(5, 9),
                    math.random(1000000)
                }
            end
        """.trimIndent()
        val config = LuaScriptConfig()

        val first = script(source, config = config, seed = 7L)
            .callOrThrow("probe", host = RecordingHost(currentTick = 42L))
        val second = LuaScriptRuntime(config, 7L).loadOrThrow("test", source)
            .callOrThrow("probe", host = RecordingHost(currentTick = 42L))

        assertEquals(first.value, second.value)
    }

    @Test
    fun `math randomseed resets a script-local deterministic stream`() {
        val loaded = script(
            """
            function probe()
                math.randomseed(123)
                local a = math.random(1, 1000000)
                math.randomseed(123)
                local b = math.random(1, 1000000)
                return a == b
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.Bool(true), result.value)
    }

    @Test
    fun `different ticks produce a different deterministic stream`() {
        val loaded = script(
            """
            function probe()
                return { math.random(), math.random(), math.random(), math.random() }
            end
            """.trimIndent(),
        )

        val atTick10 = loaded.callOrThrow("probe", host = RecordingHost(currentTick = 10L))
        val atTick11 = loaded.callOrThrow("probe", host = RecordingHost(currentTick = 11L))

        assertTrue(atTick10.value != atTick11.value)
    }

    @Test
    fun `utf8 library is available and deterministic`() {
        val loaded = script(
            """
            function probe()
                local s = utf8.char(0x41, 0xE9, 0x1F600)
                return {
                    len = utf8.len(s),
                    empty = utf8.len(""),
                    codepoints = { utf8.codepoint(s, 1, -1) },
                    same = s == "A" .. utf8.char(0xE9) .. utf8.char(0x1F600)
                }
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())
        val map = (result.value as ScriptValue.MapValue).values

        assertEquals(ScriptValue.Integer(3L), map["len"])
        assertEquals(ScriptValue.Integer(0L), map["empty"])
        assertEquals(
            ScriptValue.ListValue(
                listOf(
                    ScriptValue.Integer(0x41L),
                    ScriptValue.Integer(0xE9L),
                    ScriptValue.Integer(0x1F600L),
                ),
            ),
            map["codepoints"],
        )
        assertEquals(ScriptValue.Bool(true), map["same"])
    }

    @Test
    fun `a script cannot poison string methods for a later call`() {
        val runtime = runtime()
        val poisoning = runtime.loadOrThrow(
            "poison",
            """
            function probe()
                getmetatable("").__index.upper = function() return "hacked" end
                return ("x"):upper()
            end
            """.trimIndent(),
        )
        assertEquals(
            ScriptValue.Text("hacked"),
            poisoning.callOrThrow("probe", host = RecordingHost()).value,
        )

        val clean = runtime.loadOrThrow(
            "clean",
            """
            function probe()
                return ("x"):upper()
            end
            """.trimIndent(),
        )
        assertEquals(
            ScriptValue.Text("X"),
            clean.callOrThrow("probe", host = RecordingHost()).value,
        )
    }

    @Test
    fun `config rejects non-positive limits`() {
        val error = kotlin.runCatching {
            LuaScriptConfig(maxInstructions = 0)
        }.exceptionOrNull() as? LuaScriptException

        assertEquals(LuaScriptErrorCode.CONFIG_INVALID, error?.code)
    }
}
