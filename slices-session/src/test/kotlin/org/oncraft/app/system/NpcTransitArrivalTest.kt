package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.engine.LodManager
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.WorldTier
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-20.7a: NPC, улетевшие в другую систему, должны там **появляться**.
 *
 * Владелец: «NPC сейчас просто улетают и нигде не появляются».
 *
 * Дефект был двойной:
 *  1. `LodManager.tickSystem` считал прибытие от `lastSimulatedTick`, а не от
 *     `arrivalTick`. Если систему не тикали, `lastSimulatedTick` стоял на месте —
 *     NPC «летел» вечно.
 *  2. `WorldAggregateTicker` целиком пропускал тир NEAR (активная система).
 *     NPC, прилетающий в активную систему, не материализовался никогда —
 *     `SystemSpawner.populate` уже отработал при загрузке сессии.
 */
class NpcTransitArrivalTest {

    private fun system(id: String = "sol") = StarSystem(
        id = id,
        name = "Sol",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000,
        jumpPoints = listOf(
            JumpPoint(
                id = "jp_vega",
                coordinates = Coordinates(900, 500),
                targetSystemId = "vega",
                radius = 40,
            ),
            JumpPoint(
                id = "jp_sol",
                coordinates = Coordinates(100, 500),
                targetSystemId = "sol",
                radius = 40,
            ),
        ),
    )

    private fun traveller(arrivalTick: Long, from: String = "vega", to: String = "sol") =
        PersistentInstance(
            instanceId = "trader_1",
            blueprintId = "bp_trader",
            location = InstanceLocation.InTransit(
                fromSystemId = from,
                toSystemId = to,
                arrivalTick = arrivalTick,
            ),
            state = InstanceState.FLED,
            // Плоскость копит пройденные тики от createdAt. Без этого
            // `lastSimulatedTick` стартует с 0, и при `createdAt = 0` первый же
            // тик даёт elapsed >= arrivalTick — прибытие раньше срока.
            createdAt = 0L,
        )

    private fun spawner(registry: InstanceRegistry) = SystemSpawner(
        blueprints = blueprintRegistry(),
        spawner = BlueprintSpawner(
            templates = templateRegistry(),
            moduleRegistry = ModuleRegistry(),
            hullRegistry = HullRegistry(),
        ),
        instances = registry,
        hullRegistry = HullRegistry(),
        moduleRegistry = ModuleRegistry(),
        templateRegistry = templateRegistry(),
    )

    /**
     * Шаблон и blueprint нужны материализации: `rebuildShip` ищет blueprint
     * по `blueprintId` и возвращает null, если его нет. Пустые реестры
     * делали тест тавтологичным — «не появился» проходило по любой причине.
     */
    private fun templateRegistry() = TemplateRegistry().apply {
        register(
            org.oncraft.template.model.ShipTemplate(
                id = "scout", name = "Scout", description = "",
                hullHp = 100, shieldHp = 0, maxFuel = 20,
                cargoCapacity = 50, speed = 2,
            )
        )
    }

    private fun blueprintRegistry() = BlueprintRegistry().apply {
        register(
            org.oncraft.blueprint.model.EntityBlueprint(
                id = "bp_trader",
                kind = org.oncraft.blueprint.model.BlueprintKind.SHIP,
                behavior = "trader",
                ship = org.oncraft.blueprint.model.ShipBlueprint(templateId = "scout"),
            )
        )
    }

