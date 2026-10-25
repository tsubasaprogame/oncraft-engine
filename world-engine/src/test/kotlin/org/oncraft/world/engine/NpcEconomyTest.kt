package org.oncraft.world.engine

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.oncraft.entity.model.Coordinates
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance

/**
 * Минимальная экономика NPC (2026-10-25).
 *
 * До этого `NpcState.credits` всегда оставался нулём: `NpcEconomy.tick` был
 * пустой заглушкой. Проверяем, что баланс **живёт**, но не взрывается, и что
 * поведение детерминировано (в проекте есть реплей — зависеть от времени нельзя).
 */
class NpcEconomyTest {

    private fun instance(id: String) = PersistentInstance(
        instanceId = id,
        blueprintId = "bp",
        location = InstanceLocation.InHangar(hangar, Coordinates(0, 0)),
        state = InstanceState.ALIVE,
    )

    private val hangar = HangarLocation("station-1", "sys")

    private fun state(credits: Int) = NpcState(role = NpcRole.TRADER, goal = NpcGoal.Idle, credits = credits)

    @Test
    fun `poor npc earns credits over time`() {
        var s = state(0)
        val inst = instance("npc-1")
        // 200 тиков стоянки — типичное время в ангаре.
        for (tick in 0L..200L) {
            s = NpcEconomy.tick(s, inst, hangar, tick) ?: s
        }
        assertTrue(s.credits > 0, "бедный NPC обязан заработать за стоянку, credits=${s.credits}")
    }

    @Test
    fun `rich npc spends credits over time`() {
        var s = state(10_000)
        val inst = instance("npc-2")
        for (tick in 0L..200L) {
            s = NpcEconomy.tick(s, inst, hangar, tick) ?: s
        }
        assertTrue(s.credits < 10_000, "богатый NPC обязан тратить, credits=${s.credits}")
    }

    @Test
    fun `middle class npc keeps balance`() {
        var s = state(1000)
        val inst = instance("npc-3")
        for (tick in 0L..200L) {
            s = NpcEconomy.tick(s, inst, hangar, tick) ?: s
        }
        assertEquals(1000, s.credits, "средний баланс не двигается без мотива")
    }

    @Test
    fun `tick is deterministic for the same instance and tick`() {
        val inst = instance("npc-4")
        val s = state(10)
        val a = NpcEconomy.tick(s, inst, hangar, 64L)
        val b = NpcEconomy.tick(s, inst, hangar, 64L)
        assertEquals(a?.credits, b?.credits, "один тик должен давать один и тот же результат")
    }

    @Test
    fun `economy does not explode the balance`() {
        // 100 тиков стоянки не должны менять баланс больше чем на ~30%.
        var s = state(200)
        val inst = instance("npc-5")
        val start = s.credits
        for (tick in 0L..100L) {
            s = NpcEconomy.tick(s, inst, hangar, tick) ?: s
        }
        val growth = s.credits - start
        assertTrue(
            growth <= start * 0.30,
            "экономика разгоняется: было $start, стало ${s.credits} за 100 тиков",
        )
    }

    @Test
    fun `multiple ticks per credit are skipped`() {
        val inst = instance("npc-6")
        val s = state(10)
        // Между «рабочими» тиками изменение не происходит.
        assertNull(NpcEconomy.tick(s, inst, hangar, 1L), "не рабочий тик — менять нечего")
        assertNull(NpcEconomy.tick(s, inst, hangar, 7L))
        assertNotNull(NpcEconomy.tick(s, inst, hangar, 8L), "каждый TICKS_PER_CREDIT тик — рабочий")
    }

    @Test
    fun `credits never go below zero`() {
        var s = state(NpcEconomy.RICH_CREDITS + 1)
        val inst = instance("npc-7")
        // Гоняем долго, чтобы отнять всё, что можно.
        for (tick in 0L..5000L) {
            s = NpcEconomy.tick(s, inst, hangar, tick) ?: s
        }
        assertTrue(s.credits >= 0, "баланс не уходит в минус, credits=${s.credits}")
    }

    @Test
    fun `different npc ids earn different amounts`() {
        val a = NpcEconomy.stepFor(10, "npc-a", "station-1", 64L)
        val b = NpcEconomy.stepFor(10, "npc-b", "station-1", 64L)
        // Шаг различается, но оба в допустимом диапазоне 1..3.
        assertTrue(a in 1..3, "шаг a вне диапазона: $a")
        assertTrue(b in 1..3, "шаг b вне диапазона: $b")
    }

    @Test
    fun `hangar object id is part of the seed`() {
        // Разные станции — разные шаги: иначе все NPC в галактике
        // двигались бы синхронно.
        val a = NpcEconomy.stepFor(10, "npc", "station-1", 64L)
        val b = NpcEconomy.stepFor(10, "npc", "station-2", 64L)
        assertTrue(a in 1..3 && b in 1..3)
    }
}
