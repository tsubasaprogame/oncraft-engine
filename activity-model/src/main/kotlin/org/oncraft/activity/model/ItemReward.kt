package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ItemReward @JsonCreator constructor(
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("count") val count: Int = 1,
) {
    init {
        require(itemId.isNotBlank()) { "ItemReward.itemId must not be blank" }
        require(count > 0) { "ItemReward.count must be > 0" }
    }
}
