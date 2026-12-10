package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.DeserializationFeature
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
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.ChoiceKind
import org.oncraft.activity.model.SyncMode
import org.oncraft.event.model.TimeHourPassedEvent

/**
 * ACTIVITY: сквозной прогон стенда механик.
 *
 * Загружает `content/activities/mechanics_showcase.json` с диска и проходит
 * квест движком до финала. Проверяется не «объявлено в модели», а
 * **сработало в движке**: каждая механика даёт наблюдаемый эффект.
 */
class MechanicsShowcaseTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun load(): Activity {
        val file = projectRoot().resolve("content/activities/mechanics_showcase.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        assertTrue(Files.exists(file), "mechanics_showcase.json должен быть в content/activities")
        return mapper.readValue(Files.readString(file, Charsets.UTF_8), Activity::class.java)
    }

    private fun engineFor(activity: Activity): ActivityEngine =
        ActivityEngine(ActivityRegistry().also { it.register(activity) })

    private val anyEvent get() = TimeHourPassedEvent("e", 0L, 1L, 1L)

    private fun stepOf(state: ActivityState, id: String = "mechanics_showcase") =
        state.active.getValue(id)

    // ── 1. Загрузка и структура ──────────────────────────────────────────

    @Test
    fun `content loads with all declared mechanics`() {
        val act = load()

        assertEquals("mechanics_showcase", act.id)
        assertEquals(9, act.steps.size, "Ожидалось 9 шагов")

        // Каждая объявленная механика действительно используется в контенте.
        assertNotNull(act.mechanics, "mechanics обязаны быть объявлены")
        assertNotNull(act.stageRules, "stageRules обязаны быть объявлены")
        assertTrue(act.weeklyReset.contains("paperwork"), "weeklyReset должен сбрасывать paperwork")
    }

    @Test
    fun `every required primitive is present in the step graph`() {
        val act = load()
        val steps = act.steps

        // 1. Choice.condition + hideIfLocked.
        val gated = steps.first { it.id == "briefing" }.choices.filter { it.condition != null }
        assertTrue(gated.isNotEmpty(), "гейтинг опций")
        assertTrue(gated.any { it.hideIfLocked }, "hideIfLocked")
        assertEquals(ChoiceKind.AUTO, gated.first().kind)

        // 2. input: числовой код и последовательность.
        val codeStep = steps.first { it.id == "safe_code" }
        assertNotNull(codeStep.input, "поле ввода кода")
        assertTrue(codeStep.input!!.numeric, "код — числа")
        assertEquals(0, codeStep.input!!.sequenceLength)

        val seqStep = steps.first { it.id == "sequence_lock" }
        assertEquals(4, seqStep.input!!.sequenceLength, "последовательность из 4")

        // 3. STEP_VISITED — через цикл «расспросить подробнее» (возврат на briefing).
        val revisited = steps.first { it.id == "briefing" }.choices.first { it.nextStepId == "briefing" }
        assertNotNull(revisited, "цикл на себя для счётчика посещений")

        // 4. nextCondition + nextOnFalse.
        val syncStep = steps.first { it.id == "patrol_sync" }
        assertNotNull(syncStep.nextCondition, "автопереход")
        assertEquals("warehouse_cold", syncStep.nextOnFalse, "ветка «иначе»")

        // 5. tickStats.
        assertTrue(steps.any { it.tickStats.isNotEmpty() }, "тик ресурса")

        // 6. SumOfStats внутри гейтинга.
        val reportText = steps.first { it.id == "report" }.choices
            .mapNotNull { it.condition?.toString() }
            .joinToString()
        assertTrue(reportText.contains("SumOfStats"), "SumOfStats в условии отчёта")

        // 7. stageRules — проверены выше. 8. mechanics — тоже.

        // 9. sync + политика.
        assertTrue(syncStep.isSyncPoint, "точка сбора")
        assertEquals(SyncMode.WAIT_WITH_TIMEOUT, syncStep.syncPolicy.mode)

        // 10. мини-игра.
        val game = steps.first { it.id == "warehouse" }.minigame
        assertNotNull(game, "мини-игра на шаге")
        assertEquals("bomber", game!!.gameId)
        assertEquals("bomber", game.configId)

        // 11–12. плейсхолдеры и условный блок в тексте.
        val scene = steps.first { it.id == "briefing" }.sceneText!!
        assertTrue(scene.contains("{credits}"), "кредиты")
        assertTrue(scene.contains("{day}"), "день")
        assertTrue(scene.contains("{rep:traders}"), "репутация фракции")
        assertTrue(
            steps.first { it.id == "safe_code" }.sceneText!!.contains("{stat:burnout}"),
            "стат квеста",
        )
        assertTrue(
            steps.first { it.id == "report" }.sceneText!!.contains("{if flag:warehouse_clear}"),
            "условный блок",
        )

        // 13. objective + locationId.
        steps.forEach { step ->
            assertNotNull(step.objective, "у шага ${step.id} должна быть цель")
            assertNotNull(step.locationId, "у шага ${step.id} должна быть локация")
        }
    }

    // ── 2. Сквозной прогон до финала ─────────────────────────────────────

