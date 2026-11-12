package org.oncraft.app.slices.session.location

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DockingGeometryTest {
    private val map = StarSystem(
        id = "sol",
        name = "Sol",
        planets = listOf(
            Planet(id = "earth", coordinates = Coordinates(500, 500), radius = 100),
        ),
        stations = listOf(
            StationLocation(stationId = "station", coordinates = Coordinates(900, 500)),
        ),
    )

    @Test
    fun `planet uses visual radius and station uses base hangar radius`() {
        assertTrue(DockingGeometry.contains(map, 0, "earth", 554f to 500f))
        assertFalse(DockingGeometry.contains(map, 0, "earth", 555f to 500f))
        assertTrue(DockingGeometry.contains(map, 0, "station", 950f to 500f))
        assertFalse(DockingGeometry.contains(map, 0, "station", 951f to 500f))
    }

    @Test
    fun `ship inside zone approaches in place`() {
        assertEquals(
            Coordinates(510, 500),
            DockingGeometry.nearestApproach(map, 0, "earth", 510f to 500f),
        )
    }

    @Test
    fun `distant ship approaches inside the zone`() {
        assertEquals(
            Coordinates(532, 500),
            DockingGeometry.nearestApproach(map, 0, "earth", 900f to 500f),
        )
    }
}
