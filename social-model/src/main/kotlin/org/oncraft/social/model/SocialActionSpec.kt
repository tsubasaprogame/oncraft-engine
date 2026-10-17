package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Описание одного социального действия.
 *
 * Склейка: id + name + cost + effects + risk.
 *
 * requiresTarget:
 *   true  — действие направлено на конкретную цель
 *           (help, lie, steal, witness);
 *   false — действие без цели (silent, наблюдение).
 *
 * displayOrder влияет только на UI. Для silent обычно 0 —
 * стоит внизу списка как fallback-опция.
 *
 * specialRole — строковый маркер для движка (witness, etc.).
 * Не enum, чтобы не перекомпилировать при добавлении ролей.
 *
 * Числа приходят из конфига. Пороги/лимиты — не здесь,
 * они в SocialConfig (validate проверяет, что cost/effects
 * не противоречат друг другу).
 */
data class SocialActionSpec(
    @JsonProperty("id") val id: SocialActionId,
    @JsonProperty("name") val name: String,
    @JsonProperty("icon") val icon: String,
    @JsonProperty("displayOrder") val displayOrder: Int,
    @JsonProperty("requiresTarget") val requiresTarget: Boolean = true,
    @JsonProperty("cost") val cost: SocialCost = SocialCost(),
    @JsonProperty("effects") val effects: List<SocialEffect> = emptyList(),
    @JsonProperty("risk") val risk: SocialRisk = SocialRisk(),
    @JsonProperty("specialRole") val specialRole: String? = null
)
