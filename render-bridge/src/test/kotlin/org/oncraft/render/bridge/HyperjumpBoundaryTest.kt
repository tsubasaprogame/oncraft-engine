package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.galaxy.model.Route
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.Velocity
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HyperjumpBoundaryTest {
    @Test
    fun `jump switches active session and return arrives at the point leading back`() = runBlocking {
        val sol = session(
            systemId = "sol",
            jumpPoints = listOf(JumpPoint("jp_ac", "alpha_centauri", Coordinates(900, 100), 20)),
        )
        val alpha = session(
            systemId = "alpha_centauri",
            jumpPoints = listOf(JumpPoint("jp_sol", "sol", Coordinates(100, 900), 20)),
        )
        val sessions = mutableMapOf("sol" to sol, "alpha_centauri" to alpha)
        val galaxy = GalaxyEngine()
        galaxy.start(galaxy())
        val dematerialized = mutableListOf<String>()
        val boundary = HyperjumpBoundary(sol, galaxy, sessions::get, dematerialized::add)

        val outbound = boundary.jump("alpha_centauri")

        assertIs<Result.Success<*>>(outbound)
        assertEquals("alpha_centauri", boundary.currentSession.map.id)
        assertEquals(Coordinates(100, 900), boundary.currentSession.playerShip()?.coordinates)
        assertEquals(Velocity.ZERO, boundary.currentSession.playerShip()?.velocity)
        assertEquals(null, boundary.currentSession.playerShip()?.targetCoordinates)
        assertEquals(18, (galaxy.current().getOrThrow() as GalaxyState.Active).fuel)
        val outboundTick = boundary.currentSession.gameTime.tick
        assertTrue(outboundTick > 0)

        val returned = boundary.jump("sol")

        assertIs<Result.Success<*>>(returned)
        assertEquals("sol", boundary.currentSession.map.id)
        assertEquals(Coordinates(900, 100), boundary.currentSession.playerShip()?.coordinates)
        assertTrue(boundary.currentSession.gameTime.tick > 0)
        assertEquals(16, (galaxy.current().getOrThrow() as GalaxyState.Active).fuel)
        assertEquals(listOf("sol", "alpha_centauri"), dematerialized)
    }

    @Test
    fun `jump outside the destination zone is rejected without spending fuel`() = runBlocking {
        val sol = session(
            systemId = "sol",
            jumpPoints = listOf(JumpPoint("jp_ac", "alpha_centauri", Coordinates(900, 100), 20)),
        )
        sol.playerShip()?.let { player ->
            sol.replaceState(sol.state.withShip(player.copy(coordinates = Coordinates(0, 0))))
        }
        val galaxy = GalaxyEngine()
        galaxy.start(galaxy())
        val boundary = HyperjumpBoundary(sol, galaxy, { null }, {})

        val result = boundary.jump("alpha_centauri")

        assertIs<Result.Failure>(result)
        assertTrue(result.error.message.orEmpty().contains("jump point", ignoreCase = true))
        assertEquals("sol", boundary.currentSession.map.id)
        assertEquals(20, (galaxy.current().getOrThrow() as GalaxyState.Active).fuel)
    }

    @Test
    fun `network hyperjump publishes a snapshot from the new active session`() = runBlocking {
        val sol = session(
            systemId = "sol",
            jumpPoints = listOf(JumpPoint("jp_ac", "alpha_centauri", Coordinates(900, 100), 20)),
        )
        val alpha = session(
            systemId = "alpha_centauri",
            jumpPoints = listOf(JumpPoint("jp_sol", "sol", Coordinates(100, 900), 20)),
        )
        val sessions = mapOf("sol" to sol, "alpha_centauri" to alpha)
        val galaxy = GalaxyEngine()
        galaxy.start(galaxy())
        val boundary = HyperjumpBoundary(sol, galaxy, sessions::get)
        val gate = CommandGate(hyperjumpBoundary = boundary)
        val server = RenderTcpServer(0, gate::submit)
        val runtime = BridgeRuntime(
            sol,
            SnapshotMapper(),
            gate,
            server,
            hyperjumpBoundary = boundary,
        )
        try {
            server.start()
            gate.submit(
                org.oncraft.render.api.RenderCommand(
                    commandId = "jump",
                    kind = org.oncraft.render.api.RenderCommandKind.HYPERJUMP,
                    targetId = "alpha_centauri",
                ),
            )
            runtime.drainCommands()

            java.net.Socket(java.net.InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = java.io.BufferedReader(java.io.InputStreamReader(socket.getInputStream()))
                val ack = org.oncraft.render.api.RenderJson.decodeServerMessage(reader.readLine())
                val snapshot = org.oncraft.render.api.RenderJson.decodeServerMessage(reader.readLine())
                assertTrue(assertIs<org.oncraft.render.api.CommandAck>(ack).accepted)
                assertEquals(
                    "alpha_centauri",
                    assertIs<org.oncraft.render.api.RenderSnapshot>(snapshot).systemId,
                )
            }
        } finally {
            server.close()
        }
    }

    private fun session(systemId: String, jumpPoints: List<JumpPoint>): SystemSession = SystemSession.start(
        map = StarSystem(
            id = systemId,
            name = systemId,
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            jumpPoints = jumpPoints,
            width = 1000,
            height = 1000,
        ),
        playerShip = ShipInstance(id = "player", templateId = "scout"),
    )

    private fun galaxy() = Galaxy(
        id = "test_galaxy",
        title = "Test Galaxy",
        startSystemId = "sol",
        startFuel = 20,
        systems = mapOf(
            "sol" to StarSystem(id = "sol", name = "Sol", galaxyCoordinates = GalaxyCoordinates(0.0, 0.0)),
            "alpha_centauri" to StarSystem(
                id = "alpha_centauri",
                name = "Alpha Centauri",
                galaxyCoordinates = GalaxyCoordinates(4.0, 0.0),
            ),
        ),
        routes = listOf(
            Route("sol_ac", "sol", "alpha_centauri", 4.0, 2),
            Route("ac_sol", "alpha_centauri", "sol", 4.0, 2),
        ),
    )
}
