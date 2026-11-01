package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5 (TD-237): старение квеста.
 *
 * Ключевое решение: стадия — не в `questStats`, а отдельным полем
 * `ActiveActivity.stage`. В `questStats` пишет и автор квеста
 * (`SET_QUEST_STAT`), и стадию можно было бы перетереть из JSON —
 * тогда «квест стареет» молча перестало бы работать.
 */
class StageRulesTest {

    // ── 1. Границы стадий ────────────────────────────────────────────────

    @Test
    fun `freshDays 2 means days 0 and 1 are fresh`() {
        val rules = StageRules(freshDays = 2, staleDays = 2)
        assertEquals(QuestStage.FRESH, rules.stageAt(0))
        assertEquals(QuestStage.FRESH, rules.stageAt(1))
        assertEquals(QuestStage.STALE, rules.stageAt(2), "День 2 — уже просрочен")
        assertEquals(QuestStage.STALE, rules.stageAt(3))
        assertEquals(QuestStage.CLOSED, rules.stageAt(4))
        assertEquals(QuestStage.CLOSED, rules.stageAt(99))
    }

    @Test
    fun `zero staleDays closes right after fresh`() {
        // «не успел — провалил», без промежуточной стадии.
        val rules = StageRules(freshDays = 1, staleDays = 0)
        assertEquals(QuestStage.FRESH, rules.stageAt(0))
        assertEquals(QuestStage.CLOSED, rules.stageAt(1))
    }

    @Test
    fun `zero rules mean never stale`() {
        val rules = StageRules()
        assertFalse(rules.isEnabled)
        assertEquals(QuestStage.FRESH, rules.stageAt(0))
        assertEquals(QuestStage.FRESH, rules.stageAt(1000))
    }

    @Test
    fun `negative elapsed is treated as fresh`() {
        val rules = StageRules(freshDays = 2, staleDays = 2)
        assertEquals(QuestStage.FRESH, rules.stageAt(-1), "Отрицательный день не должен ломать стадию")
    }

    @Test
    fun `invalid rules are rejected`() {
        assertTrue(runCatching { StageRules(freshDays = -1) }.isFailure)
        assertTrue(runCatching { StageRules(staleDays = -1) }.isFailure)
    }

    // ── 2. Коды стадий для условий ───────────────────────────────────────

    @Test
    fun `stage codes are 0 1 2`() {
        assertEquals(0, QuestStage.FRESH.code)
        assertEquals(1, QuestStage.STALE.code)
        assertEquals(2, QuestStage.CLOSED.code)
    }

    @Test
    fun `fromCode round-trips and defaults to fresh`() {
        QuestStage.entries.forEach {
            assertEquals(it, QuestStage.fromCode(it.code))
        }
        assertEquals(QuestStage.FRESH, QuestStage.fromCode(99), "Неизвестный код — безопасный дефолт")
        assertEquals(QuestStage.FRESH, QuestStage.fromCode(-5))
    }

    // ── 3. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `activity without stageRules has null rules`() {
        val activity = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))),
            source = ActivitySource.STATION,
        )
        assertEquals(null, activity.stageRules, "Старые активности не знают о старении")
    }

    @Test
    fun `active activity defaults to fresh`() {
        val active = ActiveActivity(activityId = "q", currentStepId = "s1")
        assertEquals(QuestStage.FRESH, active.stage)
        assertEquals(0L, active.stageChangedAtTick)
    }
}
