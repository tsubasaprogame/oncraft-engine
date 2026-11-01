package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.FinaleCondition
import org.oncraft.activity.model.InputSpec
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 5, пункт 4: `Step.input` + `stringStats` + `StringEquals`.
 *
 * Ввод — не Action: значение приходит от игрока **до** выбора и должно быть
 * видно условиям этого же шага. Проверяем три слоя:
 *  1. `InputSpec.normalize` — что именно попадёт в состояние;
 *  2. `ActivityEngine.submitInput` — куда именно (числа в `questStats`,
 *     текст в `stringStats`);
 *  3. гейтинг: `Choice.condition` с `StringEquals` пускает только верный код.
 */
class InputTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private fun engineOf(activity: Activity) = ActivityEngine(registryOf(activity))

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = ActivitySource.STATION,
    )

    private fun inputStep(stat: String, numeric: Boolean = false, maxLength: Int = 0) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.CHOICE),
        input = InputSpec(stat = stat, numeric = numeric, maxLength = maxLength),
        choices = emptyList(),
    )

    // ── 1. InputSpec.normalize ───────────────────────────────────────────

    @Test
    fun `text input is trimmed`() {
        val spec = InputSpec(stat = "pwd")
        assertEquals("Сим-сим", spec.normalize("  Сим-сим  "))
    }

    @Test
    fun `text input respects maxLength`() {
        val spec = InputSpec(stat = "pwd", maxLength = 4)
        assertEquals("Сим-", spec.normalize("Сим-сим, откройся"))
    }

    @Test
    fun `numeric input rejects non-numbers`() {
        val spec = InputSpec(stat = "code", numeric = true)
        assertNull(spec.normalize("abc"), "Буквы в числовом поле не должны проходить")
        assertNull(spec.normalize(""))
        assertEquals("3060", spec.normalize("3060"))
        assertEquals("8", spec.normalize(" 8 "))
    }

    @Test
    fun `negative numeric input is preserved as text`() {
        // normalize не решает, годится ли знак — это дело условий.
        val spec = InputSpec(stat = "code", numeric = true)
        assertEquals("-5", spec.normalize("-5"))
    }

    // ── 2. Куда попадает значение ────────────────────────────────────────

    @Test
    fun `numeric input lands in questStats as Int`() {
        val act = activityOf(inputStep("code", numeric = true))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.submitInput(act.id, "3060", state)

        val active = state.active.getValue("q")
        assertEquals(3060, active.questStats["code"])
        assertTrue(active.stringStats.isEmpty(), "Числа не должны попадать в строковые статы")
    }

    @Test
    fun `text input lands in stringStats`() {
        val act = activityOf(inputStep("password"))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.submitInput(act.id, "Сим-сим, откройся", state)

        val active = state.active.getValue("q")
        assertEquals("Сим-сим, откройся", active.stringStat("password"))
        assertFalse(active.questStats.containsKey("password"))
    }

    @Test
    fun `submitInput on a step without input does nothing`() {
        val act = activityOf(
            Step(id = "s1", condition = Condition(type = ConditionType.CHOICE)),
        )
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val after = engine.submitInput(act.id, "что угодно", state)

        assertEquals(state, after, "Шаг без поля ввода не должен меняться")
    }

    @Test
    fun `submitInput rejects garbage for numeric field without corrupting state`() {
        val act = activityOf(inputStep("code", numeric = true))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val after = engine.submitInput(act.id, "не число", state)

        assertEquals(state, after, "Мусор не должен попадать в questStats")
        assertFalse(after.active.getValue("q").questStats.containsKey("code"))
    }

    @Test
    fun `empty text clears the string stat`() {
        val act = activityOf(inputStep("password"))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        state = engine.submitInput(act.id, "старое", state)
        assertEquals("старое", state.active.getValue("q").stringStat("password"))

        state = engine.submitInput(act.id, "", state)

        assertNull(
            state.active.getValue("q").stringStat("password"),
            "Пустой ввод очищает ключ, а не хранит пустую строку",
        )
    }

    // ── 3. Гейтинг по введённому значению ────────────────────────────────

    @Test
    fun `StringEquals unlocks the choice only for the exact password`() {
        val choice = org.oncraft.activity.model.Choice(
            id = "submit",
            text = "Подтвердить",
            nextStepId = null,
            condition = FinaleCondition.StringEquals("password", "Сим-сим, откройся"),
        )
        val act = activityOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE),
                input = InputSpec(stat = "password"),
                choices = listOf(choice),
            ),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        assertFalse(
            engine.isChoiceAvailable(act, state.active.getValue("q"), choice),
            "Без ввода выбор заблокирован",
        )

        state = engine.submitInput(act.id, "сим-сим", state)
        assertFalse(
            engine.isChoiceAvailable(act, state.active.getValue("q"), choice),
            "Неверный пароль не открывает выбор",
        )

        state = engine.submitInput(act.id, "Сим-сим, откройся", state)
        assertTrue(
            engine.isChoiceAvailable(act, state.active.getValue("q"), choice),
            "Верный пароль должен открыть выбор",
        )
    }

    @Test
    fun `StringEquals is case sensitive`() {
        // Регистр важен намеренно: пароль без учёта регистра — не пароль.
        val choice = org.oncraft.activity.model.Choice(
            id = "submit",
            text = "OK",
            nextStepId = null,
            condition = FinaleCondition.StringEquals("pwd", "Пароль"),
        )
        val act = activityOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE),
                input = InputSpec(stat = "pwd"),
                choices = listOf(choice),
            ),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        state = engine.submitInput(act.id, "пароль", state)

        assertFalse(
            engine.isChoiceAvailable(act, state.active.getValue("q"), choice),
            "Нижний регистр не должен совпасть с верхним",
        )
    }

    @Test
    fun `numeric code is checked with StatBetween`() {
        val choice = org.oncraft.activity.model.Choice(
            id = "submit",
            text = "OK",
            nextStepId = null,
            condition = FinaleCondition.StatBetween("code", 3060, 3060),
        )
        val act = activityOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE),
                input = InputSpec(stat = "code", numeric = true),
                choices = listOf(choice),
            ),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.submitInput(act.id, "3061", state)
        assertFalse(engine.isChoiceAvailable(act, state.active.getValue("q"), choice))

        state = engine.submitInput(act.id, "3060", state)
        assertTrue(engine.isChoiceAvailable(act, state.active.getValue("q"), choice))
    }

    // ── 4. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `old save without stringStats reads as empty`() {
        val json = """
            { "activityId": "q", "currentStepId": "s1", "progress": 0 }
        """.trimIndent()
        val mapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val active = mapper.readValue(json, org.oncraft.activity.model.ActiveActivity::class.java)

        assertTrue(active.stringStats.isEmpty())
        assertNull(active.stringStat("anything"))
    }

    @Test
    fun `stringStats survive json round-trip`() {
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val original = org.oncraft.activity.model.ActiveActivity(
            activityId = "q",
            currentStepId = "s1",
        ).withStringStat("pwd", "секрет").withStringStat("hint", "подсказка")

        val back = mapper.readValue(
            mapper.writeValueAsString(original),
            org.oncraft.activity.model.ActiveActivity::class.java,
        )

        assertEquals("секрет", back.stringStat("pwd"))
        assertEquals(original, back)
    }

    @Test
    fun `step without input still parses`() {
        val json = """{ "id": "s1", "condition": { "type": "CHOICE" } }"""
        val mapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val step = mapper.readValue(json, Step::class.java)

        assertNull(step.input)
        assertFalse(step.hasInput)
    }
}
