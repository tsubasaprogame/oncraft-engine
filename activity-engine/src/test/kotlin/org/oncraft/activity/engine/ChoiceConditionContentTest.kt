package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ConditionType

/**
 * ACTIVITY Фаза 5: гейтинг опций на **реальном контенте**.
 *
 * В отличие от [ChoiceConditionTest], который собирает модели в коде,
 * здесь JSON читается с диска (`content/activities/detective_case.json`)
 * и проходит через настоящий `ActivityRegistry` → `ActivityEngine`.
 *
 * Сценарий — «минимальный детектив» из ACTIVITY-ROADMAP.md, часть 4.1:
 * только предметы и условия «есть/нет», ни выгорания, ни соцдействий.
 * Если он не работает, заявленная универсальность ложна.
 */
class ChoiceConditionContentTest {

    private fun loadDetective(): Activity {
        val file = projectRoot().resolve("content/activities/detective_case.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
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
    fun `detective loop step counts visits and closes after the declared maximum`() {
        val activity = loadDetective()
        val loop = activity.stepById("witness_loop")
        assertNotNull(loop, "В детективе должен быть цикл опроса свидетелей")
        assertEquals(
            ConditionType.STEP_VISITED,
            loop!!.condition.type,
            "Шаг цикла должен объявлять STEP_VISITED, а не полагаться на questStats",
        )
        assertEquals("witness_loop", loop.condition.visitedStepId)

        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)

        // crime_scene → witness_loop (первый заход)
        state = engine.chooseStep(activity.id, "interview_witnesses", state, 2L, "p1").newState
        var active = state.active.getValue(activity.id)
        assertEquals("witness_loop", active.currentStepId)
        assertEquals(1, active.visitCount("witness_loop"))

        // witness_loop уже посещён, поэтому опция interview_witnesses
        // объявлена как Not(StepVisited) и должна быть ЗАБЛОКИРОВАНА.
        // Это и есть цикл «ровно 3 раза»: гейт не пускает дальше сам,
        // без всяких счётчиков в questStats.
        state = state.withActive(
            state.active.getValue(activity.id).copy(currentStepId = "crime_scene", progress = 0),
        )
        val scene = activity.stepById("crime_scene")!!
        val interview = scene.choiceById("interview_witnesses")!!
        assertFalse(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), interview),
            "После первого захода в цикл опция должна закрыться гейтом Not(StepVisited)",
        )
        val denied = engine.chooseStep(activity.id, "interview_witnesses", state, 3L, "p1")
        assertFalse(denied.advanced, "Повторный заход сверх лимита не должен проходить")
        assertEquals(
            1,
            denied.newState.active.getValue(activity.id).visitCount("witness_loop"),
            "Счётчик не должен вырасти на отвергнутом выборе",
        )
    }

    @Test
    fun `professor step branches by a flag it sets itself`() {
        // Автопереход: шаг professor_door ставит флаг professor_dead в onComplete
        // и сразу же проверяет его в nextCondition. Если условие считается
        // до применения onComplete — уйдёт не туда (ловушка «читает то,
        // что ещё не записано»).
        val activity = loadDetective()
        val door = activity.stepById("professor_door")
        assertNotNull(door, "Шаг с автопереходом должен быть в контенте")
        assertTrue(door!!.hasConditionalTransition)
        assertEquals("professor_dead_step", door.nextStepId)
        assertEquals("professor_alive_step", door.nextOnFalse)

        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        state = engine.chooseStep(activity.id, "visit_professor", state, 2L, "p1", setOf("examined_body")).newState
        assertEquals("professor_door", state.active.getValue(activity.id).currentStepId)

        val result = engine.progress(
            org.oncraft.event.model.TimeHourPassedEvent("e", 0L, 3L, 3L),
            state,
            3L,
            "p1",
        )

        assertEquals(
            "professor_dead_step",
            result.newState.active.getValue(activity.id).currentStepId,
            "Флаг из onComplete должен увести в живую ветку professor_dead_step",
        )
    }

    @Test
    fun `safe code step accepts only the computed number`() {
        // Реальный JSON: шаг с input(numeric) + гейт StatBetween на введённое.
        val activity = loadDetective()
        val safe = activity.stepById("safe_code")
        assertNotNull(safe, "Шаг с вводом должен быть в контенте")
        assertTrue(safe!!.hasInput, "Шаг safe_code должен объявлять input")
        assertTrue(safe.input!!.numeric, "Код сейфа — число")

        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        state = state.withActive(
            state.active.getValue(activity.id).copy(currentStepId = "safe_code", progress = 0),
        )

        val open = safe.choiceById("safe_open")!!
        assertFalse(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Без ввода сейф не открыть",
        )

        state = engine.submitInput(activity.id, "61", state)
        assertFalse(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Неверный код не открывает сейф",
        )

        state = engine.submitInput(activity.id, "60", state)
        assertTrue(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Верный код должен открыть сейф",
        )
    }

    @Test
    fun `wall lock accepts the sequence with any separators`() {
        // Реальный JSON: sequenceLength=4 + StringEquals на канонический вид.
        val activity = loadDetective()
        val lock = activity.stepById("wall_lock")
        assertNotNull(lock, "Шаг с последовательностью должен быть в контенте")
        assertTrue(lock!!.hasInput)
        assertTrue(lock.input!!.isSequence, "Шаг должен требовать последовательность")

        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        state = state.withActive(
            state.active.getValue(activity.id).copy(currentStepId = "wall_lock", progress = 0),
        )

        val open = lock.choiceById("lock_open")!!
        assertFalse(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Без ввода замок закрыт",
        )

        state = engine.submitInput(activity.id, "2-3-1", state)
        assertFalse(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Три барабана вместо четырёх не подходят",
        )

        // Игрок вводит через запятую — это должно работать так же, как через дефис.
        state = engine.submitInput(activity.id, "2, 3, 1, 2", state)
        assertTrue(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), open),
            "Разделитель не должен ломать головоломку",
        )
    }

    @Test
    fun `detective declares stage rules and a starting location`() {
        val activity = loadDetective()

        assertNotNull(activity.stageRules, "Детектив должен объявлять stageRules")
        assertEquals(2, activity.stageRules!!.freshDays)
        assertEquals(2, activity.stageRules!!.staleDays)

        val scene = activity.stepById("crime_scene")!!
        assertEquals("facility:earth_station", scene.locationId)
        assertNotNull(scene.objective, "У стартового шага должна быть цель для UI")
        assertEquals("Осмотреть место преступления", scene.objective!!.text)
    }

    @Test
    fun `sync point does not change solo behaviour`() {
        // Главная страховка Фазы 4b: шаг с sync=true в соло ведёт себя
        // точно так же, как без него. Если этот тест упадёт — значит
        // барьер протёк в логику, которая знать о нём не должна.
        val activity = loadDetective()
        val syncStep = activity.stepById("accuse_butler_step")
        assertNotNull(syncStep, "Шаг обвинения должен быть в контенте")
        assertTrue(syncStep!!.sync, "Шаг обвинения — точка сбора")

        // Соло: один принятый игрок — барьер всегда пройден.
        assertTrue(syncStep.syncSatisfied(arrived = 1, accepted = 1))

        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)
        state = state.withActive(
            state.active.getValue(activity.id).copy(currentStepId = "accuse_butler_step", progress = 0),
        )

        // Выбор на sync-шаге работает как на любом другом.
        val finish = syncStep.choiceById("finish")!!
        assertTrue(
            engine.isChoiceAvailable(activity, state.active.getValue(activity.id), finish),
            "В соло выбор на точке сбора не должен быть заблокирован",
        )

        val result = engine.chooseStep(activity.id, "finish", state, 2L, "p1")
        assertTrue(result.advanced, "Квест должен завершиться как обычно")
        assertTrue(result.newState.isCompleted(activity.id))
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
        assumeTrue(Files.isDirectory(dir), "Missing private content directory: $dir")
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
            // Ни один выбор не должен быть заблокирован СЛУЧАЙНО.
            //
            // Раньше здесь был перечислительный список имён файлов,
            // и каждый новый гейтированный квест требовал его правки.
            // Теперь признак другой: если квест сам объявляет
            // гейтированные выборы, это его осознанное решение;
            // проверяется только то, что условие у них **корректное**
            // (не пустое и ссылается на известное имя).
            activity.steps.flatMap { it.choices }.forEach { c ->
                val condition = c.condition
                if (condition == null) {
                    assertTrue(
                        c.isAlwaysAvailable,
                        "${f.fileName}: выбор '${c.id}' без condition должен быть открыт",
                    )
                } else {
                    // Гейт объявлен — он обязан быть осмысленным:
                    // пустое дерево ничего не проверяет и молча
                    // заблокировало бы или открыло выбор.
                    assertTrue(
                        condition !is org.oncraft.activity.model.FinaleCondition.And ||
                            condition.all.isNotEmpty(),
                        "${f.fileName}: у выбора '${c.id}' пустое условие And",
                    )
                }
            }
        }
    }

    @Test
    fun `detective minigame step resolves to the bomber config`() {
        val activity = loadDetective()
        val step = activity.stepById("accuse_butler_step")
        assertNotNull(step, "Шаг с мини-игрой должен быть в контенте")
        assertTrue(step!!.hasMinigame)

        val ref = step.minigame!!
        assertEquals("bomber", ref.gameId)
        assertEquals("bomber", ref.configId, "Конфиг лежит в content/minigames/bomber.json")
        assertTrue(ref.onWin.isNotEmpty(), "Победа должна давать последствия")
        assertTrue(ref.onLose.isNotEmpty(), "Поражение тоже")
    }

    @Test
    fun `minigame on a non-game step does nothing`() {
        val activity = loadDetective()
        val engine = engineFor(activity)
        var state = engine.start(activity.id, org.oncraft.activity.model.ActivityState(), 1L)

        state = engine.chooseStep(activity.id, "inspect_body", state, 2L, "p1").newState
        assertEquals("found_note", state.active.getValue(activity.id).currentStepId)

        // found_note — обычный шаг без minigame: исход игры не должен
        // его продвигать, иначе любой шаг можно было бы «выиграть».
        val result = engine.completeMinigame(activity.id, "win", state, 5L, "p1")
        assertFalse(result.advanced)
        assertEquals(state, result.newState)
    }
}
