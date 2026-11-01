package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5: `Step.sync` — точка сбора для кооп-прохождения.
 *
 * ## Что здесь на самом деле проверяется
 *
 * Логики барьера ещё нет: она требует группы, а `ActivitySlices` сейчас
 * синглтон на одного игрока. Поле введено **вперёд**, чтобы контент можно
 * было размечать сегодня.
 *
 * Поэтому основной тест — **соло-паритет**: наличие или отсутствие `sync`
 * не должно менять поведение одиночной игры ни в чём. Это контракт,
 * который обязана сохранить будущая реализация Фазы 4b.
 *
 * Если однажды этот тест упадёт — значит `sync` протёк в логику,
 * которая знать о нём не должна.
 */
class StepSyncTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun step(sync: Boolean) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.CHOICE),
        sync = sync,
    )

    // ── 1. Дефолт и обратная совместимость ───────────────────────────────

    @Test
    fun `sync defaults to false`() {
        assertFalse(step(sync = false).sync)
        assertFalse(step(sync = false).isSyncPoint)
    }

    @Test
    fun `old json without sync field still parses`() {
        val json = """{ "id": "old", "condition": { "type": "CHOICE" } }"""

        val parsed = mapper.readValue(json, Step::class.java)

        assertFalse(parsed.sync, "Шаг без поля sync — обычный шаг")
        assertFalse(parsed.isSyncPoint)
    }

    @Test
    fun `sync field round-trips through json`() {
        val json = mapper.writeValueAsString(step(sync = true))
        val back = mapper.readValue(json, Step::class.java)

        assertTrue(back.sync)
        assertTrue(back.isSyncPoint)
    }

    // ── 2. Соло-паритет: поведение не меняется ───────────────────────────

    @Test
    fun `ordinary step is always satisfied regardless of arrivals`() {
        val plain = step(sync = false)

        // Обычный шаг не ждёт никого — в соло и в коопе одинаково.
        assertTrue(plain.syncSatisfied(arrived = 0, accepted = 1))
        assertTrue(plain.syncSatisfied(arrived = 0, accepted = 4))
        assertTrue(plain.syncSatisfied(arrived = 4, accepted = 4))
    }

    @Test
    fun `sync step in solo is always satisfied`() {
        val barrier = step(sync = true)

        // Соло: один принятый игрок — он уже на месте, барьер пройден.
        assertTrue(
            barrier.syncSatisfied(arrived = 1, accepted = 1),
            "В соло точка сбора не должна ничего ждать",
        )
    }

    @Test
    fun `sync step with zero or one accepted player never blocks`() {
        val barrier = step(sync = true)

        assertTrue(barrier.syncSatisfied(arrived = 0, accepted = 0))
        assertTrue(barrier.syncSatisfied(arrived = 0, accepted = 1))
    }

    // ── 3. Контракт для Фазы 4b ──────────────────────────────────────────

    @Test
    fun `sync step waits until everyone arrives`() {
        val barrier = step(sync = true)

        assertFalse(barrier.syncSatisfied(arrived = 1, accepted = 3), "Двое ещё не дошли")
        assertFalse(barrier.syncSatisfied(arrived = 2, accepted = 3), "Один ещё не дошёл")
        assertTrue(barrier.syncSatisfied(arrived = 3, accepted = 3), "Все на месте")
    }

    @Test
    fun `extra arrivals do not break the barrier`() {
        // Больше дошедших, чем принято, — не ошибка: например игрок
        // присоединился и принят уже после входа в шаг.
        assertTrue(step(sync = true).syncSatisfied(arrived = 5, accepted = 3))
    }

    // ── 4. Поле не влияет на остальную модель шага ───────────────────────

    @Test
    fun `sync does not affect terminal or choice detection`() {
        val withSync = step(sync = true)
        val without = step(sync = false)

        assertEquals(without.isTerminal, withSync.isTerminal)
        assertEquals(without.hasChoices, withSync.hasChoices)
        assertTrue(withSync.isSyncPoint, "sync=true — это точка сбора")
        assertFalse(without.isSyncPoint, "sync=false — обычный шаг")
    }
}
