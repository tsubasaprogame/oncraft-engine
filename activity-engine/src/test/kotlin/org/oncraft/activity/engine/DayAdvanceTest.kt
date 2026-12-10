package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 2: день как данные.
 *
 * ## Что здесь ловится
 *
 * До фазы 2 день менялся только потому, что id шага содержал `_morning`:
 * переименование шага в контенте **молча** отключало симуляцию ботов —
 * ночь переставала считаться, боты «замирали» на прошлом дне, и никто
 * об этом не узнавал.
 *
 * Теперь шаг объявляет `ADVANCE_DAY` явно, а `_morning` остаётся
 * fallback для 8 активностей без этого действия.
 */
class DayAdvanceTest {

    private fun registryOf(vararg activities: Activity) =
        ActivityRegistryFactory.of(*activities)

    /** Активность: сон → утро следующего дня, день объявлен явно. */
    private fun dayActivity(advanceTo: Int?, morning: Boolean): Activity = Activity(
        id = "dayquest",
        kind = ActivityKind.WORK,
        title = "Day quest",
        steps = listOf(
            Step(
                id = "d1_night",
                condition = Condition(type = ConditionType.CHOICE),
                day = 1,
                choices = listOf(
                    Choice(
                        id = "wake",
                        text = "Проснуться",
                        nextStepId = if (morning) "d2_morning" else "d2_noon",
                        onComplete = advanceTo?.let {
                            listOf(Action(type = ActionType.ADVANCE_DAY, toDay = it))
                        } ?: emptyList(),
                    ),
                ),
            ),
            Step(
                id = if (morning) "d2_morning" else "d2_noon",
                condition = Condition(type = ConditionType.CHOICE),
                day = 2,
                choices = listOf(Choice(id = "end", text = "Конец", nextStepId = null)),
            ),
        ),
        source = ActivitySource.STATION,
    )

    // ── Основное поведение ─────────────────────────────────────────────

    @Test
    fun `ADVANCE_DAY writes target day to questStats`() {
        val activity = dayActivity(advanceTo = 2, morning = false)
        val engine = ActivityEngine(registryOf(activity))
        var state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        val result = engine.chooseStep("dayquest", "wake", state, currentTick = 1L, playerId = "p1")

        val active = result.newState.findActive("dayquest")
        assertNotNull(active)
        assertEquals(
            2,
            active.questStats[ActivityEngine.DAY_KEY],
            "ADVANCE_DAY must put the target day into ${ActivityEngine.DAY_KEY}",
        )
    }

    @Test
    fun `ADVANCE_DAY without toDay increments current day`() {
        val activity = Activity(
            id = "dayquest",
            kind = ActivityKind.WORK,
            title = "Day quest",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(type = ConditionType.CHOICE),
                    day = 1,
                    choices = listOf(
                        Choice(
                            id = "next",
                            text = "Дальше",
                            nextStepId = "s2",
                            onComplete = listOf(Action(type = ActionType.ADVANCE_DAY)),
                        ),
                    ),
                ),
                Step(
                    id = "s2",
                    condition = Condition(type = ConditionType.CHOICE),
                    day = 2,
                    choices = listOf(Choice(id = "end", text = "Конец", nextStepId = null)),
                ),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(registryOf(activity))
        val state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        val result = engine.chooseStep("dayquest", "next", state, currentTick = 1L, playerId = "p1")

        assertEquals(
            1,
            result.newState.findActive("dayquest")?.questStats?.get(ActivityEngine.DAY_KEY),
            "without toDay the day goes from 0 to 1",
        )
    }

    @Test
    fun `night is simulated exactly once per day`() {
        val activity = dayActivity(advanceTo = 2, morning = false)
        val engine = ActivityEngine(registryOf(activity))
        var state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        state = engine.chooseStep("dayquest", "wake", state, currentTick = 1L, playerId = "p1").newState
        val firstMark = state.findActive("dayquest")?.questStats?.get(ActivityEngine.NIGHT_SIMULATED_KEY)

        assertEquals(
            2,
            firstMark,
            "after advancing to day 2 the night for day 2 must be marked as simulated",
        )
    }

