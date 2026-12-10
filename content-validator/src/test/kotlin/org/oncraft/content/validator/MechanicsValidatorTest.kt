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
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.QuestMechanics
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 5: согласованность `mechanics` с содержимым квеста.
 *
 * Выключенная механика — это не «тихий no-op»: действие, которое в неё
 * пишет, не сработает, и автор будет искать причину в движке.
 */
class MechanicsValidatorTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun activityOf(
        mechanics: String?,
        statConfigId: String? = null,
        socialConfigId: String? = null,
        vararg steps: Step,
    ): Activity = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = ActivitySource.STATION,
        statConfigId = statConfigId,
        socialConfigId = socialConfigId,
        mechanics = mechanics?.let {
            mapper.readValue("""{"enabled": [$it]}""", org.oncraft.activity.model.MechanicsConfig::class.java)
        },
    )

    private fun stepWith(vararg actions: Action) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.CHOICE),
        onComplete = actions.toList(),
    )

    private fun action(type: ActionType, key: String? = null) =
        Action(type = type, key = key, amount = 1)

    // ── 1. Без mechanics всё разрешено ───────────────────────────────────

    @Test
    fun `no mechanics config means everything is allowed`() {
        val act = activityOf(
            mechanics = null,
            statConfigId = "corelib",
            steps = arrayOf(stepWith(action(ActionType.ADD_RESOURCE, "burnout"))),
        )

        assertTrue(MechanicsValidator.validate(act).isEmpty())
    }

    // ── 2. Выключенные ресурсы ───────────────────────────────────────────

    @Test
    fun `resource action with resources disabled is a warning`() {
        val act = activityOf(
            mechanics = "\"DICE\"",
            steps = arrayOf(stepWith(action(ActionType.ADD_RESOURCE, "burnout"))),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertEquals(Severity.WARNING, issues.single().severity)
        assertTrue(issues.single().message.contains("burnout"))
    }

    @Test
    fun `set resource is also caught`() {
        val act = activityOf(
            mechanics = "\"DICE\"",
            steps = arrayOf(stepWith(action(ActionType.SET_RESOURCE, "energy"))),
        )

        assertEquals(1, MechanicsValidator.validate(act).size)
    }

    @Test
    fun `resource action with resources enabled is fine`() {
        val act = activityOf(
            mechanics = "\"RESOURCES\"",
            statConfigId = "corelib",
            steps = arrayOf(stepWith(action(ActionType.ADD_RESOURCE, "burnout"))),
        )

        assertTrue(MechanicsValidator.validate(act).isEmpty())
    }

    // ── 3. Выключенный кубик ─────────────────────────────────────────────

    @Test
    fun `dice action with dice disabled is a warning`() {
        val act = activityOf(
            mechanics = "\"RESOURCES\"",
            statConfigId = "corelib",
            steps = arrayOf(
                stepWith(Action(type = ActionType.ROLL_RANDOM, statId = "jury")),
            ),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertEquals(Severity.WARNING, issues.single().severity)
    }

    @Test
    fun `all three dice actions are caught`() {
        val act = activityOf(
            mechanics = "\"RESOURCES\"",
            statConfigId = "corelib",
            steps = arrayOf(
                stepWith(
                    action(ActionType.ROLL_QUEST_MODE),
                    action(ActionType.STAT_ACTION),
                    // У ROLL_RANDOM обязателен statId — без него это уже
                    // отдельная ошибка, которая проверяется своим тестом.
                    Action(type = ActionType.ROLL_RANDOM, statId = "jury"),
                ),
            ),
        )

        assertEquals(3, MechanicsValidator.validate(act).size)
    }

    // ── 4. NO_SLEEP при выключенном сне — ERROR ──────────────────────────

    @Test
    fun `no sleep with sleep disabled is an error`() {
        // NO_SLEEP существует ровно ради выгорания: без него действие
        // бессмысленно целиком, а не частично.
        val act = activityOf(
            mechanics = "\"DICE\"",
            steps = arrayOf(stepWith(action(ActionType.NO_SLEEP))),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertEquals(Severity.ERROR, issues.single().severity)
        assertTrue(issues.single().message.contains("SLEEP"))
    }

    @Test
    fun `no sleep with sleep enabled is fine`() {
        val act = activityOf(
            mechanics = "\"SLEEP\", \"RESOURCES\"",
            statConfigId = "corelib",
            steps = arrayOf(stepWith(action(ActionType.NO_SLEEP))),
        )

        assertTrue(MechanicsValidator.validate(act).isEmpty())
    }

    // ── 5. Обратная согласованность ──────────────────────────────────────

    @Test
    fun `resources enabled without stat config is a warning`() {
        val act = activityOf(
            mechanics = "\"RESOURCES\"",
            statConfigId = null,
            steps = arrayOf(Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertEquals("statConfigId", issues.single().field)
    }

    @Test
    fun `social enabled without social config is a warning`() {
        val act = activityOf(
            mechanics = "\"SOCIAL\"",
            socialConfigId = null,
            steps = arrayOf(Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertEquals("socialConfigId", issues.single().field)
    }

    @Test
    fun `roll random with key instead of statId is an error`() {
        // Находка на квесте-стенде: `ROLL_RANDOM` читает `statId`,
        // а все остальные действия — `key`. Автор пишет `key`
        // по аналогии, и ролл молча пропускается.
        val act = activityOf(
            mechanics = "\"DICE\"",
            steps = arrayOf(
                stepWith(Action(type = ActionType.ROLL_RANDOM, key = "jury")),
            ),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size, "Ролл без statId должен ловиться")
        assertEquals(Severity.ERROR, issues.single().severity)
        assertTrue(issues.single().message.contains("statId"))
    }

    @Test
    fun `roll random with statId is fine`() {
        val act = activityOf(
            mechanics = "\"DICE\"",
            steps = arrayOf(
                stepWith(Action(type = ActionType.ROLL_RANDOM, statId = "jury")),
            ),
        )

        assertTrue(MechanicsValidator.validate(act).isEmpty())
    }

    @Test
    fun `field check works even without mechanics config`() {
        // Ошибка в statId не связана с механиками: молчит в любом квесте.
        val act = activityOf(
            mechanics = null,
            steps = arrayOf(
                stepWith(Action(type = ActionType.ROLL_RANDOM, key = "jury")),
            ),
        )

        assertEquals(1, MechanicsValidator.validate(act).size)
    }

    @Test
    fun `add quest stat without key is an error`() {
        val act = activityOf(
            mechanics = null,
            steps = arrayOf(stepWith(Action(type = ActionType.ADD_QUEST_STAT))),
        )

        val issues = MechanicsValidator.validate(act)
        assertEquals(1, issues.size)
        assertTrue(issues.single().message.contains("key"))
    }

    // ── 6. Реальный контент ──────────────────────────────────────────────

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    @Test
    fun `detective declares only dice and stays consistent`() {
        val file = projectRoot().resolve("content/activities/detective_case.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        val act = mapper.readValue(Files.readString(file), Activity::class.java)

        val enabled = act.mechanics?.enabled
        assertEquals(listOf(QuestMechanics.DICE), enabled, "Детектив объявляет только кубик")
        assertTrue(
            MechanicsValidator.validate(act).isEmpty(),
            MechanicsValidator.validate(act).joinToString { it.message },
        )
    }

    @Test
    fun `all real activities are consistent with their mechanics`() {
        val dir = projectRoot().resolve("content/activities")
        assumeTrue(Files.isDirectory(dir), "Missing private content directory: $dir")
        val acts = Files.list(dir).use { s ->
            s.filter { it.toString().endsWith(".json") }
                .map { mapper.readValue(Files.readString(it), Activity::class.java) }
                .toList()
        }

        val errors = acts.flatMap { act ->
            MechanicsValidator.validate(act)
                .filter { it.severity == Severity.ERROR }
                .map { "${act.id}: ${it.message}" }
        }

        assertTrue(errors.isEmpty(), "Ошибки механик:\n${errors.joinToString("\n")}")
    }
}
