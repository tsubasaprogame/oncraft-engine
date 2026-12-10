package org.oncraft.script.lua

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaConversionTest {

    @Test
    fun `primitives lists and maps round-trip through a script`() {
        val loaded = script("function echo(v) return v end")
        val value = ScriptValue.MapValue(
            mapOf(
                "bool" to ScriptValue.Bool(true),
                "integer" to ScriptValue.Integer(42L),
                "decimal" to ScriptValue.Decimal(1.5),
                "text" to ScriptValue.Text("héllo"),
                "list" to ScriptValue.ListValue(
                    listOf(
                        ScriptValue.Integer(1L),
                        ScriptValue.Text("two"),
                        ScriptValue.Bool(false),
                    ),
                ),
                "map" to ScriptValue.MapValue(
                    mapOf(
                        "z" to ScriptValue.Integer(26L),
                        "a" to ScriptValue.Text("first"),
                    ),
                ),
            ),
        )

        val result = loaded.callOrThrow(
            "echo",
            listOf(value),
            RecordingHost(),
        )

        assertEquals(value, result.value)
    }

    @Test
    fun `empty table exports as an empty map`() {
        val loaded = script("function probe() return {} end")

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.MapValue(emptyMap()), result.value)
    }

    @Test
    fun `contiguous integer tables export as lists`() {
        val loaded = script("function probe() return { 10, 20, 30 } end")

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(
            ScriptValue.ListValue(
                listOf(
                    ScriptValue.Integer(10L),
                    ScriptValue.Integer(20L),
                    ScriptValue.Integer(30L),
                ),
            ),
            result.value,
        )
    }

    @Test
    fun `sparse integer tables export as string-keyed maps`() {
        val loaded = script(
            """
            function probe()
                return { [1] = 10, [3] = 30 }
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())
        val map = result.value as ScriptValue.MapValue

        assertEquals(
            mapOf(
                "1" to ScriptValue.Integer(10L),
                "3" to ScriptValue.Integer(30L),
            ),
            map.values,
        )
    }

    @Test
    fun `map export sorts keys`() {
        val loaded = script(
            """
            function probe()
                local t = {}
                t.z = 1
                t.a = 2
                t.m = 3
                return t
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())
        val map = (result.value as ScriptValue.MapValue).values

        assertEquals(listOf("a", "m", "z"), map.keys.toList())
    }

    @Test
    fun `boolean map key is rejected with INVALID_RESULT`() {
        val loaded = script(
            """
            function probe()
                return { [true] = 1 }
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_RESULT,
            loaded.call("probe", host = RecordingHost()),
        )
    }

    @Test
    fun `cyclic table is rejected with INVALID_RESULT`() {
        val loaded = script(
            """
            function probe()
                local t = {}
                t.self = t
                return t
            end
            """.trimIndent(),
        )

        assertFailureCode(
            LuaScriptErrorCode.INVALID_RESULT,
            loaded.call("probe", host = RecordingHost()),
        )
    }

    @Test
    fun `multiple return values export as a list`() {
        val loaded = script(
            """
            function probe()
                return 1, "two", true
            end
            """.trimIndent(),
        )

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(
            ScriptValue.ListValue(
                listOf(
                    ScriptValue.Integer(1L),
                    ScriptValue.Text("two"),
                    ScriptValue.Bool(true),
                ),
            ),
            result.value,
        )
    }

    @Test
    fun `no return value exports as nil`() {
        val loaded = script("function probe() end")

        val result = loaded.callOrThrow("probe", host = RecordingHost())

        assertEquals(ScriptValue.Nil, result.value)
    }

    @Test
    fun `script value factory converts kotlin primitives and sorts maps`() {
        val value = ScriptValue.of(
            linkedMapOf(
                "b" to 2,
                "a" to listOf(true, "x", 1.5),
            ),
        )
        val map = value as ScriptValue.MapValue

        assertEquals(listOf("a", "b"), map.values.keys.toList())
        assertEquals(
            ScriptValue.ListValue(
                listOf(
                    ScriptValue.Bool(true),
                    ScriptValue.Text("x"),
                    ScriptValue.Decimal(1.5),
                ),
            ),
            map.values["a"],
        )
        assertEquals(ScriptValue.Integer(2L), map.values["b"])
    }

    @Test
    fun `script value factory rejects unsupported types`() {
        val error = kotlin.runCatching {
            ScriptValue.of(Any())
        }.exceptionOrNull() as? LuaScriptException

        assertEquals(LuaScriptErrorCode.INVALID_ARGUMENT, error?.code)
        assertTrue(error?.message.orEmpty().contains("unsupported"))
    }
}
