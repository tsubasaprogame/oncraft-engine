package org.oncraft.ai.openai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.oncraft.ai.AiRequest
import org.oncraft.ai.AiResponse
import org.oncraft.ai.AiRuntime
import org.oncraft.core.errors.Result
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.util.concurrent.CompletionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [AiRuntime] backed by the OpenAI-compatible Chat Completions HTTP API.
 *
 * The adapter uses only `java.net.http.HttpClient`; it has no third-party HTTP or JSON-mapping
 * dependency beyond what `:ai-core` already exposes. Redirects are disabled, the request body is
 * produced deterministically, and no API key is ever logged.
 *
 * `complete` performs one POST to `.../chat/completions`. `stream` performs the same POST with
 * `"stream":true`, parses server-sent events and returns the same final [AiResponse] that
 * `complete` would have produced. Streaming requires the endpoint to terminate the stream with
 * `data: [DONE]`; an EOF before that marker is treated as an incomplete response.
 *
 * `requestTimeout` bounds the whole exchange, including streaming, and is also set as the JDK
 * request timeout. `connectTimeout` is applied only when this class creates the [HttpClient]; a
 * caller-supplied client owns its connect timeout. Coroutine cancellation cancels the future and
 * closes the response body. There are no automatic retries.
 */
class OpenAiRuntime(
    val config: OpenAiConfig,
    httpClient: HttpClient? = null,
) : AiRuntime {
    private val client: HttpClient = httpClient ?: HttpClient.newBuilder()
        .connectTimeout(config.connectTimeout)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    override suspend fun complete(request: AiRequest): Result<AiResponse> =
        execute(
            request = request,
            assistantToolCalls = emptyList(),
            stream = false,
            onDelta = null,
        )

    /**
     * Completion variant that can replay assistant tool-call history which [AiRequest] cannot
     * represent. See [OpenAiAssistantToolCalls].
     */
    suspend fun complete(
        request: AiRequest,
        assistantToolCalls: List<OpenAiAssistantToolCalls>,
    ): Result<AiResponse> = execute(
        request = request,
        assistantToolCalls = assistantToolCalls,
        stream = false,
        onDelta = null,
    )

    override suspend fun stream(
        request: AiRequest,
        onDelta: (String) -> Unit,
    ): Result<AiResponse> = execute(
        request = request,
        assistantToolCalls = emptyList(),
        stream = true,
        onDelta = onDelta,
    )

    /** Streaming variant with assistant tool-call history. See [OpenAiAssistantToolCalls]. */
    suspend fun stream(
        request: AiRequest,
        assistantToolCalls: List<OpenAiAssistantToolCalls>,
        onDelta: (String) -> Unit,
    ): Result<AiResponse> = execute(
        request = request,
        assistantToolCalls = assistantToolCalls,
        stream = true,
        onDelta = onDelta,
    )

    private suspend fun execute(
        request: AiRequest,
        assistantToolCalls: List<OpenAiAssistantToolCalls>,
        stream: Boolean,
        onDelta: ((String) -> Unit)?,
    ): Result<AiResponse> {
        val prepared = try {
            OpenAiRequestEncoder(config).encode(request, stream, assistantToolCalls)
        } catch (e: OpenAiException) {
            return Result.Failure(e)
        }

        return try {
            withTimeout(config.requestTimeout.toMillis()) {
                if (stream) {
                    val callback = onDelta
                        ?: invalidRequest("onDelta is required for streaming")
                    performStream(prepared, callback)
                } else {
                    performComplete(prepared)
                }
            }
        } catch (e: TimeoutCancellationException) {
            // Distinguish our exchange budget from an outer caller timeout. An outer timeout has
            // already cancelled the caller context and must propagate unchanged.
            if (!currentCoroutineContext().isActive) throw e
            Result.Failure(
                OpenAiException(
                    code = OpenAiErrorCode.TIMEOUT,
                    message = "OpenAI request exceeded ${config.requestTimeout}",
                    cause = e,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenAiException) {
            Result.Failure(e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Result.Failure(
                OpenAiException(
                    code = OpenAiErrorCode.CANCELLED,
                    message = "OpenAI request was cancelled",
                    cause = e,
                ),
            )
        } catch (e: Exception) {
            Result.Failure(
                OpenAiException(
                    code = OpenAiErrorCode.HTTP_ERROR,
                    message = "OpenAI transport failed: ${e::class.simpleName}",
                    cause = e,
                ),
            )
        }
    }

    private suspend fun performComplete(prepared: PreparedOpenAiRequest): Result<AiResponse> {
        val response = send(prepared)
        if (response.statusCode() !in 200..299) {
            runCatching { response.body().close() }
            throw statusException(response.statusCode())
        }

        val bytes = try {
            withContext(Dispatchers.IO) {
                withBodyClosedOnCancellation(response.body()) {
                    readBounded(response.body(), config.maxResponseBytes)
                }
            }
        } catch (e: BodyLimitException) {
            throw OpenAiException(
                code = OpenAiErrorCode.INVALID_RESPONSE,
                message = "OpenAI response body exceeds ${config.maxResponseBytes} bytes",
            )
        }
        return Result.Success(OpenAiResponseMapper(config).parse(bytes))
    }

    private suspend fun performStream(
        prepared: PreparedOpenAiRequest,
        onDelta: (String) -> Unit,
    ): Result<AiResponse> {
        val response = send(prepared)
        if (response.statusCode() !in 200..299) {
            runCatching { response.body().close() }
            throw statusException(response.statusCode())
        }

        val accumulator = OpenAiStreamAccumulator(config)
        try {
            withContext(Dispatchers.IO) {
                withBodyClosedOnCancellation(response.body()) {
                    readSse(
                        body = response.body(),
                        limit = config.maxResponseBytes,
                        accumulator = accumulator,
                        onDelta = onDelta,
                    )
                }
            }
        } catch (e: BodyLimitException) {
            throw OpenAiException(
                code = OpenAiErrorCode.INVALID_RESPONSE,
                message = "OpenAI stream exceeds ${config.maxResponseBytes} bytes",
            )
        }
        return Result.Success(accumulator.finish())
    }

    private suspend fun send(prepared: PreparedOpenAiRequest): HttpResponse<InputStream> {
        val builder = HttpRequest.newBuilder(config.endpoint)
            .timeout(config.requestTimeout)
            .header("Content-Type", "application/json")
            .header("Accept", if (prepared.stream) "text/event-stream" else "application/json")
            .header("User-Agent", "oncraft-ai-openai")
            .POST(HttpRequest.BodyPublishers.ofString(prepared.body, Charsets.UTF_8))
        config.effectiveApiKey?.let { key ->
            builder.header("Authorization", "Bearer $key")
        }
        val request = builder.build()

        return suspendCancellableCoroutine { continuation ->
            val future = try {
                client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
            } catch (e: Exception) {
                continuation.resumeWithException(e)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { response, error ->
                if (!continuation.isActive) {
                    if (response != null) runCatching { response.body().close() }
                    return@whenComplete
                }
                if (error != null) {
                    continuation.resumeWithException(transportException(error))
                } else {
                    continuation.resume(response)
                }
            }
        }
    }

    private suspend fun <T> withBodyClosedOnCancellation(
        body: InputStream,
        block: () -> T,
    ): T = coroutineScope {
        // A job-completion handler is too late for a coroutine blocked in InputStream.read;
        // it only runs once the block returns. A child awaiting cancellation closes the body
        // immediately, which unblocks the reader.
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                runCatching { body.close() }
            }
        }
        try {
            body.use { block() }
        } finally {
            closer.cancel()
        }
    }

    private fun readBounded(body: InputStream, limit: Int): ByteArray =
        BoundedInputStream(body, limit).use { it.readBytes() }

    private fun readSse(
        body: InputStream,
        limit: Int,
        accumulator: OpenAiStreamAccumulator,
        onDelta: (String) -> Unit,
    ) {
        val reader = BufferedReader(InputStreamReader(BoundedInputStream(body, limit), Charsets.UTF_8))
        val pending = StringBuilder()
        var hasPending = false

        fun dispatch() {
            if (!hasPending) return
            val data = pending.toString()
            pending.setLength(0)
            hasPending = false
            if (data.trim() == "[DONE]") {
                accumulator.markDone()
                return
            }
            if (data.isBlank()) return
            accumulator.accept(data, onDelta)
        }

        try {
            while (!accumulator.done) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) {
                    dispatch()
                    continue
                }
                if (line.startsWith(":")) continue

                val colon = line.indexOf(':')
                val field = if (colon < 0) line else line.substring(0, colon)
                val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
                if (field == "data") {
                    if (hasPending) pending.append('\n')
                    pending.append(value)
                    hasPending = true
                }
                // event:, id:, retry: and unknown fields are ignored, as are comment lines.
            }
            if (!accumulator.done) dispatch()
        } finally {
            runCatching { reader.close() }
        }
    }

    private fun transportException(error: Throwable): Throwable {
        val cause = if (error is CompletionException && error.cause != null) {
            error.cause!!
        } else {
            error
        }
        return when (cause) {
            is HttpConnectTimeoutException -> OpenAiException(
                code = OpenAiErrorCode.TIMEOUT,
                message = "OpenAI connection timed out",
                cause = cause,
            )
            is HttpTimeoutException -> OpenAiException(
                code = OpenAiErrorCode.TIMEOUT,
                message = "OpenAI request timed out",
                cause = cause,
            )
            is InterruptedException -> {
                OpenAiException(
                    code = OpenAiErrorCode.CANCELLED,
                    message = "OpenAI request was cancelled",
                    cause = cause,
                )
            }
            is CancellationException -> cause
            is IOException -> OpenAiException(
                code = OpenAiErrorCode.HTTP_ERROR,
                message = "OpenAI transport failed: ${cause::class.simpleName}",
                cause = cause,
            )
            else -> OpenAiException(
                code = OpenAiErrorCode.HTTP_ERROR,
                message = "OpenAI transport failed: ${cause::class.simpleName}",
                cause = cause,
            )
        }
    }
}

private class BodyLimitException(limit: Int) : IOException("body exceeds $limit bytes")

private class BoundedInputStream(
    private val delegate: InputStream,
    private val limit: Int,
) : FilterInputStream(delegate) {
    private var count = 0

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) {
            count++
            if (count > limit) throw BodyLimitException(limit)
        }
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = super.read(buffer, offset, length)
        if (read > 0) {
            count += read
            if (count > limit) throw BodyLimitException(limit)
        }
        return read
    }
}
