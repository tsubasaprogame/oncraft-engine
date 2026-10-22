package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.replay.save.AutoSaveService
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.save.SessionSnapshotter
import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 5: сквозной тест детерминизма.
 *
 * Это главная проверка всей цепочки: **живой прогон** и **реплей из автосейва**
 * обязаны дать одинаковое состояние. Если тест красный — реплей бесполезен,
 * и никакие автосейвы не спасут.
 *
 * ## Почему сравнение по состоянию, а не по хэшу
 *
 * `SystemState` — data class с immutable-полями, `equals` структурный.
 * Хэш добавил бы вторую точку отказа (коллизии, порядок), не дав ничего:
 * состояния маленькие, сравнение дёшево.
 */
class ReplayDeterminismTest {

    private val dir: Path = createTempDirectory("oncraft-determinism")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun ship(id: String, x: Int, controller: ControllerType): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id, templateId = "tpl", name = id,
            hullHp = 100, maxHullHp = 100, shieldHp = 0, maxShieldHp = 0,
            fuel = 20.0, maxFuel = 20.0, cargoCapacity = 50, speed = 5,
        ),
        coordinates = Coordinates(x, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
        faction = if (controller == ControllerType.AI_PIRATE) "pirates" else "player",
    )

    private fun initialState() = SystemState(
        systemId = "test_sys",
        ships = listOf(
            ship("player", 0, ControllerType.PLAYER_MANUAL),
            ship("enemy", 300, ControllerType.AI_PIRATE),
        ).associateBy { it.shipId },
        tick = 0,
        paused = false,
    )

    /**
     * Один и тот же набор команд для обоих прогонов.
     *
     * Нарочно включает разные типы: автопилот, thrust, смену такта —
     * чтобы покрыть разные ветки исполнителя, а не только одну.
     */
    private fun scriptedCommands(): List<LoggedCommand> = listOf(
        LoggedCommand(0, 0, "player", CommandKind.AUTOPILOT_TARGET,
            CommandPayload.encode(Coordinates(200, 100))),
        LoggedCommand(0, 1, "player", CommandKind.SHIP_COMMAND,
            CommandPayload.encode(ShipCommand(turn = 0.0, thrust = 1.0))),
        LoggedCommand(3, 2, "player", CommandKind.SHIP_COMMAND,
            CommandPayload.encode(ShipCommand(turn = 0.1, thrust = 1.0))),
        LoggedCommand(6, 3, "player", CommandKind.CLEAR_AUTOPILOT, "{}"),
    )

    @Test
    fun `live run and replay produce identical state`() {
        val commands = scriptedCommands()

        // 1. Живой прогон: применяем команды по мере «времени».
        val live = runLive(commands)

        // 2. Реплей: снимаем снапшот в тике 0 и проигрываем тот же лог.
        val replayed = runReplay(commands)

        assertEquals(
            live.tick, replayed.tick,
            "тики должны совпасть",
        )
        assertEquals(
            live, replayed,
            "состояние после реплея обязано совпасть с живым прогоном",
        )
    }

    @Test
    fun `replay is idempotent`() {
        val commands = scriptedCommands()

        val first = runReplay(commands)
        val second = runReplay(commands)

        assertEquals(first, second, "два прогона одного лога — одно состояние")
    }

    @Test
    fun `snapshot survives the filesystem round-trip before replay`() {
        val commands = scriptedCommands()
        val live = runLive(commands)

        // Снапшот → файл → чтение → реплей: полный путь, как в реальности.
        val svc = SessionSnapshotter(AutoSaveService(dir))
        val save = svc.capture(initialState(), player = null, seed = 7L, commands = commands)
        assertNotNull(save)
        assertTrue(AutoSaveService(dir).write(save))

        val loaded = AutoSaveService(dir).read()
        assertNotNull(loaded)
        val restored = svc.restore(loaded)
        assertNotNull(restored)

        val session = SystemSession(map(), "player", restored.first)
        val log = AutoSaveService(dir).readCommandLog()
        val result = session.replayCommands(log, targetTick = live.tick)

        assertEquals(0, result.skipped, "все команды применились")
        assertEquals(live, session.state, "путь через файл не портит результат")
    }

    @Test
    fun `replay across many ticks stays stable`() {
        val commands = (0 until 20).map { i ->
            LoggedCommand(
                tick = i.toLong(),
                sequence = i.toLong(),
                playerId = "player",
                kind = CommandKind.SHIP_COMMAND,
                payload = CommandPayload.encode(ShipCommand(turn = 0.01, thrust = 0.5)),
            )
        }

        val live = runLive(commands)
        val replayed = runReplay(commands)

        assertEquals(live, replayed, "20 последовательных команд не накапливают дрейф")
    }

    // --- помощники ---

    /** Прогон «как в игре»: тики и команды вперемешку. */
    private fun runLive(commands: List<LoggedCommand>): SystemState {
        val session = SystemSession(map(), "player", initialState())
        val executor = SessionCommandExecutor(session)
        var current = 0L
        for (cmd in commands.sortedWith(compareBy({ it.tick }, { it.sequence }))) {
            while (current < cmd.tick) {
                session.tick(1)
                current++
            }
            executor.execute(cmd)
        }
        // Докручиваем немного после последней команды — как время в игре.
        repeat(5) { session.tick(1) }
        return session.state
    }

    /** Реплей из чистого снапшота. */
    private fun runReplay(commands: List<LoggedCommand>): SystemState {
        val session = SystemSession(map(), "player", initialState())
        val target = commands.maxOf { it.tick } + 5
        session.replayCommands(commands, targetTick = target)
        return session.state
    }
}
