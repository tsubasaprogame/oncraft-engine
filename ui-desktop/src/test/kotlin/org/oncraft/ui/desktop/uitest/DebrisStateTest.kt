package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.theme.DEBRIS_LIFETIME_TICKS
import org.oncraft.ui.desktop.theme.DebrisFlight
import org.oncraft.ui.desktop.theme.MAX_TRACKED_DEBRIS
import org.oncraft.ui.desktop.world.SystemViewState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Хранение обломков в `SystemViewState`.
 *
 * Обломки живут в UI, а не в домене: это визуальный след события.
 * Опасны две вещи — **утечка памяти** (список растёт бесконечно)
 * и **вечные обломки** (деталь не исчезает после срока).
 */
class DebrisStateTest {

    private fun flight(slot: Int, at: Long) =
        DebrisFlight(shipId = "ship-1", slotIndex = slot, destroyedAt = at)

    @Test
    fun `starts empty`() {
        assertTrue(SystemViewState().debris.isEmpty())
    }

    @Test
    fun `added debris is kept`() {
        val state = SystemViewState()
        state.addDebris(flight(0, 10))
        assertEquals(1, state.debris.size)
    }

    @Test
    fun `list does not grow past the cap`() {
        // Длинный бой не должен копить тысячи записей.
        val state = SystemViewState()
        repeat(MAX_TRACKED_DEBRIS + 20) { i -> state.addDebris(flight(i, i.toLong())) }
        assertEquals(MAX_TRACKED_DEBRIS, state.debris.size)
    }

    @Test
    fun `cap keeps the newest debris`() {
        // Старые обломки уже не видны — выкидывать надо их, а не свежие.
        // После обрезки последний элемент — тот, что добавили последним.
        val state = SystemViewState()
        val total = MAX_TRACKED_DEBRIS + 1
        repeat(total) { i -> state.addDebris(flight(i, i.toLong())) }
        assertEquals(total - 1, state.debris.last().slotIndex, "обрезались свежие вместо старых")
    }

    @Test
    fun `prune removes expired debris`() {
        val state = SystemViewState()
state.addDebris(flight(0, at = 0))
        state.pruneDebris(nowTick = DEBRIS_LIFETIME_TICKS)
        assertTrue(state.debris.isEmpty(), "просроченная деталь должна исчезнуть")
    }

    @Test
    fun `prune keeps fresh debris`() {
        val state = SystemViewState()
state.addDebris(flight(0, at = 100))
        state.pruneDebris(nowTick = 100 + DEBRIS_LIFETIME_TICKS - 1)
        assertEquals(1, state.debris.size)
    }

    @Test
    fun `prune on empty list is a no-op`() {
        val state = SystemViewState()
        state.pruneDebris(nowTick = 999)
        assertTrue(state.debris.isEmpty())
    }

    @Test
    fun `clear removes everything`() {
        val state = SystemViewState()
        state.addDebris(flight(0, 0))
        state.addDebris(flight(1, 0))
        state.clearDebris()
        assertTrue(state.debris.isEmpty(), "при смене системы обломки не нужны")
    }

    @Test
    fun `old event without tick does not crash`() {
        // Legacy-события без tick дают 0 — обломок просто не покажется.
        val state = SystemViewState()
state.addDebris(flight(0, at = 0))
        state.pruneDebris(nowTick = 500)
        assertTrue(state.debris.isEmpty())
    }
}