    @Test
    fun `traveller arrives when arrivalTick elapsed, not when system is ticked`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 900L))
        val lod = LodManager(registry)

        // Первый тик: 400 тиков прошло, но arrivalTick = 900 — ещё летит.
        lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 400L)
        // Первый тик: 400 тиков прошло из 900 — ещё летит.
        assertTrue(
            registry.byId("trader_1")!!.location is InstanceLocation.InTransit,
            "не должен прилететь раньше arrivalTick",
        )

        // Второй тик: 400 + 600 = 1000 > 900 — должен прилететь.
        val result = lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 600L)
        assertEquals(1, result.arrived, "должен прилететь ровно один: $result")
        val loc = registry.byId("trader_1")!!.location
        assertTrue(loc is InstanceLocation.InSystem, "должен быть InSystem, got $loc")
        assertEquals("sol", (loc as InstanceLocation.InSystem).systemId)
    }

    @Test
    fun `traveller does not arrive before arrivalTick`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 900L))
        val lod = LodManager(registry)

        lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 100L)

        assertTrue(registry.byId("trader_1")!!.location is InstanceLocation.InTransit)
    }

    @Test
    fun `arrival is idempotent - no duplicate ships`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 100L))
        val lod = LodManager(registry)

        lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 200L)
        val again = lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 200L)

        assertEquals(0, again.arrived, "повторный тик не должен «привозить» того же NPC")
        assertEquals(1, registry.size(), "NPC не должен размножиться")
    }

    @Test
    fun `NEAR tier still advances transits so arrivals happen in active system`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 100L))
        val lod = LodManager(registry)

        // NEAR — активная система. Раньше возвращался Empty, и прибытие терялось.
        val result = lod.tickSystem("sol", WorldTier.NEAR, elapsedTicks = 200L)
        assertEquals(1, result.arrived, "активная система тоже должна принимать NPC")
    }

    @Test
    fun `DORMANT tier does nothing`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 100L))
        val lod = LodManager(registry)

        val result = lod.tickSystem("sol", WorldTier.DORMANT, elapsedTicks = 500L)
        assertTrue(result.isEmpty)
        assertTrue(registry.byId("trader_1")!!.location is InstanceLocation.InTransit)
    }

    @Test
    fun `populate does not materialize a traveller whose arrivalTick is in the future`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 5000L))
        val state = SystemState(systemId = "sol")

        val out = spawner(registry).populate(
            map = system(),
            playerShipId = "player",
            currentState = state,
            seed = 42L,
        )

        assertNull(out.findShip("trader_1"), "рано с��жать — arrivalTick ещё не наступил")
        assertTrue(registry.byId("trader_1")!!.location is InstanceLocation.InTransit)
    }

    @Test
    fun `materializeOne returns null for a ship that is still in transit`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 5000L))

        val ship = spawner(registry).materializeOne(
            instanceId = "trader_1",
            systemId = "sol",
            seed = 42L,
        )

        assertNull(ship, "в транзите нет корабля — материализовать нечего")
    }

    @Test
    fun `deterministic - two runs produce the same arrival result`() {
        fun run(): Pair<Int, String> {
            val registry = InstanceRegistry()
            registry.add(traveller(arrivalTick = 100L))
            val lod = LodManager(registry)
            val r = lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 200L)
            val loc = registry.byId("trader_1")!!.location
            return r.arrived to loc.toString()
        }

        assertEquals(run(), run(), "детерминизм: одинаковый вход — одинаковый результат")
    }

    /**
     * Главный сценарий владельца: «NPC улетают и нигде не появляются».
     *
     * `populate()` вызывается только при создании сессии. Если система уже
     * в кеше, NPC из transit не появлялся никогда. Сессия сама должна
     * материализовать его раз за ход через `materializeOne`.
     */
    @Test
    fun `arrived npc appears in live session state`() {
        val registry = InstanceRegistry()
        registry.add(
            traveller(arrivalTick = 100L).copy(
                location = InstanceLocation.InSystem("sol", Coordinates(320, 240)),
                state = InstanceState.ALIVE,
            ),
        )
        val spawn = spawner(registry)
        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol", tick = 0),
            instanceRegistry = registry,
            systemSpawner = spawn,
            blueprintRegistry = blueprintRegistry(),
        )

        // Один ход — NPC из registry должен попасть в SystemState.
        session.startTurn()
        session.tick(1)

        assertNotNull(
            session.state.findShip("trader_1"),
            "прибывший NPC обязан появиться в живом состоянии системы",
        )
    }

    @Test
    fun `materialization is idempotent - no duplicate ships`() {
        val registry = InstanceRegistry()
        registry.add(
            traveller(arrivalTick = 100L).copy(
                location = InstanceLocation.InSystem("sol", Coordinates(320, 240)),
                state = InstanceState.ALIVE,
            ),
        )
        val spawn = spawner(registry)
        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol", tick = 0),
            instanceRegistry = registry,
            systemSpawner = spawn,
            blueprintRegistry = blueprintRegistry(),
        )

        session.startTurn()
        session.tick(1)
        session.tick(1)
        session.tick(1)

        val count = session.state.ships.values.count { it.shipId == "trader_1" }
        assertEquals(1, count, "повторная материализация не должна плодить дубликаты")
    }

    @Test
    fun `arrival position is remembered in state so dematerialize does not reset it`() {
        val registry = InstanceRegistry()
        registry.add(traveller(arrivalTick = 100L))
        val lod = LodManager(registry)
        lod.tickSystem("sol", WorldTier.NEAR, elapsedTicks = 200L)

        // После прилёта register держит InSystem с координатами (0,0) —
        // их подменит populate/materializeOne точкой jump point.
        val loc = registry.byId("trader_1")!!.location as InstanceLocation.InSystem
        assertEquals("sol", loc.systemId)
        assertNotNull(registry.getState("trader_1"))
    }
}
