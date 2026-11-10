package org.oncraft.render.lwjgl

import org.lwjgl.glfw.GLFW.GLFW_KEY_1
import org.lwjgl.glfw.GLFW.GLFW_KEY_9
import org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN
import org.lwjgl.glfw.GLFW.GLFW_KEY_END
import org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
import org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
import org.lwjgl.glfw.GLFW.GLFW_KEY_F2
import org.lwjgl.glfw.GLFW.GLFW_KEY_HOME
import org.lwjgl.glfw.GLFW.GLFW_KEY_J
import org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT
import org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN
import org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP
import org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT
import org.lwjgl.glfw.GLFW.GLFW_KEY_TAB
import org.lwjgl.glfw.GLFW.GLFW_KEY_UP
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT
import org.lwjgl.glfw.GLFW.GLFW_PRESS
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot

data class InteractionGlModel(
    val title: String,
    val subtitle: String,
    val status: String,
    val body: String,
    val summaryTitle: String,
    val summaryLines: List<String>,
    val choices: List<RenderChoice>,
    val focusedChoiceIndex: Int = -1,
    val hoveredChoiceIndex: Int = -1,
    val bodyScroll: Float = 0f,
    val choicesScroll: Float = 0f,
    val activityNavigation: Boolean = false,
)

class InteractionModalController(
    commandIds: () -> String,
    initialTheme: UiTheme,
) {
    private val commandGate = InteractionCommandGate()
    private val input = InteractionInputController(commandIds, commandGate)
    private val commandIds = commandIds
    private var theme = initialTheme
    private var activitiesOpen = false
    private var switchToDialogue = false
    private var selectedActivityId: String? = null
    private var currentModel: InteractionGlModel? = null
    private var currentSessionId: String? = null
    private var currentTargetId: String? = null
    private var currentSnapshot: RenderSnapshot? = null
    private var layout: InteractionLayout? = null

    val palette: UiPalette
        get() = UiPalette.forTheme(theme)

    val isActive: Boolean
        get() = currentModel != null

    fun update(snapshot: RenderSnapshot): InteractionGlModel? {
        currentSnapshot = snapshot
        val interaction = snapshot.interaction
        val dialogue = interaction?.dialogue
        if (switchToDialogue && dialogue != null) {
            activitiesOpen = false
            switchToDialogue = false
        }
        val model = when {
            interaction == null -> null
            dialogue != null && !activitiesOpen -> dialogueModel(snapshot)
            activitiesOpen -> activityModel(snapshot)
            else -> null
        }
        currentModel = model
        currentSessionId = dialogue?.sessionId.takeIf { model != null && !activitiesOpen }
        currentTargetId = if (model != null && activitiesOpen) selectedActivityId else null
        if (model == null) {
            layout = null
            return null
        }
        val currentLayout = layout
        input.sync(
            model.choices,
            if (activitiesOpen) selectedActivityId.orEmpty() else "${dialogue?.sessionId}:${dialogue?.body}",
            if (activitiesOpen) selectedActivity(snapshot)?.currentStepId else null,
            currentLayout?.maxBodyScroll ?: 0f,
            currentLayout?.maxChoicesScroll ?: 0f,
        )
        return model.copy(
            focusedChoiceIndex = input.focusedChoiceIndex,
            bodyScroll = input.bodyScroll,
            choicesScroll = input.choicesScroll,
        )
    }

    fun updateLayout(layout: InteractionLayout) {
        this.layout = layout
    }

    fun acknowledge(ack: CommandAck) = commandGate.acknowledge(ack)

    fun onKey(snapshot: RenderSnapshot, key: Int): List<RenderCommand>? {
        if (key == GLFW_KEY_F2) {
            theme = if (theme == UiTheme.DARK) UiTheme.LIGHT else UiTheme.DARK
            return emptyList()
        }
        val interaction = snapshot.interaction
        if (snapshot.location.kind == RenderLocationKind.FACILITY && key == GLFW_KEY_J) {
            if (interaction?.dialogue != null) {
                activitiesOpen = false
                switchToDialogue = false
                return emptyList()
            }
            switchToDialogue = true
            return command(RenderCommandKind.START_HUB_DIALOGUE)
        }
        if (snapshot.location.kind == RenderLocationKind.FACILITY && key == GLFW_KEY_TAB) {
            if (activitiesOpen) {
                if (interaction?.dialogue != null) {
                    activitiesOpen = false
                    return emptyList()
                }
                switchToDialogue = true
                return command(RenderCommandKind.START_HUB_DIALOGUE)
            }
            if (!interaction?.activities.isNullOrEmpty() || interaction?.dialogue != null) {
                activitiesOpen = true
            }
            return emptyList()
        }
        if (key == GLFW_KEY_ESCAPE) {
            if (activitiesOpen) {
                activitiesOpen = false
                switchToDialogue = false
                return emptyList()
            }
            val sessionId = interaction?.dialogue?.sessionId ?: return null
            return command(RenderCommandKind.CLOSE_DIALOGUE, sessionId = sessionId)
        }
        val model = currentModel ?: return null
        val choices = model.choices
        when (key) {
            GLFW_KEY_UP -> input.moveFocus(-1, choices)
            GLFW_KEY_DOWN -> input.moveFocus(1, choices)
            GLFW_KEY_ENTER -> return activate(choices, input.focusedChoiceIndex)
            in GLFW_KEY_1..GLFW_KEY_9 -> return activate(choices, key - GLFW_KEY_1)
            GLFW_KEY_PAGE_UP -> input.pageBody(-1, layout?.body?.height ?: 0f, layout?.maxBodyScroll ?: 0f)
            GLFW_KEY_PAGE_DOWN -> input.pageBody(1, layout?.body?.height ?: 0f, layout?.maxBodyScroll ?: 0f)
            GLFW_KEY_HOME -> input.homeBody()
            GLFW_KEY_END -> input.endBody(layout?.maxBodyScroll ?: 0f)
            GLFW_KEY_LEFT -> selectActivity(snapshot, -1)
            GLFW_KEY_RIGHT -> selectActivity(snapshot, 1)
        }
        return emptyList()
    }

    fun scroll(
        cursorWindowX: Float,
        cursorWindowY: Float,
        delta: Float,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Boolean {
        val currentLayout = layout ?: return false
        if (currentModel == null) return false
        input.scrollAt(
            currentLayout,
            cursorWindowX,
            cursorWindowY,
            delta,
            windowWidth,
            windowHeight,
            framebufferWidth,
            framebufferHeight,
        )
        return true
    }

    fun mouseButton(
        button: Int,
        action: Int,
        cursorWindowX: Float,
        cursorWindowY: Float,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): List<RenderCommand>? {
        val model = currentModel ?: return null
        val currentLayout = layout ?: return emptyList()
        if (button != GLFW_MOUSE_BUTTON_LEFT || action != GLFW_PRESS) return emptyList()
        if (model.activityNavigation) {
            when {
                currentLayout.previousActivityRect.contains(cursorWindowX, cursorWindowY) -> {
                    currentSnapshot?.let { selectActivity(it, -1) }
                    return emptyList()
                }
                currentLayout.nextActivityRect.contains(cursorWindowX, cursorWindowY) -> {
                    currentSnapshot?.let { selectActivity(it, 1) }
                    return emptyList()
                }
            }
        }
        val index = currentLayout.choiceAt(
            cursorWindowX,
            cursorWindowY,
            windowWidth,
            windowHeight,
            framebufferWidth,
            framebufferHeight,
        ) ?: return emptyList()
        return activate(model.choices, index)
    }

    private fun activate(choices: List<RenderChoice>, index: Int): List<RenderCommand> {
        val choice = choices.getOrNull(index) ?: return emptyList()
        if (!choice.enabled) return emptyList()
        return when (choice.id) {
            ACCEPT_ACTION -> command(RenderCommandKind.ACCEPT_ACTIVITY, targetId = currentTargetId)
            TURN_IN_ACTION -> command(RenderCommandKind.TURN_IN_ACTIVITY, targetId = currentTargetId)
            else -> listOfNotNull(
                input.clickChoice(
                    choices,
                    index,
                    sessionId = currentSessionId,
                    targetId = currentTargetId,
                ),
            )
        }
    }

    private fun selectActivity(snapshot: RenderSnapshot, direction: Int) {
        if (!activitiesOpen) return
        val activities = snapshot.interaction?.activities.orEmpty()
        if (activities.isEmpty()) return
        val current = activities.indexOfFirst { it.activityId == selectedActivityId }.takeIf { it >= 0 } ?: 0
        selectedActivityId = activities[(current + direction + activities.size) % activities.size].activityId
    }

    private fun command(
        kind: RenderCommandKind,
        sessionId: String? = null,
        targetId: String? = null,
    ): List<RenderCommand> {
        if (commandGate.hasPending) return emptyList()
        if (kind == RenderCommandKind.CLOSE_DIALOGUE && sessionId.isNullOrBlank()) return emptyList()
        if (kind in setOf(
                RenderCommandKind.ACCEPT_ACTIVITY,
                RenderCommandKind.TURN_IN_ACTIVITY,
            ) && targetId.isNullOrBlank()
        ) {
            return emptyList()
        }
        val commandId = commandIds()
        commandGate.begin(commandId)
        return listOf(
            RenderCommand(
                commandId = commandId,
                kind = kind,
                sessionId = sessionId,
                targetId = targetId,
            ),
        )
    }

    private fun dialogueModel(snapshot: RenderSnapshot): InteractionGlModel {
        val interaction = requireNotNull(snapshot.interaction)
        val dialogue = requireNotNull(interaction.dialogue)
        val activity = interaction.activities.firstOrNull { it.readyToTurnIn }
            ?: interaction.activities.firstOrNull { it.status != RenderActivityStatus.AVAILABLE }
        val facility = snapshot.location.facilities.firstOrNull { it.id == snapshot.location.facilityId }
        return InteractionGlModel(
            title = dialogue.title,
            subtitle = dialogue.speaker,
            status = if (dialogue.terminal) "Завершено" else "Диалог",
            body = dialogue.body,
            summaryTitle = dialogue.speaker,
            summaryLines = listOfNotNull(
                facility?.name ?: snapshot.location.facilityId,
                "Кредиты: ${interaction.credits}",
                activity?.let {
                    if (it.readyToTurnIn) "Готово к сдаче: ${it.title}" else "Активно: ${it.title}"
                },
            ),
            choices = dialogue.choices,
        )
    }

    private fun activityModel(snapshot: RenderSnapshot): InteractionGlModel? {
        val interaction = snapshot.interaction ?: return null
        val activity = selectedActivity(snapshot) ?: return null
        val others = interaction.activities.filter { it.activityId != activity.activityId }
        val body = buildString {
            append(activity.body)
            if (others.isNotEmpty()) {
                append("\n\nДругие задания:\n")
                append(others.joinToString("\n") { "${statusText(it.status)}: ${it.title}" })
            }
        }
        val choices = activity.choices + listOfNotNull(
            if (activity.canAccept) RenderChoice(ACCEPT_ACTION, "Принять задание") else null,
            if (activity.canTurnIn) RenderChoice(TURN_IN_ACTION, "Сдать задание") else null,
        )
        return InteractionGlModel(
            title = "Задания",
            subtitle = activity.title,
            status = statusText(activity.status),
            body = body,
            summaryTitle = activity.title,
            summaryLines = listOfNotNull(
                activity.objective?.let { "Цель: $it" },
                "Статус: ${statusText(activity.status)}",
                "Прогресс: ${activity.progress}",
                rewardText(activity),
            ),
            choices = choices,
            activityNavigation = interaction.activities.size > 1,
        )
    }

    private fun selectedActivity(snapshot: RenderSnapshot): RenderActivitySummary? {
        val activities = snapshot.interaction?.activities.orEmpty()
        val selected = activities.firstOrNull { it.activityId == selectedActivityId }
            ?: activities.firstOrNull()
        selectedActivityId = selected?.activityId
        return selected
    }

    private fun rewardText(activity: RenderActivitySummary): String {
        val parts = mutableListOf<String>()
        if (activity.reward.credits != 0L) parts += "${activity.reward.credits} кредитов"
        parts += activity.reward.items.map { "${it.itemId} ×${it.count}" }
        parts += activity.reward.reputation.map { (faction, value) -> "Репутация $faction: $value" }
        parts += activity.reward.unlocks.map { "Открыть: $it" }
        return if (parts.isEmpty()) "Награда: —" else "Награда: ${parts.joinToString(", ")}"
    }

    private fun statusText(status: RenderActivityStatus): String = when (status) {
        RenderActivityStatus.AVAILABLE -> "Доступно"
        RenderActivityStatus.ACTIVE -> "Активно"
        RenderActivityStatus.READY_TO_TURN_IN -> "Готово к сдаче"
    }

    private companion object {
        const val ACCEPT_ACTION = "@accept"
        const val TURN_IN_ACTION = "@turn-in"
    }
}
