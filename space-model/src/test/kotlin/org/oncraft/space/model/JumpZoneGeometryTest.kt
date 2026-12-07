package org.oncraft.space.model

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Зоны гиперпрыжка направлены к целевой системе.
 *
 * Владелец: «смотреть, в какой стороне она находится на галактической карте,
 * и рисовать эту зону на границе».
 */
class JumpZoneGeometryTest {

    private fun system(
        id: String,
        gx: Double,
        gy: Double,
        width: Int = 1000,
        height: Int = 1000,
        jumpPoints: List<JumpPoint> = emptyList(),
    ) = StarSystem(
        id = id,
        galaxyCoordinates = GalaxyCoordinates(gx, gy),
        width = width,
        height = height,
        jumpPoints = jumpPoints,
    )

    // --- Направление ---

    @Test
    fun `zone points towards target on the galaxy map`() {
        val sol = system("sol", 0.0, 0.0)
        val alpha = system("alpha_centauri", 4.0, 0.0)

        // Цель строго восточнее — зона должна быть справа от центра.
        val zone = JumpZoneGeometry.pointOnBorder(
            sol,
            JumpZoneGeometry.angleTowards(sol, alpha),
        )
        assertTrue(zone.x > sol.width / 2, "восточная цель ⇒ зона справа, got $zone")
        assertTrue(abs(zone.y - sol.height / 2) <= 2, "без сдвига по Y, got $zone")
    }

    @Test
    fun `north on galaxy map means top of the system (y inverted)`() {
        val from = system("from", 0.0, 0.0)
        val north = system("north", 0.0, 5.0)

        val zone = JumpZoneGeometry.pointOnBorder(
            from,
            JumpZoneGeometry.angleTowards(from, north),
        )
        // galaxyCoordinates растёт вверх, координаты карты — вниз.
        assertTrue(zone.y < from.height / 2, "северная цель ⇒ зона выше центра, got $zone")
    }

    @Test
    fun `zone center lies on the border of the map`() {
        val sol = system("sol", 0.0, 0.0)
        val sirius = system("sirius", 5.0, 2.0)
        val zone = JumpZoneGeometry.pointOnBorder(
            sol,
            JumpZoneGeometry.angleTowards(sol, sirius),
        )
        val c = JumpZoneGeometry.center(sol)
        val r = JumpZoneGeometry.borderRadius(sol)
        val d = hypot((zone.x - c.x).toDouble(), (zone.y - c.y).toDouble())
        assertTrue(abs(d - r) < 2.0, "зона на границе: expected≈$r, got $d")
    }

    @Test
    fun `coincident systems do not produce NaN`() {
        val a = system("a", 1.0, 1.0)
        val b = system("b", 1.0, 1.0)
        val angle = JumpZoneGeometry.angleTowards(a, b)
        assertTrue(!angle.isNaN(), "одна точка карты не должна давать NaN")
        val zone = JumpZoneGeometry.pointOnBorder(a, angle)
        assertTrue(zone.x in 0..a.width && zone.y in 0..a.height)
    }

    // --- Приоритет данных ---

    @Test
    fun `explicit json coordinates win over computed ones`() {
        val sol = system("sol", 0.0, 0.0)
        val alpha = system("alpha_centauri", 4.0, 0.0)
        val manual = JumpPoint(
            id = "jp1",
            targetSystemId = "alpha_centauri",
            coordinates = Coordinates(10, 20),
            radius = 20,
            coordinatesExplicit = true,
        )

        val zone = JumpZoneGeometry.zoneCenter(sol, manual, alpha)
        assertEquals(Coordinates(10, 20), zone, "ручная раскладка не перетирается")
    }

    @Test
    fun `computed zone is used when json has no coordinates`() {
        val sol = system("sol", 0.0, 0.0)
        val alpha = system("alpha_centauri", 4.0, 0.0)
        val auto = JumpPoint(
            id = "jp1",
            targetSystemId = "alpha_centauri",
            coordinates = Coordinates(0, 0),
            radius = 20,
            coordinatesExplicit = false,
        )

        val zone = JumpZoneGeometry.zoneCenter(sol, auto, alpha)
        assertTrue(zone.x > sol.width / 2, "вычисленная зона справа, got $zone")
        assertTrue(zone != Coordinates(0, 0), "не осталась в нуле")
    }

