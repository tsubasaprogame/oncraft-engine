package org.oncraft.ui.cli.output

import org.oncraft.i18n.Messages
import org.oncraft.quest.model.ActiveQuestState
import org.oncraft.quest.model.CompletedQuestState
import org.oncraft.quest.model.FailedQuestState
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.Transition

/**
 * Renders quest data for CLI display.
 *
 * Separated from input logic for testability — can be tested
 * without JLine or any terminal dependency.
 */
object QuestRenderer {

    private const val SEPARATOR = "  ---------------------------------------"

    /**
     * Renders the current quest location with transitions.
     */
    fun renderLocation(quest: Quest, state: QuestState, transitions: List<Transition>, messages: Messages): String {
        val sb = StringBuilder()
        val location = quest.locations[state.currentLocationId]
        if (location != null) {
            sb.appendLine(SEPARATOR)
            sb.appendLine("  > ${location.title}")
            sb.appendLine(SEPARATOR)
            sb.appendLine()
            sb.appendLine(location.text)
            sb.appendLine()
        }
        sb.appendLine(renderStatus(state, messages))
        if (transitions.isNotEmpty()) {
            sb.appendLine(messages.get("renderer.available_transitions"))
            transitions.forEachIndexed { index, transition ->
                sb.appendLine("    ${index + 1}. ${transition.text}")
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    /**
     * Renders the current quest status.
     */
    fun renderStatus(state: QuestState, messages: Messages): String {
        val sb = StringBuilder()
        sb.appendLine(SEPARATOR)
        sb.appendLine("  ${messages.get("renderer.status")}: ${renderStateType(state, messages)}")
        sb.appendLine("  ${messages.get("renderer.location")}: ${state.currentLocationId}")
        sb.appendLine("  ${messages.get("renderer.parameters")}: ${renderParameters(state.parameters)}")
        sb.appendLine("  ${messages.get("renderer.visited")}: ${messages.get("renderer.visited_count", state.visitedLocationIds.size)}")
        if (state is FailedQuestState) {
            sb.appendLine("  ${messages.get("renderer.reason")}: ${state.reason}")
        }
        sb.appendLine(SEPARATOR)
        return sb.toString()
    }

    /**
     * Renders a list of transitions.
     */
    fun renderTransitions(transitions: List<Transition>, messages: Messages): String {
        if (transitions.isEmpty()) {
            return messages.get("renderer.no_transitions") + "\n"
        }

        val sb = StringBuilder()
        sb.appendLine(messages.get("renderer.available_transitions"))
        transitions.forEachIndexed { index, transition ->
            sb.appendLine("    ${index + 1}. ${transition.text}")
        }
        return sb.toString()
    }

    /**
     * Renders an error message.
     */
    fun renderError(error: Throwable, messages: Messages): String {
        return messages.get("renderer.error", error.message ?: "") + "\n"
    }

    private fun renderParameters(parameters: Map<String, Any>): String {
        return parameters.entries.joinToString(", ") { (key, value) ->
            "$key=${formatValue(value)}"
        }
    }

    private fun renderStateType(state: QuestState, messages: Messages): String {
        return when (state) {
            is ActiveQuestState -> messages.get("renderer.state.active")
            is CompletedQuestState -> messages.get("renderer.state.completed")
            is FailedQuestState -> messages.get("renderer.state.failed")
        }
    }

    private fun formatValue(value: Any): String {
        return when (value) {
            is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
            else -> value.toString()
        }
    }
}
