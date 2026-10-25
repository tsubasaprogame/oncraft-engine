package org.oncraft.ui.desktop.uitest

import kotlinx.coroutines.runBlocking
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.event.model.InMemoryEventBus
import org.oncraft.item.model.ItemChecker
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerInventory
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.PlayerStats
import org.oncraft.stat.model.StatConfig
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **Сквозное прохождение corelib через движок активности** — те же вызовы,
 * что делает `QuestActivityScreen` (`accept` / `chooseStep` / `enqueue`),
 * а не статический обход графа шагов.
 *
 * ## Что именно доказывается
 *
 * Квест проходим от принятия до **конкретного финала**: `corelib.ending.submit`.
 * Путь выбран детерминированно — все шаги CHOICE, никаких d20-бросков,
 * поэтому тест не флакует.
 *
 * ## Почему это ценнее [org.oncraft.activity.engine.QuestWalkthroughTest]
 *
 * Тот тест читает JSON и проверяет граф статически. Этот — гоняет состояние
 * через `ActivitySlices`, то есть проверяет **интеграцию**: инициализацию
 * `questStats`, начисление наград, установку флагов в `PlayerState.flags`,
 * продвижение `currentStepId`.
 */
class CorelibWalkthroughUiTest {

    /** Контент читается из корня проекта (тесты идут из каталога модуля). */
    private fun readContent(path: String): String {
        val candidates = listOf("$path", "../$path", "../../$path")
        val file = candidates.map { java.io.File(it) }.firstOrNull { it.exists() }
            ?: error("не найден контент: $path (искали в $candidates)")
        return file.readText(Charsets.UTF_8)
    }

    private val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun loadActivity(): Activity {
        val json = readContent("content/activities/corelib.json")
        return mapper.readValue(json, Activity::class.java)
    }

    private fun loadStatConfig(): StatConfig {
        val json = readContent("content/stats/corelib.json")
        return mapper.readValue(json, StatConfig::class.java)
    }

    private fun emptyPlayer(id: String = "player"): PlayerState.Active = PlayerState.Active(
        playerId = id,
        credits = 0,
        stats = PlayerStats(),
        inventory = PlayerInventory(),
    )

    private fun slices(activity: Activity, statConfig: StatConfig): Pair<ActivitySlices, PlayerEngine> {
        val registry = ActivityRegistry()
        registry.register(activity)
        val engine = ActivityEngine(registry)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine("player", emptyPlayer(), eventBus)
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = "player",
            itemChecker = ItemChecker { true },
            statConfigs = mapOf(statConfig.id to statConfig),
        )
        return slices to playerEngine
    }

    private fun PlayerEngine.stateBlocking(): PlayerState.Active =
        runBlocking { (current() as org.oncraft.core.errors.Result.Success).value as PlayerState.Active }

    private fun activeOf(pe: PlayerEngine, activityId: String) =
        pe.stateBlocking().activities.findActive(activityId)

    /**
     * Пройти цепочку CHOICE, пока не достигнут шаг финала.
     *
     * Выбор берётся **первый доступный** в каждом шаге — путь детерминирован,
     * потому что в corelib все шаги этого маршрута содержат только CHOICE
     * и не зависят от бросков.
     */
    private fun walkToFinale(slices: ActivitySlices, pe: PlayerEngine, activity: Activity): List<String> {
        val visited = mutableListOf<String>()
        repeat(MAX_STEPS) {
            val active = activeOf(pe, activity.id) ?: return visited
            val stepId = active.currentStepId ?: return visited
            visited += stepId

            // Финал: шаг с условием TALK_TO завершает квест.
            val step = activity.steps.firstOrNull { it.id == stepId }
                ?: error("шаг $stepId отсутствует в Activity")
            if (step.condition.type == org.oncraft.activity.model.ConditionType.TALK_TO) {
                return visited
            }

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
        val accepted = runBlocking { slices.accept(activity.id) }
        assertTrue(accepted, "corelib не принялся")

        val afterAccept = activeOf(pe, activity.id)
        assertNotNull(afterAccept, "активность не появилась в PlayerState")
        assertEquals("d0_prologue", afterAccept.currentStepId, "стартовый шаг не d0_prologue")

        // questStats инициализированы из statConfig (TD-140).
        assertTrue(
            afterAccept.questStats.isNotEmpty(),
            "questStats пусты — инициализация из statConfig не сработала",
        )

        // --- 2. Прохождение до финала ---
        val path = walkToFinale(slices, pe, activity)
        assertTrue(path.size >= 10, "путь подозрительно короткий: $path")
        assertEquals("d0_prologue", path.first(), "путь начинается не с пролога")

        // --- 3. Финальный шаг достигнут ---
        val finalActive = activeOf(pe, activity.id)
        assertNotNull(finalActive, "активность пропала до финала")
        assertEquals("d5_trigger", path.last(), "финальный выбор не d5_trigger")

        // --- 4. Выбор финала submit ---
        val ok = runBlocking { slices.chooseStep(activity.id, "d5_submit") }
        assertTrue(ok, "финальный выбор d5_submit не применился")

        val state = pe.stateBlocking()

        // --- 5. Флаги финала выставлены ---
        assertTrue(
            state.hasFlag("corelib.ending.submit"),
            "флаг corelib.ending.submit не выставлен; флаги: ${state.flags}",
        )
        assertTrue(
            state.hasFlag("corelib.meta.finished.submit"),
            "флаг corelib.meta.finished.submit не выставлен",
        )

        // --- 6. Награда начислена (GIVE_CREDITS: 500 в d5_submit.onComplete) ---
        assertEquals(500, state.credits, "кредиты не начислены: ожидалось 500")
    }

    @Test
    fun `quest is removed from active after finale`() {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val (slices, pe) = slices(activity, statConfig)

        runBlocking { slices.accept(activity.id) }
        walkToFinale(slices, pe, activity)
        runBlocking { slices.chooseStep(activity.id, "d5_submit") }

        val state = pe.stateBlocking()
        assertTrue(
            !state.activities.isActive(activity.id),
            "после финала активность осталась в списке активных",
        )
    }

    @Test
    fun `choice actually advances the step`() {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val (slices, pe) = slices(activity, statConfig)

        runBlocking { slices.accept(activity.id) }
        val before = activeOf(pe, activity.id)!!
        assertEquals("d0_prologue", before.currentStepId)

        // d0_silent -> d1_morning: короткий путь, минует два шага правил.
        val ok = runBlocking { slices.chooseStep(activity.id, "d0_silent") }
        assertTrue(ok, "выбор d0_silent не применился")

        val after = activeOf(pe, activity.id)!!
        assertEquals("d1_morning", after.currentStepId, "шаг не сменился на d1_morning")
    }

    private companion object {
        /** corelib — 31 шаг; с запасом на ветвление. */
        const val MAX_STEPS = 60
    }
}
