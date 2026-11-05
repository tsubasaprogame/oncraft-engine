package org.oncraft.ui.desktop.uitest

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ConditionType
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.stat.model.StatConfig
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **Сквозное прохождение corelib через production QuestSession** — те же команды,
 * что делает `QuestActivityScreen` (`Accept` / `Choose`), а не статический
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
 * `QuestSessionImpl` и реальные `ActivitySlices`, то есть проверяет **интеграцию**:
 * инициализацию `questStats`, начисление наград, установку флагов в `PlayerState.flags`,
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

    private fun fixture(activity: Activity, statConfig: StatConfig): QuestFixture {
        val registry = ActivityRegistry()
        registry.register(activity)
        // Ключ мапы — Activity.statConfigId (в corelib = "corelib").
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        // TD-140: движок сам заполняет questStats, если знает конфиг.
        val engine = ActivityEngine(registry, statConfigs)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine("player", emptyPlayer(), eventBus)
        val itemChecker = ItemChecker { _, _ -> false }
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = "player",
            itemChecker = itemChecker,
            statConfigs = statConfigs,
        )
        val quests = QuestSessionImpl(
            activities = slices,
            activityEngine = engine,
            registry = registry,
            playerEngine = playerEngine,
            playerId = "player",
            itemChecker = itemChecker,
        )
        return QuestFixture(slices, quests, playerEngine)
    }

    private fun playerState(pe: PlayerEngine): PlayerState.Active = runBlocking {
        (pe.current() as org.oncraft.core.errors.Result.Success).value as PlayerState.Active
    }

    private fun activeOf(pe: PlayerEngine, activityId: String) =
        playerState(pe).activities.findActive(activityId)

    private suspend fun accept(fixture: QuestFixture, activityId: String) {
        val before = fixture.quests.snapshot(activityId)
        val outcome = fixture.quests.dispatch(
            QuestCommand.Accept("test-accept", activityId, before.revision),
        )
        assertTrue(outcome.accepted, "accept отклонён: $outcome")
    }

    private suspend fun choose(fixture: QuestFixture, activityId: String, choiceId: String) {
        val before = fixture.quests.snapshot(activityId)
        val outcome = fixture.quests.dispatch(
            QuestCommand.Choose("test-choice-$choiceId", activityId, before.revision, choiceId),
        )
        assertTrue(outcome.accepted, "choice $choiceId отклонён: $outcome")
    }

    /**
     * Пройти цепочку CHOICE до шага финала (условие TALK_TO).
     *
     * Берётся **первый доступный** вариант — маршрут детерминирован, потому что
     * в corelib на всём этом пути только CHOICE без бросков.
     */
    private suspend fun walkToFinale(fixture: QuestFixture, activity: Activity): List<String> {
        val visited = mutableListOf<String>()
        repeat(MAX_STEPS) {
            val active = activeOf(fixture.playerEngine, activity.id) ?: return visited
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
            val before = fixture.quests.snapshot(activity.id)
            val outcome = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = "test-choice-${activity.id}-$stepId-${choice.id}",
                    activityId = activity.id,
                    expectedRevision = before.revision,
                    choiceId = choice.id,
                ),
            )
            assertTrue(outcome.accepted, "choice ${choice.id} на шаге $stepId не применился")
        }
        error("не дошли до финала за $MAX_STEPS шагов; путь: $visited")
    }

    @Test
    fun `corelib runs from accept to submit finale with reward and flags`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)
        val pe = fixture.playerEngine

        try {
            // --- 1. Принятие ---
            accept(fixture, activity.id)

            val afterAccept = activeOf(pe, activity.id)
            assertNotNull(afterAccept, "активность не появилась в PlayerState")
            assertEquals("d0_prologue", afterAccept.currentStepId, "стартовый шаг не d0_prologue")
            assertTrue(
                afterAccept.questStats.isNotEmpty(),
                "questStats пусты — инициализация из statConfig не сработала",
            )

            // --- 2. Прохождение ---
            val path = walkToFinale(fixture, activity)
            assertTrue(path.size >= 10, "путь подозрительно короткий: $path")
            assertEquals("d0_prologue", path.first(), "путь начинается не с пролога")
            assertEquals("d5_trigger", path.last(), "финальный шаг не d5_trigger")

            // --- 3. Финальный выбор ---
            choose(fixture, activity.id, "d5_submit")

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
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `quest leaves active list after finale`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)
        val pe = fixture.playerEngine

        try {
            accept(fixture, activity.id)
            walkToFinale(fixture, activity)
            choose(fixture, activity.id, "d5_submit")

            assertTrue(
                !playerState(pe).activities.isActive(activity.id),
                "после финала активность осталась в списке активных",
            )
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `choice actually advances the step`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)
        val pe = fixture.playerEngine

        try {
            accept(fixture, activity.id)
            assertEquals("d0_prologue", activeOf(pe, activity.id)?.currentStepId)

            // d0_silent -> d1_morning: короткий путь, минует шаги правил.
            choose(fixture, activity.id, "d0_silent")
            assertEquals("d1_morning", activeOf(pe, activity.id)?.currentStepId, "шаг не сменился")
        } finally {
            fixture.slices.close()
        }
    }

    private data class QuestFixture(
        val slices: ActivitySlices,
        val quests: QuestSessionImpl,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        /** corelib — 31 шаг; с запасом на ветвление. */
        const val MAX_STEPS = 60
    }
}
