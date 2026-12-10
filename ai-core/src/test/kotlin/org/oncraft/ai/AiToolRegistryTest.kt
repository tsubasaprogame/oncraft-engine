package org.oncraft.ai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.TextNode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiToolRegistryTest {

    private val echoSchema =
        """{"type":"object","properties":{"q":{"type":"string"},"n":{"type":"integer"}},"required":["q"]}"""

    @Test
    fun `registering the same tool twice is rejected`() {
        val registry = AiToolRegistry()

        registry.register(testTool("echo")).getOrThrow()
        assertFailureCode(AiErrorCode.DUPLICATE_TOOL, registry.register(testTool("echo")))
        assertEquals(listOf("echo"), registry.definitions().map { it.name })
    }

    @Test
    fun `registration is atomic when a later tool is invalid`() {
        val registry = AiToolRegistry()

        val result = registry.registerAll(
            listOf(
                testTool("good"),
                testTool("bad name"),
            ),
        )

        assertFailureCode(AiErrorCode.INVALID_TOOL, result)
        assertTrue(registry.definitions().isEmpty())
    }

    @Test
    fun `allowlist blocks tools outside the curated set`() {
        val registry = AiToolRegistry(allowlist = setOf("allowed"))

        registry.register(testTool("allowed")).getOrThrow()
        assertFailureCode(AiErrorCode.TOOL_NOT_ALLOWED, registry.register(testTool("blocked")))
    }

    @Test
    fun `invalid schemas are rejected at registration`() {
        val registry = AiToolRegistry()

        assertFailureCode(
            AiErrorCode.INVALID_TOOL_SCHEMA,
            registry.register(testTool("bad", schema = "not-json")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_SCHEMA,
            registry.register(testTool("array", schema = "[]")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_SCHEMA,
            registry.register(
                testTool("wrong-root", schema = """{"type":"array"}"""),
            ),
        )
    }

    @Test
    fun `blank names and descriptions are rejected`() {
        val registry = AiToolRegistry()

        assertFailureCode(
            AiErrorCode.INVALID_TOOL,
            registry.register(testTool("bad name")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL,
            registry.register(
                AiToolDefinition("echo", " ", EMPTY_OBJECT_SCHEMA) {
                    Result.Success(TextNode.valueOf("ok"))
                },
            ),
        )
    }

    @Test
    fun `unknown tools fail before parsing arguments`() = runBlocking {
        val registry = AiToolRegistry()

        assertFailureCode(
            AiErrorCode.UNKNOWN_TOOL,
            registry.execute(AiToolCall("c1", "missing", "{}")),
        )
    }

    @Test
    fun `arguments must be a JSON object`() = runBlocking {
        val registry = AiToolRegistry()
        registry.register(testTool("echo")).getOrThrow()

        assertFailureCode(
            AiErrorCode.INVALID_TOOL_ARGUMENTS,
            registry.execute(AiToolCall("c1", "echo", "{bad")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_ARGUMENTS,
            registry.execute(AiToolCall("c1", "echo", "[]")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_ARGUMENTS,
            registry.execute(AiToolCall("c1", "echo", "  ")),
        )
    }

    @Test
    fun `raw arguments are bounded before parsing`() = runBlocking {
        val registry = AiToolRegistry(maxArgumentBytes = 8)
        registry.register(testTool("echo")).getOrThrow()

        assertFailureCode(
            AiErrorCode.ARGUMENTS_TOO_LARGE,
            registry.execute(AiToolCall("c1", "echo", """{"q":"abcdef"}""")),
        )
    }

    @Test
    fun `required arguments and declared types are checked`() = runBlocking {
        val registry = AiToolRegistry()
        registry.register(testTool("search", schema = echoSchema)).getOrThrow()

        assertFailureCode(
            AiErrorCode.MISSING_TOOL_ARGUMENT,
            registry.execute(AiToolCall("c1", "search", "{}")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_ARGUMENTS,
            registry.execute(AiToolCall("c1", "search", """{"q":1}""")),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TOOL_ARGUMENTS,
            registry.execute(AiToolCall("c1", "search", """{"q":"ok","n":"many"}""")),
        )
    }

    @Test
    fun `parsed arguments reach the handler in JSON order`() = runBlocking {
        var captured: Map<String, JsonNode>? = null
        val registry = AiToolRegistry()
        registry.register(
            testTool("search", schema = echoSchema) { args ->
                captured = args
                Result.Success(TextNode.valueOf("ok"))
            },
        ).getOrThrow()

        val result = registry.execute(
            AiToolCall("c1", "search", """{"q":"hello","n":3}"""),
        )

        assertEquals("ok", result.getOrThrow().textValue())
        assertEquals(listOf("q", "n"), captured?.keys?.toList())
        assertEquals("hello", captured?.get("q")?.textValue())
        assertEquals(3, captured?.get("n")?.intValue())
    }

    @Test
    fun `handler failures and exceptions surface as one stable code`() = runBlocking {
        val registry = AiToolRegistry()
        registry.register(
            testTool("fails") {
                Result.Failure(IllegalStateException("boom"))
            },
        ).getOrThrow()
        registry.register(
            testTool("throws") {
                throw IllegalStateException("thrown")
            },
        ).getOrThrow()

        assertFailureCode(
            AiErrorCode.TOOL_HANDLER_FAILED,
            registry.execute(AiToolCall("c1", "fails", "{}")),
        )
        assertFailureCode(
            AiErrorCode.TOOL_HANDLER_FAILED,
            registry.execute(AiToolCall("c2", "throws", "{}")),
        )
    }

    @Test
    fun `tool call validation covers ids names duplicates and caps`() {
        val registry = AiToolRegistry(maxCallsPerResponse = 1)
        registry.register(testTool("echo")).getOrThrow()

        assertFailureCode(
            AiErrorCode.TOO_MANY_TOOL_CALLS,
            registry.validateCalls(
                listOf(
                    AiToolCall("c1", "echo", "{}"),
                    AiToolCall("c2", "echo", "{}"),
                ),
            ),
        )
        assertFailureCode(
            AiErrorCode.MISSING_TOOL_CALL_ID,
            registry.validateCalls(listOf(AiToolCall("", "echo", "{}"))),
        )
        assertFailureCode(
            AiErrorCode.MISSING_TOOL_CALL_NAME,
            registry.validateCalls(listOf(AiToolCall("c1", "", "{}"))),
        )
        assertFailureCode(
            AiErrorCode.UNKNOWN_TOOL,
            registry.validateCalls(listOf(AiToolCall("c1", "missing", "{}"))),
        )

        val duplicateRegistry = AiToolRegistry()
        duplicateRegistry.register(testTool("echo")).getOrThrow()
        assertFailureCode(
            AiErrorCode.DUPLICATE_TOOL_CALL_ID,
            duplicateRegistry.validateCalls(
                listOf(
                    AiToolCall("same", "echo", "{}"),
                    AiToolCall("same", "echo", "{}"),
                ),
            ),
        )
    }

    @Test
    fun `definitions keep registration order`() {
        val registry = AiToolRegistry()
        registry.registerAll(listOf(testTool("first"), testTool("second"))).getOrThrow()

        assertEquals(listOf("first", "second"), registry.definitions().map { it.name })
        assertEquals("second", registry.tool("second")?.name)
    }
}
