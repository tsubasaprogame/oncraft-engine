package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.engine.NpcEconomy
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверяет связку «посадка → ангар → покупка на рынке объекта».
 *
 * Экономика NPC живёт в `:world-engine` и не знает, что рынок — это
 * facility планеты. Этот слой (`:slices-session`) находит `earth_market`
 * на объекте `earth` и передаёт `Market` в `NpcEconomy`.
 */
class NpcHangarPurchaseTest {

    private val system = StarSystem(
        id = "sol",
        name = "Sol",
        width = 1000,
        height = 1000,
        planets = listOf(
            Planet(
                id = "earth",
                name = "Earth",
                coordinates = Coordinates(500, 500),
                radius = 40,
                facilities = listOf(
                    Facility(
                        id = "earth_spaceport",
                        name = "Earth Spaceport",
                        type = FacilityType.SPACEPORT,
                    ),
                    Facility(
                        id = "earth_market",
                        name = "Grand Bazaar",
                        type = FacilityType.MARKET,
                    ),
                ),
            ),
        ),
    )

    private val market = Market(
        facilityId = "earth_market",
        tabs = listOf(
            MarketTab(
                id = "goods",
                labelKey = "ui.market.tab_goods",
                offers = listOf(
                    MarketOffer(
                        kind = MarketKind.ITEM,
                        templateId = "food",
                        price = 20L,
                        stock = 20,
                    ),
                ),
            ),
        ),
    )

    private fun service(registry: InstanceRegistry) = HangarTransitionService(
        registry = registry,
        map = system,
        rng = { Random(7) },
        tradeTargets = { listOf("earth") },
        npcShipFactory = null,
        marketFor = { facilityId -> if (facilityId == "earth_market") market else null },
    )

    private fun shipAtEarth(cargoCapacity: Int) = ShipInSpace(
        shipId = "npc-1",
        ship = ShipInstance(
            id = "npc-1",
            templateId = "trader_template",
            name = "Trader",
            cargoCapacity = cargoCapacity,
        ),
        coordinates = Coordinates(500, 500),
        controller = ControllerType.AI_TRADER,
        faction = "merchants",
    )

    @Test
    fun `landing records ship cargo capacity then npc buys from the planet market`() {
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "npc-1",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("sol", Coordinates(500, 500)),
                state = InstanceState.ALIVE,
            ),
        )
        registry.updateState(
            "npc-1",
            NpcState(
                role = NpcRole.TRADER,
                goal = NpcGoal.Landing(targetObjectId = "earth", untilTick = 0L),
                credits = NpcEconomy.RICH_CREDITS + 1_000,
            ),
        )

        val service = service(registry)
        val landed = service.process(
            initial = SystemState(
                systemId = "sol",
                ships = mapOf("npc-1" to shipAtEarth(cargoCapacity = 42)),
            ),
            currentTick = 0L,
        )

        val hangar = registry.byId("npc-1")?.location as? InstanceLocation.InHangar
        assertTrue(hangar != null, "NPC должен оказаться в ангаре после посадки")
        assertEquals(
            42,
            registry.getState("npc-1")?.cargoCapacity,
            "вместимость трюма должна сохраниться на время стоянки",
        )

        // 64 — рабочий тик экономики (TICKS_PER_CREDIT), untilTick ещё далеко.
        service.process(initial = landed.state, currentTick = 64L)

        val after = registry.getState("npc-1")!!
        assertTrue(after.cargo.isNotEmpty(), "NPC обязан купить товар в ангаре с рынком")
        assertTrue(after.credits < NpcEconomy.RICH_CREDITS + 1_000, "покупка списывает кредиты")
        assertTrue(
            after.cargo.values.sum() <= 42,
            "покупка не должна превышать вместимость корабля: ${after.cargo}",
        )
    }

    @Test
    fun `hangar without a market keeps cargo empty`() {
        // Станция без MARKET-facility: рынка нет, покупки быть не должно.
        val stationSystem = StarSystem(
            id = "sol",
            name = "Sol",
            width = 1000,
            height = 1000,
            stations = listOf(
                StationLocation(
                    stationId = "station-1",
                    coordinates = Coordinates(500, 500),
                ),
            ),
        )
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "npc-2",
                blueprintId = "trader_template",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station-1", "sol"),
                    takeoffCoordinates = Coordinates(500, 500),
                ),
                state = InstanceState.ALIVE,
            ),
        )
        registry.updateState(
            "npc-2",
            NpcState(
                role = NpcRole.TRADER,
                goal = NpcGoal.WaitInHangar(untilTick = 100_000L),
                credits = NpcEconomy.RICH_CREDITS + 1_000,
                cargoCapacity = 42,
            ),
        )

        HangarTransitionService(
            registry = registry,
            map = stationSystem,
            rng = { Random(7) },
            tradeTargets = { listOf("station-1") },
            npcShipFactory = null,
            marketFor = { null },
        ).process(initial = SystemState(systemId = "sol"), currentTick = 64L)

        assertTrue(
            registry.getState("npc-2")!!.cargo.isEmpty(),
            "без рынка NPC не должен покупать товар",
        )
    }
}
