package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

data class Condition(
    @JsonProperty("expression") val expression: String
) {
    init {
        require(expression.isNotBlank()) { "Condition expression must not be blank" }
    }
}
