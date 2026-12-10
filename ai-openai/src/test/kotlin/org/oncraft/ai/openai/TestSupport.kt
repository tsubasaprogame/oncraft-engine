package org.oncraft.ai.openai

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.oncraft.core.errors.Result
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

internal class TestServer(
    private val handler: (HttpExchange) -> Unit,
) : AutoCloseable {
    val requests = AtomicInteger()

    private val executor = Executors.newCachedThreadPool()
    private val server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
        0,
    ).apply {
        createContext("/") { exchange ->
            requests.incrementAndGet()
            try {
                handler(exchange)
            } catch (_: IOException) {
                // Client disconnected (timeouts, cancellation); irrelevant to the assertion.
            } finally {
                runCatching { exchange.close() }
            }
        }
        this.executor = executor
        start()
    }

    val baseUrl: String = "http://127.0.0.1:${server.address.port}"

    override fun close() {
        runCatching { server.stop(0) }
        executor.shutdownNow()
    }
}

internal fun HttpExchange.readBody(): String =
    requestBody.use { it.readBytes().toString(StandardCharsets.UTF_8) }

internal fun HttpExchange.respondJson(body: String, status: Int = 200) {
    val bytes = body.toByteArray(StandardCharsets.UTF_8)
    responseHeaders.add("Content-Type", "application/json")
    sendResponseHeaders(status, bytes.size.toLong())
    responseBody.use { it.write(bytes) }
}

internal fun HttpExchange.respondSse(
    payload: String,
    chunkSize: Int = 23,
    delayMs: Long = 1,
) {
    responseHeaders.add("Content-Type", "text/event-stream")
    sendResponseHeaders(200, 0)
    val bytes = payload.toByteArray(StandardCharsets.UTF_8)
    responseBody.use { out ->
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(chunkSize, bytes.size - offset)
            out.write(bytes, offset, length)
            out.flush()
            offset += length
            if (delayMs > 0) Thread.sleep(delayMs)
        }
    }
}

internal fun testConfig(
    server: TestServer,
    model: String = "test-model",
    apiKey: String = "sk-test",
    requestTimeout: Duration = Duration.ofSeconds(5),
    connectTimeout: Duration = Duration.ofSeconds(2),
    maxResponseBytes: Int = 1024 * 1024,
    maxToolCalls: Int = 8,
): OpenAiConfig = OpenAiConfig(
    baseUrl = server.baseUrl + "/v1",
    model = model,
    apiKey = apiKey,
    requestTimeout = requestTimeout,
    connectTimeout = connectTimeout,
    maxResponseBytes = maxResponseBytes,
    maxToolCalls = maxToolCalls,
)

internal fun assertOpenAiFailure(code: OpenAiErrorCode, result: Result<*>): OpenAiException {
    val failure = result as? Result.Failure
        ?: error("Expected failure $code, got $result")
    val exception = failure.error as? OpenAiException
        ?: error("Expected OpenAiException, got ${failure.error}")
    assertEquals(code, exception.code, "Unexpected failure: ${exception.message}")
    return exception
}

internal fun assertOpenAiCode(code: OpenAiErrorCode, block: () -> Unit): OpenAiException {
    val exception = try {
        block()
        error("Expected OpenAiException $code")
    } catch (e: OpenAiException) {
        e
    }
    assertEquals(code, exception.code, "Unexpected failure: ${exception.message}")
    return exception
}

internal fun simpleResponse(content: String = "ok", finishReason: String = "stop"): String =
    """{"choices":[{"message":{"content":"$content"},"finish_reason":"$finishReason"}]}"""

internal fun sse(vararg payloads: String): String = buildString {
    payloads.forEach { payload ->
        append("data: ").append(payload).append("\n\n")
    }
    append("data: [DONE]\n\n")
}
