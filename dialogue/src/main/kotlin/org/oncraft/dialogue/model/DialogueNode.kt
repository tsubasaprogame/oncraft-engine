package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

data class DialogueNode @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("speaker") val speaker: String = "",
    @JsonProperty("text") val text: String,
    @JsonProperty("choices") val choices: List<DialogueChoice> = emptyList(),
    @JsonProperty("onEnterActions") val onEnterActions: List<DialogueAction> = emptyList(),
    @JsonProperty("terminal") val terminal: Boolean = false
) {
    @get:JsonIgnore
    val isTerminal: Boolean get() = terminal || choices.isEmpty()
}
