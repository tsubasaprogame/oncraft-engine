package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.ReputationSnapshot
import kotlin.random.Random

/**
 * «Быстрые победы» NPC AI (2026-10-25): собственное состояние влияет на решение.
 *
 * До этого NPC решал только по окружению — кто рядом и враждебен ли.
 * Раненый пират охотился так же охотно, как целый; нищий торговец не шёл
 * зарабатывать; навыки пилота из blueprint не читались вообще.
 *
 * Здесь проверяется именно это: HP, кредиты и навыки меняют score.
 */
class NpcStateConsiderationsTest {

    private fun ship(
        id: String,
        x: Int,
        y: Int,
        controller: ControllerType,
        faction: String,
        hullHp: Int = 100,
        maxHullHp: Int = 100,
    ): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "scout",
            name = id,
            hullHp = hullHp,
            maxHullHp = maxHullHp,
        ),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
        faction = faction,
    )

    private fun registryWith(vararg entries: Triple<String, NpcRole, Float>): InstanceRegistry {
        val reg = InstanceRegistry()
        for ((id, role, raid) in entries) {
            reg.add(
                PersistentInstance(
                    instanceId = id, blueprintId = "bp",
                    location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                    state = InstanceState.ALIVE,
                )
            )
            reg.updateState(id, NpcState(role = role, goal = NpcGoal.Idle, raidTendency = raid))
        }
        return reg
    }

    private fun systemWithStation(): StarSystem = StarSystem(
        id = "sys", name = "Sys", width = 2000, height = 2000,
        stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000))),
    )

    private fun ctx(
        selfShip: ShipInSpace,
        role: NpcRole,
        goal: NpcGoal = NpcGoal.Idle,
        nearby: List<ShipInSpace> = emptyList(),
        registry: InstanceRegistry? = null,
        fleeing: Boolean = false,
        credits: Int = 500,
        hp: Int? = null,
        maxHp: Int? = null,
        skills: Map<String, Int> = emptyMap(),
    ): NpcContext {
        val state = NpcState(role = role, goal = goal, isFleeing = fleeing, credits = credits)
        return NpcContext(
            self = NpcSelf(ship = selfShip, state = state, role = role),
            system = systemWithStation(),
            systemState = SystemState(systemId = "sys"),
            nearby = nearby,
            tick = 0,
            currentGoal = goal,
            hp = hp,
            maxHp = maxHp,
            skills = skills,
            registry = registry,
            isHostile = org.oncraft.combat.model.TestFactions.isHostile,
            rng = Random(1),
            reputation = ReputationSnapshot.empty(),
        )
    }

    // --- HP: раненый убегает, а не преследует ---

    @Test
    fun `wounded trader flees instead of trading`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f),
        )
        val healthy = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            hp = 100, maxHp = 100,
        )
        val wounded = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            hp = 20, maxHp = 100,
        )

        val healthyFlee = FleeConsideration.score(healthy)
        val woundedFlee = FleeConsideration.score(wounded)

        assertTrue(healthyFlee > 0f, "целый торговец при пирате обязан видеть угрозу")
        assertEquals(
            healthyFlee * NpcStateThresholds.WOUNDED_FLEE_MULTIPLIER,
            woundedFlee,
            0.001f,
            "раненый должен убегать в ${NpcStateThresholds.WOUNDED_FLEE_MULTIPLIER}x сильнее",
        )
    }

    @Test
    fun `wounded pirate stops pursuing prey`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val reg = registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f),
            Triple("t1", NpcRole.TRADER, 0f),
        )
        val healthy = ctx(
            pirate, NpcRole.PIRATE, nearby = listOf(pirate, trader), registry = reg,
            hp = 100, maxHp = 100,
        )
        val wounded = ctx(
            pirate, NpcRole.PIRATE, nearby = listOf(pirate, trader), registry = reg,
            hp = 20, maxHp = 100,
        )

        val healthyScore = PursueConsideration.score(healthy)
        val woundedScore = PursueConsideration.score(wounded)

        assertTrue(healthyScore > 0f, "целый пират должен хотеть преследовать")
        assertEquals(
            healthyScore * NpcStateThresholds.WOUNDED_PURSUE_MULTIPLIER,
            woundedScore,
            0.001f,
            "раненый пират теряет интерес к драке",
        )
    }

    @Test
    fun `wounded trader chooses flee over trade at the brain level`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f),
        )
        val wounded = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            hp = 20, maxHp = 100,
        )
        val goal = NpcBrain.decide(wounded)
        assertTrue(goal is NpcGoal.FleeFrom, "раненый торговец обязан убегать, получил $goal")
    }

    // --- Кредиты ---

    @Test
    fun `poor trader scores higher than rich one`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val poor = ctx(trader, NpcRole.TRADER, credits = 50)
        val rich = ctx(trader, NpcRole.TRADER, credits = 10_000)

        val poorScore = TradeConsideration.score(poor)
        val richScore = TradeConsideration.score(rich)

        assertTrue(
            poorScore > richScore,
            "бедный должен торговать охотнее: poor=$poorScore rich=$richScore",
        )
    }

    @Test
    fun `trade score is capped so it never beats flee under threat`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f),
        )
        // Бедный + опытный торговец — максимальный возможный TRADE-score.
        val ctx = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            credits = 0, skills = mapOf(NpcStateThresholds.SKILL_TRADING to 10),
        )
        val tradeScore = TradeConsideration.score(ctx)
        val fleeScore = FleeConsideration.score(ctx)

        assertTrue(
            tradeScore * 1.0f < fleeScore * 0.8f,
            "TRADE (×вес 1.0) должен проигрывать FLEE (×вес 0.8): trade=$tradeScore flee=$fleeScore",
        )
    }

    // --- Навыки ---

    @Test
    fun `skilled pilot patrols more eagerly`() {
        val guard = ship("g1", 100, 100, ControllerType.AI_PATROL, "guard")
        val novice = ctx(guard, NpcRole.PATROL, skills = mapOf(NpcStateThresholds.SKILL_PILOTING to 1))
        val ace = ctx(guard, NpcRole.PATROL, skills = mapOf(NpcStateThresholds.SKILL_PILOTING to 10))

        val noviceScore = PatrolConsideration.score(novice)
        val aceScore = PatrolConsideration.score(ace)

        assertEquals(
            noviceScore * NpcStateThresholds.SKILLED_PATROL_MULTIPLIER,
            aceScore,
            0.001f,
            "опытный пилот патрулирует активнее",
        )
    }

    @Test
    fun `skilled trader trades more eagerly`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val novice = ctx(trader, NpcRole.TRADER, skills = mapOf(NpcStateThresholds.SKILL_TRADING to 1))
        val ace = ctx(trader, NpcRole.TRADER, credits = 10_000, skills = mapOf(NpcStateThresholds.SKILL_TRADING to 10))
        val richNovice = ctx(trader, NpcRole.TRADER, credits = 10_000, skills = mapOf(NpcStateThresholds.SKILL_TRADING to 1))

        assertTrue(
            TradeConsideration.score(ace) > TradeConsideration.score(richNovice),
            "опытный торговец активнее неопытного при равных деньгах",
        )
        assertTrue(novice.skill(NpcStateThresholds.SKILL_TRADING) == 1)
    }

    @Test
    fun `missing hp data is treated as healthy`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val noData = ctx(trader, NpcRole.TRADER, hp = null, maxHp = null)
        assertEquals(null, noData.hpFraction, "без данных доля HP неизвестна")

        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f),
        )
        val ctxThreat = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            hp = null, maxHp = null,
        )
        // Без данных — не ранен, обычный score без множителя.
        val base = FleeConsideration.score(ctxThreat)
        val healthy = ctx(
            trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg,
            hp = 100, maxHp = 100,
        )
        assertEquals(FleeConsideration.score(healthy), base, 0.001f)
    }

    @Test
    fun `hpFraction clamps to valid range`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        assertEquals(0.5f, ctx(trader, NpcRole.TRADER, hp = 50, maxHp = 100).hpFraction)
        assertEquals(0f, ctx(trader, NpcRole.TRADER, hp = 0, maxHp = 100).hpFraction)
        assertEquals(1f, ctx(trader, NpcRole.TRADER, hp = 150, maxHp = 100).hpFraction)
        assertEquals(null, ctx(trader, NpcRole.TRADER, hp = 10, maxHp = 0).hpFraction)
    }
}
