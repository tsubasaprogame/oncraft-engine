package org.oncraft.replay.save

import org.oncraft.entity.model.Coordinates
import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.ship.model.ShipInstance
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 3: снапшот и восстановление сессии.
 *
 * Ключевое свойство — **равенство после круга**: `state → JSON → state`
 * даёт исходный объект. Если это не так, реплей разойдётся, причём молча,
 * и обнаружится через месяцы.
 */
class SessionSnapshotterTest {

    private val dir: Path = createTempDirectory("oncraft-snapshot")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun snapshotter() = SessionSnapshotter(AutoSaveService(dir))

    private fun ship(id: String, x: Int = 100): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id, templateId = "tpl", name = id,
            hullHp = 80, maxHullHp = 100, shieldHp = 10, maxShieldHp = 20,
            fuel = 15.0, maxFuel = 20.0, cargoCapacity = 50, speed = 3,
        ),
        coordinates = Coordinates(x, 200),
        velocity = Velocity(1.0, -1.0),
        heading = 0.5,
        controller = ControllerType.AI_PIRATE,
        faction = "pirates",
    )

    private fun state(tick: Long = 500) = SystemState(
        systemId = "sol",
        ships = listOf(ship("a"), ship("b", x = 300)).associateBy { it.shipId },
        tick = tick,
        paused = false,
    )

    @Test
    fun `state survives a full round-trip`() {
        val svc = snapshotter()
        val original = state()

        val save = svc.capture(original, player = null, seed = 1234L)
        assertNotNull(save)
        assertEquals(true, AutoSaveService(dir).write(save))

        val restoredSave = AutoSaveService(dir).read()
        assertNotNull(restoredSave)
        val restored = svc.restore(restoredSave)

        assertNotNull(restored)
        assertEquals(original, restored.first, "состояние восстанавливается один в один")
    }

    @Test
    fun `tick and seed are preserved`() {
        val svc = snapshotter()
        val save = svc.capture(state(tick = 777), player = null, seed = 99L)

        assertNotNull(save)
        assertEquals(777L, save.tick)
        assertEquals(99L, save.seed)
        assertEquals("sol", save.systemId)
    }

    @Test
    fun `null player is captured without player data`() {
        val svc = snapshotter()
        val save = svc.capture(state(), player = null, seed = 1L)

        assertNotNull(save)
        assertEquals("{}", save.playerState)
    }

    @Test
    fun `command log is written and read back`() {
        val svc = snapshotter()
        val commands = listOf(
            LoggedCommand(tick = 500, sequence = 0, playerId = "p", kind = CommandKind.TURN_START, payload = "{}"),
            LoggedCommand(tick = 501, sequence = 1, playerId = "p", kind = CommandKind.SHIP_COMMAND, payload = "{\"thrust\":1.0}"),
        )

        svc.capture(state(), player = null, seed = 1L, commands = commands)

        val read = AutoSaveService(dir).readCommandLog()
        assertEquals(2, read.size)
        assertEquals(CommandKind.TURN_START, read[0].kind)
        assertEquals(1L, read[1].sequence, "порядок и sequence сохранены")
    }

    @Test
    fun `readCommandLog returns empty list when no file`() {
        assertTrue(AutoSaveService(dir).readCommandLog().isEmpty())
    }

    @Test
    fun `restore returns null on broken payload`() {
        val svc = snapshotter()
        val broken = AutoSave(
            tick = 1, seed = 1, systemId = "sol",
            systemState = "{ not json",
            playerState = "{}",
        )

        assertNull(svc.restore(broken), "битый снапшот не роняет вызывающий код")
    }

    @Test
    fun `snapshot json has stable key order`() {
        val svc = snapshotter()
        val first = svc.capture(state(), player = null, seed = 1L)
        val second = svc.capture(state(), player = null, seed = 1L)

        assertNotNull(first)
        assertNotNull(second)
        assertEquals(
            first.systemState,
            second.systemState,
            "два снимка одного состояния дают идентичный JSON — иначе сравнение хэшей бессмысленно",
        )
    }
}
