package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind

class InteractionCommandGate {
    var pendingCommandId: String? = null
        private set

    val hasPending: Boolean
        get() = pendingCommandId != null

    fun begin(commandId: String): Boolean {
        if (hasPending) return false
        pendingCommandId = commandId
        return true
    }

    fun acknowledge(ack: CommandAck) {
        if (pendingCommandId == ack.commandId) pendingCommandId = null
    }
}

class InteractionInputController internal constructor(
    private val commandIds: () -> String,
    private val commandGate: InteractionCommandGate,
) {
    constructor(commandIds: () -> String) : this(commandIds, InteractionCommandGate())

    var focusedChoiceIndex: Int = -1
        private set
    var bodyScroll: Float = 0f
        private set
    var choicesScroll: Float = 0f
        private set
    private var observedNode: String? = null
    private var observedStep: String? = null
    private var contextInitialized = false

    fun sync(
        choices: List<RenderChoice>,
        nodeId: String,
        stepId: String?,
        maxBodyScroll: Float,
        maxChoicesScroll: Float,
    ) {
        val changed = contextInitialized && (observedNode != nodeId || observedStep != stepId)
        if (changed) {
            bodyScroll = 0f
            choicesScroll = 0f
        }
        observedNode = nodeId
        observedStep = stepId
        contextInitialized = true
        bodyScroll = bodyScroll.coerceIn(0f, maxBodyScroll.coerceAtLeast(0f))
        choicesScroll = choicesScroll.coerceIn(0f, maxChoicesScroll.coerceAtLeast(0f))
        if (changed || focusedChoiceIndex !in choices.indices || choices.getOrNull(focusedChoiceIndex)?.enabled != true) {
            focusedChoiceIndex = choices.indexOfFirst { it.enabled }
        }
    }

    fun moveFocus(direction: Int, choices: List<RenderChoice>) {
        val enabled = choices.indices.filter { choices[it].enabled }
        if (enabled.isEmpty()) {
            focusedChoiceIndex = -1
            return
        }
        val current = enabled.indexOf(focusedChoiceIndex).takeIf { it >= 0 } ?: 0
        val steps = direction % enabled.size
        focusedChoiceIndex = enabled[(current + steps + enabled.size) % enabled.size]
    }

    fun activateFocused(
        choices: List<RenderChoice>,
        sessionId: String? = null,
        targetId: String? = null,
    ): RenderCommand? = activate(choices, focusedChoiceIndex, sessionId, targetId)

    fun activateNumber(
        choices: List<RenderChoice>,
        number: Int,
        sessionId: String? = null,
        targetId: String? = null,
    ): RenderCommand? = if (number in 1..9) activate(choices, number - 1, sessionId, targetId) else null

    fun clickChoice(
        choices: List<RenderChoice>,
        index: Int,
        sessionId: String? = null,
        targetId: String? = null,
    ): RenderCommand? = activate(choices, index, sessionId, targetId)

    fun acknowledge(ack: CommandAck) = commandGate.acknowledge(ack)

    fun scrollBody(delta: Float, maxScroll: Float) {
        bodyScroll = (bodyScroll + delta).coerceIn(0f, maxScroll.coerceAtLeast(0f))
    }

    fun scrollChoices(delta: Float, maxScroll: Float) {
        choicesScroll = (choicesScroll + delta).coerceIn(0f, maxScroll.coerceAtLeast(0f))
    }

    fun pageBody(direction: Int, pageSize: Float, maxScroll: Float) = scrollBody(direction * pageSize, maxScroll)

    fun homeBody() {
        bodyScroll = 0f
    }

    fun endBody(maxScroll: Float) {
        bodyScroll = maxScroll.coerceAtLeast(0f)
    }

    fun homeChoices() {
        choicesScroll = 0f
    }

    fun endChoices(maxScroll: Float) {
        choicesScroll = maxScroll.coerceAtLeast(0f)
    }

    fun scrollAt(
        layout: InteractionLayout,
        cursorWindowX: Float,
        cursorWindowY: Float,
        delta: Float,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Boolean {
        if (windowWidth <= 0 || windowHeight <= 0 || framebufferWidth <= 0 || framebufferHeight <= 0) return false
        val scaleX = framebufferWidth.toFloat() / windowWidth
        val scaleY = framebufferHeight.toFloat() / windowHeight
        val x = cursorWindowX * scaleX
        val y = cursorWindowY * scaleY
        return when {
            layout.choicesViewport.contains(x, y) -> {
                scrollChoices(delta, layout.maxChoicesScroll)
                true
            }
            layout.body.contains(x, y) -> {
                scrollBody(delta, layout.maxBodyScroll)
                true
            }
            else -> false
        }
    }

    private fun activate(
        choices: List<RenderChoice>,
        index: Int,
        sessionId: String?,
        targetId: String?,
    ): RenderCommand? {
        if (commandGate.hasPending) return null
        val choice = choices.getOrNull(index) ?: return null
        if (!choice.enabled) return null
        val kind = when {
            !sessionId.isNullOrBlank() -> RenderCommandKind.CHOOSE_DIALOGUE
            !targetId.isNullOrBlank() -> RenderCommandKind.CHOOSE_ACTIVITY
            else -> return null
        }
        focusedChoiceIndex = index
        val commandId = commandIds()
        commandGate.begin(commandId)
        return RenderCommand(
            commandId = commandId,
            kind = kind,
            targetId = if (kind == RenderCommandKind.CHOOSE_ACTIVITY) targetId else null,
            sessionId = if (kind == RenderCommandKind.CHOOSE_DIALOGUE) sessionId else null,
            choiceId = choice.id,
        )
    }
}
