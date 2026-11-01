package org.oncraft.ui.desktop.uitest

import kotlinx.coroutines.runBlocking
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ConditionType
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.stat.model.StatConfig
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **Сквозное прохождение corelib через движок активности** — те же вызовы,
 * что делает `QuestActivityScreen` (`accept` / `chooseStep`), а не статический
 * обход графа шагов.
 *
 * ## Что доказывается
 *
 * Квест проходим от принятия до **конкретного финала** — `corelib.ending.submit`.
 * Путь выбран детерминированно: все шаги маршрута — CHOICE без d20-бросков,
 * поэтому тест не флакует.
 *
 * ## Чем отличается от `QuestWalkthroughTest`
 *
 * Тот читает JSON и проверяет граф статически. Этот гоняет состояние через
 * `ActivitySlices`, то есть проверяет **интеграцию**: инициализацию
 * `questStats`, начисление наград, установку флагов в `PlayerState.flags`,
 * продвижение `currentStepId`.
 */
class CorelibWalkthroughUiTest {

    private val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())

    /** Контент читается из корня проекта: тест идёт из каталога модуля. */
    private fun readContent(path: String): String {
        val candidates = listOf(path, "../$path", "../../$path")
        val file = candidates.map { java.io.File(it) }.firstOrNull { it.exists() }
            ?: error("не найден контент: $path (искали в $candidates)")
        return file.readText(Charsets.UTF_8)
    }

    private fun loadActivity(): Activity =
        mapper.readValue(readContent("content/activities/corelib.json"), Activity::class.java)

    private fun loadStatConfig(): StatConfig =
        mapper.readValue(readContent("content/stats/corelib.json"), StatConfig::class.java)

    private fun emptyPlayer(id: String = "player"): PlayerState.Active =
        PlayerState.Active(playerId = id, credits = 0L, inventory = Inventory.EMPTY)

    private fun slices(activity: Activity, statConfig: StatConfig): Pair<ActivitySlices, PlayerEngine> {
        val registry = ActivityRegistry()
        registry.register(activity)
        // Ключ мапы — Activity.statConfigId (в corelib = "corelib").
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        // TD-140: движок сам заполняет questStats, если знает конфиг.
        val engine = ActivityEngine(registry, statConfigs)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine("player", emptyPlayer(), eventBus)
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = "player",
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = statConfigs,
        )
        return slices to playerEngine
    }

    private fun playerState(pe: PlayerEngine): PlayerState.Active = runBlocking {
        (pe.current() as org.oncraft.core.errors.Result.Success).value as PlayerState.Active
    }

    private fun activeOf(pe: PlayerEngine, activityId: String) =
        playerState(pe).activities.findActive(activityId)

    /**
     * Пройти цепочку CHOICE до шага финала (условие TALK_TO).
     *
     * Берётся **первый доступный** вариант — маршрут детерминирован, потому что
     * в corelib на всём этом пути только CHOICE без бросков.
     */
    private fun walkToFinale(
        slices: ActivitySlices,
        pe: PlayerEngine,
        activity: Activity,
    ): List<String> {
        val visited = mutableListOf<String>()
        repeat(MAX_STEPS) {
            val active = activeOf(pe, activity.id) ?: return visited
            val stepId = active.currentStepId ?: return visited
            visited += stepId

            val step = activity.steps.firstOrNull { it.id == stepId }
                ?: error("шаг $stepId отсутствует в Activity")
            if (step.condition.type == ConditionType.TALK_TO) return visited

            // Шаг финальной фазы — это выбор концовки; его делает тест.
            // Сравниваем по phase, а не по choices: у d5_trigger три варианта.
            if (step.phase == org.oncraft.activity.model.StepPhase.FINALE) return visited

            val choice = step.choices.firstOrNull()
                ?: error("шаг $stepId без choices — путь не определён")
            val ok = runBlocking { slices.chooseStep(activity.id, choice.id) }
            assertTrue(ok, "choice ${choice.id} на шаге $stepId не применился")
        }
        error("не дошли до финала за $MAX_STEPS шагов; путь: $visited")
    }

    @Test
    fun `corelib runs from accept to submit finale with reward and flags`() {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val (slices, pe) = slices(activity, statConfig)

        // --- 1. Принятие ---
        assertTrue(runBlocking { slices.accept(activity.id) }, "corelib не принялся")

        val afterAccept = activeOf(pe, activity.id)
        assertNotNull(afterAccept, "активность не появилась в PlayerState")
        assertEquals("d0_prologue", afterAccept.currentStepId, "стартовый шаг не d0_prologue")
        assertTrue(
            afterAccept.questStats.isNotEmpty(),
            "questStats пусты — инициализация из statConfig не сработала",
        )

        // --- 2. Прохождение ---
        val path = walkToFinale(slices, pe, activity)
        assertTrue(path.size >= 10, "путь подозрительно короткий: $path")
        assertEquals("d0_prologue", path.first(), "путь начинается не с пролога")
        assertEquals("d5_trigger", path.last(), "финальный шаг не d5_trigger")

        // --- 3. Финальный выбор ---
        val chooseOk = runBlocking { slices.chooseStep(activity.id, "d5_submit") }
        assertTrue(chooseOk, "выбор d5_submit не применился")

        val state = playerState(pe)

        // --- 4. Флаги финала ---
        assertTrue(
            state.hasFlag("corelib.ending.submit"),
            "флаг corelib.ending.submit не выставлен; флаги: ${state.flags}",
        )
        assertTrue(
            state.hasFlag("corelib.meta.finished.submit"),
            "флаг corelib.meta.finished.submit не выставлен",
        )

        // --- 5. Награда: GIVE_CREDITS 500 в d5_submit.onComplete ---
        assertEquals(500L, state.credits, "кредиты не начислены: ожидалось 500")
    }

    @Test
    fun `quest leaves active list after finale`() {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val (slices, pe) = slices(activity, statConfig)

        runBlocking { slices.accept(activity.id) }
        walkToFinale(slices, pe, activity)
        runBlocking { slices.chooseStep(activity.id, "d5_submit") }

        assertTrue(
            !playerState(pe).activities.isActive(activity.id),
            "после финала активность осталась в списке активных",
        )
    }

    @Test
    fun `choice actually advances the step`() {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val (slices, pe) = slices(activity, statConfig)

        runBlocking { slices.accept(activity.id) }
        assertEquals("d0_prologue", activeOf(pe, activity.id)?.currentStepId)

        // d0_silent -> d1_morning: короткий путь, минует шаги правил.
        assertTrue(runBlocking { slices.chooseStep(activity.id, "d0_silent") }, "d0_silent не применился")
        assertEquals("d1_morning", activeOf(pe, activity.id)?.currentStepId, "шаг не сменился")
    }

    private companion object {
        /** corelib — 31 шаг; с запасом на ветвление. */
        const val MAX_STEPS = 60
    }
}
