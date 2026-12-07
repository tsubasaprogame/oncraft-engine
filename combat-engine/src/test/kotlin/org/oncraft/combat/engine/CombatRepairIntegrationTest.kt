package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.ScheduledTask
import org.oncraft.tick.model.TickScheduler
import org.oncraft.tick.model.DefaultScheduledTask
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Integration tests for Scheduler ↔ Task interaction.
 *
 * Verifies that Combat and Repair tasks work together deterministically:
 * - Priority ordering (combat before repair)
 * - Phase gating (combat inactive during PLANNING)
 * - State mutation (hp changes are deterministic)
 */
class CombatRepairIntegrationTest {

    @Test
    fun `combat and repair mutate hp in deterministic order`() {
        // Ship: hp=100
        // Combat deals 10 damage (priority=10)
        // Repair heals 5 hp (priority=20)
        // Run 1 tick in RESOLVING
        // Verify: hp == 95 (100 - 10 + 5)
        // IMPORTANT: if priority is swapped — hp will be 90 (5 - 10 = -5, but not below 0)

        val scheduler = TickScheduler()

        var currentHp = 100
        var currentMaxHp = 100

        // Combat task: deals damage
        scheduler.register(object : ScheduledTask {
            override val id = "combat"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp - 10).coerceAtLeast(0)
                return state
            }
        })

        // Repair task: heals hp
        scheduler.register(object : ScheduledTask {
            override val id = "repair"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp + 5).coerceAtMost(currentMaxHp)
                return state
            }
        })

        scheduler.processTick(0, "state")

        assertEquals(95, currentHp, "combat deals 10, repair heals 5: 100 - 10 + 5 = 95")
    }

    @Test
    fun `combat does not fire during PLANNING phase`() {
        // Ship: hp=100
        // Phase = PLANNING
        // Run 1 tick
        // Verify: hp == 100 (combat didn't fire, repair didn't run because combat is inactive)

        val scheduler = TickScheduler()

        var currentHp = 100

        // Combat task: inactive (PLANNING phase)
        scheduler.register(object : ScheduledTask {
            override val id = "combat"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = false // PLANNING
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp - 10).coerceAtLeast(0)
                return state
            }
        })

        // Repair task: always active, but interval=90 (won't run on tick 0)
        scheduler.register(DefaultScheduledTask("repair", priority = 20, intervalTicks = 90))

        scheduler.processTick(0, "state")

        assertEquals(100, currentHp, "combat inactive in PLANNING, repair interval=90 not yet")
    }

    @Test
    fun `repair does not exceed max hp`() {
        // Ship: hp=98, maxHp=100
        // Repair heals 5 hp
        // Run 1 tick
        // Verify: hp == 100 (not 103)

        val scheduler = TickScheduler()

        var currentHp = 98
        val maxHp = 100

        scheduler.register(object : ScheduledTask {
            override val id = "repair"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp + 5).coerceAtMost(maxHp)
                return state
            }
        })

        scheduler.processTick(0, "state")

        assertEquals(100, currentHp, "repair capped at maxHp: min(98+5, 100) = 100")
    }

    @Test
    fun `priority swap changes outcome`() {
        // Same logic, but repair runs BEFORE combat
        // Ship: hp=100
        // Repair heals 5 (priority=10)
        // Combat deals 10 (priority=20)
        // Verify: hp == 95 (100 + 5 - 10 = 95)
        // Note: with hp >= 10, order doesn't matter for this case
        // But if hp was low, order WOULD matter (repair first saves ship)

        val scheduler = TickScheduler()

        var currentHp = 8 // Low hp — order matters!

        // Repair first (priority=10)
        scheduler.register(object : ScheduledTask {
            override val id = "repair"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp + 5).coerceAtMost(100)
                return state
            }
        })

        // Combat second (priority=20)
        scheduler.register(object : ScheduledTask {
            override val id = "combat"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                currentHp = (currentHp - 10).coerceAtLeast(0)
                return state
            }
        })

        scheduler.processTick(0, "state")

        // Order: repair (8+5=13) → combat (13-10=3)
        assertEquals(3, currentHp, "repair first: 8+5=13, then combat: 13-10=3")
    }
}
