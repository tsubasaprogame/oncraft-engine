package org.oncraft.demo.bot

import com.fasterxml.jackson.annotation.JsonInclude

data class DemoEvent(
    val sequence: Long,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val tick: Long?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val stage: DemoStage?,
    val type: String,
    val message: String,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val fields: Map<String, String> = emptyMap(),
)

class DemoException(
    val stage: DemoStage,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
