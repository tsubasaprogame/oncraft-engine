package org.oncraft.content.validator

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 6: валидатор графа.
 *
 * Инцидент 2026-10-27: правка подписи кнопки попала в `nextStepId`,
 * получилось `"d1_morning (день {day})"`. **JSON остался валидным** —
 * `json.load` такой дефект не видит, а игрок упирается в кнопку,
 * ведущую в никуда.
 */
class GraphValidatorTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = org.oncraft.activity.model.ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = org.oncraft.activity.model.ActivitySource.STATION,
    )

    private fun step(id: String, next: String? = null) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        nextStepId = next,
    )

    private fun choiceStep(id: String, vararg choices: Choice) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        choices = choices.toList(),
    )

    private fun errors(act: Activity) =
        GraphValidator.validate(act).filter { it.severity == Severity.ERROR }

    // ── 1. Здоровый граф ─────────────────────────────────────────────────

    @Test
    fun `valid graph produces no errors`() {
        val act = activityOf(
            step("s1", "s2"),
            choiceStep("s2", Choice("c1", "c1", nextStepId = "s3")),
            step("s3"),
        )

        assertTrue(errors(act).isEmpty(), errors(act).joinToString { it.message })
    }

    @Test
    fun `terminal steps with no transitions are fine`() {
        val act = activityOf(step("s1"))
        assertTrue(errors(act).isEmpty())
    }

    // ── 2. Битая ссылка — воспроизведение инцидента ──────────────────────

    @Test
    fun `broken nextStepId is an error`() {
        val act = activityOf(
            choiceStep("s1", Choice("go", "go", nextStepId = "d1_morning (день {day})")),
            step("d1_morning"),
        )

        val issues = errors(act)
        assertEquals(1, issues.size)
        assertEquals("choice.nextStepId", issues.single().field)
        assertEquals("d1_morning (день {day})", issues.single().value)
        assertTrue(issues.single().message.contains("несуществующий шаг"))
    }

    @Test
    fun `broken nextOnFalse is an error`() {
        val act = activityOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE),
                nextStepId = "s2",
                nextOnFalse = "nope",
            ),
            step("s2"),
        )

        assertEquals(1, errors(act).size)
        assertEquals("nextOnFalse", errors(act).single().field)
    }

    @Test
    fun `broken step level nextStepId is an error`() {
        val act = activityOf(
            step("s1", "missing"),
            step("s2"),
        )

        assertEquals(1, errors(act).size)
        assertEquals("nextStepId", errors(act).single().field)
        assertEquals("missing", errors(act).single().value)
    }

    @Test
    fun `extra text in the id makes it broken`() {
        // Ровно случай инцидента: id с хвостом не совпадает ни с одним шагом.
        val act = activityOf(
            step("s1", "s2 (день 3)"),
            step("s2"),
        )

        assertEquals(1, errors(act).size)
    }

    // ── 3. Недостижимые шаги — WARNING, не ERROR ─────────────────────────

    @Test
    fun `unreachable step is a warning not an error`() {
        val act = activityOf(
            step("s1", "s2"),
            step("s2"),
            step("orphan"),
        )

        val all = GraphValidator.validate(act)
        assertTrue(all.none { it.severity == Severity.ERROR }, "Недостижимость — не ошибка")
        val warning = all.single { it.severity == Severity.WARNING }
        assertEquals("orphan", warning.value)
    }

    @Test
    fun `first step is not treated as unreachable`() {
        val act = activityOf(
            step("start", "end"),
            step("end"),
        )

        assertTrue(GraphValidator.validate(act).none { it.value == "start" })
    }

    // ── 4. Реальный контент ──────────────────────────────────────────────

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    @Test
    fun `all real activities have a sound graph`() {
        val dir = projectRoot().resolve("content/activities")
        assumeTrue(Files.isDirectory(dir), "Missing private content directory: $dir")
        val acts = Files.list(dir).use { s ->
            s.filter { it.toString().endsWith(".json") }
                .map { mapper.readValue(Files.readString(it), Activity::class.java) }
                .toList()
        }
        val known = acts.map { it.id }.toSet()

        val problems = acts.flatMap { act ->
            GraphValidator.validate(act, known)
                .filter { it.severity == Severity.ERROR }
                .map { "${act.id}: ${it.message}" }
        }

        assertTrue(problems.isEmpty(), "Битые ссылки в контенте:\n${problems.joinToString("\n")}")
    }

    @Test
    fun `validator catches the injected slip in a copy of corelib`() {
        // Контроль: без него «0 ошибок» могло бы значить «ничего не проверяет».
        val file = projectRoot().resolve("content/activities/corelib.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        val act = mapper.readValue(Files.readString(file), Activity::class.java)

        val broken = act.copy(
            steps = act.steps.map { st ->
                st.copy(choices = st.choices.map { c ->
                    if (c.nextStepId != null) c.copy(nextStepId = "${c.nextStepId} (день {day})") else c
                })
            },
        )

        val issues = GraphValidator.validate(broken).filter { it.severity == Severity.ERROR }

        assertTrue(issues.isNotEmpty(), "Валидатор обязан ловить хвост в nextStepId")
        assertTrue(issues.any { it.value.endsWith("(день {day})") })
    }
}
