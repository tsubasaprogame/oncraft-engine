package org.oncraft.render.bridge

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BridgeMainTest {
    @AfterEach
    fun clearTimeScaleProperty() {
        System.clearProperty("oncraft.render.timeScale")
    }

    @Test
    fun `time scale defaults to one`() {
        System.clearProperty("oncraft.render.timeScale")

        assertEquals(1.0, configuredTimeScale())
    }

    @Test
    fun `time scale accepts a trimmed value in supported range`() {
        System.setProperty("oncraft.render.timeScale", " 2.5 ")

        assertEquals(2.5, configuredTimeScale())
    }

    @Test
    fun `time scale rejects malformed and out of range values`() {
        listOf("fast", "0.49", "5.01", "NaN", "Infinity", "-Infinity").forEach { raw ->
            System.setProperty("oncraft.render.timeScale", raw)

            val error = assertFailsWith<IllegalArgumentException> { configuredTimeScale() }

            assertTrue(error.message.orEmpty().contains("oncraft.render.timeScale"))
            assertTrue(error.message.orEmpty().contains(raw))
        }
    }

    @Test
    fun `render protocol parses documented values and defaults to json`() {
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse(null))
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse(""))
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse(" JSON "))
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse("json-lines"))
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse("v1"))
        assertEquals(RenderProtocolMode.BINARY, RenderProtocolMode.parse("binary"))
        assertEquals(RenderProtocolMode.BINARY, RenderProtocolMode.parse("bin"))
        assertEquals(RenderProtocolMode.BINARY, RenderProtocolMode.parse("v2"))
        assertEquals(RenderProtocolMode.DUAL, RenderProtocolMode.parse("dual"))
        assertEquals(RenderProtocolMode.DUAL, RenderProtocolMode.parse("auto"))

        val error = assertFailsWith<IllegalArgumentException> {
            RenderProtocolMode.parse("carrier-pigeon")
        }
        assertTrue(error.message.orEmpty().contains("oncraft.render.protocol"))
    }

    @Test
    fun `only non-empty tick batches request snapshot publication`() {
        var publications = 0

        publishSnapshotAfterBatch(false) { publications++ }
        assertEquals(0, publications)

        publishSnapshotAfterBatch(true) { publications++ }
        publishSnapshotAfterBatch(true) { publications++ }
        assertEquals(2, publications)
    }

    @Test
    fun `default start keeps the player position unchanged`() {
        val session = session()

        startNearLandingTarget(session, null)

        assertEquals(Coordinates(0, 0), session.playerShip()?.coordinates)
        assertFalse(session.canLand("earth"))
    }

    @Test
    fun `opt-in start keeps the reference landing-zone position by default`() {
        val session = session()

        startNearLandingTarget(session, "earth")

        // Без clearance поведение прежнее: центр планеты внутри landing zone.
        assertEquals(Coordinates(500, 500), session.playerShip()?.coordinates)
        assertTrue(session.canLand("earth"))
    }

    @Test
    fun `clearance places the player just above the visible planet`() {
        val session = session()

        startNearLandingTarget(session, "earth", clearance = 8)

        // Радиус 100 + зазор 8: корабль снаружи сферы, а не в её центре.
        assertEquals(Coordinates(500, 392), session.playerShip()?.coordinates)
        assertFalse(session.canLand("earth"))
        assertTrue(
            session.nearestLandingPoint("earth") != null,
            "посадка остаётся доступной через автопилот",
        )
    }

    @Test
    fun `clearance handles moons and rejects unknown targets`() {
        val base = session()
        val moon = org.oncraft.space.model.Moon(
            id = "moon",
            name = "Moon",
            radius = 40,
            orbit = org.oncraft.space.model.Orbit(radius = 200.0, periodTicks = 100),
        )
        val map = base.map.copy(planets = listOf(base.map.planets.single().copy(moons = listOf(moon))))
        val ship = base.playerShip()!!
        val session = SystemSession(
            map = map,
            playerShipId = ship.shipId,
            initialState = SystemState(systemId = map.id, ships = mapOf(ship.shipId to ship)),
        )

        startNearLandingTarget(session, "moon", clearance = 5)
        assertEquals(Coordinates(700, 455), session.playerShip()?.coordinates)

        startNearLandingTarget(session, "moon", clearance = 5)
        assertFailsWith<org.oncraft.core.errors.OnCraftError.EngineError> {
            startNearLandingTarget(session, "missing", 5)
        }
    }

    private fun session(): SystemSession {
        val system = StarSystem(
            id = "sol",
            name = "Sol",
            planets = listOf(
                Planet(
                    id = "earth",
                    name = "Earth",
                    coordinates = Coordinates(500, 500),
                    radius = 100,
                ),
            ),
        )
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout", name = "Player"),
            coordinates = Coordinates(0, 0),
        )
        return SystemSession(
            map = system,
            playerShipId = ship.shipId,
            initialState = SystemState(systemId = "sol", ships = mapOf(ship.shipId to ship)),
        )
    }
}
