package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BridgeRuntimeTest {
    @Test
    fun `bridge mapping and command gate preserve deterministic domain run`() {
        // Arrange
        val direct = session()
        val bridged = session()
        val server = RenderTcpServer(0) { null }
        val gate = CommandGate()
        val runtime = BridgeRuntime(bridged, SnapshotMapper(), gate, server)

        try {
            // Act
            direct.startTurn()
            direct.tick(1)
            gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))
            drain(runtime)
            bridged.tick(1)
            runtime.publishSnapshot()

            // Assert
            assertEquals(direct.state, bridged.state)
            assertEquals(direct.gameTime, bridged.gameTime)
            assertEquals(direct.commandLog.snapshot(), bridged.commandLog.snapshot())
        } finally {
            server.close()
        }
    }

    @Test
    fun `runtime publishes acknowledgements before automatic and manual snapshots`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // Act
                awaitActiveClient(server)
                runtime.publishSnapshot()
                val first = RenderJson.decodeServerMessage(reader.readLine())
                val pending = gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))
                drain(runtime)
                val ack = RenderJson.decodeServerMessage(reader.readLine())
                val automatic = RenderJson.decodeServerMessage(reader.readLine())
                session.tick(1)
                runtime.publishSnapshot()
                val second = RenderJson.decodeServerMessage(reader.readLine())

                // Assert
                assertEquals(1, assertIs<RenderSnapshot>(first).sequence)
                assertNull(pending)
                assertTrue(assertIs<CommandAck>(ack).accepted)
                assertEquals(2, assertIs<RenderSnapshot>(automatic).sequence)
                assertEquals(0, automatic.tick)
                assertEquals(3, assertIs<RenderSnapshot>(second).sequence)
                assertEquals(1, second.tick)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `drain before client acceptance delivers acknowledgement before snapshot`() {
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        try {
            gate.submit(RenderCommand(commandId = "early", kind = RenderCommandKind.START_TURN))

            drain(runtime)

            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val ack = RenderJson.decodeServerMessage(reader.readLine())
                assertIs<CommandAck>(ack)
                val snapshot = RenderJson.decodeServerMessage(reader.readLine())

                assertEquals("early", assertIs<CommandAck>(ack).commandId)
                assertEquals(1, assertIs<RenderSnapshot>(snapshot).sequence)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `acknowledgement drained while disconnected is delivered after reconnect`() {
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { first ->
                first.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(first.getInputStream(), Charsets.UTF_8))
                awaitActiveClient(server)
                runtime.publishSnapshot()
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                first.shutdownOutput()
                assertNull(reader.readLine())
            }
            gate.submit(RenderCommand(commandId = "reconnected", kind = RenderCommandKind.START_TURN))

            drain(runtime)

            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { reconnected ->
                reconnected.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(reconnected.getInputStream(), Charsets.UTF_8))
                awaitActiveClient(server)
                val ack = RenderJson.decodeServerMessage(reader.readLine())
                assertIs<CommandAck>(ack)
                val snapshot = RenderJson.decodeServerMessage(reader.readLine())

                assertEquals("reconnected", assertIs<CommandAck>(ack).commandId)
                assertEquals(2, assertIs<RenderSnapshot>(snapshot).sequence)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `runtime applies benchmark load before publishing`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            session,
            SnapshotMapper(),
            gate,
            server,
            snapshotTransform = { BenchmarkScene.withShipCount(it, 30) },
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // Act
                awaitActiveClient(server)
                runtime.publishSnapshot()
                val published = RenderJson.decodeServerMessage(reader.readLine())

                // Assert
                assertEquals(30, assertIs<RenderSnapshot>(published).ships.size)
                assertEquals(1, session.state.ships.size)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `accepted planning batch sends acks then one snapshot without ticking`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        val originalTime = session.gameTime
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val commands = listOf(
                    RenderCommand(
                        commandId = "start",
                        kind = RenderCommandKind.START_COMBAT,
                        targetId = "npc-a",
                    ),
                    RenderCommand(
                        commandId = "first",
                        kind = RenderCommandKind.SET_WEAPON_TARGET,
                        slotIndex = 2,
                        targetId = "npc-a",
                    ),
                    RenderCommand(
                        commandId = "second",
                        kind = RenderCommandKind.SET_WEAPON_TARGET,
                        slotIndex = 7,
                        targetId = "npc-b",
                    ),
                )
                commands.forEach { assertNull(gate.submit(it)) }

                // Act
                drain(runtime)
                val messages = (1..4).map { RenderJson.decodeServerMessage(reader.readLine()) }

                // Assert
                val acknowledgements = messages.take(3).map { assertIs<CommandAck>(it) }
                assertEquals(listOf("start", "first", "second"), acknowledgements.map { it.commandId })
                assertTrue(acknowledgements.all { it.accepted })
                val snapshot = assertIs<RenderSnapshot>(messages.last())
                assertEquals(1, snapshot.sequence)
                assertEquals(originalTime.tick, snapshot.tick)
                assertEquals(originalTime, session.gameTime)
                assertEquals(
                    mapOf(2 to "npc-a", 7 to "npc-b"),
                    snapshot.combat?.weaponTargets.orEmpty().associate { it.slotIndex to it.targetId },
                )
                socket.soTimeout = 200
                assertNull(runCatching { reader.readLine() }.getOrNull())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `rejected only batch sends ack without publishing a snapshot`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        val originalTime = session.gameTime
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                runtime.publishSnapshot()
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(
                    RenderCommand(
                        commandId = "rejected",
                        kind = RenderCommandKind.SET_WEAPON_TARGET,
                        slotIndex = 2,
                        targetId = "npc-a",
                    )
                )

                // Act
                drain(runtime)
                val message = RenderJson.decodeServerMessage(reader.readLine())

                // Assert
                val ack = assertIs<CommandAck>(message)
                assertTrue(!ack.accepted)
                assertEquals("DOMAIN_REJECTED", ack.code)
                assertEquals(originalTime, session.gameTime)
                socket.soTimeout = 200
                assertNull(runCatching { reader.readLine() }.getOrNull())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `accepted location command refreshes and publishes domain pending`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                gate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))

                drain(runtime)
                val ack = RenderJson.decodeServerMessage(reader.readLine())
                val snapshot = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertTrue(assertIs<CommandAck>(ack).accepted)
                assertEquals("earth", snapshot.location.pendingLanding?.targetId)
                assertEquals(0, snapshot.location.pendingLanding?.requestTick)
                assertEquals("sol", snapshot.location.systemId)
                assertEquals(listOf("earth"), snapshot.location.landableTargetIds)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `rejected complete clears domain intent and publishes invalidating snapshot`() {
        val fixture = locationFixture(target = Coordinates(1_000, 1_000))
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                gate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                fixture.session.tick(90)
                gate.submit(RenderCommand(commandId = "complete", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"))

                drain(runtime)
                val ack = assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                val snapshot = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertEquals("DOMAIN_REJECTED", ack.code)
                assertNull(snapshot.location.pendingLanding)
                assertNull(fixture.session.landingIntent)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `structurally rejected complete preserves domain pending and stays quiet`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                gate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                val rejected = RenderCommand(commandId = "blank", kind = RenderCommandKind.COMPLETE_LANDING, targetId = " ")

                val rejection = gate.submit(rejected)

                assertEquals("INVALID_TARGET_ID", rejection?.code)
                assertEquals("earth", fixture.session.landingIntent?.targetId)
                assertEquals("earth", fixture.session.pendingPlayerDocking?.targetId)
                assertEquals(rejection, gate.submit(rejected))
                socket.soTimeout = 200
                drain(runtime)
                assertNull(runCatching { reader.readLine() }.getOrNull())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `refresh failure reconnect gets no cached location before successful retry`() {
        val fixture = locationFixture()
        runBlocking { fixture.engine.land("earth") }
        val provider = LocationSnapshotProvider(fixture.galaxy)
        assertNull(runBlocking { provider.refresh(fixture.session) })
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = provider,
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                runtime.publishSnapshot()
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                fixture.galaxy.failNextRefresh = true
                gate.submit(RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = "spaceport"))

                drain(runtime)
                assertTrue(assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine())).accepted)
                val error = assertIs<org.oncraft.render.api.RenderProtocolError>(
                    RenderJson.decodeServerMessage(reader.readLine()),
                )
                assertEquals("LOCATION_REFRESH_FAILED", error.code)
                socket.soTimeout = 200
                assertNull(runCatching { reader.readLine() }.getOrNull())
            }
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { reconnected ->
                reconnected.soTimeout = 200
                val reader = BufferedReader(InputStreamReader(reconnected.getInputStream(), Charsets.UTF_8))
                assertNull(runCatching { reader.readLine() }.getOrNull())

                reconnected.soTimeout = 5_000
                drain(runtime)
                val retried = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                assertEquals("spaceport", retried.location.facilityId)
                assertEquals(org.oncraft.render.api.RenderLocationKind.FACILITY, retried.location.kind)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `mixed location failure retries pending interaction refresh before snapshot`() {
        val fixture = interactionFixture()
        runBlocking { fixture.galaxy.exitFacility().getOrThrow() }
        val galaxy = FailingRefreshGalaxy(fixture.galaxy)
        val gate = interactionGate(fixture)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.flight,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(galaxy),
            interactionProvider = fixture.provider(),
        )
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                runBlocking { runtime.initialize() }
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                galaxy.failNextRefresh = true
                gate.submit(
                    RenderCommand(
                        commandId = "enter",
                        kind = RenderCommandKind.ENTER_FACILITY,
                        targetId = INTERACTION_HUB_FACILITY,
                    ),
                )
                gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))

                drain(runtime)
                val acknowledgements = (1..2).map {
                    assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                }
                val error = assertIs<org.oncraft.render.api.RenderProtocolError>(
                    RenderJson.decodeServerMessage(reader.readLine()),
                )

                assertTrue(acknowledgements.all { it.accepted })
                assertEquals("LOCATION_REFRESH_FAILED", error.code)

                drain(runtime)
                val retried = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                assertEquals(INTERACTION_HUB_FACILITY, retried.location.facilityId)
                assertEquals("Start", retried.interaction?.dialogue?.body)
            }
        } finally {
            server.close()
            fixture.close()
        }
    }

    @Test
    fun `bootstrap starts unstarted galaxy and publishes refreshed space before commands`() {
        val fixture = locationFixture(startEngine = false)
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        runBlocking { startBridgeGalaxy(fixture.galaxyModel, fixture.galaxy) }
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                runBlocking { runtime.initialize() }
                val initial = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertEquals(org.oncraft.render.api.RenderLocationKind.SPACE, initial.location.kind)
                assertEquals("sol", initial.location.systemId)
                gate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
                drain(runtime)
                val ack = assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertTrue(ack.accepted)
                assertEquals("earth", fixture.session.landingIntent?.targetId)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `bootstrap refresh failure sends error without snapshot and retries through drain`() {
        val fixture = locationFixture(startEngine = false)
        fixture.galaxy.failNextRefresh = true
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        runBlocking { startBridgeGalaxy(fixture.galaxyModel, fixture.galaxy) }
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // The accept loop must register the writer before the first
                // publish; on a slow CI runner initialize() could win the race
                // and the LOCATION_REFRESH_FAILED error would be dropped.
                awaitActiveClient(server)
                runBlocking { runtime.initialize() }
                val error = assertIs<org.oncraft.render.api.RenderProtocolError>(
                    RenderJson.decodeServerMessage(reader.readLine()),
                )

                assertEquals("LOCATION_REFRESH_FAILED", error.code)
                socket.soTimeout = 200
                assertNull(runCatching { reader.readLine() }.getOrNull())
                socket.soTimeout = 5_000
                drain(runtime)
                val retried = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                assertEquals(org.oncraft.render.api.RenderLocationKind.SPACE, retried.location.kind)
                assertEquals("sol", retried.location.systemId)
            }
        } finally {
            server.close()
        }
    }

    private fun awaitActiveClient(server: RenderTcpServer) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (server.hasActiveClient()) return
            Thread.sleep(5)
        }
        error("server did not register the connected client")
    }

    @Test
    fun `accepted non location command does not refresh provider`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.session,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
        )
        gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))

        drain(runtime)

        assertEquals(0, fixture.galaxy.currentCalls)
        server.close()
    }

    @Test
    fun `rejected dialogue choice publishes changed projection but rejected only batch stays quiet`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.flight,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
            interactionProvider = fixture.provider(),
        )
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                runBlocking { runtime.initialize() }
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(
                    RenderCommand(
                        commandId = "advance",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = fixture.activeDialogueSessionId(),
                        choiceId = "advance",
                    ),
                )
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(
                    RenderCommand(
                        commandId = "fail",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = fixture.activeDialogueSessionId(),
                        choiceId = "fail",
                    ),
                )

                drain(runtime)
                val rejected = assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                val changed = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertTrue(!rejected.accepted)
                assertEquals("DOMAIN_REJECTED", rejected.code)
                assertEquals("Final", changed.interaction?.dialogue?.body)
                assertEquals(10, changed.interaction?.credits)

                gate.submit(
                    RenderCommand(
                        commandId = "missing",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = fixture.activeDialogueSessionId(),
                        choiceId = "missing",
                    ),
                )
                drain(runtime)
                assertTrue(!assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine())).accepted)
                socket.soTimeout = 200
                assertNull(runCatching { reader.readLine() }.getOrNull())
            }
        } finally {
            server.close()
            fixture.close()
        }
    }

    @Test
    fun `reconnect receives full current dialogue and activity projection`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.flight,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
            interactionProvider = fixture.provider(),
        )
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { first ->
                first.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(first.getInputStream(), Charsets.UTF_8))
                runBlocking { runtime.initialize() }
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(
                    RenderCommand(
                        commandId = "accept",
                        kind = RenderCommandKind.ACCEPT_ACTIVITY,
                        targetId = INTERACTION_QUEST,
                    ),
                )
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
            }

            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { reconnected ->
                reconnected.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(reconnected.getInputStream(), Charsets.UTF_8))
                val restored = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertEquals("Start", restored.interaction?.dialogue?.body)
                assertEquals(INTERACTION_DIALOGUE, restored.interaction?.dialogue?.dialogueId)
                val quest = restored.interaction?.activities?.single { it.activityId == INTERACTION_QUEST }
                assertEquals("choose", quest?.currentStepId)
                assertEquals(org.oncraft.render.api.RenderActivityStatus.ACTIVE, quest?.status)
                assertEquals(INTERACTION_HUB_FACILITY, restored.location.facilityId)
            }
        } finally {
            server.close()
            fixture.close()
        }
    }

    @Test
    fun `activity event without render command publishes refreshed interaction`() {
        val fixture = interactionFixture()
        runBlocking { fixture.interactions.acceptActivity(INTERACTION_TALK).getOrThrow() }
        val gate = interactionGate(fixture)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.flight,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
            interactionProvider = fixture.provider(),
        )
        server.start()
        try {
            runBlocking { runtime.initialize() }
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val initial = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                assertEquals(
                    RenderActivityStatus.ACTIVE,
                    initial.interaction?.activities?.single { it.activityId == INTERACTION_TALK }?.status,
                )
                fixture.activities.enqueue(
                    DialogueCompletedEvent(
                        eventId = "external-dialogue-complete",
                        timestampMs = 1,
                        playerId = INTERACTION_PLAYER,
                        npcId = INTERACTION_NPC,
                        dialogueId = INTERACTION_DIALOGUE,
                    ),
                )

                drain(runtime)

                val updated = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                assertEquals(
                    RenderActivityStatus.READY_TO_TURN_IN,
                    updated.interaction?.activities?.single { it.activityId == INTERACTION_TALK }?.status,
                )
            }
        } finally {
            server.close()
            fixture.close()
        }
    }

    @Test
    fun `accepted leave publishes invalidated dialogue projection`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            fixture.flight,
            SnapshotMapper(),
            gate,
            server,
            locationProvider = LocationSnapshotProvider(fixture.galaxy),
            interactionProvider = fixture.provider(),
        )
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                runBlocking { runtime.initialize() }
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
                drain(runtime)
                assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine()))
                assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
                gate.submit(RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY))

                drain(runtime)
                assertTrue(assertIs<CommandAck>(RenderJson.decodeServerMessage(reader.readLine())).accepted)
                val left = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))

                assertNull(left.interaction?.dialogue)
                assertEquals(org.oncraft.render.api.RenderLocationKind.PLANET, left.location.kind)
            }
        } finally {
            server.close()
            fixture.close()
        }
    }

    private class FailingRefreshGalaxy(
        private val delegate: GalaxyEngineAPI,
    ) : GalaxyEngineAPI by delegate {
        var failNextRefresh = false
        var currentCalls = 0

        override suspend fun current(): Result<GalaxyState> {
            currentCalls++
            return delegate.current()
        }

        override suspend fun currentCelestialBody(): Result<org.oncraft.space.model.CelestialBody?> {
            if (failNextRefresh) {
                failNextRefresh = false
                return Result.Failure(IllegalStateException("refresh failed"))
            }
            return delegate.currentCelestialBody()
        }
    }

    private class RuntimeLocationFixture(
        val session: SystemSession,
        val engine: GalaxyEngine,
        val galaxy: FailingRefreshGalaxy,
        val galaxyModel: Galaxy,
        val transitions: LocationTransitionService,
    )

    private fun locationFixture(
        target: Coordinates = Coordinates(10, 20),
        startEngine: Boolean = true,
    ): RuntimeLocationFixture {
        val system = StarSystem(
            id = "sol",
            planets = listOf(
                org.oncraft.space.model.Planet(
                    id = "earth",
                    coordinates = target,
                    facilities = listOf(
                        org.oncraft.space.model.Facility(
                            "spaceport",
                            "Spaceport",
                            org.oncraft.space.model.FacilityType.SPACEPORT,
                        ),
                    ),
                ),
            ),
        )
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        val session = SystemSession(
            map = system,
            playerShipId = ship.shipId,
            initialState = SystemState("sol", mapOf(ship.shipId to ship)),
        )
        val galaxy = Galaxy(
            id = "test",
            title = "Test",
            startSystemId = "sol",
            systems = mapOf("sol" to system),
            routes = emptyList(),
        )
        val engine = GalaxyEngine()
        if (startEngine) runBlocking { engine.start(galaxy) }
        val wrapped = FailingRefreshGalaxy(engine)
        return RuntimeLocationFixture(
            session,
            engine,
            wrapped,
            galaxy,
            LocationTransitionService(wrapped) { session },
        )
    }

    private fun drain(runtime: BridgeRuntime) = runBlocking {
        runtime.drainCommands()
    }

    private fun session(): SystemSession {
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = ship.shipId,
            initialState = SystemState("sol", mapOf(ship.shipId to ship)),
        )
    }

    private fun combatSession(): SystemSession {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(
                id = "player",
                templateId = "scout",
                slots = listOf(
                    org.oncraft.entity.model.Slot(
                        org.oncraft.entity.model.SlotType.WEAPON,
                        index = 2,
                        moduleId = "laser_mk1",
                    ),
                    org.oncraft.entity.model.Slot(
                        org.oncraft.entity.model.SlotType.WEAPON,
                        index = 7,
                        moduleId = "missile_mk1",
                    ),
                ),
            ),
            coordinates = Coordinates(10, 20),
        )
        val enemies = listOf("npc-a", "npc-b").map { id ->
            ShipInSpace(
                shipId = id,
                ship = ShipInstance(id = id, templateId = "pirate"),
                coordinates = Coordinates(100, 200),
            )
        }
        val ships = (listOf(player) + enemies).associateBy { it.shipId }
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = player.shipId,
            initialState = SystemState("sol", ships),
        )
    }
}
