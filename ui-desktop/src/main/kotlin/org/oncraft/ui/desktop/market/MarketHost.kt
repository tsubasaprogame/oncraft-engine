package org.oncraft.ui.desktop.market

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToLong
import org.oncraft.market.model.MarketKind
import org.oncraft.core.errors.Result
import org.oncraft.i18n.Messages
import org.oncraft.player.model.PlayerState
import org.oncraft.space.model.CelestialBody
import org.oncraft.ui.desktop.BuyOffer
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.SellResult
import org.oncraft.ui.desktop.SellableEntry
import org.oncraft.ui.desktop.MarketScreen
import org.oncraft.ui.desktop.moduleAbbr
import org.oncraft.ui.desktop.moduleTier
import org.oncraft.ui.desktop.nav.Screen

/**
 * Экран рынка, вынесенный из `Main.kt`.
 *
 * Показывает buy/sell по вкладкам маркета. Цены и сток приходят из
 * `content/markets/` (JSON), покупка и продажа — через `marketSlices`,
 * который сам проверяет кредиты и наличие.
 */
@Composable
internal fun MarketHost(
    root: org.oncraft.app.slices.root.RootSlices,
    scope: CoroutineScope,
    messages: Messages,
    player: PlayerState.Active?,
    returnTo: Screen,
    marketId: String,
    /** Навигационное состояние: сбрасываем currentFacilityId при выходе. */
    navState: org.oncraft.ui.desktop.world.NavigationState,
    navigateTo: (Screen) -> Unit,
) {
    val planetResult by produceState<CelestialBody?>(initialValue = null) {
        value = when (val r = root.domain.galaxyEngine.currentCelestialBody()) {
            is Result.Success -> r.value
            is Result.Failure -> null
        }
    }

    val body: CelestialBody = planetResult ?: run {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val facility = body.facilities.find { it.id == marketId }
    val market = root.registry.market[marketId]
    if (facility == null || market == null) {
        System.err.println("[Market] no market for facility=$marketId, back to $returnTo")
        LaunchedEffect(marketId) { navigateTo(returnTo) }
        return
    }

    val buyOffersByTab = remember(market, player, messages) {
        // TD-22 Ф3a: тир корабля игрока. Берётся из hullId — корпус и есть
        // уровень корабля (решение 2026-10-21).
        val playerTier = player?.activeShip?.hullId
            ?.let { Regex("(mk\\d)").find(it)?.groupValues?.get(1) }
        // TD-22 Ф3a: без корпуса торговать нельзя вовсе — причина одна на всё.
        val noHull = player?.activeShip?.hullId == null
        market.tabs.associate { tab ->
            tab.id to tab.offers.map { offer ->
                // Причина блокировки — из домена, не из UI.
                val block = player?.let {
                    org.oncraft.market.engine.MarketAccess.blockReason(
                        it, tab, offer, playerTier, market.factionId,
                    )
                }
                BuyOffer(
                    templateId = offer.templateId,
                    displayName = prettyName(offer.templateId),
                    abbr = when (offer.kind) {
                        MarketKind.MODULE -> moduleAbbr(offer.templateId) + moduleTier(offer.templateId)
                        // Корпус — не модуль: `moduleAbbr` его не знает и вернёт мусор.
                        MarketKind.HULL -> "HULL"
                        MarketKind.ITEM -> ""
                    },
                    kind = offer.kind,
                    unitPrice = offer.price,
                    stock = offer.stock,
                    locked = block != null || noHull,
                    // Тип слота — для процедурной голограммы. Корпус рисуется
                    // как секция корпуса, товар — как утилита.
                    slotType = when (offer.kind) {
                        MarketKind.HULL -> org.oncraft.entity.model.SlotType.HULL
                        MarketKind.MODULE -> root.registry.module.get(offer.templateId)?.type
                            ?: org.oncraft.entity.model.SlotType.UTILITY
                        MarketKind.ITEM -> org.oncraft.entity.model.SlotType.UTILITY
                    },
                    tier = moduleTier(offer.templateId).toIntOrNull() ?: 1,
                    description = offer.kind.name.lowercase(),
                    // TD-22 Ф3a: причина из i18n, не хардкод — иначе при EN
                    // игрок увидит русский текст.
                    lockedReason = when {
                        noHull -> messages.get("ui.market.no_hull")
                        block is org.oncraft.market.engine.MarketAccessBlock.ReputationTooLow ->
                            messages.get("ui.market.requires_rep", block.required, block.actual)
                        block is org.oncraft.market.engine.MarketAccessBlock.MarketClosed ->
                            messages.get("ui.market.market_closed", block.actual)
                        block is org.oncraft.market.engine.MarketAccessBlock.TierTooLow ->
                            messages.get("ui.market.requires_tier", block.requiredTier)
                        else -> null
                    },
                )
            }
        }
    }

    val sellables = remember(player, market) {
        val current = player ?: return@remember emptyList<SellableEntry>()
        val allOffers = market.tabs.flatMap { it.offers }
        val offeredIds = allOffers.map { it.templateId }.toSet()
        current.inventory.all()
            .filter { it.templateId in offeredIds }
            .map { item ->
                val offer = allOffers.firstOrNull { it.templateId == item.templateId }
                SellableEntry(
                    instanceId = item.id,
                    displayName = item.templateId,
                    abbr = "",
                    qty = item.count,
                    unitPrice = ((offer?.price ?: 0L) * market.sellMultiplier).roundToLong(),
                )
            }
    }

    MarketScreen(
        facilityName = facility.name,
        messages = messages,
        market = market,
        credits = player?.credits ?: 0L,
        buyOffersByTab = buyOffersByTab,
        sellables = sellables,
        onBuy = { id, q ->
            scope.launch {
                val r = root.session.marketSlices.buy(marketId, id, q, root.session.currentTick())
                if (r !is BuyResult.Success) {
                    System.err.println("[Market] buy failed: $r")
                }
            }
        },
        onSell = { id, q ->
            scope.launch {
                val r = root.session.marketSlices.sell(marketId, id, q, root.session.currentTick())
                if (r !is SellResult.Success) {
                    System.err.println("[Market] sell failed: $r")
                }
            }
        },
        onBack = {
            // Рынок — тоже заведение: без exitFacility состояние остаётся
            // «внутри заведения» (galaxyState.facilityId), и после возврата
            // на планету кнопки перестают отвечать.
            scope.launch {
                when (val result = root.session.locationTransitions.leaveFacility()) {
                    is Result.Success -> {
                        navState.currentFacilityId = null
                        navigateTo(returnTo)
                    }
                    is Result.Failure -> {
                        System.err.println("[Market] leave failed: ${result.error.message}")
                    }
                }
            }
        },
    )
}

/**
 * `reactor_mk1` → `Reactor Mk1`.
 *
 * Идентификатор шаблона — техническая строка. Показывать её игроку
 * в тултипе значит выглядеть как debug-вывод.
 */
internal fun prettyName(templateId: String): String =
    templateId.split('_').joinToString(" ") { part ->
        part.replaceFirstChar { it.uppercaseChar() }
    }
