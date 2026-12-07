package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.stat.model.StatDelta

/**
 * Цена социального действия.
 *
 * Не хардкодит energy/bid — использует StatDelta из :stat-model.
 * Это делает social-model content-agnostic: если другой квест
 * захочет своё топливо для social, оно просто будет в конфиге.
 *
 * Пример (help):  [StatDelta(ENERGY, -15), StatDelta(BID, -5)]
 * Пример (lie):   [StatDelta(BID, +5)]
 * Пример (silent): []
 */
data class SocialCost(
    @JsonProperty("deltas") val deltas: List<StatDelta> = emptyList()
)
