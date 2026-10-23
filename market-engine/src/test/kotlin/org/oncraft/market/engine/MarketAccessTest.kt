package org.oncraft.market.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-22 Ф3a: доступ к рынку по тиру корабля.
 *
 * `minTier` жил в модели с самого начала, но не проверялся нигде — прогрессии
 * не было: на `hull_mk1` можно было купить `laser_mk3`. Правило вынесено
 * в домен, как `LoadoutRules`, чтобы экран, движок и будущий хост не
 * расходились в ответах.
 */
class MarketAccessTest {

    private fun offer(id: String, tier: String? = null) = MarketOffer(
        kind = MarketKind.MODULE,
        templateId = id,
        price = 100,
        stock = null,
        minTier = tier,
    )

    private fun tab(id: String = "t", tier: String? = null, offers: List<MarketOffer>) =
        MarketTab(id = id, labelKey = "k", minTier = tier, offers = offers)

    private fun market(vararg tabs: MarketTab) = Market(
        facilityId = "m",
        factionId = "federation",
        tabs = tabs.toList(),
    )

    private fun player(credits: Long = 10_000L): PlayerState.Active =
        PlayerState.Active(
            playerId = "p",
            credits = credits,
            // TD-22 Ф3a: без корпуса торговать нельзя — базовый игрок
            // в тестах всегда с mk1, иначе покупка не пройдёт.
            ships = listOf(
                org.oncraft.ship.model.ShipInstance(
                    id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
                ),
            ),
            activeShipId = "s1",
        )

    // --- тиры ---

    @Test
    fun `offer without minTier is always accessible`() {
        val o = offer("laser_mk1")
        assertNull(MarketAccess.blockReason(player(), tab(offers = listOf(o)), o, playerTier = null))
    }

    @Test
    fun `mk3 offer is blocked for mk1 ship`() {
        val o = offer("laser_mk3", tier = "mk3")
        val block = MarketAccess.blockReason(player(), tab(offers = listOf(o)), o, "mk1")

        assertNotNull(block, "mk1 не должен видеть mk3-товар")
        assertTrue(block is MarketAccessBlock.TierTooLow)
        assertEquals("mk3", (block as MarketAccessBlock.TierTooLow).requiredTier)
    }

    @Test
    fun `mk3 offer is open for mk3 ship`() {
        val o = offer("laser_mk3", tier = "mk3")
        assertNull(MarketAccess.blockReason(player(), tab(offers = listOf(o)), o, "mk3"))
    }

    @Test
    fun `higher tier opens lower tier goods`() {
        val o = offer("laser_mk2", tier = "mk2")
        assertNull(
            MarketAccess.blockReason(player(), tab(offers = listOf(o)), o, "mk3"),
            "mk3 видит всё, что видит mk2",
        )
    }

    @Test
    fun `ship without hull sees only unrestricted goods`() {
        val free = offer("laser_mk1")
        val restricted = offer("laser_mk3", tier = "mk3")

        assertNull(MarketAccess.blockReason(player(), tab(offers = listOf(free)), free, null))
        assertNotNull(
            MarketAccess.blockReason(player(), tab(offers = listOf(restricted)), restricted, null),
            "без корпуса — только товары без ограничения",
        )
    }

    // --- таб + оффер ---

    @Test
    fun `tab restriction applies to its offers`() {
        val o = offer("laser_mk3")
        val t = tab(tier = "mk2", offers = listOf(o))

        assertNotNull(
            MarketAccess.blockReason(player(), t, o, "mk1"),
            "ограничение таба действует даже без minTier у оффера",
        )
        assertNull(MarketAccess.blockReason(player(), t, o, "mk2"))
    }

    @Test
    fun `stricter of tab and offer wins`() {
        val o = offer("laser_mk3", tier = "mk3")
        val t = tab(tier = "mk2", offers = listOf(o))

        assertEquals(
            "mk3",
            MarketAccess.requiredTier(t, o),
            "более строгое ограничение побеждает",
        )
        assertNotNull(MarketAccess.blockReason(player(), t, o, "mk2"))
    }

    // --- поиск оффера ---

    @Test
    fun `findOffer returns the tab together with the offer`() {
        val o = offer("laser_mk2", tier = "mk2")
        val m = market(tab(id = "weapons", tier = "mk2", offers = listOf(o)))

        val found = MarketAccess.findOffer(m, "laser_mk2")

        assertNotNull(found)
        assertEquals("weapons", found.first.id, "таб не теряется при поиске")
        assertEquals("laser_mk2", found.second.templateId)
    }

    @Test
    fun `findOffer returns null for unknown template`() {
        val m = market(tab(offers = listOf(offer("laser_mk1"))))
        assertNull(MarketAccess.findOffer(m, "does_not_exist"))
    }

    // --- движок ---

    @Test
    fun `selling loot above own tier is allowed`() {
        // Сбил пирата — выпал mk3. Продать должен мочь любой корабль:
        // иначе добыча лежит мёртвым грузом, пока не накопишь на корпус.
        val o = offer("laser_mk3", tier = "mk3")
        val m = market(tab(offers = listOf(o)))
        val state = player().copy(
            inventory = player().inventory.add(
                org.oncraft.item.model.ItemFactory.create("laser_mk3", count = 1),
            ),
        )
        val instanceId = state.inventory.all().single().id

        val result = MarketEngine.sell(state, m, instanceId, qty = 1, playerTier = "mk1")

        assertTrue(
            result is SellResult.Success,
            "продажа не гейтится по тиру — иначе лут с высокоуровневых врагов не сбыть",
        )
    }

    @Test
    fun `buying without a hull is refused explicitly`() {
        val o = offer("laser_mk1")
        val m = market(tab(offers = listOf(o)))
        // Игрок без корабля: activeShip = null, ships = emptyList.
        val shipless = PlayerState.Active(playerId = "p", credits = 1000)
        val result = MarketEngine.buy(shipless, m, "laser_mk1", 1, playerTier = null)

        assertEquals(
            BuyResult.NoShip, result,
            "без корпуса — торговать нечем, отказ должен быть явным, а не случайным",
        )
    }

    @Test
    fun `engine allows buying at sufficient tier`() {
        val o = offer("laser_mk2", tier = "mk2")
        val m = market(tab(offers = listOf(o)))

        val result = MarketEngine.buy(player(credits = 1000), m, "laser_mk2", 1, "mk2")

        assertTrue(result is BuyResult.Success)
    }

    @Test
    fun `engine locks purchase below required tier`() {
        val o = offer("laser_mk3", tier = "mk3")
        val m = market(tab(offers = listOf(o)))

        val result = MarketEngine.buy(player(credits = 1000), m, "laser_mk3", 1, "mk1")

        assertEquals(BuyResult.Locked, result)
    }

    @Test
    fun `canBuy mirrors blockReason`() {
        val o = offer("laser_mk3", tier = "mk3")
        val t = tab(offers = listOf(o))

        assertFalse(MarketAccess.canBuy(player(), t, o, "mk1"))
        assertTrue(MarketAccess.canBuy(player(), t, o, "mk3"))
    }
}