    @Test
    fun `quest reaches the finale and every mechanic fires`() {
        val act = load()
        val engine = engineFor(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        // Шаг 1: briefing. Тик ресурса сработал при первом входе.
        assertEquals("briefing", stepOf(state).currentStepId)
        assertEquals(5, stepOf(state).questStats["paperwork"], "tickStats на первом входе")

        // Гейтинг: секретная опция заблокирована без флага.
        val secret = act.stepById("briefing")!!.choiceById("secret_offer")!!
        assertFalse(engine.isChoiceAvailable(act, stepOf(state), secret))
        assertTrue(secret.hideIfLocked)

        // Цикл «расспросить» — возврат на тот же шаг (STEP_VISITED растёт).
        state = engine.chooseStep(act.id, "ask_more", state, 2L, "p1").newState
        assertEquals("briefing", stepOf(state).currentStepId)
        assertEquals(1, stepOf(state).visitCount("briefing") - 1, "вернулись один раз")
        // Тик не повторился: иначе точка возврата стала бы фармом.
        assertEquals(5, stepOf(state).questStats["paperwork"], "тик только на первом входе")

        // Второй раз «расспросить» уже нельзя — условие Not(FlagSet) ложно.
        val askMore = act.stepById("briefing")!!.choiceById("ask_more")!!
        assertFalse(
            engine.isChoiceAvailable(act, stepOf(state), askMore, playerFlags = setOf("asked_details")),
            "повторный расспрос закрыт флагом",
        )

        // Берём работу.
        state = engine.chooseStep(act.id, "take_job", state, 3L, "p1").newState
        assertEquals("safe_code", stepOf(state).currentStepId)

        // Ввод кода: неверный — опция закрыта, верный — открыта.
        state = engine.submitInput(act.id, "111", state)
        assertEquals(111, stepOf(state).questStats["safe_code"])

        val openSafe = act.stepById("safe_code")!!.choiceById("open_safe")!!
        assertFalse(engine.isChoiceAvailable(act, stepOf(state), openSafe), "неверный код")

        state = engine.submitInput(act.id, "742", state)
        assertEquals(742, stepOf(state).questStats["safe_code"])
        assertTrue(engine.isChoiceAvailable(act, stepOf(state), openSafe), "верный код")

        state = engine.chooseStep(act.id, "open_safe", state, 4L, "p1").newState
        assertEquals("sequence_lock", stepOf(state).currentStepId)

        // Последовательность: разделители эквивалентны.
        state = engine.submitInput(act.id, "2 3 1 2", state)
        assertEquals("2-3-1-2", stepOf(state).stringStat("tumblers"))

        state = engine.chooseStep(act.id, "open_lock", state, 5L, "p1").newState
        assertEquals("patrol_sync", stepOf(state).currentStepId)

        // sync-шаг в соло всегда пройден.
        assertTrue(
            engine.isSyncSatisfied(act, stepOf(state)),
            "соло: барьер пройден при любой политике",
        )

        // WAIT + nextCondition: шаг продвигается событием.
        val progressed = engine.progress(anyEvent, state, 6L, "p1")
        assertTrue(progressed.advanced, "sync-шаг продвинулся")
        state = progressed.newState
        val afterSync = stepOf(state).currentStepId
        assertTrue(
            afterSync == "warehouse" || afterSync == "warehouse_cold",
            "автопереход повёл в одну из двух веток, а не остался на месте: $afterSync",
        )
        assertNotNull(stepOf(state).questStats["patrol_mood"], "ROLL_RANDOM записал стат")

        // Если развилка дала «не в духе» — проходим её обычным выбором.
        if (afterSync == "warehouse_cold") {
            state = engine.chooseStep(act.id, "to_warehouse", state, 7L, "p1").newState
        }
        assertEquals("warehouse", stepOf(state).currentStepId)

        // Мини-игра: победа ставит флаг и двигает шаг.
        val won = engine.completeMinigame(act.id, "win", state, 8L, "p1")
        assertTrue(won.advanced, "исход игры продвинул квест")
        state = won.newState
        assertEquals("report", stepOf(state).currentStepId)
        assertEquals(2, stepOf(state).questStats["evidence_score"], "onWin записал стат")

        // Отчёт: выбор с And(FlagSet, Not(SumOfStats)) доступен.
        // `job_taken` живёт в PlayerState.flags, а не в questStats —
        // поэтому флаг передаётся явно, как и в движке.
        val handIn = act.stepById("report")!!.choiceById("hand_in")!!
        assertTrue(
            engine.isChoiceAvailable(act, stepOf(state), handIn, playerFlags = setOf("job_taken")),
            "отчёт доступен: флаг есть, сумма статов не нулевая",
        )
        assertFalse(
            engine.isChoiceAvailable(act, stepOf(state), handIn, playerFlags = emptySet()),
            "без флага job_taken отчёт недоступен",
        )

        state = engine.chooseStep(act.id, "hand_in", state, 9L, "p1", playerFlags = setOf("job_taken")).newState
        assertEquals("verdict", stepOf(state).currentStepId)

        // Финал.
        val done = engine.chooseStep(act.id, "finish", state, 10L, "p1")
        assertTrue(done.advanced)
        assertTrue(done.newState.isCompleted(act.id), "квест доходит до финала")
    }

    // ── 3. Соло-паритет и старение ───────────────────────────────────────

    @Test
    fun `sync step is satisfied in solo under the declared policy`() {
        val act = load()
        val step = act.stepById("patrol_sync")!!

        // Политика с таймаутом не должна мешать соло-игроку.
        assertTrue(step.syncSatisfied(arrived = 0, accepted = 1))
        assertTrue(step.syncSatisfied(arrived = 1, accepted = 1))
    }

    @Test
    fun `stage rules age the quest`() {
        val act = load()
        val rules = act.stageRules!!

        // freshDays = 3, staleDays = 3: дни 0..2 — FRESH, 3..5 — STALE, с 6 — CLOSED.
        assertEquals("FRESH", rules.stageAt(0).name)
        assertEquals("FRESH", rules.stageAt(2).name)
        assertEquals("STALE", rules.stageAt(3).name, "на четвёртый день срок истекает")
        assertEquals("STALE", rules.stageAt(5).name)
        assertEquals("CLOSED", rules.stageAt(6).name, "квест закрывается")
        assertTrue(rules.isEnabled)
    }
}