    @Test
    fun `advancing twice to the same day does not simulate night twice`() {
        // Шаг-петля: ADVANCE_DAY(toDay = 2) применяется дважды подряд.
        // Второй вызов не должен снова симулировать ночь.
        val activity = Activity(
            id = "dayquest",
            kind = ActivityKind.WORK,
            title = "Day quest",
            steps = listOf(
                Step(
                    id = "loop",
                    condition = Condition(type = ConditionType.CHOICE),
                    day = 1,
                    choices = listOf(
                        Choice(
                            id = "again",
                            text = "Ещё раз",
                            nextStepId = "loop",
                            onComplete = listOf(Action(type = ActionType.ADVANCE_DAY, toDay = 2)),
                        ),
                    ),
                ),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(registryOf(activity))
        var state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        state = engine.chooseStep("dayquest", "again", state, currentTick = 1L, playerId = "p1").newState
        val logAfterFirst = state.findActive("dayquest")?.chatLog?.size ?: 0
        val markAfterFirst = state.findActive("dayquest")?.questStats?.get(ActivityEngine.NIGHT_SIMULATED_KEY)

        state = engine.chooseStep("dayquest", "again", state, currentTick = 2L, playerId = "p1").newState

        val logAfterSecond = state.findActive("dayquest")?.chatLog?.size ?: 0
        val markAfterSecond = state.findActive("dayquest")?.questStats?.get(ActivityEngine.NIGHT_SIMULATED_KEY)

        assertEquals(markAfterFirst, markAfterSecond, "night mark must not move")
        // Размер chatLog здесь не сравниваем: `chooseStep` может добавить
        // случайную реакцию ботов на выбор (15% шанс, глобальный Random),
        // и тест стал бы флаки. Инвариант ночи — это пометка, а не лог.
    }

    // ── Обратная совместимость ─────────────────────────────────────────

    @Test
    fun `activity without ADVANCE_DAY still advances day via _morning suffix`() {
        val activity = dayActivity(advanceTo = null, morning = true)
        val engine = ActivityEngine(registryOf(activity))
        val state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        val result = engine.chooseStep("dayquest", "wake", state, currentTick = 1L, playerId = "p1")

        assertEquals(
            2,
            result.newState.findActive("dayquest")?.questStats?.get(ActivityEngine.NIGHT_SIMULATED_KEY),
            "legacy _morning transition must still simulate the night for day 2",
        )
    }

    @Test
    fun `activity without ADVANCE_DAY and without _morning does not simulate night`() {
        val activity = dayActivity(advanceTo = null, morning = false)
        val engine = ActivityEngine(registryOf(activity))
        val state = engine.start("dayquest", ActivityState.EMPTY, currentTick = 0L)

        val result = engine.chooseStep("dayquest", "wake", state, currentTick = 1L, playerId = "p1")

        val mark = result.newState.findActive("dayquest")?.questStats
            ?.get(ActivityEngine.NIGHT_SIMULATED_KEY)
        assertEquals(
            null,
            mark,
            "no ADVANCE_DAY and no _morning — night simulation must not happen",
        )
    }

    // ── Реальный контент ───────────────────────────────────────────────

    @Test
    fun `corelib declares ADVANCE_DAY on every wake choice`() {
        val file = projectRoot().resolve("content/activities/corelib.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val activity = mapper.readValue(Files.readString(file, Charsets.UTF_8), Activity::class.java)

        val wakeChoices = activity.steps.flatMap { it.choices }
            .filter { it.id.endsWith("_night_done") }

        assertTrue(wakeChoices.isNotEmpty(), "corelib must have wake choices")
        wakeChoices.forEach { choice ->
            val hasAdvance = choice.onComplete.any { it.type == ActionType.ADVANCE_DAY }
            assertTrue(
                hasAdvance,
                "choice '${choice.id}' must declare ADVANCE_DAY — day is data, not step-id convention",
            )
        }
    }

    @Test
    fun `corelib wakes declare the correct target day`() {
        val file = projectRoot().resolve("content/activities/corelib.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val activity = mapper.readValue(Files.readString(file, Charsets.UTF_8), Activity::class.java)

        val byChoice = activity.steps.flatMap { it.choices }
            .filter { it.id.endsWith("_night_done") }
            .associateBy { it.id }

        // d1_night_done → день 2, d4_night_done → день 5
        listOf(
            "d1_night_done" to 2,
            "d2_night_done" to 3,
            "d3_night_done" to 4,
            "d4_night_done" to 5,
        ).forEach { (choiceId, expectedDay) ->
            val choice = byChoice[choiceId]
            assertNotNull(choice, "corelib must contain '$choiceId'")
            val toDay = choice.onComplete
                .firstOrNull { it.type == ActionType.ADVANCE_DAY }
                ?.toDay
            assertEquals(
                expectedDay,
                toDay,
                "$choiceId must advance to day $expectedDay",
            )
        }
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private object ActivityRegistryFactory {
        fun of(vararg activities: Activity): org.oncraft.activity.model.ActivityRegistry {
            val reg = org.oncraft.activity.model.ActivityRegistry()
            activities.forEach { reg.register(it) }
            return reg
        }
    }
}
