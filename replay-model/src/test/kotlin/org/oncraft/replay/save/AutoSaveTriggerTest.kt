package org.oncraft.replay.save

import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.model.CommandKind
import org.oncraft.system.state.SystemState
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 3.5: триггеры автосейва и координатор.
 *
 * Механизм автосейва существовал и был покрыт тестами, но никто его не
 * вызывал — ровно тот случай, который в этом проекте уже повторялся.
 * Тесты закрепляют: события действительно запускают запись, тики — тоже,
 * и лог обрезается **только** после успешной записи.
 */
class AutoSaveTriggerTest {

    private fun state(tick: Long) = SystemState(
        systemId = "sol",
        ships = emptyMap(),
        tick = tick,
        paused = false,
    )

    // --- триггер ---

    @Test
    fun `no save without a marked baseline`() {
        val trigger = AutoSaveTrigger(maxTicksBetweenSaves = 100)

        assertFalse(
            trigger.shouldSaveOnTick(1000),
            "без предыдущего сейва точку отсчёта задаёт markSaved",
        )
    }

    @Test
    fun `save fires after enough ticks`() {
        val trigger = AutoSaveTrigger(maxTicksBetweenSaves = 100)
        trigger.markSaved(0)

        assertFalse(trigger.shouldSaveOnTick(99), "ещё рано")
        assertTrue(trigger.shouldSaveOnTick(100), "порог достигнут")
        assertTrue(trigger.shouldSaveOnTick(500), "и дальше тоже")
    }

    @Test
    fun `markSaved moves the baseline`() {
        val trigger = AutoSaveTrigger(maxTicksBetweenSaves = 100)
        trigger.markSaved(0)
        trigger.markSaved(50)

        assertFalse(trigger.shouldSaveOnTick(149))
        assertTrue(trigger.shouldSaveOnTick(150))
        assertEquals(2L, trigger.saveCount)
    }

    @Test
    fun `reset clears the baseline`() {
        val trigger = AutoSaveTrigger(maxTicksBetweenSaves = 10)
        trigger.markSaved(0)
        trigger.reset()

        assertFalse(trigger.shouldSaveOnTick(1000))
    }

    @Test
    fun `all documented events are triggers`() {
        val trigger = AutoSaveTrigger()

        listOf(
            AutoSaveTrigger.Events.SYSTEM_ENTERED,
            AutoSaveTrigger.Events.COMBAT_ENDED,
            AutoSaveTrigger.Events.QUEST_STEP_CHANGED,
            AutoSaveTrigger.Events.DOCKED,
            AutoSaveTrigger.Events.GAME_QUIT,
        ).forEach { event ->
            assertTrue(trigger.shouldSaveOnEvent(event), "событие $event должно триггерить сейв")
        }
    }

    @Test
    fun `unknown event does not trigger`() {
        assertFalse(AutoSaveTrigger().shouldSaveOnEvent("something.else"))
    }

    // --- координатор ---

    private val dir: Path = createTempDirectory("oncraft-autosave-coordinator")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun coordinator(
        log: CommandLog = CommandLog(),
        trigger: AutoSaveTrigger = AutoSaveTrigger(maxTicksBetweenSaves = 100),
    ): Pair<AutoSaveCoordinator, AutoSaveService> {
        val service = AutoSaveService(dir)
        val coord = AutoSaveCoordinator(
            trigger = trigger,
            snapshotter = SessionSnapshotter(service),
            service = service,
            commandLog = log,
            seed = 5L,
            clockIso = { "2026-10-22T00:00:00Z" },
        )
        return coord to service
    }

    @Test
    fun `event writes an autosave`() {
        val (coord, service) = coordinator()

        val ok = coord.onEvent(
            AutoSaveTrigger.Events.SYSTEM_ENTERED,
            state(10),
            player = null,
        )

        assertTrue(ok)
        assertTrue(service.exists())
        assertEquals(10L, service.read()?.tick)
    }

    @Test
    fun `irrelevant event does nothing`() {
        val (coord, service) = coordinator()

        val ok = coord.onEvent("noise", state(10), player = null)

        assertFalse(ok)
        assertFalse(service.exists())
    }

    @Test
    fun `tick trigger respects the interval`() {
        val (coord, service) = coordinator()
        // Точку отсчёта задаём первым событием.
        coord.onEvent(AutoSaveTrigger.Events.GAME_QUIT, state(0), player = null)

        assertFalse(coord.onTick(state(50), player = null), "рано")
        assertTrue(coord.onTick(state(100), player = null), "порог достигнут")
        assertNotNull(service.read())
    }

    @Test
    fun `command log is trimmed only after a successful write`() {
        val log = CommandLog()
        log.append(5, "p", CommandKind.TURN_START, "{}")
        log.append(150, "p", CommandKind.SHIP_COMMAND, "{}")
        val (coord, _) = coordinator(log = log)

        coord.onEvent(AutoSaveTrigger.Events.SYSTEM_ENTERED, state(200), player = null)

        val remaining = log.snapshot()
        assertEquals(0, remaining.size, "команды до тика снапшота уже в нём")
    }

    @Test
    fun `force save works without trigger`() {
        val (coord, service) = coordinator()

        assertTrue(coord.forceSave(state(42), player = null))
        assertEquals(42L, service.read()?.tick)
    }

    @Test
    fun `written autosave carries the seed`() {
        val (coord, service) = coordinator()

        coord.forceSave(state(1), player = null)

        assertEquals(5L, service.read()?.seed, "без seed RNG не совпадёт при реплее")
    }
}
