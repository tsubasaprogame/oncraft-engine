package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.engine.SellResult
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class MarketSlicesStockTest {
    @Test
    fun `buy decrements and sell restores finite stock while null stays infinite`() = runBlocking {
        val fixture = fixture()

        assertIs<BuyResult.Success>(fixture.slices.buy("market", "laser_mk1", 1))
        assertEquals(1, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertIs<BuyResult.Success>(fixture.slices.buy("market", "food", 2))
        assertEquals(null, fixture.slices.market("market")?.tabs?.single()?.offers?.get(1)?.stock)

        val itemId = fixture.player().inventory.all().single { it.templateId == "laser_mk1" }.id
        assertIs<SellResult.Success>(fixture.slices.sell("market", itemId, 1))
        assertEquals(2, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertEquals(130, fixture.player().credits)
    }

    @Test
    fun `rejected purchase leaves stock and credits unchanged`() = runBlocking {
        val fixture = fixture()

        assertEquals(BuyResult.NotEnoughStock, fixture.slices.buy("market", "laser_mk1", 3))

        assertEquals(2, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertEquals(200, fixture.player().credits)
    }

    @Test
    fun `stock snapshot restores zero ignores unknown entries and validates atomically`() = runBlocking {
        val fixture = fixture()
        fixture.slices.restoreStock(
            mapOf(
                "market" to mapOf("laser_mk1" to 0),
                "unknown" to mapOf("missing" to 4),
            ),
        )

        assertEquals(
            mapOf("market" to mapOf("laser_mk1" to 0)),
            fixture.slices.stockSnapshot(),
        )
        val before = fixture.slices.stockSnapshot()
        assertFailsWith<IllegalArgumentException> {
            fixture.slices.restoreStock(mapOf("market" to mapOf("laser_mk1" to -1)))
        }
        assertEquals(before, fixture.slices.stockSnapshot())
    }

    @Test
    fun `partial restore resets omitted finite stock to content defaults after purchase`() = runBlocking {
        val fixture = fixture(includeSecondFinite = true)
        assertIs<BuyResult.Success>(fixture.slices.buy("market", "laser_mk1", 1))
        assertIs<BuyResult.Success>(fixture.slices.buy("market", "shield_mk1", 2))
        assertEquals(3, fixture.slices.stockSnapshot().getValue("market").getValue("shield_mk1"))

        fixture.slices.restoreStock(mapOf("market" to mapOf("laser_mk1" to 0)))

        assertEquals(
            mapOf("market" to mapOf("laser_mk1" to 0, "shield_mk1" to 5)),
            fixture.slices.stockSnapshot(),
        )
    }

    @Test
    fun `empty restore resets all finite stock to content defaults after purchase`() = runBlocking {
        val fixture = fixture()
        assertIs<BuyResult.Success>(fixture.slices.buy("market", "laser_mk1", 1))
        assertEquals(1, fixture.slices.stockSnapshot().getValue("market").getValue("laser_mk1"))

        fixture.slices.restoreStock(emptyMap())

        assertEquals(mapOf("market" to mapOf("laser_mk1" to 2)), fixture.slices.stockSnapshot())
    }

    @Test
    fun `duplicate template ids are rejected for a facility`() {
        val player = PlayerEngine("p", PlayerState.Active(playerId = "p"))
        val duplicate = MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = 2)
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(id = "first", labelKey = "first", offers = listOf(duplicate)),
                MarketTab(id = "second", labelKey = "second", offers = listOf(duplicate)),
            ),
        )

        val error = assertFailsWith<IllegalArgumentException> {
            MarketSlices(mapOf("market" to market), MarketEngine, player)
        }

        assertEquals(true, error.message.orEmpty().contains("market"))
        assertEquals(true, error.message.orEmpty().contains("laser_mk1"))
    }

    private class Fixture(val slices: MarketSlices, private val engine: PlayerEngine) {
        suspend fun player() = engine.current().getOrThrow() as PlayerState.Active
    }

    private fun fixture(includeSecondFinite: Boolean = false): Fixture {
        val player = PlayerEngine(
            "p",
            PlayerState.Active(
                playerId = "p",
                credits = 200,
                ships = listOf(ShipInstance(id = "s", templateId = "scout", name = "S", hullId = "hull_mk1")),
                activeShipId = "s",
            ),
        )
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(
                    id = "all",
                    labelKey = "all",
                    offers = listOfNotNull(
                        MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = 2),
                        MarketOffer(MarketKind.ITEM, "food", 10, stock = null),
                        if (includeSecondFinite) {
                            MarketOffer(MarketKind.MODULE, "shield_mk1", 10, stock = 5)
                        } else {
                            null
                        },
                    ),
                ),
            ),
        )
        return Fixture(MarketSlices(mapOf("market" to market), MarketEngine, player), player)
    }
}
