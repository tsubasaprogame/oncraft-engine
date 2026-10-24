package org.oncraft.ui.desktop.uitest

import androidx.compose.runtime.Composable
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.market.engine.MarketAccess
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.ui.desktop.BuyOffer
import org.oncraft.ui.desktop.MarketScreen
import org.oncraft.ui.desktop.SellableEntry
import org.oncraft.ui.desktop.moduleAbbr
import org.oncraft.ui.desktop.moduleTier

/**
 * Тестовый хост экрана рынка (TD-211).
 *
 * ## Зачем свой хост, а не настоящий `MarketHost`
 *
 * Настоящий хост требует `RootSlices`, `PlayerEngine`, навигацию и файловую
 * систему — на таком стенде тест проверял бы половину приложения, а не
 * конкретный дефект отрисовки.
 *
 * Здесь повторяется **только сборка офферов** — тот самый код, где трижды
 * терялись данные (`filter` по `MarketKind`). Домен при этом настоящий:
 * `MarketAccess` вызывается по-настоящему, поэтому гейты проверяются честно.
 *
 * ## Правило поддержки
 *
 * Если меняется сборка офферов в `MarketHost`, этот файл обязан меняться
 * следом. Он держится намеренно близко к оригиналу: расхождение здесь
 * означает, что тесты будут зелёными при сломанном экране.
 */
@Composable
internal fun MarketScreenTestHost(
    marketJson: String,
    credits: Long,
    playerTier: String?,
    reputation: Int,
    onBuy: (String, Int) -> Unit = { _, _ -> },
) {
    val mapper = ObjectMapper()
        .registerKotlinModule()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    val market: Market = mapper.readValue(marketJson, Market::class.java)
    val messages = MessagesRegistry.forLocale("en")

    val playerState = TestPlayer.state(credits = credits, reputation = reputation)

    val buyOffersByTab = market.tabs.associate { tab ->
        tab.id to tab.offers.map { offer ->
            val block = MarketAccess.blockReason(playerState, tab, offer, playerTier, market.factionId)
            BuyOffer(
                templateId = offer.templateId,
                displayName = offer.templateId,
                abbr = when (offer.kind) {
                    MarketKind.MODULE -> moduleAbbr(offer.templateId) + moduleTier(offer.templateId)
                    MarketKind.HULL -> "HULL"
                    MarketKind.ITEM -> ""
                },
                kind = offer.kind,
                unitPrice = offer.price,
                stock = offer.stock,
                locked = block != null,
                lockedReason = null,
            )
        }
    }

    MarketScreen(
        facilityName = "Test Market",
        messages = messages,
        market = market,
        credits = credits,
        buyOffersByTab = buyOffersByTab,
        sellables = emptyList<SellableEntry>(),
        onBuy = onBuy,
        onSell = { _, _ -> },
        onBack = {},
    )
}
