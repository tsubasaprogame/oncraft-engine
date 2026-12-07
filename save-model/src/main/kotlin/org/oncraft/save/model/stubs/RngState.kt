package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class RngState @JsonCreator constructor(
    @JsonProperty("seed") val seed: Long,
    @JsonProperty("callCount") val callCount: Long = 0
)
