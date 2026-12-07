package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.FacilityLeftEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.PlanetTookOffEvent
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ExternalLocationE2ETest {
    @Test
    fun `real TCP location loop lands on arrival without completion command or physical waiting`() = runBlocking {
        val fixture = Fixture(playerX = 510)
        try {
            TestClient(fixture.server.localPort).use { client ->
                val initial = client.readSnapshot()
                assertEquals(RenderWorldPhase.PLANNING, initial.worldPhase)
                assertEquals(RenderLocationKind.SPACE, initial.location.kind)
                assertNull(initial.location.pendingLanding)

                val requested = fixture.command(client, "request", RenderCommandKind.REQUEST_LANDING, "earth")
                assertTrue(requested.ack.accepted)
                assertEquals(RenderWorldPhase.PLANNING, requested.snapshot.worldPhase)
                assertEquals(RenderLanding("earth", 7), requested.snapshot.location.pendingLanding)
                assertEquals(WorldPhase.PLANNING, fixture.session.worldPhase)

                fixture.runtime.completePendingLanding()
                val landed = client.readSnapshot()
                assertEquals(RenderLocationKind.PLANET, landed.location.kind)
                assertEquals("earth", landed.location.planetId)
                assertNull(landed.location.pendingLanding)
                assertEquals(97L, fixture.session.gameTime.tick)

                val entered = fixture.command(client, "enter", RenderCommandKind.ENTER_FACILITY, "earth_spaceport")
                assertTrue(entered.ack.accepted)
                assertEquals(RenderLocationKind.FACILITY, entered.snapshot.location.kind)
                assertEquals("earth_spaceport", entered.snapshot.location.facilityId)
                assertNull(entered.snapshot.location.pendingLanding)

                val left = fixture.command(client, "leave", RenderCommandKind.LEAVE_FACILITY)
                assertTrue(left.ack.accepted)
                assertEquals(RenderLocationKind.PLANET, left.snapshot.location.kind)
                assertNull(left.snapshot.location.facilityId)
                assertNull(left.snapshot.location.pendingLanding)

                val tookOff = fixture.command(client, "takeoff", RenderCommandKind.TAKEOFF)
                assertTrue(tookOff.ack.accepted)
                assertEquals(RenderLocationKind.SPACE, tookOff.snapshot.location.kind)
                assertNull(tookOff.snapshot.location.planetId)
                assertNull(tookOff.snapshot.location.facilityId)
                assertNull(tookOff.snapshot.location.pendingLanding)
                assertNull(fixture.session.landingIntent)
                assertNull(fixture.session.pendingPlayerDocking)

                val galaxy = fixture.galaxy.current().getOrThrow()
                assertNull(galaxy.currentPlanetId)
                assertNull(galaxy.currentFacilityId)
                val elapsedSeconds = (fixture.session.gameTime.tick - 7) * fixture.session.gameTime.secondsPerTick
                assertEquals(2.0 * GameTime.SECONDS_PER_HOUR, elapsedSeconds)
                assertEquals(187, fixture.session.gameTime.tick)
                assertEquals(17, fixture.session.state.tick)
                val events = fixture.events.all()
                assertEquals(1, events.filterIsInstance<PlanetLandedEvent>().size)
                assertEquals(1, events.filterIsInstance<FacilityEnteredEvent>().size)
                assertEquals(1, events.filterIsInstance<FacilityLeftEvent>().size)
                assertEquals(1, events.filterIsInstance<PlanetTookOffEvent>().size)
            }
        } finally {
            fixture.server.close()
        }
    }

    @Test
    fun `real TCP manual complete works without request inside the zone`() = runBlocking {
        val fixture = Fixture(playerX = 510)
        try {
            TestClient(fixture.server.localPort).use { client ->
                client.readSnapshot()

                val completed = fixture.command(client, "manual", RenderCommandKind.COMPLETE_LANDING, "earth")

                assertTrue(completed.ack.accepted)
                assertEquals(RenderLocationKind.PLANET, completed.snapshot.location.kind)
                assertEquals("earth", completed.snapshot.location.planetId)
                assertNull(completed.snapshot.location.pendingLanding)
                assertEquals(97L, fixture.session.gameTime.tick)
                assertEquals(17L, fixture.session.state.tick)
            }
        } finally {
            fixture.server.close()
        }
    }

    @Test
    fun `real TCP complete in resolving is rejected without cancelling domain approach`() = runBlocking {
        val fixture = Fixture(playerX = 1_000_000)
        try {
            TestClient(fixture.server.localPort).use { client ->
                client.readSnapshot()
                val requested = fixture.command(client, "request", RenderCommandKind.REQUEST_LANDING, "earth")
                assertTrue(requested.ack.accepted)
                fixture.session.tick(89).getOrThrow()
                fixture.runtime.publishSnapshot()
                assertEquals(RenderWorldPhase.RESOLVING, client.readSnapshot().worldPhase)

                val early = fixture.commandWithoutSnapshot(client, "early", RenderCommandKind.COMPLETE_LANDING, "earth")

                assertFalse(early.accepted)
                assertEquals("INVALID_WORLD_PHASE", early.code)
                assertEquals("earth", fixture.session.landingIntent?.targetId)
                assertTrue(fixture.events.all().filterIsInstance<PlanetLandedEvent>().isEmpty())
            }
        } finally {
            fixture.server.close()
        }
    }

    @Test
    fun `real TCP reconnect projects pending and domain rejected complete publishes invalidation`() = runBlocking {
        val fixture = Fixture(playerX = 1_000_000)
        try {
            TestClient(fixture.server.localPort).use { client ->
                client.readSnapshot()
                val requested = fixture.command(client, "request", RenderCommandKind.REQUEST_LANDING, "earth")
                assertTrue(requested.ack.accepted)
                assertEquals(RenderLanding("earth", 7), requested.snapshot.location.pendingLanding)
            }

            TestClient(fixture.server.localPort).use { reconnected ->
                val restored = reconnected.readSnapshot()
                assertEquals(RenderWorldPhase.RESOLVING, restored.worldPhase)
                assertEquals(RenderLanding("earth", 7), restored.location.pendingLanding)

                fixture.session.tick(90).getOrThrow()
                fixture.runtime.publishSnapshot()
                assertEquals(RenderWorldPhase.PLANNING, reconnected.readSnapshot().worldPhase)
                val rejected = fixture.command(reconnected, "rejected", RenderCommandKind.COMPLETE_LANDING, "earth")

                assertFalse(rejected.ack.accepted)
                assertEquals("DOMAIN_REJECTED", rejected.ack.code)
                assertEquals(RenderLocationKind.SPACE, rejected.snapshot.location.kind)
                assertNull(rejected.snapshot.location.pendingLanding)
                assertNull(fixture.session.landingIntent)
            }

            TestClient(fixture.server.localPort).use { afterRejection ->
                val invalidated = afterRejection.readSnapshot()
                assertEquals(RenderLocationKind.SPACE, invalidated.location.kind)
                assertNull(invalidated.location.pendingLanding)
                assertTrue(fixture.events.all().filterIsInstance<PlanetLandedEvent>().isEmpty())
            }
        } finally {
            fixture.server.close()
        }
    }

    @Test
    fun `real TCP reconnect completes distant autopilot when domain reports arrival`() = runBlocking {
        val fixture = Fixture(playerX = 570)
        try {
            TestClient(fixture.server.localPort).use { client ->
                client.readSnapshot()
                val requested = fixture.command(client, "request", RenderCommandKind.REQUEST_LANDING, "earth")
                assertTrue(requested.ack.accepted)
                assertEquals(RenderWorldPhase.RESOLVING, requested.snapshot.worldPhase)
            }

            TestClient(fixture.server.localPort).use { reconnected ->
                val restored = reconnected.readSnapshot()
                assertEquals(RenderLanding("earth", 7), restored.location.pendingLanding)

                while (fixture.session.pendingPlayerDocking == null && fixture.session.state.tick < 107) {
                    fixture.session.tick(1).getOrThrow()
                }
                fixture.runtime.completePendingLanding()
                val landed = reconnected.readSnapshot()

                assertEquals(RenderLocationKind.PLANET, landed.location.kind)
                assertEquals("earth", landed.location.planetId)
                assertTrue(fixture.session.state.tick < 107)
                assertEquals(1, fixture.events.all().filterIsInstance<PlanetLandedEvent>().size)
            }
        } finally {
            fixture.server.close()
        }
    }

    private data class Exchange(val ack: CommandAck, val snapshot: RenderSnapshot)

    private class Fixture(playerX: Int) {
        val events = InMemoryEventStore()
        private val eventBus = InMemoryEventBus(events)
        val galaxy = GalaxyEngine(eventBus)
        val session: SystemSession
        val gate: CommandGate
        val runtime: BridgeRuntime
        val server: RenderTcpServer
        private val submitted = LinkedBlockingQueue<String>()

        init {
            val system = StarSystem(
                id = "sol",
                name = "Sol",
                width = 1200,
                height = 1000,
                planets = listOf(
                    Planet(
                        id = "earth",
                        name = "Earth",
                        coordinates = Coordinates(500, 500),
                        radius = 100,
                        facilities = listOf(
                            Facility("earth_spaceport", "Spaceport", FacilityType.SPACEPORT),
                        ),
                    ),
                ),
            )
            val ship = ShipInSpace(
                shipId = "player",
                ship = ShipInstance(id = "player", templateId = "scout", name = "Player"),
                coordinates = Coordinates(playerX, 500),
                velocity = Velocity(3.0, 4.0),
            )
            session = SystemSession(
                map = system,
                playerShipId = ship.shipId,
                initialState = SystemState(systemId = "sol", ships = mapOf(ship.shipId to ship), tick = 17),
                time = GameTime(tick = 7),
                eventBus = eventBus,
            )
            runBlocking {
                galaxy.start(
                    Galaxy(
                        id = "galaxy",
                        title = "Test galaxy",
                        startSystemId = "sol",
                        startFuel = 20,
                        systems = mapOf("sol" to system),
                        routes = emptyList(),
                    ),
                ).getOrThrow()
            }
            val transitions = LocationTransitionService(galaxy) { session }
            gate = CommandGate(transitions)
            val provider = LocationSnapshotProvider(galaxy)
            server = RenderTcpServer(0) { command ->
                val ack = gate.submit(command)
                submitted.put(command.commandId)
                ack
            }
            runtime = BridgeRuntime(
                session,
                SnapshotMapper(),
                gate,
                server,
                locationProvider = provider,
                locationTransitions = transitions,
            )
            runBlocking {
                assertNull(provider.refresh(session))
            }
            server.start()
            runtime.publishSnapshot()
        }

        suspend fun command(
            client: TestClient,
            commandId: String,
            kind: RenderCommandKind,
            targetId: String? = null,
        ): Exchange {
            client.send(RenderCommand(commandId = commandId, kind = kind, targetId = targetId))
            assertEquals(commandId, submitted.poll(5, TimeUnit.SECONDS))
            runtime.drainCommands()
            return Exchange(client.readAck(commandId), client.readSnapshot())
        }

        suspend fun commandWithoutSnapshot(
            client: TestClient,
            commandId: String,
            kind: RenderCommandKind,
            targetId: String? = null,
        ): CommandAck {
            client.send(RenderCommand(commandId = commandId, kind = kind, targetId = targetId))
            assertEquals(commandId, submitted.poll(5, TimeUnit.SECONDS))
            runtime.drainCommands()
            return client.readAck(commandId).also { client.assertNoMessage() }
        }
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
                assertNull(runCatching { reader.readLine() }.getOrNull())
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
