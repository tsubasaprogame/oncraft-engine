package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Условие выбора. expression — формула (hp > 0, reputation.pirates >= 50).
 */
data class DialogueCondition @JsonCreator constructor(
    @JsonProperty("expression") val expression: String
)
