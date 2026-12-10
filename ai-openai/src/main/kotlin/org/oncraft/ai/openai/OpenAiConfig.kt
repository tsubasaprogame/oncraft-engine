package org.oncraft.ai.openai

import org.oncraft.ai.AiToolRegistry
import java.net.URI
import java.time.Duration

/**
 * Configuration for the OpenAI-compatible Chat Completions adapter.
 *
 * [baseUrl] is the API root (for example `https://api.openai.com/v1` or
 * `http://localhost:11434/v1`). The adapter appends `/chat/completions` once; a URL that already
 * ends with `/chat/completions` is used as-is. Query strings, fragments and embedded credentials
 * are rejected so endpoint resolution stays deterministic and secrets never live in URLs.
 *
 * A blank [apiKey] is accepted only for loopback endpoints (`localhost`, `127.0.0.0/8`, `::1`).
 * For a remote endpoint a blank key fails at request time with
 * [OpenAiErrorCode.MISSING_API_KEY]. A configured key is sent as `Authorization: Bearer ...` and
 * is never logged. [toString] redacts it.
 *
 * Construction throws [OpenAiException] with [OpenAiErrorCode.INVALID_CONFIG] for invalid values.
 * The adapter performs no I/O while validating configuration.
 */
data class OpenAiConfig(
    val baseUrl: String,
    val apiKey: String? = null,
    val model: String,
    val requestTimeout: Duration = DEFAULT_REQUEST_TIMEOUT,
    val connectTimeout: Duration = DEFAULT_CONNECT_TIMEOUT,
    val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    val maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS,
) {
    /** Fully resolved `.../chat/completions` endpoint. */
    val endpoint: URI = resolveEndpoint(baseUrl)

    /** True when the endpoint host is a literal loopback address. */
    val loopbackEndpoint: Boolean = isLoopbackHost(endpoint.host)

    /** Trimmed key, or `null` when blank. Never include this value in logs. */
    internal val effectiveApiKey: String? = apiKey?.trim()?.takeIf { it.isNotEmpty() }

    init {
        if (model.isBlank()) invalidConfig("model must not be blank")
        if (requestTimeout.isZero || requestTimeout.isNegative || requestTimeout.toMillis() < 1) {
            invalidConfig("requestTimeout must be positive and at least 1 ms")
        }
        if (connectTimeout.isZero || connectTimeout.isNegative || connectTimeout.toMillis() < 1) {
            invalidConfig("connectTimeout must be positive and at least 1 ms")
        }
        if (maxResponseBytes < 1) invalidConfig("maxResponseBytes must be >= 1")
        if (maxToolCalls < 1) invalidConfig("maxToolCalls must be >= 1")
        val key = effectiveApiKey
        if (key != null && key.any { it.isISOControl() }) {
            invalidConfig("apiKey must not contain control characters")
        }
    }

    /** Redacts the key so accidental logging cannot leak it. */
    override fun toString(): String =
        "OpenAiConfig(" +
            "baseUrl='$baseUrl', " +
            "model='$model', " +
            "apiKey=${if (effectiveApiKey == null) "<absent>" else "<redacted>"}, " +
            "requestTimeout=$requestTimeout, " +
            "connectTimeout=$connectTimeout, " +
            "maxResponseBytes=$maxResponseBytes, " +
            "maxToolCalls=$maxToolCalls" +
            ")"

    companion object {
        val DEFAULT_REQUEST_TIMEOUT: Duration = Duration.ofSeconds(60)
        val DEFAULT_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
        const val DEFAULT_MAX_RESPONSE_BYTES: Int = 4 * 1024 * 1024
        const val DEFAULT_MAX_TOOL_CALLS: Int = AiToolRegistry.DEFAULT_MAX_CALLS_PER_RESPONSE

        private val LOOPBACK_V4 = Regex("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")

        private fun resolveEndpoint(baseUrl: String): URI {
            val trimmed = baseUrl.trim()
            if (trimmed.isEmpty()) invalidConfig("baseUrl must not be blank")
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                invalidConfig("baseUrl is not a valid URI")
            }
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                invalidConfig("baseUrl scheme must be http or https")
            }
            if (uri.host.isNullOrBlank()) invalidConfig("baseUrl must include a host")
            if (!uri.userInfo.isNullOrEmpty()) {
                invalidConfig("baseUrl must not contain embedded credentials")
            }
            if (uri.rawQuery != null) invalidConfig("baseUrl must not contain a query string")
            if (uri.rawFragment != null) invalidConfig("baseUrl must not contain a fragment")

            val withoutTrailing = trimmed.trimEnd('/')
            val resolved = if (withoutTrailing.endsWith("/chat/completions")) {
                withoutTrailing
            } else {
                "$withoutTrailing/chat/completions"
            }
            return try {
                URI(resolved)
            } catch (e: Exception) {
                invalidConfig("baseUrl could not be resolved to an endpoint")
            }
        }

        private fun isLoopbackHost(host: String?): Boolean {
            val normalized = host?.lowercase()?.removeSurrounding("[", "]") ?: return false
            return normalized == "localhost" ||
                normalized == "::1" ||
                LOOPBACK_V4.matches(normalized)
        }
    }
}
