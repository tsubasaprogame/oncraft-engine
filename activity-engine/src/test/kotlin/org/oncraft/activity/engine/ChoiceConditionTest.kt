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
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.FinaleCondition
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 5: `Choice.condition` — гейтинг опций.
 *
 * Проверяем две вещи, и вторая важнее первой:
 *  1. Условие читается и даёт ожидаемый результат.
 *  2. Заблокированный выбор **не применяется движком**, даже если его
 *     id прислали напрямую, в обход UI. `choiceId` приходит из клиента,
 *     то есть недоверенный: скрыть кнопку недостаточно.
 */
class ChoiceConditionTest {

    private fun stepWith(
        id: String,
        choices: List<Choice>,
    ) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        choices = choices,
    )

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = ActivitySource.STATION,
    )

    private fun engineOf(activity: Activity) = ActivityEngine(registryOf(activity))

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private fun startedState(activity: Activity): ActivityState =
        ActivityState().let { engineOf(activity).start(activity.id, it, 1L) }

    private fun choice(
        id: String,
        condition: FinaleCondition? = null,
        next: String? = "end",
        hideIfLocked: Boolean = false,
    ) = Choice(
        id = id,
        text = id,
        nextStepId = next,
        condition = condition,
        hideIfLocked = hideIfLocked,
    )

    // ── 1. Условие читается и вычисляется ────────────────────────────────

    @Test
    fun `choice without condition is always available`() {
        val c = choice("plain")
        assertTrue(c.isAlwaysAvailable)
        assertTrue(c.condition == null)
    }

    @Test
    fun `flag set unlocks the choice`() {
        val c = choice("gated", FinaleCondition.FlagSet("has_note"))
        val act = activityOf(stepWith("s1", listOf(c, choice("end_step"))))
        val engine = engineOf(act)
        val state = startedState(act)
        val active = state.active.getValue("q")

        assertFalse(engine.isChoiceAvailable(act, active, c, playerFlags = emptySet()))
        assertTrue(engine.isChoiceAvailable(act, active, c, playerFlags = setOf("has_note")))
    }

    @Test
    fun `flag not set blocks the choice`() {
        val c = choice("gated", FinaleCondition.FlagNotSet("talked"))
        val act = activityOf(stepWith("s1", listOf(c)))
        val active = startedState(act).active.getValue("q")

        assertTrue(engineOf(act).isChoiceAvailable(act, active, c, playerFlags = emptySet()))
        assertFalse(engineOf(act).isChoiceAvailable(act, active, c, playerFlags = setOf("talked")))
    }

    @Test
    fun `stat threshold gates the choice from questStats`() {
        val c = choice("strong", FinaleCondition.StatAbove("burnout", 100))
        val act = activityOf(stepWith("s1", listOf(c)))
        val engine = engineOf(act)
        val base = startedState(act).active.getValue("q")

        val low = base.copy(questStats = base.questStats + ("burnout" to 50))
        val high = base.copy(questStats = base.questStats + ("burnout" to 150))

        assertFalse(engine.isChoiceAvailable(act, low, c))
        assertTrue(engine.isChoiceAvailable(act, high, c))
    }

    @Test
    fun `composite AND requires both parts`() {
        val c = choice(
            "both",
            FinaleCondition.And(
                all = listOf(
                    FinaleCondition.FlagSet("a"),
                    FinaleCondition.FlagSet("b"),
                )
            ),
        )
        val act = activityOf(stepWith("s1", listOf(c)))
        val engine = engineOf(act)
        val active = startedState(act).active.getValue("q")

        assertFalse(engine.isChoiceAvailable(act, active, c, playerFlags = setOf("a")))
        assertTrue(engine.isChoiceAvailable(act, active, c, playerFlags = setOf("a", "b")))
    }

    @Test
    fun `ItemHeld without provider is false not true`() {
        // Принцип: лучше заблокировать выбор, чем открыть по ложному
        // «предмет есть». Без провайдера данных нет — значит false.
        val c = choice("show_note", FinaleCondition.ItemHeld("note"))
        val act = activityOf(stepWith("s1", listOf(c)))
        val engine = engineOf(act)
        val active = startedState(act).active.getValue("q")

        assertFalse(engine.isChoiceAvailable(act, active, c, itemHeldProvider = null))
        assertTrue(
            engine.isChoiceAvailable(
                act,
                active,
                c,
                itemHeldProvider = { itemId, _ -> itemId == "note" },
            ),
        )
    }

    @Test
    fun `blank player flags do not accidentally satisfy FlagNotSet`() {
        // Пустая строка в наборе флагов не должна считаться «флагом пустой
        // строки»: старый код фильтровал такое в start(), здесь тоже.
        val c = choice("gated", FinaleCondition.FlagNotSet("x"))
        val act = activityOf(stepWith("s1", listOf(c)))
        val engine = engineOf(act)
        val active = startedState(act).active.getValue("q")

        assertTrue(engine.isChoiceAvailable(act, active, c, playerFlags = setOf("", "  ")))
    }

    // ── 2. «На дурака»: заблокированный выбор не применяется ─────────────

    @Test
    fun `locked choice is rejected even when its id is sent directly`() {
        val locked = choice("locked", FinaleCondition.FlagSet("never"))
        val open = choice("open", next = null)
        val act = activityOf(stepWith("s1", listOf(locked, open)))
        val engine = engineOf(act)
        val state = startedState(act)

        val result = engine.chooseStep(
            activityId = "q",
            choiceId = "locked",
            currentState = state,
            currentTick = 2L,
            playerId = "p1",
            playerFlags = emptySet(),
        )

        assertFalse(result.advanced, "Заблокированный выбор не должен продвигать квест")
        assertEquals(state, result.newState, "Состояние не должно измениться")
    }

    @Test
    fun `locked choice becomes available once the flag appears`() {
        val locked = choice("gated", FinaleCondition.FlagSet("has_note"), next = null)
        val act = activityOf(stepWith("s1", listOf(locked)))
        val engine = engineOf(act)
        val state = startedState(act)

        val denied = engine.chooseStep("q", "gated", state, 2L, "p1", emptySet())
        assertFalse(denied.advanced)

        val allowed = engine.chooseStep("q", "gated", state, 2L, "p1", setOf("has_note"))
        assertTrue(allowed.advanced, "С флагом выбор должен пройти")
    }

    // ── 3. Обратная совместимость ────────────────────────────────────────

    @Test
    fun `old json without condition field still parses and stays open`() {
        // Ровно тот JSON, что лежит в старом corelib.json: поля condition нет.
        val json = """
            { "id": "old", "text": "Старый выбор", "nextStepId": "end" }
        """.trimIndent()
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val parsed = mapper.readValue(json, Choice::class.java)

        assertTrue(parsed.isAlwaysAvailable, "Без поля condition выбор должен быть доступен")
        assertFalse(parsed.hideIfLocked)
        assertEquals("end", parsed.nextStepId)
    }

    @Test
    fun `condition survives json round-trip`() {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())

        val original = choice(
            "gated",
            FinaleCondition.And(
                all = listOf(
                    FinaleCondition.FlagSet("has_note"),
                    FinaleCondition.StatAbove("burnout", 100),
                )
            ),
        )

        val json = mapper.writeValueAsString(original)
        val back = mapper.readValue(json, Choice::class.java)

        assertEquals(original, back)
    }

    @Test
    fun `hideIfLocked flag round-trips`() {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())

        val original = choice("secret", FinaleCondition.FlagSet("x"), hideIfLocked = true)
        val back = mapper.readValue(mapper.writeValueAsString(original), Choice::class.java)

        assertTrue(back.hideIfLocked)
    }

    // ── 4. onComplete заблокированного выбора не применяется ─────────────

    @Test
    fun `locked choice does not apply its onComplete actions`() {
        val locked = Choice(
            id = "locked",
            text = "locked",
            nextStepId = null,
            onComplete = listOf(Action(type = ActionType.SET_FLAG, key = "should_not_happen")),
            condition = FinaleCondition.FlagSet("never"),
        )
        val act = activityOf(stepWith("s1", listOf(locked)))
        val engine = engineOf(act)
        val state = startedState(act)

        val result = engine.chooseStep("q", "locked", state, 2L, "p1", emptySet())

        assertFalse(result.advanced)
        assertTrue(
            result.pendingActions.none { it.key == "should_not_happen" },
            "Побочные действия заблокированного выбора не должны уйти в очередь",
        )
    }
}
