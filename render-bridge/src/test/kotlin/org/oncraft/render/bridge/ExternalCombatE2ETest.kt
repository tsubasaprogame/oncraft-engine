package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.ship.createStarterShip
import org.oncraft.app.source.FileHullSource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.system.SystemSession
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.template.model.TemplateRegistry
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Paths
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ExternalCombatE2ETest {
    @Test
    fun `real TCP combat preserves commands damage and volley timing`() = kotlinx.coroutines.runBlocking {
        val projectRoot = Paths.get(
            System.getProperty("oncraft.projectRoot") ?: "..",
        ).toAbsolutePath().normalize()
        org.junit.jupiter.api.Assumptions.assumeTrue(
            projectRoot.resolve("content/templates").toFile().isDirectory,
            "private content/templates is not present",
        )
        val templates = TemplateRegistry().apply {
            loaded(FileTemplateSource(projectRoot.resolve("content/templates")).load()).forEach(::register)
        }
        val modules = ModuleRegistry().apply {
            loaded(FileModuleSource(projectRoot.resolve("content/modules")).load()).forEach(::register)
        }
        val hulls = HullRegistry().apply {
            loaded(FileHullSource(projectRoot.resolve("content/hulls")).load()).forEach(::register)
        }
        val resolver = ModuleWeaponResolver(modules)
        val session = SystemSession.start(
            map = StarSystem(id = "e2e-combat"),
            playerShip = createStarterShip(templates, modules, hulls),
            extraShips = listOf(npc("enemyA", 510), npc("enemyB", 580)),
        ).apply { weaponResolver = resolver }
        val gate = CommandGate()
        val submitted = LinkedBlockingQueue<String>()
        val server = RenderTcpServer(0) { command ->
            val ack = gate.submit(command)
            submitted.put(command.commandId)
            ack
        }
        val runtime = BridgeRuntime(session, SnapshotMapper(resolver), gate, server)

        fun awaitSubmitted(vararg commandIds: String) {
            commandIds.forEach { commandId ->
                assertEquals(commandId, submitted.poll(5, TimeUnit.SECONDS))
            }
        }

        server.start()
        try {
            runtime.publishSnapshot()
            TestClient(server.localPort).use { client ->
                assertIs<RenderSnapshot>(client.readSnapshot())

                val startCombat = RenderCommand(
                    commandId = "start-combat",
                    kind = RenderCommandKind.START_COMBAT,
                    targetId = "enemyA",
                )
                val setSlot0 = RenderCommand(
                    commandId = "set-slot-0",
                    kind = RenderCommandKind.SET_WEAPON_TARGET,
                    slotIndex = 0,
                    targetId = "enemyA",
                )
                val setSlot1 = RenderCommand(
                    commandId = "set-slot-1",
                    kind = RenderCommandKind.SET_WEAPON_TARGET,
                    slotIndex = 1,
                    targetId = "enemyB",
                )
                val setSlot2 = RenderCommand(
                    commandId = "set-slot-2",
                    kind = RenderCommandKind.SET_WEAPON_TARGET,
                    slotIndex = 2,
                    targetId = "enemyB",
                )
                listOf(startCombat, setSlot0, setSlot1, setSlot2, setSlot1).forEach(client::send)
                awaitSubmitted("start-combat", "set-slot-0", "set-slot-1", "set-slot-2", "set-slot-1")
                val timeBeforeDrain = session.gameTime

                runtime.drainCommands()

                assertTrue(client.readAck("start-combat").accepted)
                assertTrue(client.readAck("set-slot-0").accepted)
                val slot1Acks = listOf(client.readAck("set-slot-1"), client.readAck("set-slot-1"))
                assertEquals(setOf(null, "ALREADY_PENDING"), slot1Acks.map { it.code }.toSet())
                assertTrue(slot1Acks.all { it.accepted })
                assertTrue(client.readAck("set-slot-2").accepted)
                val planning = client.readSnapshot()
                assertEquals(timeBeforeDrain, session.gameTime)
                assertEquals(0L, planning.tick)
                assertEquals(RenderWorldPhase.PLANNING, planning.worldPhase)
                val planningCombat = assertNotNull(planning.combat)
                assertEquals(0, planningCombat.turnNumber)
                assertEquals(
                    mapOf(0 to "enemyA", 1 to "enemyB", 2 to "enemyB"),
                    planningCombat.weaponTargets.associate { it.slotIndex to it.targetId },
                )
                val planningShips = planning.ships.associateBy { it.id }
                val player = planningShips.values.single { it.player }
                assertEquals(RenderPoint(500f, 500f), player.position)
                assertEquals(RenderPoint(510f, 500f), planningShips.getValue("enemyA").position)
                assertEquals(RenderPoint(580f, 500f), planningShips.getValue("enemyB").position)
                assertEquals(
                    listOf(
                        RenderWeapon(0, "laser_mk1", 8, 200, 5, "ENERGY"),
                        RenderWeapon(1, "laser_mk1", 8, 200, 5, "ENERGY"),
                    ),
                    player.weapons.filter { it.moduleId == "laser_mk1" },
                )
                assertEquals(60, player.weapons.single { it.slotIndex == 2 }.range)
                assertTrue(planningShips.getValue("enemyA").weapons.isEmpty())
                assertTrue(planningShips.getValue("enemyB").weapons.isEmpty())
                val planningLog = session.commandLog.snapshot()
                assertEquals(4, planningLog.size)

                client.send(setSlot1)
                awaitSubmitted("set-slot-1")
                runtime.drainCommands()

                val completedDuplicate = client.readAck("set-slot-1")
                assertEquals(slot1Acks.single { it.code == null }, completedDuplicate)
                assertEquals(planningLog, session.commandLog.snapshot())
                client.assertNoMessage()

                val startTurn = RenderCommand(commandId = "start-turn", kind = RenderCommandKind.START_TURN)
                client.send(startTurn)
                client.send(startTurn)
                awaitSubmitted("start-turn", "start-turn")
                runtime.drainCommands()

                val turnAcks = listOf(client.readAck("start-turn"), client.readAck("start-turn"))
                assertEquals(setOf(null, "ALREADY_PENDING"), turnAcks.map { it.code }.toSet())
                assertTrue(turnAcks.all { it.accepted })
                val resolving = client.readSnapshot()
                assertEquals(RenderWorldPhase.RESOLVING, resolving.worldPhase)
                assertEquals(90, resolving.combat?.tickRemaining)
                assertTrue(resolving.combat?.lastShots.orEmpty().isEmpty())
                assertEquals(5, session.commandLog.size())

                assertTrue(session.tick(1) is Result.Success)
                runtime.publishSnapshot()

                val firstTick = client.readSnapshot()
                val firstCombat = assertNotNull(firstTick.combat)
                assertEquals(RenderWorldPhase.RESOLVING, firstTick.worldPhase)
                assertEquals(0, firstCombat.turnNumber)
                assertEquals(89, firstCombat.tickRemaining)
                assertEquals(2, firstCombat.lastShots.size)
                assertEquals(listOf(0, 45), firstCombat.lastShots.map { it.delayTicks })
                assertEquals(listOf(0, 1), firstCombat.lastShots.map { it.volleyIndex })
                assertEquals(listOf(0, 1), firstCombat.lastShots.map { it.slotIndex })
                assertEquals(listOf("enemyA", "enemyB"), firstCombat.lastShots.map { it.targetId })
                assertTrue(firstCombat.lastShots.all { it.moduleId == "laser_mk1" && it.damage == 8 })
                assertHullHp(firstTick, 92)
                assertEquals(92, session.state.findShip("enemyA")?.ship?.hullHp)
                assertEquals(92, session.state.findShip("enemyB")?.ship?.hullHp)

                assertTrue(session.tick(44) is Result.Success)
                runtime.publishSnapshot()

                val elapsed45 = client.readSnapshot()
                val elapsed45Combat = assertNotNull(elapsed45.combat)
                assertEquals(45, elapsed45Combat.resolutionTicksTotal - elapsed45Combat.tickRemaining)
                assertEquals(firstCombat.lastShots, elapsed45Combat.lastShots)
                assertHullHp(elapsed45, 92)

                runtime.publishSnapshot()
                val repeated = client.readSnapshot()
                assertEquals(elapsed45.sequence + 1, repeated.sequence)
                assertEquals(elapsed45.copy(sequence = repeated.sequence), repeated)

                assertTrue(session.tick(45) is Result.Success)
                runtime.publishSnapshot()

                val nextPlanning = client.readSnapshot()
                val nextCombat = assertNotNull(nextPlanning.combat)
                assertEquals(RenderWorldPhase.PLANNING, nextPlanning.worldPhase)
                assertEquals(1, nextCombat.turnNumber)
                assertTrue(nextCombat.lastShots.isEmpty())
                assertEquals(planningCombat.weaponTargets, nextCombat.weaponTargets)
                assertHullHp(nextPlanning, 92)
                val logBeforeClear = session.commandLog.snapshot()

                val clearSlot0 = RenderCommand(
                    commandId = "clear-slot-0",
                    kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                    slotIndex = 0,
                )
                client.send(clearSlot0)
                awaitSubmitted("clear-slot-0")
                runtime.drainCommands()

                assertTrue(client.readAck("clear-slot-0").accepted)
                val cleared = client.readSnapshot()
                assertEquals(RenderWorldPhase.PLANNING, cleared.worldPhase)
                assertEquals(
                    mapOf(1 to "enemyB", 2 to "enemyB"),
                    cleared.combat?.weaponTargets.orEmpty().associate { it.slotIndex to it.targetId },
                )
                assertEquals(logBeforeClear.size + 1, session.commandLog.size())
            }
        } finally {
            server.close()
        }
    }

    private fun npc(id: String, x: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "npc",
            name = id,
            hullId = null,
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 0,
            maxShieldHp = 0,
            speed = 0,
            stats = emptyMap(),
            slots = emptyList(),
        ),
        coordinates = Coordinates(x, 500),
        controller = ControllerType.AI_PIRATE,
    )

    private fun assertHullHp(snapshot: RenderSnapshot, expected: Int) {
        val ships = snapshot.ships.associateBy { it.id }
        assertEquals(expected, ships.getValue("enemyA").hullHp)
        assertEquals(expected, ships.getValue("enemyB").hullHp)
    }

    private fun <T> loaded(result: Result<T>): T = when (result) {
        is Result.Success -> result.value
        is Result.Failure -> fail("Cannot load real combat content: ${result.error.message}")
    }

    private class TestClient(port: Int) : AutoCloseable {
        private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 5_000 }
        private val output: OutputStream = socket.getOutputStream()
        private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        private val buffered = mutableListOf<RenderServerMessage>()

        fun send(command: RenderCommand) {
            output.write((RenderJson.encode(command) + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
        }

        fun readSnapshot(): RenderSnapshot = assertIs(readMatching { it is RenderSnapshot })

        fun readAck(commandId: String): CommandAck = assertIs(
            readMatching { it is CommandAck && it.commandId == commandId },
        )

        fun assertNoMessage() {
            assertTrue(buffered.isEmpty(), "Unexpected buffered messages: $buffered")
            socket.soTimeout = 200
            try {
                assertFailsWith<SocketTimeoutException> { reader.readLine() }
            } finally {
                socket.soTimeout = 5_000
            }
        }

        private fun readMatching(predicate: (RenderServerMessage) -> Boolean): RenderServerMessage {
            val bufferedIndex = buffered.indexOfFirst(predicate)
            if (bufferedIndex >= 0) return buffered.removeAt(bufferedIndex)
            while (true) {
                val line = reader.readLine() ?: fail("TCP connection closed while awaiting a message")
                val message = RenderJson.decodeServerMessage(line)
                if (message is RenderProtocolError) fail("Unexpected protocol error: $message")
                if (predicate(message)) return message
                buffered += message
            }
        }

        override fun close() = socket.close()
    }
}
