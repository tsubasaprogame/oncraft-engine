package org.oncraft.market.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import org.oncraft.reputation.model.ReputationThresholds

/**
 * TD-22 Ф3a: правила доступа к рынку.
 *
 * ## Зачем отдельный класс
 *
 * `MarketEngine` умеет «обменять кредиты на товар», но не спрашивает, **можно ли**
 * игроку вообще брать этот товар. Из-за этого `minTier` в `MarketTab` и
 * `MarketOffer` существовал в модели, но не проверялся нигде — прогрессии не было.
 *
 * Здесь — та же схема, что в `LoadoutRules`: правило живёт в домене, UI только
 * показывает причину. Иначе проверка разъедется между экраном, движком и будущим
 * сетевым хостом (три места — три разных ответа).
 *
 * ## Что НЕ входит
 *
 * `condition` (износ товара на рынке) и restock — из `TD-22-f3`, вне среза.
 * Репутационный гейт — отдельным шагом, когда заданы пороги: сейчас в контенте
 * нет ни одного числа для него, а выдумывать баланс нельзя.
 */
object MarketAccess {

    /**
     * Порядок тиров от слабого к сильному.
     *
     * Строковые тиры из контента (`minTier: "mk2"`) сравниваются по индексу.
     * Неизвестный тир считается **сильнейшим**: лучше не пустить в магазин,
     * чем случайно открыть топ-товары из-за опечатки в JSON.
     */
    private val TIER_ORDER = listOf("mk1", "mk2", "mk3")

    private fun tierRank(tier: String?): Int {
        if (tier == null) return 0
        val idx = TIER_ORDER.indexOf(tier.lowercase())
        return if (idx < 0) Int.MAX_VALUE else idx + 1
    }

    /**
     * Требуемый тир для предложения.
     *
     * Ограничение таба и ограничение оффера складываются: товар под табом
     * `minTier: "mk2"` и оффером `minTier: "mk3"` требует `mk3`.
     */
    fun requiredTier(tab: MarketTab?, offer: MarketOffer): String? {
        val tabRank = tierRank(tab?.minTier)
        val offerRank = tierRank(offer.minTier)
        return if (tabRank >= offerRank) tab?.minTier else offer.minTier
    }

    /**
     * Есть ли у игрока доступ к предложению.
     *
     * @param playerTier тир корабля игрока (`hullId` → mk1/mk2/mk3) или `null`,
     *   если корпуса нет — тогда доступны только товары без ограничения
     * @return `null`, если доступ есть; иначе причина отказа
     */
    fun blockReason(
        state: PlayerState.Active,
        tab: MarketTab?,
        offer: MarketOffer,
        playerTier: String?,
        /** Фракция-владелец рынка: у неё и спрашиваем репутацию. */
        marketFactionId: String? = null,
    ): MarketAccessBlock? {
        // Фракция враждебна настолько, что не торгует вообще.
        // Порог MARKET_BLOCK (-80) ниже порога вражды (-100): сначала
        // закрывается торговля, и только потом фракция начинает стрелять.
        if (marketFactionId != null) {
            val standing = state.reputation[marketFactionId] ?: 0
            if (ReputationThresholds.isMarketBlocked(standing)) {
                return MarketAccessBlock.MarketClosed(standing)
            }
        }

        // Репутация проверяется до тира: если фракция тебя не любит,
        // уровень корпуса не поможет.
        if (offer.minReputation > 0) {
            val have = marketFactionId?.let { state.reputation[it] } ?: 0
            if (have < offer.minReputation) {
                return MarketAccessBlock.ReputationTooLow(offer.minReputation, have)
            }
        }

        val required = requiredTier(tab, offer) ?: return null
        val have = tierRank(playerTier)
        val need = tierRank(required)
        return if (have >= need) null else MarketAccessBlock.TierTooLow(required)
    }

    /** Доступно ли предложение целиком (обёртка для UI). */
    fun canBuy(
        state: PlayerState.Active,
        tab: MarketTab?,
        offer: MarketOffer,
        playerTier: String?,
        marketFactionId: String? = null,
    ): Boolean = blockReason(state, tab, offer, playerTier, marketFactionId) == null

    /**
     * Найти предложение вместе с его табом.
     *
     * Движок ищет оффер по `templateId`, разворачивая табы в плоский список —
     * из-за этого теряется контекст таба, а `minTier` таба при проверке нужен.
     */
    fun findOffer(market: Market, templateId: String): Pair<MarketTab, MarketOffer>? {
        for (tab in market.tabs) {
            val offer = tab.offers.firstOrNull { it.templateId == templateId }
            if (offer != null) return tab to offer
        }
        return null
    }
}

/**
 * Причина отказа в доступе к товару.
 *
 * `sealed interface` намеренно **не** сериализуется — это результат проверки,
 * а не данные. В лог попадает `toString`, в UI — локализованная строка.
 */
sealed interface MarketAccessBlock {

    /** Тир корабля ниже требуемого. */
    data class TierTooLow(val requiredTier: String) : MarketAccessBlock

    /**
     * Репутация у фракции-владельца рынка ниже требуемой.
     *
     * @param required сколько нужно
     * @param actual сколько есть — показываем в UI, чтобы игрок знал разрыв
     */
    data class ReputationTooLow(val required: Int, val actual: Int) : MarketAccessBlock

    /**
     * Фракция закрыла торговлю с игроком — репутация упала до порога
     * [ReputationThresholds.MARKET_BLOCK] или ниже.
     *
     * Отличие от [ReputationTooLow]: там не хватает допуска к топ-товару,
     * а здесь закрыт весь рынок целиком.
     *
     * @param actual текущая репутация с фракцией
     */
    data class MarketClosed(val actual: Int) : MarketAccessBlock

    /** Нет нужного товара на рынке — не отказ доступа, а отсутствие. */
    data object OfferMissing : MarketAccessBlock
}
