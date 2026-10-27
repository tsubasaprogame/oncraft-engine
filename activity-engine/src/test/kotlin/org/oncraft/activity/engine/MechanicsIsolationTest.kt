package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.MechanicsConfig
import org.oncraft.activity.model.QuestMechanics
import org.oncraft.activity.model.Step
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.stat.model.ResourceSchema
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema

/**
 * ACTIVITY Фаза 5, пункт 12: **страж универсальности**.
 *
 * Движок не должен навязывать механики. Квест, объявивший
 * `mechanics.enabled = [DICE]`, обязан пройти весь прогон **без выгорания
 * и энергии** — иначе «каждый квест берёт то, что ему нужно» ложь.
 *
 * Это тот же класс, что уже ловили с `pendingChat` и `STEP_VISITED`:
 * код пишет туда, куда не должен, и заметить это можно только одним
 * конкретным тестом.
 */
class MechanicsIsolationTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private val tick get() = TimeHourPassedEvent("e", 0L, 1L, 1L)

    /** Конфиг статов с ресурсами — чтобы протечка была возможна. */
    private fun statConfigWithResources() = StatConfig(
        schema = StatSchema(
            parameters = emptyList(),
            active = emptySet(),
            defaultThreshold = 50,
            defaultPersonalFailBelow = 25,
            skewedMin = 25,
            skewedMax = 49,
            teamThresholds = mapOf(1 to 100),
        ),
        resources = ResourceSchema(emptyList()),
        roll = StatRollSpec(),
    )

    private fun activityOf(
        mechanics: MechanicsConfig?,
        vararg steps: Step,
    ) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList() + Step(
            id = "after",
            condition = Condition(type = ConditionType.CHOICE),
        ),
        source = ActivitySource.STATION,
        statConfigId = "core",
        mechanics = mechanics,
    )

    private fun noSleepStep() = Step(
        id = "s1",
        condition = Condition(type = ConditionType.WAIT),
        onComplete = listOf(Action(type = ActionType.NO_SLEEP, threshold = 1)),
        nextStepId = "after",
    )

    private fun runNoSleep(mechanics: MechanicsConfig?): Map<String, Int> {
        val act = activityOf(mechanics, noSleepStep())
        val engine = ActivityEngine(registryOf(act), mapOf("core" to statConfigWithResources()))
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")
        return result.newState.active.getValue(act.id).questStats
    }

    // ── 1. Страж: выключенный сон не пишет выгорание ─────────────────────

    @Test
    fun `quest with sleep disabled never gains burnout`() {
        val stats = runNoSleep(MechanicsConfig(enabled = listOf(QuestMechanics.DICE)))

        assertFalse(
            stats.containsKey("burnout"),
            "Квест без SLEEP не должен получать burnout, получил: $stats",
        )
        assertFalse(stats.containsKey("energy"), "И energy тоже")
        assertFalse(stats.containsKey("no_sleep_nights"), "И счётчик ночей")
    }

    @Test
    fun `quest with sleep enabled still gains burnout`() {
        // Контрольная проверка: поведение по умолчанию не изменилось.
        val stats = runNoSleep(MechanicsConfig(enabled = listOf(QuestMechanics.SLEEP)))

        assertTrue(
            stats.containsKey("burnout"),
            "С включённым SLEEP выгорание должно писаться",
        )
    }

    @Test
    fun `quest without mechanics config behaves as before`() {
        // Обратная совместимость: старый контент не знает о механиках.
        val stats = runNoSleep(null)
        assertTrue(stats.containsKey("burnout"), "Без конфига всё включено, как раньше")
    }

    // ── 2. MechanicsConfig как данные ────────────────────────────────────

    @Test
    fun `null config enables everything`() {
        val config = MechanicsConfig()
        QuestMechanics.entries.forEach {
            assertTrue(config.isEnabled(it), "$it должна быть включена по умолчанию")
        }
    }

    @Test
    fun `explicit list disables what is missing`() {
        val config = MechanicsConfig(enabled = listOf(QuestMechanics.DICE))

        assertTrue(config.diceEnabled)
        assertFalse(config.sleepEnabled)
        assertFalse(config.resourcesEnabled)
        assertFalse(config.socialEnabled)
    }

    @Test
    fun `empty list disables every mechanic`() {
        val config = MechanicsConfig(enabled = emptyList())
        QuestMechanics.entries.forEach {
            assertFalse(config.isEnabled(it), "$it должна быть выключена")
        }
    }

    @Test
    fun `all mechanics can be enabled explicitly`() {
        val config = MechanicsConfig(enabled = QuestMechanics.entries.toList())
        QuestMechanics.entries.forEach {
            assertTrue(config.isEnabled(it))
        }
    }

    // ── 3. Совместимость контента ────────────────────────────────────────

    @Test
    fun `activity without mechanics field parses as null`() {
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))),
            source = ActivitySource.STATION,
        )

        assertEquals(null, act.mechanics, "Старый контент не знает о механиках")
    }
}
