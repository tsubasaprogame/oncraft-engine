package org.oncraft.market.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TD-22 Ф3a: торговля корпусами.
 *
 * Корпус на рынке — обычный предмет в инвентаре. Надевание — **отдельное**
 * действие игрока (`ShipLoadoutService.installHull`), а не эффект покупки:
 * иначе купленный корпус менял бы статы корабля прямо в окне торговли.
 *
 * Тесты проверяют рынок, а не лоадаут — установка корпуса покрыта
 * `HullSlotTest` и `ShipLoadoutServiceTest`.
 */
class HullTradingTest {

    private fun hullOffer(id: String, price: Long = 2500, rep: Int = 0) = MarketOffer(
        kind = MarketKind.HULL,
        templateId = id,
        price = price,
        stock = null,
        minTier = null,
        minReputation = rep,
    )

    private fun market(vararg offers: MarketOffer) = Market(
        facilityId = "earth_market",
        factionId = "federation",
        tabs = listOf(MarketTab(id = "hulls", labelKey = "ui.market.tab_hulls", offers = offers.toList())),
    )

    private fun player(credits: Long = 10_000L, rep: Int = 0): PlayerState.Active =
        PlayerState.Active(
            playerId = "p",
            credits = credits,
            ships = listOf(
                ShipInstance(id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1"),
            ),
            activeShipId = "s1",
            reputation = mapOf("federation" to rep),
        )

    @Test
    fun `buying a hull puts an item into the inventory`() {
        val m = market(hullOffer("hull_mk2"))

        val result = MarketEngine.buy(player(), m, "hull_mk2", 1, "mk1")

        assertTrue(result is BuyResult.Success, "корпус покупается как обычный предмет")
        val bought = result.newState.inventory.all().firstOrNull { it.templateId == "hull_mk2" }
        assertNotNull(bought, "корпус лежит в инвентаре")
        assertEquals(10_000L - 2500L, result.newState.credits)
    }

    @Test
    fun `buying a hull does not equip it`() {
        val m = market(hullOffer("hull_mk2"))
        val before = player()

        val result = MarketEngine.buy(before, m, "hull_mk2", 1, "mk1")

        assertTrue(result is BuyResult.Success)
        assertEquals(
            "hull_mk1", result.newState.activeShip?.hullId,
            "рынок не надевает корпус — это отдельное действие игрока",
        )
        assertNotNull(result.newState.activeShip, "корабль не подменяется")
    }

    @Test
    fun `selling a hull returns credits and removes it`() {
        val m = market(hullOffer("hull_mk2", price = 2500))
        // У игрока в трюме запасной корпус.
        val withSpare = player().let { st ->
            st.copy(
                inventory = st.inventory.add(
                    org.oncraft.item.model.ItemFactory.create("hull_mk2", count = 1),
                ),
            )
        }
        val instanceId = withSpare.inventory.all().first { it.templateId == "hull_mk2" }.id

        val result = MarketEngine.sell(withSpare, m, instanceId, 1, "mk1")

        assertTrue(result is SellResult.Success, "продажа корпуса не гейтится")
        assertEquals(0, result.newState.inventory.totalCount("hull_mk2"))
        assertTrue(result.newState.credits > withSpare.credits)
    }

    @Test
    fun `hull offer obeys reputation gate`() {
        val m = market(hullOffer("hull_mk3", price = 6000, rep = 80))

        val poor = MarketEngine.buy(player(credits = 10_000, rep = 79), m, "hull_mk3", 1, "mk3")
        assertEquals(BuyResult.ReputationTooLow, poor)

        val ok = MarketEngine.buy(player(credits = 10_000, rep = 80), m, "hull_mk3", 1, "mk3")
        assertTrue(ok is BuyResult.Success)
    }

    @Test
    fun `hull without restriction is available immediately`() {
        val m = market(hullOffer("hull_mk1", price = 800))

        val result = MarketEngine.buy(player(credits = 1000), m, "hull_mk1", 1, "mk1")

        assertTrue(result is BuyResult.Success)
    }

    @Test
    fun `selling a hull is allowed above own tier`() {
        // Снял старый mk3 с корабля — должен сбыть, как и любой лут.
        val m = market(hullOffer("hull_mk3", price = 6000, rep = 80))
        val withHull = player(rep = 0).let { st ->
            st.copy(
                inventory = st.inventory.add(
                    org.oncraft.item.model.ItemFactory.create("hull_mk3", count = 1),
                ),
            )
        }
        val instanceId = withHull.inventory.all().first { it.templateId == "hull_mk3" }.id

        val result = MarketEngine.sell(withHull, m, instanceId, 1, "mk1")

        assertTrue(
            result is SellResult.Success,
            "низкая репутация и тир не мешают продать корпус",
        )
    }
}
