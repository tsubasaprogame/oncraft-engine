package org.oncraft.ai

import org.oncraft.core.errors.Result
import java.util.Locale

/** One ordered, synchronous, deterministic fallback rule. */
interface DeterministicRule {
    /** Stable rule identifier for diagnostics/tests. */
    val id: String

    /** True when this rule handles the trimmed, lower-cased last user message. */
    fun matches(normalizedUserText: String, request: AiRequest): Boolean

    /** Deterministic response text. Must not consult a clock, RNG or network. */
    fun respond(normalizedUserText: String, request: AiRequest): String
}

/**
 * Keyword rule that matches whole words for single tokens and substrings for phrases.
 * Rules are evaluated in list order by [DeterministicAiRuntime].
 */
class KeywordDeterministicRule(
    override val id: String,
    private val keywords: List<String>,
    private val response: (AiRequest) -> String,
) : DeterministicRule {
    init {
        require(id.isNotBlank()) { "Rule id must not be blank" }
        require(keywords.isNotEmpty()) { "Rule '$id' needs at least one keyword" }
        require(keywords.all { it.isNotBlank() }) { "Rule '$id' has a blank keyword" }
    }

    override fun matches(normalizedUserText: String, request: AiRequest): Boolean =
        keywords.any { keyword ->
            if (keyword.contains(' ')) {
                normalizedUserText.contains(keyword)
            } else {
                containsWholeWord(normalizedUserText, keyword)
            }
        }

    override fun respond(normalizedUserText: String, request: AiRequest): String =
        response(request)
}

/**
 * Offline, rule-based [AiRuntime].
 *
 * This is the always-available fallback: it never opens a socket, never reads a clock/RNG and
 * returns one fixed response for the same request. Default rules cover readiness, help, ship
 * status and greetings; anything else gets a neutral acknowledgement. The rules are an extension
 * point for game-specific deterministic dialogue.
 */
class DeterministicAiRuntime(
    private val rules: List<DeterministicRule> = DeterministicAiRules.defaults(),
) : AiRuntime {
    override suspend fun complete(request: AiRequest): Result<AiResponse> {
        val userText = request.messages
            .asReversed()
            .firstOrNull { it.role == AiRole.USER }
            ?.content
            .orEmpty()
        val normalized = userText.trim().lowercase(Locale.ROOT)
        val rule = rules.firstOrNull { it.matches(normalized, request) }
        val content = rule?.respond(normalized, request) ?: DeterministicAiRules.FALLBACK
        return Result.Success(
            AiResponse(
                content = content,
                toolCalls = emptyList(),
                finishReason = AiFinishReason.STOP,
            ),
        )
    }
}

/** Default deterministic rules and their stable response texts. */
object DeterministicAiRules {
    const val READY: String = "Ready, captain."
    const val GREETING: String = "Hello, captain."
    const val STATUS: String = "All systems nominal."
    const val FALLBACK: String = "Acknowledged."

    fun defaults(): List<DeterministicRule> = listOf(
        BlankInputRule,
        KeywordDeterministicRule(
            id = "help",
            keywords = listOf("help", "what can you do", "commands", "tools"),
            response = ::helpReply,
        ),
        KeywordDeterministicRule(
            id = "status",
            keywords = listOf("status", "systems", "report"),
            response = { _ -> STATUS },
        ),
        KeywordDeterministicRule(
            id = "greeting",
            keywords = listOf("hello", "hi", "hey", "greetings"),
            response = { _ -> GREETING },
        ),
    )

    private fun helpReply(request: AiRequest): String {
        val names = request.tools.map { it.name }
        return if (names.isEmpty()) {
            "I can help with ship status and navigation."
        } else {
            "I can help with ship status and navigation. " +
                "Available tools: ${names.joinToString(", ")}."
        }
    }

    private object BlankInputRule : DeterministicRule {
        override val id: String = "ready"

        override fun matches(normalizedUserText: String, request: AiRequest): Boolean =
            normalizedUserText.isBlank()

        override fun respond(normalizedUserText: String, request: AiRequest): String = READY
    }
}

private fun containsWholeWord(text: String, word: String): Boolean {
    var index = text.indexOf(word)
    while (index >= 0) {
        val beforeIsBoundary = index == 0 || !text[index - 1].isLetterOrDigit()
        val end = index + word.length
        val afterIsBoundary = end == text.length || !text[end].isLetterOrDigit()
        if (beforeIsBoundary && afterIsBoundary) return true
        index = text.indexOf(word, index + 1)
    }
    return false
}
