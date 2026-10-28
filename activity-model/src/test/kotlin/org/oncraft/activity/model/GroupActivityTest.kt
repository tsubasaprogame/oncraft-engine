package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 4b: квестовое состояние группы.
 *
 * Главное свойство — **соло не меняется**. `GroupActivity` в соло
 * не держит копию состояния: одна копия разошлась бы с оригиналом
 * после первой записи, это тот же класс, что «копия `TeamState`».
 */
class GroupActivityTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun state(step: String) = ActivityState(
        active = mapOf("q" to ActiveActivity("q", currentStepId = step)),
    )

    // ── 1. Соло ──────────────────────────────────────────────────────────

    @Test
    fun `empty group is solo`() {
        assertTrue(GroupActivity().isSolo)
    }

    @Test
    fun `solo state comes from shared`() {
        val group = GroupActivity(shared = state("s1"))

        assertEquals("s1", group.stateOf("any_player").active.getValue("q").currentStepId)
    }

    @Test
    fun `solo write goes to shared not to a board`() {
        // Иначе состояние раздвоится: boards и shared разойдутся.
        val group = GroupActivity().withStateOf("me", state("s2"))

        assertTrue(group.isSolo, "Соло остаётся соло после записи")
        assertTrue(group.boards.isEmpty())
        assertEquals("s2", group.shared.active.getValue("q").currentStepId)
    }

    // ── 2. Кооп ──────────────────────────────────────────────────────────

    @Test
    fun `coop keeps a board per player`() {
        val group = GroupActivity(shared = ActivityState.EMPTY)
            .withStateOf("alice", state("s1"), forceCoop = true)
            .withStateOf("bob", state("s5"))

        assertFalse(group.isSolo)
        assertEquals("s1", group.stateOf("alice").active.getValue("q").currentStepId)
        assertEquals("s5", group.stateOf("bob").active.getValue("q").currentStepId)
    }

    @Test
    fun `one player's write does not touch another`() {
        val group = GroupActivity().withStateOf("alice", state("s1"), forceCoop = true)
        val afterBob = group.withStateOf("bob", state("s9"))

        assertEquals("s1", afterBob.stateOf("alice").active.getValue("q").currentStepId)
    }

    @Test
    fun `unknown player falls back to shared`() {
        val group = GroupActivity(shared = state("base"))
            .withStateOf("alice", state("s1"), forceCoop = true)

        assertEquals("base", group.stateOf("stranger").active.getValue("q").currentStepId)
    }

    // ── 3. Точки сбора ───────────────────────────────────────────────────

    @Test
    fun `arrival is recorded once`() {
        val group = GroupActivity()
            .withArrival("safe", "alice")
            .withArrival("safe", "alice")

        assertEquals(setOf("alice"), group.arrivalsAt("safe"), "Повторный вход не растёт")
    }

    @Test
    fun `arrivals accumulate per step`() {
        val group = GroupActivity()
            .withArrival("safe", "alice")
            .withArrival("safe", "bob")
            .withArrival("exit", "alice")

        assertEquals(setOf("alice", "bob"), group.arrivalsAt("safe"))
        assertEquals(setOf("alice"), group.arrivalsAt("exit"))
    }

    @Test
    fun `arrival can be removed`() {
        val group = GroupActivity()
            .withArrival("safe", "alice")
            .withArrival("safe", "bob")
            .withoutArrival("safe", "alice")

        assertEquals(setOf("bob"), group.arrivalsAt("safe"))
    }

    @Test
    fun `removing the last arrival clears the step`() {
        val group = GroupActivity()
            .withArrival("safe", "alice")
            .withoutArrival("safe", "alice")

        assertTrue(group.syncArrivals.isEmpty(), "Пустой набор не должен висеть в карте")
    }

    // ── 4. Общие флаги и сейв ────────────────────────────────────────────

    @Test
    fun `shared flags accumulate`() {
        val group = GroupActivity().withSharedFlag("case_open").withSharedFlag("case_open")

        assertEquals(setOf("case_open"), group.sharedFlags)
    }

    @Test
    fun `old save without group reads as solo`() {
        // Старые сейвы не знают о группе: поле отсутствует.
        val json = """{"shared":{},"boards":{},"syncArrivals":{},"sharedFlags":[]}"""
        val group = mapper.readValue(json, GroupActivity::class.java)

        assertTrue(group.isSolo)
    }

    @Test
    fun `group survives json round-trip`() {
        val original = GroupActivity(shared = state("s1"))
            .withStateOf("alice", state("s2"), forceCoop = true)
            .withArrival("safe", "alice")
            .withSharedFlag("case_open")

        val back = mapper.readValue(mapper.writeValueAsString(original), GroupActivity::class.java)

        assertEquals(original, back)
        assertEquals("s2", back.stateOf("alice").active.getValue("q").currentStepId)
        assertEquals(setOf("alice"), back.arrivalsAt("safe"))
    }
}
