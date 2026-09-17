package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

data class Location(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("transitions") val transitions: List<Transition> = emptyList(),
    @JsonProperty("onEnterActions") val onEnterActions: List<String> = emptyList(),
    @JsonProperty("terminal") val terminal: Boolean = false,
    @JsonProperty("fail") val fail: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "Location id must not be blank" }
        require(title.isNotBlank()) { "Location title must not be blank" }
    }
}
