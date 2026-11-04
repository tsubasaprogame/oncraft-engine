package org.oncraft.app.save.sections

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.core.errors.Result
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketSaveSectionTest {
    @Test
    fun `market section round trip persists real purchase and sale in save v1`(@TempDir dir: Path) = runBlocking {
        val player = playerEngine()
        val source = slices(laserStock = 3, player = player)
        val registry = SaveRegistry().apply { register(MarketSaveSection(source)) }
        val service = GameSaveService(
            dir,
            registry,
            migrator = SaveMigrator(emptyList(), SaveFormat.CURRENT_VERSION),
        )
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

        assertIs<org.oncraft.market.engine.BuyResult.Success>(source.buy("market", "laser_mk1", 1))
        assertIs<Result.Success<*>>(service.save("slot"))
        val afterPurchase = service.load("slot").getOrThrow()
        assertEquals(1, afterPurchase.formatVersion)
        assertEquals(2, afterPurchase.sections["market"]?.get("market")?.get("laser_mk1")?.asInt())

        val itemId = (player.current().getOrThrow() as PlayerState.Active).inventory.all()
            .single { it.templateId == "laser_mk1" }.id
        assertIs<org.oncraft.market.engine.SellResult.Success>(source.sell("market", itemId, 1))
        assertIs<Result.Success<*>>(service.save("slot"))
        val afterSale = service.load("slot").getOrThrow()
        assertEquals(3, afterSale.sections["market"]?.get("market")?.get("laser_mk1")?.asInt())

        val restored = slices(laserStock = 7)
        assertEquals(mapOf("market" to mapOf("laser_mk1" to 7)), restored.stockSnapshot())
        restored.restoreStock(MarketStockSaveCodec.decode(afterSale.sections.getValue("market"), mapper))
        assertEquals(mapOf("market" to mapOf("laser_mk1" to 3)), restored.stockSnapshot())
    }

    @Test
    fun `save v1 without market section remains valid`(@TempDir dir: Path) {
        java.nio.file.Files.writeString(
            dir.resolve("legacy.json"),
            """{"formatVersion":1,"savedAt":"2026-11-04T00:00:00Z","playerName":"Ranger","sections":{"player":{}}}""",
        )
        val service = GameSaveService(dir, SaveRegistry())

        val save = service.load("legacy").getOrThrow()

        assertEquals(1, save.formatVersion)
        assertEquals(null, save.sections["market"])
    }

    @Test
    fun `strict decoder rejects malformed trees without changing existing stock`() = runBlocking {
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val malformed = listOf(
            "[]",
            "null",
            """{"market":[]}""",
            """{"market":null}""",
            """{"market":"not-an-object"}""",
            """{"market":{"laser_mk1":0,"food":"2"}}""",
            """{"market":{"laser_mk1":0,"food":1.5}}""",
            """{"market":{"laser_mk1":0,"food":1.0}}""",
            """{"market":{"laser_mk1":0,"food":true}}""",
            """{"market":{"laser_mk1":0,"food":null}}""",
            """{"market":{"laser_mk1":0,"food":[]}}""",
            """{"market":{"laser_mk1":0,"food":{}}}""",
            """{"market":{"laser_mk1":0,"food":2147483648}}""",
            """{"market":{"laser_mk1":0,"food":-1}}""",
        )

        malformed.forEach { json ->
            val existing = slices(laserStock = 1)
            val before = existing.stockSnapshot()
            kotlin.test.assertFailsWith<IllegalArgumentException>(json) {
                MarketStockSaveCodec.decode(mapper.readTree(json), mapper)
            }
            assertEquals(before, existing.stockSnapshot(), json)
        }
    }

    private fun playerEngine() = PlayerEngine(
        "p",
        PlayerState.Active(
            playerId = "p",
            credits = 200,
            ships = listOf(
                org.oncraft.ship.model.ShipInstance(
                    id = "s",
                    templateId = "scout",
                    name = "S",
                    hullId = "hull_mk1",
                ),
            ),
            activeShipId = "s",
        ),
    )

    private fun slices(laserStock: Int = 1, player: PlayerEngine = playerEngine()): MarketSlices {
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(
                    id = "all",
                    labelKey = "all",
                    offers = listOf(
                        MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = laserStock),
                        MarketOffer(MarketKind.ITEM, "food", 10, stock = null),
                    ),
                ),
            ),
        )
        return MarketSlices(mapOf("market" to market), MarketEngine, player)
    }
}
