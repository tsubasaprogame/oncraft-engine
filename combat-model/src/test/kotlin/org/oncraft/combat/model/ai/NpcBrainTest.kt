package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState

/**
 * TD-81 (этап 6.1): каркас Utility AI.
 * На заглушках (все score=0) NpcBrain.decide возвращает Idle.
 */
class NpcBrainTest {

    private fun ship(id: String): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(0, 0),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_TRADER
    )

    private fun ctx(role: NpcRole, goal: NpcGoal = NpcGoal.Idle): NpcContext {
        val state = NpcState(role = role, goal = goal)
        return NpcContext(
            self = NpcSelf(ship = ship("npc-1"), state = state, role = role),
            system = StarSystem(id = "sys", name = "Sys"),
            systemState = SystemState(systemId = "sys"),
            nearby = emptyList(),
            tick = 0,
            currentGoal = goal
        )
    }

    @Test
    fun `stub considerations produce Idle`() {
        // Только заглушки (без TRADE/FLEE/PATROL/PURSUE) → Idle.
        NpcBrain.debugEnabled = false
        val stubs = listOf(
            DefendConsideration, IdleConsideration
        )
        assertEquals(NpcGoal.Idle, NpcBrain.decideWith(stubs, ctx(NpcRole.TRADER)))
        assertEquals(NpcGoal.Idle, NpcBrain.decideWith(stubs, ctx(NpcRole.PIRATE)))
    }

    @Test
    fun `RoleWeights has matrix for all roles`() {
        for (role in NpcRole.entries) {
            for (type in ConsiderationType.entries) {
                // Не бросает и возвращает значение в [0..1].
                val w = role.weight(type)
                assertTrue(w in 0f..1f, "weight out of range: $role/$type = $w")
            }
        }
        // Конкретные значения из дизайна.
        assertEquals(1.0f, NpcRole.TRADER.weight(ConsiderationType.TRADE))
        assertEquals(1.0f, NpcRole.PIRATE.weight(ConsiderationType.PURSUE))
        assertEquals(1.0f, NpcRole.PATROL.weight(ConsiderationType.DEFEND))
        assertEquals(1.0f, NpcRole.CIVILIAN.weight(ConsiderationType.FLEE))
    }

    @Test
    fun `stub considerations have score zero`() {
        val c = ctx(NpcRole.TRADER)
        assertEquals(0f, DefendConsideration.score(c))
        assertEquals(0f, IdleConsideration.score(c))
    }

    // ---- Ядро алгоритма (argmax / hysteresis / tie-break / fallback) на фейках ----

    /** Фейковое рассмотрение с заданным score и предлагаемым goal. */
    private class Fake(
        override val type: ConsiderationType,
        private val s: Float,
        private val goal: NpcGoal,
        private val owns: (NpcGoal) -> Boolean = { false }
    ) : Consideration {
        override fun score(ctx: NpcContext): Float = s
        override fun propose(ctx: NpcContext): NpcGoal = goal
        override fun canOwn(goal: NpcGoal): Boolean = owns(goal)
    }

    @Test
    fun `argmax picks highest weighted score`() {
        NpcBrain.debugEnabled = false
        val trade = Fake(ConsiderationType.TRADE, 0.5f, NpcGoal.TravelTo("a"))
        val flee = Fake(ConsiderationType.FLEE, 0.4f, NpcGoal.FleeFrom("p"))
        // TRADER: TRADE w=1.0 (0.5), FLEE w=0.8 (0.32) → TRADE wins.
        val result = NpcBrain.decideWith(listOf(trade, flee), ctx(NpcRole.TRADER))
        assertEquals(NpcGoal.TravelTo("a"), result)
    }

    @Test
    fun `role weight flips the winner`() {
        NpcBrain.debugEnabled = false
        val trade = Fake(ConsiderationType.TRADE, 0.5f, NpcGoal.TravelTo("a"))
        val flee = Fake(ConsiderationType.FLEE, 0.4f, NpcGoal.FleeFrom("p"))
        // CIVILIAN: TRADE w=0.3 (0.15), FLEE w=1.0 (0.4) → FLEE wins.
        val result = NpcBrain.decideWith(listOf(trade, flee), ctx(NpcRole.CIVILIAN))
        assertEquals(NpcGoal.FleeFrom("p"), result)
    }

    @Test
    fun `tie-break by consideration ordinal is deterministic`() {
        NpcBrain.debugEnabled = false
        // Оба score=0.5, RANGER weights равны → побеждает меньший ordinal (TRADE).
        val trade = Fake(ConsiderationType.TRADE, 0.5f, NpcGoal.TravelTo("t"))
        val flee = Fake(ConsiderationType.FLEE, 0.5f, NpcGoal.FleeFrom("f"))
        val result = NpcBrain.decideWith(listOf(flee, trade), ctx(NpcRole.RANGER))
        // RANGER: TRADE w=0.5, FLEE w=0.5 → равные веса → tie-break по ordinal (TRADE=0 < FLEE=1).
        assertEquals(NpcGoal.TravelTo("t"), result)
    }

    @Test
    fun `tie-break selects lowest consideration type ordinal for equal scores`() {
        NpcBrain.debugEnabled = false
        val trade = Fake(ConsiderationType.TRADE, 0.5f, NpcGoal.TravelTo("t"))
        val flee = Fake(ConsiderationType.FLEE, 0.5f, NpcGoal.FleeFrom("f"))

        val chosen = NpcBrain.decideWith(listOf(flee, trade), ctx(NpcRole.RANGER))

        assertEquals(ConsiderationType.TRADE, when (chosen) {
            is NpcGoal.TravelTo -> ConsiderationType.TRADE
            is NpcGoal.FleeFrom -> ConsiderationType.FLEE
            else -> error("Unexpected goal: $chosen")
        })
    }

    @Test
    fun `hysteresis keeps current goal when close`() {
        NpcBrain.debugEnabled = false
        val current = NpcGoal.FleeFrom("p")
        val flee = Fake(ConsiderationType.FLEE, 0.45f, current, owns = { it == current })
        val trade = Fake(ConsiderationType.TRADE, 0.5f, NpcGoal.TravelTo("a"))
        // FLEE w=0.8 → 0.36; TRADE w=1.0 → 0.50. Разница 0.14 > HYSTERESIS 0.1 → TRADE.
        val far = NpcBrain.decideWith(listOf(trade, flee), ctx(NpcRole.TRADER, current))
        assertEquals(NpcGoal.TravelTo("a"), far)
        // FLEE 0.48*0.8=0.384; TRADE 0.47*1.0=0.47. Разница 0.086 < 0.1 → keep FLEE.
        val flee2 = Fake(ConsiderationType.FLEE, 0.48f, current, owns = { it == current })
        val trade2 = Fake(ConsiderationType.TRADE, 0.47f, NpcGoal.TravelTo("a"))
        val kept = NpcBrain.decideWith(listOf(trade2, flee2), ctx(NpcRole.TRADER, current))
        assertEquals(current, kept)
    }

    @Test
    fun `fallback to Idle when no active considerations`() {
        NpcBrain.debugEnabled = false
        val idle = Fake(ConsiderationType.IDLE, 0.0f, NpcGoal.Idle)
        val trade = Fake(ConsiderationType.TRADE, 0.0f, NpcGoal.TravelTo("a"))
        val result = NpcBrain.decideWith(listOf(trade, idle), ctx(NpcRole.TRADER))
        assertEquals(NpcGoal.Idle, result)
    }
}
