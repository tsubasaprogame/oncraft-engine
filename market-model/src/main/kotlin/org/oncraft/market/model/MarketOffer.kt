package org.oncraft.market.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class MarketOffer @JsonCreator constructor(
    @JsonProperty("kind") val kind: MarketKind,
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("price") val price: Long,
    @JsonProperty("stock") val stock: Int? = null,
    @JsonProperty("minTier") val minTier: String? = null,
    /**
     * TD-22 Ф3a: минимальная репутация у фракции-владельца рынка.
     *
     * `0` — без ограничения (дефолт, старые JSON читаются без миграции).
     * Порог живёт **в контенте**, а не в Kotlin: баланс меняется без пересборки,
     * и он виден рядом с ценой товара.
     */
    @JsonProperty("minReputation") val minReputation: Int = 0
)
