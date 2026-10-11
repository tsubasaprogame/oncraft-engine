package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.space.model.*
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import kotlin.math.absoluteValue
import kotlin.random.Random

/**
 * TD-78 Step 6 (MVP/заглушка): поведение PIRATE.
 * Пираты летают как торговцы, но преследуют одиноких торговцев.
 */
class NpcBehaviorPirateTest {

    private fun ship(
        id: String,
        x: Int,
        y: Int,
        controller: ControllerType
    ): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
        faction = factionFor(controller)
    )

    /** Фракция по контроллеру (как в реальном контенте). */
    private fun factionFor(controller: ControllerType): String = when (controller) {
        ControllerType.AI_PIRATE -> "pirates"
        ControllerType.AI_TRADER, ControllerType.AI_CIVILIAN -> "merchants"
        ControllerType.AI_PATROL -> "federation"
        else -> "neutral"
    }

    private fun registryWith(vararg roles: Pair<String, NpcRole>): InstanceRegistry {
        val reg = InstanceRegistry()
        for ((id, role) in roles) {
            reg.add(
                PersistentInstance(
                    instanceId = id,
                    blueprintId = "bp",
                    location = InstanceLocation.InSystem("test-system", Coordinates(0, 0)),
                    state = InstanceState.ALIVE
                )
            )
            reg.updateState(id, NpcState(role = role, goal = NpcGoal.Idle))
        }
        return reg
    }

    private fun systemWithStation(): StarSystem = StarSystem(
        id = "test-system",
        name = "Test",
        width = 2000,
        height = 2000,
        stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(500, 500)))
    )

    private fun tickFor(instanceId: String, interval: Long = 5L): Long {
        val offset = instanceId.hashCode().toLong().absoluteValue
        for (t in 0L..interval) {
            if ((t + offset) % interval == 0L) return t   // note: TravelTo uses 5, others 15
        }
        return 0L
    }

    /** Тик, проходящий троттлинг для обоих интервалов (5 и 15). */
    private fun tick15(instanceId: String): Long {
        val offset = instanceId.hashCode().toLong().absoluteValue
        for (t in 0L..15L) if ((t + offset) % 15L == 0L) return t
        return 0L
    }

    @Test
    fun `PIRATE flies like TRADER when no targets`() {
        // Нет торговцев рядом → пират ведёт себя как торговец (Idle → TravelTo).
        val reg = registryWith("pirate-1" to NpcRole.PIRATE)
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE))
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(goal is NpcGoal.TravelTo, "Pirate without prey flies like trader. Got: $goal")
    }

    @Test
    fun `PIRATE pursues nearby lone TRADER`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE),
                "trader-1" to ship("trader-1", 200, 100, ControllerType.AI_TRADER)  // dist 100 < 300
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(goal is NpcGoal.Pursue, "Pirate must pursue lone trader. Got: $goal")
        assertEquals("trader-1", (goal as NpcGoal.Pursue).shipId)
    }

    @Test
    fun `PIRATE does not pursue TRADER escorted by PATROL`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER,
            "patrol-1" to NpcRole.PATROL
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE),
                "trader-1" to ship("trader-1", 200, 100, ControllerType.AI_TRADER),
                "patrol-1" to ship("patrol-1", 220, 100, ControllerType.AI_PATROL)  // рядом с жертвой
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(goal !is NpcGoal.Pursue, "Pirate must NOT pursue escorted trader. Got: $goal")
    }

    @Test
    fun `PIRATE loses interest when target escapes`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // Пират уже преследует, но цель уже далеко (> SCAN_RADIUS).
        reg.updateState(
            "pirate-1",
            NpcState(
                role = NpcRole.PIRATE,
                goal = NpcGoal.Pursue("trader-1", untilTick = 100_000L)
            )
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 0, 0, ControllerType.AI_PIRATE),
                "trader-1" to ship("trader-1", 500, 0, ControllerType.AI_TRADER)  // 500 > 300
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(
            goal !is NpcGoal.Pursue || (goal as NpcGoal.Pursue).shipId != "trader-1",
            "Pirate must drop far target. Got: $goal"
        )
    }

    @Test
    fun `PIRATE cycles to new target after catch`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER,
            "trader-2" to NpcRole.TRADER
        )
        // Пират преследует trader-1, который уже пойман (dist < CATCH_DISTANCE).
        reg.updateState(
            "pirate-1",
            NpcState(
                role = NpcRole.PIRATE,
                goal = NpcGoal.Pursue("trader-1", untilTick = 100_000L)
            )
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE),
                "trader-1" to ship("trader-1", 120, 100, ControllerType.AI_TRADER),  // пойман
                "trader-2" to ship("trader-2", 300, 100, ControllerType.AI_TRADER)   // новая цель
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        // После «поймал» — WaitAt (заглушка).
        assertTrue(goal is NpcGoal.WaitAt, "After catch → WaitAt. Got: $goal")
    }

    @Test
    fun `TRADER flees from nearby PIRATE`() {
        val reg = registryWith(
            "trader-1" to NpcRole.TRADER,
            "pirate-1" to NpcRole.PIRATE
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "trader-1" to ship("trader-1", 100, 100, ControllerType.AI_TRADER),
                "pirate-1" to ship("pirate-1", 200, 100, ControllerType.AI_PIRATE)  // 100 < 200
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("trader-1")!!.goal
        assertTrue(goal is NpcGoal.FleeFrom, "Trader must flee from nearby pirate. Got: $goal")
        assertEquals("pirate-1", (goal as NpcGoal.FleeFrom).shipId)
    }

    // ---- TD-78 Step 6 (регрессия): flee-to-hangar должен ЗАВЕРШАТЬСЯ посадкой ----

    @Test
    fun `TRADER fleeing reaches hangar and switches to DockAt`() {
        // Регрессия (коммит 95a8fbd): торговец в FleeFrom долетает до ангара,
        // но не садится — ветка FleeFrom не имеет перехода в DockAt.
        val map = StarSystem(
            id = "test-system",
            name = "Test",
            width = 2000,
            height = 2000,
            planets = listOf(
                Planet(
                    id = "hangar-planet", name = "hangar-planet",
                    type = PlanetType.ROCKY,
                    coordinates = Coordinates(500, 500), radius = 50, orbit = null,
                    facilities = listOf(Facility(id = "sp", name = "sp", type = FacilityType.SPACEPORT)),
                    moons = emptyList()
                )
            ),
            jumpPoints = emptyList(), stations = emptyList(), asteroidFields = emptyList()
        )
        val reg = registryWith(
            "trader-1" to NpcRole.TRADER,
            "pirate-1" to NpcRole.PIRATE
        )
        // Торговец УЖЕ в flee, рядом с ангаром (dist до ангара < 50).
        reg.updateState(
            "trader-1",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.FleeFrom("pirate-1"), isFleeing = true)
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                // Торговец в 20 units от ангара (500,500).
                "trader-1" to shipWithFaction("trader-1", 520, 500, ControllerType.AI_TRADER, "merchants"),
                // Пират рядом (в THREAT_RADIUS), чтобы isFleeing не сбросился.
                "pirate-1" to shipWithFaction("pirate-1", 560, 500, ControllerType.AI_PIRATE, "pirates")
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = map,
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("trader-1")!!.goal
        assertTrue(
            goal is NpcGoal.DockAt,
            "Trader in flee, near hangar, must DockAt (not stay FleeFrom). Got: $goal"
        )
    }

    // ---- TD-78 Step 6 (фиксы 1–5): дополнительные тесты ----

    private fun shipWithFaction(
        id: String,
        x: Int,
        y: Int,
        controller: ControllerType,
        faction: String
    ): ShipInSpace = ship(id, x, y, controller).copy(faction = faction)

    @Test
    fun `PIRATE pursues without reputation data`() {
        // TD-80/3e: raidTendency удалён — pirate pursues based on lone trader detection.
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // raidTendency не используется, только для совместимости.
        reg.updateState("pirate-1", NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 0.2f))
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE),
                "trader-1" to ship("trader-1", 200, 100, ControllerType.AI_TRADER)
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        // Без raidTendency pirate pursues lone trader (score = 1.0).
        assertTrue(goal is NpcGoal.Pursue, "Pirate must pursue lone trader. Got: $goal")
    }

    @Test
    fun `TRADER flees from hostile pirate (no raidTendency)`() {
        // TD-80/3e: raidTendency удалён — trader flees based on FactionRegistry.isHostile.
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // raidTendency не используется, только для совместимости.
        reg.updateState("pirate-1", NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 0.1f))
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to shipWithFaction("pirate-1", 100, 100, ControllerType.AI_PIRATE, "pirates"),
                "trader-1" to shipWithFaction("trader-1", 150, 100, ControllerType.AI_TRADER, "merchants")
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("trader-1")!!.goal
        // Без raidTendency trader flees from any hostile pirate (isHostile = true).
        assertTrue(goal is NpcGoal.FleeFrom, "Trader must flee from hostile pirate. Got: $goal")
    }

    @Test
    fun `TRADER does not flee from friendly pirate`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // Пират-охотник, но фракции «дружественные» (не враждебные по таблице).
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to shipWithFaction("pirate-1", 100, 100, ControllerType.AI_PIRATE, "merchants"),
                "trader-1" to shipWithFaction("trader-1", 150, 100, ControllerType.AI_TRADER, "merchants")
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("trader-1")!!.goal
        assertTrue(goal !is NpcGoal.FleeFrom, "Trader must NOT flee from same-faction pirate. Got: $goal")
    }

    @Test
    fun `TRADER flees from hostile aggressive pirate`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to shipWithFaction("pirate-1", 100, 100, ControllerType.AI_PIRATE, "pirates"),
                "trader-1" to shipWithFaction("trader-1", 150, 100, ControllerType.AI_TRADER, "merchants")
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("trader-1")!!.goal
        assertTrue(goal is NpcGoal.FleeFrom, "Trader must flee from hostile pirate. Got: $goal")
        assertTrue(reg.getState("trader-1")!!.isFleeing, "isFleeing flag must be set")
    }

    @Test
    fun `TRADER stops fleeing when pirate is far (hysteresis)`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // Торговец уже в flee, пират дальше THREAT_RADIUS (< выхода), но в пределах exit-порога.
        reg.updateState(
            "trader-1",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.FleeFrom("pirate-1"), isFleeing = true)
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to shipWithFaction("pirate-1", 100, 100, ControllerType.AI_PIRATE, "pirates"),
                "trader-1" to shipWithFaction("trader-1", 450, 100, ControllerType.AI_TRADER, "merchants")  // dist 350 < 300? нет: 350 > 200, но < 300
            )
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "trader-1",
            role = NpcRole.TRADER,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("trader-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        // dist=350 > THREAT_RADIUS*1.5=300 → выход из flee.
        assertFalse(reg.getState("trader-1")!!.isFleeing, "isFleeing must be cleared when pirate is far")
        assertTrue(reg.getState("trader-1")!!.goal !is NpcGoal.FleeFrom)
    }

    @Test
    fun `PIRATE does not fly off bounds`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        // Пират уже ЗА границами карты (2000x2000), преследует — должен бросить погоню.
        reg.updateState(
            "pirate-1",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Pursue("trader-1", untilTick = 100_000L))
        )
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "pirate-1" to ship("pirate-1", 2500, 100, ControllerType.AI_PIRATE),  // x > width+margins → вне карты
                "trader-1" to ship("trader-1", 300, 100, ControllerType.AI_TRADER)
            )
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(goal !is NpcGoal.Pursue, "Pirate out of bounds must abandon pursuit. Got: $goal")
    }

    @Test
    fun `PIRATE gives up when target enters hangar`() {
        val reg = registryWith(
            "pirate-1" to NpcRole.PIRATE,
            "trader-1" to NpcRole.TRADER
        )
        reg.updateState(
            "pirate-1",
            NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Pursue("trader-1", untilTick = 100_000L))
        )
        // Торговец ушёл в ангар — ShipInSpace больше нет в системе.
        val state = SystemState(
            systemId = "test-system",
            ships = mapOf("pirate-1" to ship("pirate-1", 100, 100, ControllerType.AI_PIRATE))
        )

        NpcBehavior.update(
            instanceId = "pirate-1",
            shipId = "pirate-1",
            role = NpcRole.PIRATE,
            registry = reg,
            systemState = state,
            systemMap = systemWithStation(),
            tick = tick15("pirate-1"),
            isHostile = TestFactions.isHostile,
            rng = Random(1)
        )

        val goal = reg.getState("pirate-1")!!.goal
        assertTrue(goal !is NpcGoal.Pursue, "Pirate must give up when target is gone (in hangar). Got: $goal")
    }
}
