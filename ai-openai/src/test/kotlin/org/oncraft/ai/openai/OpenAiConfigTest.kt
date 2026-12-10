package org.oncraft.ai.openai

import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiConfigTest {

    @Test
    fun `constructor order is base url api key model`() {
        val config = OpenAiConfig("http://localhost:1234/v1", "sk-test", "test-model")

        assertEquals("sk-test", config.apiKey)
        assertEquals("test-model", config.model)
    }

    @Test
    fun `base url resolves the chat completions endpoint once`() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiConfig("https://api.openai.com/v1", model = "gpt").endpoint.toString(),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiConfig("https://api.openai.com/v1/", model = "gpt").endpoint.toString(),
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            OpenAiConfig("http://localhost:11434/v1", model = "llama").endpoint.toString(),
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            OpenAiConfig(
                "http://localhost:11434/v1/chat/completions",
                model = "llama",
            ).endpoint.toString(),
        )
        assertEquals(
            "http://localhost:11434/chat/completions",
            OpenAiConfig("http://localhost:11434/", model = "llama").endpoint.toString(),
        )
    }

    @Test
    fun `invalid base urls fail with invalid config`() {
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("ftp://example.com/v1", model = "m")
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("https://example.com/v1?api-version=1", model = "m")
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("https://example.com/v1#fragment", model = "m")
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("https://user:password@example.com/v1", model = "m")
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("not a url", model = "m")
        }
    }

    @Test
    fun `model and bounds are validated at construction`() {
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("http://localhost:1234/v1", model = "  ")
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig(
                baseUrl = "http://localhost:1234/v1",
                model = "m",
                requestTimeout = Duration.ZERO,
            )
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig(
                baseUrl = "http://localhost:1234/v1",
                model = "m",
                connectTimeout = Duration.ofMillis(-1),
            )
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("http://localhost:1234/v1", model = "m", maxResponseBytes = 0)
        }
        assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("http://localhost:1234/v1", model = "m", maxToolCalls = 0)
        }
    }

    @Test
    fun `loopback endpoints are detected without dns`() {
        assertTrue(OpenAiConfig("http://localhost:1234/v1", model = "m").loopbackEndpoint)
        assertTrue(OpenAiConfig("http://127.0.0.1:1234/v1", model = "m").loopbackEndpoint)
        assertTrue(OpenAiConfig("http://127.9.8.7:1234/v1", model = "m").loopbackEndpoint)
        assertTrue(OpenAiConfig("http://[::1]:1234/v1", model = "m").loopbackEndpoint)
        assertFalse(OpenAiConfig("https://api.example.com/v1", model = "m").loopbackEndpoint)
    }

    @Test
    fun `blank api key remains absent and is allowed for loopback`() {
        val local = OpenAiConfig("http://localhost:1234/v1", apiKey = "   ", model = "m")
        assertNull(local.effectiveApiKey)

        val remote = OpenAiConfig("https://api.example.com/v1", apiKey = "", model = "m")
        assertNull(remote.effectiveApiKey)
    }

    @Test
    fun `api key with control characters is rejected without echoing it`() {
        val key = "sk-secret\nInjected: yes"
        val exception = assertOpenAiCode(OpenAiErrorCode.INVALID_CONFIG) {
            OpenAiConfig("http://localhost:1234/v1", apiKey = key, model = "m")
        }
        assertFalse(exception.message.orEmpty().contains("sk-secret"))
        assertFalse(exception.message.orEmpty().contains("Injected"))
    }

    @Test
    fun `to string redacts the api key`() {
        val config = OpenAiConfig(
            baseUrl = "http://localhost:1234/v1",
            apiKey = "sk-live-super-secret",
            model = "m",
        )

        val rendered = config.toString()

        assertFalse(rendered.contains("sk-live-super-secret"))
        assertTrue(rendered.contains("<redacted>"))
        assertEquals(
            "<absent>",
            OpenAiConfig("http://localhost:1234/v1", model = "m").toString()
                .substringAfter("apiKey=")
                .substringBefore(","),
        )
    }
}
