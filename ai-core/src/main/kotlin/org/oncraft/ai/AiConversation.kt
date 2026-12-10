package org.oncraft.ai

import org.oncraft.core.errors.Result

/**
 * Deterministic, local token estimator.
 *
 * The layer does not ship a model tokenizer. Estimation is a stable character heuristic:
 * four Unicode code points per token, rounded up, plus a fixed per-message overhead. It is used
 * only for truncation, never for billing or provider limits.
 */
object AiTokenEstimator {
    const val MESSAGE_OVERHEAD_TOKENS: Int = 4

    fun estimateText(text: String): Int {
        if (text.isEmpty()) return 0
        val codePoints = text.codePointCount(0, text.length)
        return (codePoints + 3) / 4
    }

    fun estimateMessage(message: AiMessage): Int =
        estimateText(message.content) +
            estimateText(message.name.orEmpty()) +
            estimateText(message.toolCallId.orEmpty()) +
            MESSAGE_OVERHEAD_TOKENS
}

/**
 * Bounded conversation builder.
 *
 * The system prompt is stored separately and always placed first in [toRequest]. History is
 * bounded by [maxHistoryMessages]; [toRequest] additionally drops the oldest whole messages until
 * the estimated token budget fits. Truncation is deterministic: insertion order is preserved, no
 * wall clock or RNG is consulted, and a leading orphan [AiRole.TOOL] message (one whose assistant
 * tool-call parent was dropped) is removed.
 *
 * The newest non-system message is always retained for a non-empty history. If the system prompt
 * or that newest message alone exceeds [maxEstimatedTokens], [toRequest] fails with
 * [AiErrorCode.CONVERSATION_TOO_LARGE] instead of silently sending an empty or partial request.
 *
 * Instances are mutable and not thread-safe. Use one conversation per agent/session.
 */
class AiConversation(
    val systemPrompt: String? = DEFAULT_SYSTEM_PROMPT,
    val maxHistoryMessages: Int = DEFAULT_MAX_HISTORY_MESSAGES,
    val maxEstimatedTokens: Int = DEFAULT_MAX_ESTIMATED_TOKENS,
    initialMessages: List<AiMessage> = emptyList(),
) {
    private val history = ArrayDeque<AiMessage>()

    init {
        require(maxHistoryMessages >= 1) {
            "maxHistoryMessages must be >= 1, got $maxHistoryMessages"
        }
        require(maxEstimatedTokens >= 1) {
            "maxEstimatedTokens must be >= 1, got $maxEstimatedTokens"
        }
        initialMessages.forEach { history.addLast(it) }
        trimByCount()
    }

    /** Appends [message], then enforces the message-count bound. Returns `this` for chaining. */
    fun append(message: AiMessage): AiConversation {
        history.addLast(message)
        trimByCount()
        return this
    }

    /** Appends [messages] in order. Returns `this` for chaining. */
    fun appendAll(messages: List<AiMessage>): AiConversation {
        messages.forEach { append(it) }
        return this
    }

    /** Immutable snapshot of retained history, without the system prompt. */
    fun messages(): List<AiMessage> = history.toList()

    /**
     * Builds a provider-neutral request with the system prompt first and a deterministically
     * truncated history. Returns [AiErrorCode.CONVERSATION_TOO_LARGE] when even the protected
     * system prompt or newest message cannot fit.
     */
    fun toRequest(
        model: String? = null,
        tools: List<AiToolDefinition> = emptyList(),
        temperature: Double? = null,
        maxTokens: Int? = null,
    ): Result<AiRequest> {
        if (temperature != null && (!temperature.isFinite() || temperature < 0.0 || temperature > 2.0)) {
            return aiFailure(
                AiErrorCode.INVALID_TEMPERATURE,
                "temperature must be finite and within 0.0..2.0, got $temperature",
            )
        }
        if (maxTokens != null && maxTokens < 1) {
            return aiFailure(
                AiErrorCode.INVALID_MAX_TOKENS,
                "maxTokens must be >= 1, got $maxTokens",
            )
        }

        val system = systemPrompt?.takeIf { it.isNotBlank() }
        val systemTokens = system?.let {
            AiTokenEstimator.estimateText(it) + AiTokenEstimator.MESSAGE_OVERHEAD_TOKENS
        } ?: 0
        if (systemTokens > maxEstimatedTokens) {
            return aiFailure(
                AiErrorCode.CONVERSATION_TOO_LARGE,
                "System prompt needs ~$systemTokens tokens, budget is $maxEstimatedTokens",
            )
        }

        val retained = ArrayDeque(history)
        trimLeadingToolMessages(retained)
        var total = systemTokens + retained.sumOf(AiTokenEstimator::estimateMessage)

        while (total > maxEstimatedTokens && retained.size > 1) {
            retained.removeFirst()
            trimLeadingToolMessages(retained)
            total = systemTokens + retained.sumOf(AiTokenEstimator::estimateMessage)
        }

        if (total > maxEstimatedTokens) {
            val newest = retained.firstOrNull()
            val detail = if (newest == null) {
                "no history fits"
            } else {
                "newest ${newest.role} message needs " +
                    "~${AiTokenEstimator.estimateMessage(newest)} tokens"
            }
            return aiFailure(
                AiErrorCode.CONVERSATION_TOO_LARGE,
                "Conversation needs ~$total tokens, budget is $maxEstimatedTokens ($detail)",
            )
        }

        val messages = ArrayList<AiMessage>(retained.size + if (system == null) 0 else 1)
        if (system != null) {
            messages += AiMessage(AiRole.SYSTEM, system)
        }
        retained.forEach { messages += it }

        return Result.Success(
            AiRequest(
                model = model,
                messages = messages,
                tools = tools,
                temperature = temperature,
                maxTokens = maxTokens,
            ),
        )
    }

    private fun trimByCount() {
        while (history.size > maxHistoryMessages) {
            history.removeFirst()
        }
        trimLeadingToolMessages(history)
    }

    private fun trimLeadingToolMessages(queue: ArrayDeque<AiMessage>) {
        while (queue.isNotEmpty() && queue.first().role == AiRole.TOOL) {
            queue.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_MAX_HISTORY_MESSAGES: Int = 32
        const val DEFAULT_MAX_ESTIMATED_TOKENS: Int = 4096

        /** Safe default prompt. Contains no secrets, user data or provider-specific instructions. */
        const val DEFAULT_SYSTEM_PROMPT: String =
            "You are the onboard AI of a spacecraft. Be concise. " +
                "Use the provided tools when needed and never invent game state that a tool did not return."
    }
}
