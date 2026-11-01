package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.world.SystemViewState
import org.oncraft.session.api.WorldPhase
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-109c fix: связка фазы мира, выбора оружия и прогресса залпа.
 *
 * Три дефекта, найденные владельцем после внедрения очереди залпа:
 * 1. после хода нельзя навести оружие — UI не знал о смене фазы;
 * 2. звук играл сразу — прогресс залпа был недоступен из `Main.kt`;
 * 3. луч летел из старой позиции — чинится в рендере, здесь не проверяется.
 */
class VolleyUiSyncTest {

    @Test
    fun `phase change bumps combat revision`() {
        val state = SystemViewState()
        val before = state.combatRevision

        val changed = state.syncWorldPhase(WorldPhase.RESOLVING)

        assertTrue(changed, "фаза должна считаться изменённой")
        assertTrue(
            state.combatRevision > before,
            "combatRevision не вырос — UI останется на устаревшем плане",
        )
    }

    @Test
    fun `same phase does not bump revision`() {
        val state = SystemViewState()
        state.syncWorldPhase(WorldPhase.PLANNING) // первичная установка
        val before = state.combatRevision

        val changed = state.syncWorldPhase(WorldPhase.PLANNING)

        assertEquals(false, changed)
        assertEquals(before, state.combatRevision, "лишний бамп на каждом кадре")
    }

    @Test
    fun `phase change clears selected weapon slots`() {
        val state = SystemViewState()
        state.syncWorldPhase(WorldPhase.PLANNING)
        state.selectedWeaponSlots = setOf(0, 2)

        state.syncWorldPhase(WorldPhase.RESOLVING)

        assertTrue(
            state.selectedWeaponSlots.isEmpty(),
            "взведённые гексы прошлого хода невалидны в новом",
        )
    }

    @Test
    fun `phase change back to planning clears selection too`() {
        val state = SystemViewState()
        state.syncWorldPhase(WorldPhase.RESOLVING)
        state.selectedWeaponSlots = setOf(1)

        state.syncWorldPhase(WorldPhase.PLANNING)

        assertTrue(state.selectedWeaponSlots.isEmpty())
    }

    @Test
    fun `new resolving phase resets played volley indices`() {
        val state = SystemViewState()
        state.syncWorldPhase(WorldPhase.PLANNING)
        state.playedVolleyIndices = setOf(0, 1, 2)

        state.syncWorldPhase(WorldPhase.RESOLVING)

        assertTrue(
            state.playedVolleyIndices.isEmpty(),
            "у нового залпа своя нумерация — старые индексы глушили бы звук",
        )
    }

    @Test
    fun `volley progress defaults to finished`() {
        val state = SystemViewState()
        assertEquals(
            Float.MAX_VALUE,
            state.volleyElapsedTicks,
            "без активного залпа прогресс должен быть стоп-флагом",
        )
    }
}
