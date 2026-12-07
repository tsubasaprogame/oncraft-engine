package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-22-quest-corelib: спецификация финала для author-line narrative.
 *
 * Каждый финал — это один из возможных исходов цепочки выборов.
 * visibleOutcome — короткое описание для UI ("Ты дошёл" / "Ты не дошёл" / "Ты ушёл раньше").
 * condition — текстовое описание условия (используется валидатором, не исполняется как код).
 */
data class FinaleSpec @JsonCreator constructor(
    @JsonProperty("id") val id: String,                 // "together", "crack", "almost", ...
    @JsonProperty("visibleOutcome") val visibleOutcome: String,  // "Ты дошёл" / "Ты не дошёл" / "Ты ушёл раньше"
    @JsonProperty("condition") val condition: String,    // описание для валидатора, не код
    @JsonProperty("reward") val reward: RewardSpec,
    @JsonProperty("text") val text: String
)
