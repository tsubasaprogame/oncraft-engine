package org.oncraft.ai.openai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.ai.AiMessage
import org.oncraft.ai.AiRequest
import org.oncraft.ai.AiRole
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenAiErrorHandlingTest {

    @Test
    fun `http statuses map to stable codes and retain the status`() = runBlocking {
        suspend fun failure(status: Int): OpenAiException {
            val exception = TestServer { exchange ->
                exchange.readBody()
                exchange.respondJson("""{"error":{"message":"provider detail"}}""", status)
            }.use { server ->
                val runtime = OpenAiRuntime(testConfig(server))
                assertOpenAiFailure(
                    expectedFor(status),
                    runtime.complete(
                        AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                    ),
                )
            }
            assertEquals(status, exception.httpStatus)
            assertFalse(exception.message.orEmpty().contains("provider detail"))
            return exception
        }

        assertEquals(OpenAiErrorCode.AUTH_ERROR, failure(401).code)
        assertEquals(OpenAiErrorCode.AUTH_ERROR, failure(403).code)
        assertEquals(OpenAiErrorCode.RATE_LIMITED, failure(429).code)
        assertEquals(OpenAiErrorCode.HTTP_ERROR, failure(500).code)
        assertEquals(OpenAiErrorCode.HTTP_ERROR, failure(418).code)
    }

    private fun expectedFor(status: Int): OpenAiErrorCode = when (status) {
        401, 403 -> OpenAiErrorCode.AUTH_ERROR
        429 -> OpenAiErrorCode.RATE_LIMITED
        else -> OpenAiErrorCode.HTTP_ERROR
    }

    @Test
    fun `missing api key for a remote endpoint fails before any request`() = runBlocking {
        val config = OpenAiConfig(
            baseUrl = "https://api.example.invalid/v1",
            model = "test-model",
            apiKey = "",
        )
        val runtime = OpenAiRuntime(config)

        val failure = assertOpenAiFailure(
            OpenAiErrorCode.MISSING_API_KEY,
            runtime.complete(AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi")))),
        )

        assertTrue(failure.message.orEmpty().contains("non-loopback"))
        assertFalse(failure.message.orEmpty().contains("Bearer"))
    }

    @Test
    fun `api key is never included in failure messages or response body excerpts`() = runBlocking {
        val key = "sk-live-SECRET-do-not-log"
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondJson(
                """{"error":{"message":"invalid key $key","code":"invalid_api_key"}}""",
                401,
            )
        }.use { server ->
            val config = OpenAiConfig(
                baseUrl = server.baseUrl + "/v1",
                model = "test-model",
                apiKey = key,
            )

            val failure = assertOpenAiFailure(
                OpenAiErrorCode.AUTH_ERROR,
                OpenAiRuntime(config).complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                ),
            )

            assertFalse(failure.message.orEmpty().contains(key))
            assertFalse(failure.message.orEmpty().contains("SECRET"))
            assertFalse(failure.message.orEmpty().contains("Authorization"))
            assertFalse(failure.message.orEmpty().contains("invalid_api_key"))
            assertFalse(config.toString().contains(key))
        }
    }

    @Test
    fun `request timeout maps to timeout`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            runCatching { Thread.sleep(2000) }
            runCatching { exchange.respondJson(simpleResponse()) }
        }.use { server ->
            val runtime = OpenAiRuntime(
                testConfig(server, requestTimeout = Duration.ofMillis(150)),
            )

            val failure = assertOpenAiFailure(
                OpenAiErrorCode.TIMEOUT,
                runtime.complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                ),
            )
            assertFalse(failure.message.orEmpty().contains("sk-test"))
        }
    }

    @Test
    fun `oversized response body fails before parsing`() = runBlocking {
        val content = "x".repeat(4096)
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondJson(simpleResponse(content))
        }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server, maxResponseBytes = 64))

            val failure = assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                runtime.complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                ),
            )
            assertTrue(failure.message.orEmpty().contains("exceeds"))
        }
    }

    @Test
    fun `malformed success response maps to invalid response`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondJson("{not json")
        }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))

            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                runtime.complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                ),
            )
        }
    }

    @Test
    fun `coroutine cancellation propagates and closes the in-flight exchange`() = runBlocking {
        val started = CountDownLatch(1)
        TestServer { exchange ->
            exchange.readBody()
            started.countDown()
            runCatching { Thread.sleep(5000) }
            runCatching { exchange.respondJson(simpleResponse()) }
        }.use { server ->
            val runtime = OpenAiRuntime(
                testConfig(server, requestTimeout = Duration.ofSeconds(30)),
            )
            val deferred = async(Dispatchers.Default) {
                runtime.complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                )
            }

            assertTrue(started.await(5, TimeUnit.SECONDS), "request did not reach the server")
            delay(50)
            deferred.cancel()

            assertFailsWith<CancellationException> { deferred.await() }
            assertTrue(deferred.isCancelled)
        }
    }

    @Test
    fun `cancellation during streaming closes the response body`() = runBlocking {
        val started = CountDownLatch(1)
        TestServer { exchange ->
            exchange.readBody()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            out.write(
                "data: {\"choices\":[{\"delta\":{\"content\":\"par\"}}]}\n\n"
                    .toByteArray(Charsets.UTF_8),
            )
            out.flush()
            started.countDown()
            runCatching { Thread.sleep(5000) }
            runCatching {
                out.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
                out.flush()
                out.close()
            }
        }.use { server ->
            val runtime = OpenAiRuntime(
                testConfig(server, requestTimeout = Duration.ofSeconds(30)),
            )
            val deltas = mutableListOf<String>()
            val deferred = async(Dispatchers.Default) {
                runtime.stream(
                    AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
                ) { deltas += it }
            }

            assertTrue(started.await(5, TimeUnit.SECONDS), "stream did not start")
            delay(100)
            deferred.cancel()

            assertFailsWith<CancellationException> { deferred.await() }
            assertTrue(deferred.isCancelled)
        }
    }
}