    @Test
    fun `unknown target falls back to declared coordinates`() {
        val sol = system("sol", 0.0, 0.0)
        val auto = JumpPoint(
            id = "jp1",
            targetSystemId = "nowhere",
            coordinates = Coordinates(7, 8),
            radius = 20,
            coordinatesExplicit = false,
        )
        assertEquals(Coordinates(7, 8), JumpZoneGeometry.zoneCenter(sol, auto, null))
    }

    // --- Дуга ---

    @Test
    fun `point inside the arc is detected`() {
        val sol = system("sol", 0.0, 0.0)
        val zone = JumpZoneGeometry.pointOnBorder(sol, 0.0) // восток
        assertTrue(
            JumpZoneGeometry.isInsideArc(sol, 0.0, zone),
            "центр зоны обязан быть внутри своей дуги",
        )
    }

    @Test
    fun `opposite direction is outside the arc`() {
        val sol = system("sol", 0.0, 0.0)
        val opposite = JumpZoneGeometry.pointOnBorder(sol, Math.PI) // запад
        assertTrue(
            !JumpZoneGeometry.isInsideArc(sol, 0.0, opposite),
            "противоположная сторона не входит в дугу",
        )
    }

    @Test
    fun `arc width is respected at the boundary`() {
        val sol = system("sol", 0.0, 0.0)
        val outside = Math.toRadians(JumpZoneGeometry.ARC_HALF_WIDTH_DEGREES + 10.0)
        val point = JumpZoneGeometry.pointOnBorder(sol, outside)
        assertTrue(!JumpZoneGeometry.isInsideArc(sol, 0.0, point), "за пределами ±30°")
    }

    // --- Все шесть систем контента ---

    @Test
    fun `all content systems keep their zones within bounds`() {
        val systems = listOf(
            system("sol", 0.0, 0.0, jumpPoints = listOf(jp("alpha_centauri"), jp("sirius"), jp("ironhold"))),
            system("alpha_centauri", 4.0, 0.0, jumpPoints = listOf(jp("sol"), jp("tau_ceti"), jp("ironhold"))),
            system("sirius", 5.0, 2.0, jumpPoints = listOf(jp("sol"), jp("ironhold"))),
            system("ironhold", 8.0, 1.0, jumpPoints = listOf(jp("sol"), jp("alpha_centauri"), jp("sirius"), jp("blackwater"))),
            system("blackwater", 12.0, 0.5, jumpPoints = listOf(jp("ironhold"))),
            system("tau_ceti", 2.0, 5.0, jumpPoints = listOf(jp("alpha_centauri"))),
        ).associateBy { it.id }

        systems.values.forEach { sys ->
            assertTrue(
                JumpZoneGeometry.zonesWithinBounds(sys, systems),
                "зоны системы ${sys.id} должны лежать в пределах карты",
            )
        }
    }

    @Test
    fun `computed zones of all systems are pairwise distinct within a system`() {
        val systems = listOf(
            system("sol", 0.0, 0.0),
            system("alpha_centauri", 4.0, 0.0),
            system("sirius", 5.0, 2.0),
            system("ironhold", 8.0, 1.0),
        ).associateBy { it.id }
        val sol = systems.getValue("sol").copy(
            jumpPoints = listOf(
                jp("alpha_centauri", explicit = false),
                jp("sirius", explicit = false),
                jp("ironhold", explicit = false),
            ),
        )

        val zones = sol.jumpPoints.map {
            JumpZoneGeometry.zoneCenter(sol, it, systems[it.targetSystemId])
        }
        assertEquals(zones.size, zones.toSet().size, "три разных направления ⇒ три разных зоны, got $zones")
    }

    @Test
    fun `deterministic geometry - two calls give same zone`() {
        val sol = system("sol", 0.0, 0.0)
        val sirius = system("sirius", 5.0, 2.0)
        val a = JumpZoneGeometry.zoneCenter(sol, jp("sirius", explicit = false), sirius)
        val b = JumpZoneGeometry.zoneCenter(sol, jp("sirius", explicit = false), sirius)
        assertEquals(a, b)
    }

    private fun jp(target: String, explicit: Boolean = true) = JumpPoint(
        id = "jp_$target",
        targetSystemId = target,
        coordinates = if (explicit) Coordinates(500, 500) else Coordinates(0, 0),
        radius = 20,
        coordinatesExplicit = explicit,
    )
}
