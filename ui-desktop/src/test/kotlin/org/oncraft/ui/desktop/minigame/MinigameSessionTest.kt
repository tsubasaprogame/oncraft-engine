package org.oncraft.ui.desktop.minigame

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.MinigameRef
import org.oncraft.minigame.bomber.BomberConfig
import org.oncraft.minigame.bomber.BomberMove
import org.oncraft.minigame.bomber.HazardCell
import org.oncraft.minigame.bomber.WindBand
import org.oncraft.minigame.model.MinigameOutcome

/**
 * ACTIVITY Фаза 5: мост квест ↔ мини-игра.
 *
 * Экран рисует готовое состояние, поэтому вся логика прогона проверяется
 * здесь — на числах, без Compose и без Skia.
 */
class MinigameSessionTest {

    private fun config(ammo: Map<String, Int> = mapOf("poison" to 4), hazard: List<HazardCell> = emptyList()) =
        BomberConfig(
            grid = List(2) { List(2) { listOf("poison") } },
            ammo = ammo,
            windDriftBand = listOf(WindBand(min = 1, max = 20, driftMin = 0, driftMax = 2)),
            hazardCells = hazard,
            startX = 0,
            startY = 0,
            seedSalt = 5L,
        )

    // ── 1. Реестр ────────────────────────────────────────────────────────

    @Test
    fun `bomber is a known game`() {
        assertTrue(MinigameSession.isKnown(MinigameRef("bomber")))
        assertTrue("bomber" in MinigameSession.knownGameIds)
    }

    @Test
    fun `unknown game is not known and does not throw`() {
        // Контент может ссылаться на игру, которой в сборке ещё нет.
        assertFalse(MinigameSession.isKnown(MinigameRef("citadels")))
    }

    // ── 2. Seed детерминирован ───────────────────────────────────────────

    @Test
    fun `same activity and step give the same start`() {
        val cfg = config()
        val a = MinigameSession.startBomber(cfg, "q", "s1")
        val b = MinigameSession.startBomber(cfg, "q", "s1")

        assertEquals(a, b, "Повторный вход на тот же шаг — та же партия")
    }

    @Test
    fun `different step gives a different seed`() {
        // Иначе игрок мог бы вернуться на шаг и получить тот же ветер,
        // но главное — разные шаги не должны делить один поток случайности.
        val a = MinigameSession.seedOf("q", "s1", 5L)
        val b = MinigameSession.seedOf("q", "s2", 5L)

        assertTrue(a != b)
    }

    @Test
    fun `different activity gives a different seed`() {
        assertTrue(MinigameSession.seedOf("q1", "s1", 5L) != MinigameSession.seedOf("q2", "s1", 5L))
    }

    // ── 3. Ходы и исход ──────────────────────────────────────────────────

    @Test
    fun `start has legal moves`() {
        val cfg = config()
        val state = MinigameSession.startBomber(cfg, "q", "s1")

        assertTrue(MinigameSession.movesFor(state, cfg).isNotEmpty())
        assertNull(MinigameSession.outcomeFor(state, cfg), "Игра только началась")
    }

    @Test
    fun `shooting a cell destroys it`() {
        val cfg = config()
        var state = MinigameSession.startBomber(cfg, "q", "s1")

        state = MinigameSession.applyBomber(state, BomberMove.Shoot("poison"), cfg)

        assertTrue((0 to 0) in state.destroyed)
    }

    @Test
    fun `no ammo loses the game`() {
        val cfg = config(ammo = mapOf("poison" to 0))
        val state = MinigameSession.startBomber(cfg, "q", "s1")

        assertEquals(MinigameOutcome.Lose, MinigameSession.outcomeFor(state, cfg))
    }

    @Test
    fun `hazard cell ends the game with a loss`() {
        val cfg = config(hazard = listOf(HazardCell(0, 0, "poison")))
        var state = MinigameSession.startBomber(cfg, "q", "s1")

        state = MinigameSession.applyBomber(state, BomberMove.Shoot("poison"), cfg)

        assertEquals(MinigameOutcome.Lose, MinigameSession.outcomeFor(state, cfg))
        assertTrue(MinigameSession.movesFor(state, cfg).isEmpty(), "Законченная игра не даёт ходов")
    }

    @Test
    fun `legal move advances the clock`() {
        val cfg = config()
        val state = MinigameSession.startBomber(cfg, "q", "s1")
        val after = MinigameSession.applyBomber(state, BomberMove.Move(1, 0), cfg)

        assertNotNull(after)
        assertTrue(after.tick > state.tick)
    }

    // ── 4. Провод исхода ─────────────────────────────────────────────────

    @Test
    fun `outcome maps to the wire strings the engine expects`() {
        assertEquals("win", MinigameSession.outcomeToWire(MinigameOutcome.Win))
        assertEquals("lose", MinigameSession.outcomeToWire(MinigameOutcome.Lose))
        assertEquals("abort", MinigameSession.outcomeToWire(MinigameOutcome.Abort))
    }

    @Test
    fun `score maps by sign`() {
        assertEquals("win", MinigameSession.outcomeToWire(MinigameOutcome.Score(3)))
        assertEquals("lose", MinigameSession.outcomeToWire(MinigameOutcome.Score(0)))
    }

    @Test
    fun `wire strings match what the engine accepts`() {
        // `ActivityEngine.completeMinigame` понимает ровно эти три строки;
        // если они разойдутся, победа в игре не продвинет квест.
        val accepted = setOf("win", "lose", "abort")
        listOf(MinigameOutcome.Win, MinigameOutcome.Lose, MinigameOutcome.Abort).forEach {
            assertTrue(MinigameSession.outcomeToWire(it) in accepted)
        }
    }
}
