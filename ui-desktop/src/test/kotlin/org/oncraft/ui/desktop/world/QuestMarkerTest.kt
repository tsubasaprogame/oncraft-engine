package org.oncraft.ui.desktop.world

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.event.model.QuestHintEvent

/**
 * ACTIVITY Фаза 6: маркер цели квеста на карте системы.
 *
 * Квестовый слой публикует `QuestHintEvent`, карта решает, как рисовать.
 * Здесь проверяется мост: превращение события в маркер и правило
 * «маркер только в текущей системе».
 */
class QuestMarkerTest {

    private fun event(
        questId: String = "corelib",
        systemId: String = "sol",
        targetId: String? = null,
        label: String = "",
    ) = QuestHintEvent(
        eventId = "e1",
        timestampMs = 0L,
        questId = questId,
        systemId = systemId,
        targetId = targetId,
        label = label,
    )

    // ── 1. Событие → маркер ──────────────────────────────────────────────

    @Test
    fun `event converts to a marker`() {
        val marker = QuestMarker.from(event(targetId = "planet:earth", label = "Сюда"))

        assertNotNull(marker)
        assertEquals("corelib", marker!!.questId)
        assertEquals("sol", marker.systemId)
        assertEquals("planet:earth", marker.targetId)
        assertEquals("Сюда", marker.label)
    }

    @Test
    fun `blank questId gives no marker`() {
        // Событие без адреса нарисовало бы стрелку в никуда.
        assertNull(QuestMarker.from(event(questId = "  ")))
    }

    @Test
    fun `blank systemId gives no marker`() {
        assertNull(QuestMarker.from(event(systemId = "")))
    }

    @Test
    fun `blank target becomes a system level marker`() {
        val marker = QuestMarker.from(event(targetId = "   "))
        assertNotNull(marker)
        assertTrue(marker!!.isSystemLevel)
    }

    @Test
    fun `missing target is a system level marker`() {
        assertTrue(QuestMarker.from(event(targetId = null))!!.isSystemLevel)
    }

    // ── 2. Правило «только в текущей системе» ────────────────────────────

    @Test
    fun `marker is placed in its own system`() {
        val state = SystemViewState()

        val shown = state.showQuestMarker(QuestMarker("q", "sol"), currentSystemId = "sol")

        assertTrue(shown)
        assertEquals("sol", state.questMarker?.systemId)
    }

    @Test
    fun `marker for another system is rejected`() {
        // Иначе карта рисовала бы стрелку в пустоту.
        val state = SystemViewState()

        val shown = state.showQuestMarker(QuestMarker("q", "vega"), currentSystemId = "sol")

        assertFalse(shown)
        assertNull(state.questMarker)
    }

    @Test
    fun `marker can be cleared`() {
        val state = SystemViewState()
        state.showQuestMarker(QuestMarker("q", "sol"), currentSystemId = "sol")
        assertNotNull(state.questMarker)

        state.clearQuestMarker()

        assertNull(state.questMarker)
    }

    @Test
    fun `marker updates when the target changes`() {
        val state = SystemViewState()
        state.showQuestMarker(QuestMarker("q", "sol", "planet:mars"), currentSystemId = "sol")
        state.showQuestMarker(QuestMarker("q", "sol", "planet:earth"), currentSystemId = "sol")

        assertEquals("planet:earth", state.questMarker?.targetId)
    }

    // ── 3. Событие сериализуется ─────────────────────────────────────────

    @Test
    fun `event survives json round-trip`() {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())

        val original = event(targetId = "planet:mars", label = "Цель")
        val json = mapper.writeValueAsString(original)
        val back = mapper.readValue(json, QuestHintEvent::class.java)

        assertEquals(original, back)
        assertTrue(json.contains("quest.hint") || json.contains("QuestHintEvent"))
    }
}
