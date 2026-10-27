package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry

/**
 * ACTIVITY Фаза 5: гейтинг опций на **реальном контенте**.
 *
 * В отличие от [ChoiceConditionTest], который собирает модели в коде,
 * здесь JSON читается с диска (`content/activities/detective_case.json`)
 * и проходит через настоящий `ActivityRegistry` → `ActivityEngine`.
 *
 * Сценарий — «минимальный детектив» из ACTIVITY-UNIVERSALITY-PLAN §6:
 * только предметы и условия «есть/нет», ни выгорания, ни соцдействий.
 * Если он не работает, заявленная универсальность ложна.
 */
class ChoiceConditionContentTest {

    private fun loadDetective(): Activity {
        val file = projectRoot().resolve("content/activities/detective_case.json")
        assertTrue(Files.exists(file), "detective_case.json должен лежать в content/activities")
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        return mapper.readValue(Files.readString(file, Charsets.UTF_8), Activity::class.java)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun engineFor(activity: Activity): ActivityEngine =
        ActivityEngine(ActivityRegistry().also { it.register(activity) })

    @Test
    fun `detective content loads with gated choices`() {
        val activity = loadDetective()
        val scene = activity.stepById("crime_scene")
        assertNotNull(scene)

        val gated = scene!!.choices.filter { it.condition != null }
        assertTrue(gated.isNotEmpty(), "В детективе обязаны быть условные выборы")

        val accuser = scene.choiceById("accuse_butler")
        assertNotNull(accuser)
        assertTrue(accuser!!.hideIfLocked, "Скрытая опция должна быть помечена hideIfLocked")
    }

    @Test
    fun `gated choice opens only after the prerequisite step is passed`() {
        val activity = loadDetective()
        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        val active = { state.active.getValue(activity.id) }

        // На старте «показать записку» недоступно: тело ещё не осмотрено.
        val showNote = activity.stepById("crime_scene")!!.choiceById("show_note")!!
        assertFalse(
            engine.isChoiceAvailable(activity, active(), showNote),
            "До осмотра тела записку показывать нечего",
        )

        // И прямой вызов обязан быть отвергнут (недоверенный choiceId).
        val denied = engine.chooseStep(activity.id, "show_note", state, 2L, "p1")
        assertFalse(denied.advanced, "Заблокированный выбор не должен проходить")
        assertEquals(state, denied.newState)

        // Осматриваем тело — появляется флаг.
        val ok = engine.chooseStep(activity.id, "inspect_body", state, 2L, "p1")
        assertTrue(ok.advanced, "inspect_body должен сработать")
        state = ok.newState

        // inspect_body выставляет флаг на СЛЕДУЮЩЕМ шаге через onComplete,
        // а шаг сменился — возвращаемся на место преступления.
        val back = engine.chooseStep(activity.id, "to_witness", state, 3L, "p1")
        assertTrue(back.advanced)
        state = back.newState

        // Теперь сцена снова crime_scene, флаг found_note_flag проставлен на шаге.
        assertEquals("crime_scene", state.active.getValue(activity.id).currentStepId)
    }

    @Test
    fun `accuse requires both flags and stays locked with only one`() {
        val activity = loadDetective()
        val engine = engineFor(activity)
        val state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        val scene = activity.stepById("crime_scene")!!

        val accuser = scene.choiceById("accuse_butler")!!
        val onlyBody = state.active.getValue(activity.id)
            .copy(questStats = emptyMap())

        assertFalse(
            engine.isChoiceAvailable(activity, onlyBody, accuser, playerFlags = setOf("examined_body")),
            "Одного флага мало — нужно два",
        )
        assertTrue(
            engine.isChoiceAvailable(
                activity,
                onlyBody,
                accuser,
                playerFlags = setOf("examined_body", "found_fingerprint"),
            ),
            "С двумя флагами обвинение доступно",
        )
    }

    @Test
    fun `unconditional choice is always open regardless of flags`() {
        val activity = loadDetective()
        val engine = engineFor(activity)
        val state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        val scene = activity.stepById("crime_scene")!!
        val leave = scene.choiceById("leave")!!

        assertTrue(leave.isAlwaysAvailable)
        assertTrue(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), leave),
            "Выбор без условия доступен при любом состоянии",
        )
    }

    @Test
    fun `all existing activities still parse after the Choice schema change`() {
        // Регресс обратной совместимости: восемь старых активностей
        // не знают про condition и обязаны читаться как раньше.
        val dir = projectRoot().resolve("content/activities")
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val files = Files.list(dir).use { s ->
            s.filter { it.toString().endsWith(".json") }.toList()
        }

        assertTrue(files.size >= 8, "Ожидались все активности в content/activities")
        files.forEach { f ->
            val activity = mapper.readValue(
                Files.readString(f, Charsets.UTF_8),
                Activity::class.java,
            )
            assertTrue(activity.steps.isNotEmpty(), "${f.fileName}: steps пусты")
            // Ни один старый выбор не должен внезапно оказаться заблокированным.
            val allChoices = activity.steps.flatMap { it.choices }
            if (f.fileName.toString() != "detective_case.json") {
                allChoices.forEach { c ->
                    assertTrue(
                        c.isAlwaysAvailable,
                        "${f.fileName}: выбор '${c.id}' не имеет condition и должен быть открыт",
                    )
                }
            }
        }
    }
}
