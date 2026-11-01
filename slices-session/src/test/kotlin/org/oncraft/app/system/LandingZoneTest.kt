package org.oncraft.app.system

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Посадка в любую точку ленд-зоны (решение владельца 2026-10-25).
 *
 * Раньше `canLand` проверял расстояние до **центра** планеты, а автопилот
 * вёл в центр: кликнув сбоку, игрок объезжал планету по кругу и садился
 * всё равно в центр.
 *
 * Здесь проверяется, что зона — вся окружность радиуса визуального размера,
 * и что ближайшая точка посадки лежит на её границе со стороны корабля.
 *
 * Числа радиуса не хардкодятся в тестах: они берутся из самого объекта
 * планеты, чтобы изменение рендера не ломало логику посадки.
 */
class LandingZoneTest {

    private val planetRadius = 100
    private val planetX = 500
    private val planetY = 500

    /** Тот же закон, что в рендере: `radius * 0.52 + 2`, минимум 8. */
    private fun visualRadius(radius: Int): Double =
        (radius * 0.52f + 2f).coerceAtLeast(8f).toDouble()

    private fun mapWithPlanet() = StarSystem(
        id = "test_sys",
        name = "Test",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 2000,
        height = 2000,
        planets = listOf(
            Planet(
                id = "p1",
                name = "Planet",
                radius = planetRadius,
                coordinates = Coordinates(planetX, planetY),
            )
        ),
    )

    private fun playerAt(x: Int, y: Int): ShipInSpace = ShipInSpace(
        shipId = "player",
        ship = ShipInstance(id = "player", templateId = "tpl", name = "player"),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        controller = ControllerType.PLAYER_MANUAL,
    )

    private fun session(playerX: Int, playerY: Int): SystemSession {
        val state = SystemState(
            systemId = "test_sys",
            ships = mapOf("player" to playerAt(playerX, playerY)),
        )
        return SystemSession(mapWithPlanet(), "player", state)
    }

    // --- Посадка с четырёх сторон ---

    @Test
    @DisplayName("посадка работает с севера зоны")
    fun `landing from north`() {
        val r = visualRadius(planetRadius)
        val s = session(planetX, (planetY - r).toInt())
        assertTrue(s.canLand("p1"), "точка на границе с севера должна быть валидной")
    }

    @Test
    @DisplayName("посадка работает с востока зоны")
    fun `landing from east`() {
        val r = visualRadius(planetRadius)
        val s = session((planetX + r).toInt(), planetY)
        assertTrue(s.canLand("p1"))
    }

    @Test
    @DisplayName("посадка работает с юга зоны")
    fun `landing from south`() {
        val r = visualRadius(planetRadius)
        val s = session(planetX, (planetY + r).toInt())
        assertTrue(s.canLand("p1"))
    }

    @Test
    @DisplayName("посадка работает с запада зоны")
    fun `landing from west`() {
        val r = visualRadius(planetRadius)
        val s = session((planetX - r).toInt(), planetY)
        assertTrue(s.canLand("p1"))
    }

    @Test
    @DisplayName("посадка запрещена за пределами зоны")
    fun `landing denied outside zone`() {
        val r = visualRadius(planetRadius)
        // На 30 единиц дальше границы — уже космос.
        val s = session((planetX + r + 30).toInt(), planetY)
        assertTrue(!s.canLand("p1"), "за зоной садиться нельзя")
    }

    @Test
    @DisplayName("посадка в центре тоже работает")
    fun `landing at centre works`() {
        val s = session(planetX, planetY)
        assertTrue(s.canLand("p1"), "центр — частный случай зоны")
    }

    // --- Ближайшая точка посадки ---

    @Test
    @DisplayName("ближайшая точка лежит ВНУТРИ зоны, а не на границе")
    fun `nearest point is inside the zone, not on its border`() {
        val r = visualRadius(planetRadius)
        val farX = (planetX + r * 4).toInt()
        val s = session(farX, planetY)

        val point = s.nearestLandingPoint("p1")
        assertNotNull(point, "точка должна быть найдена")

        val dist = kotlin.math.sqrt(
            ((point.x - planetX) * (point.x - planetX) + (point.y - planetY) * (point.y - planetY)).toDouble()
        )
        // 2026-10-26: точка — на доле радиуса (0.6), то есть заведомо ВНУТРИ —
        // иначе автопилот останавливался на границе и `canLand`
        // не срабатывал из-за округления координат.
        assertTrue(
            dist <= r - 1.0,
            "точка должна лежать ВНУТРИ зоны, dist=$dist r=$r",
        )
        assertTrue(dist > r * 0.4, "точка не должна быть в самом центре, dist=$dist")
    }

    @Test
    @DisplayName("корабль вне зоны: точка смещена в сторону корабля")
    fun `nearest point faces the ship`() {
        val s = session(planetX + 400, planetY)
        val point = s.nearestLandingPoint("p1")
        assertNotNull(point)
        assertTrue(point.x > planetX, "корабль справа — точка тоже справа от центра")
    }

    @Test
    @DisplayName("корабль внутри зоны: садимся на месте")
    fun `ship inside zone lands in place`() {
        val s = session(planetX + 10, planetY + 5)
        val point = s.nearestLandingPoint("p1")
        assertNotNull(point)
        assertEquals(planetX + 10, point.x)
        assertEquals(planetY + 5, point.y)
    }

    @Test
    @DisplayName("для несуществующей цели точки нет")
    fun `unknown target returns null`() {
        val s = session(0, 0)
        assertNull(s.nearestLandingPoint("nope"))
    }

    // --- Луна ---

    @Test
    @DisplayName("посадка на луну не сломана")
    fun `landing on moon still works`() {
        val moonRadius = 20
        val moonVisual = (moonRadius * 1.2f + 2f).coerceAtLeast(5f).toDouble()
        val moon = Moon(
            id = "m1", name = "Moon", radius = moonRadius,
        )
        val map = StarSystem(
            id = "test_sys", name = "Test", description = "", starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 2000, height = 2000,
            planets = listOf(
                Planet(
                    id = "p1", name = "P", radius = planetRadius,
                    coordinates = Coordinates(planetX, planetY),
                    moons = listOf(moon),
                )
            ),
        )
        val planet = map.findPlanet("p1")!!
        val moonPos = planet.positionOfMoonFloat(moon, 0L)

        // Рядом с луной — можно.
        val nearState = SystemState(
            systemId = "test_sys",
            ships = mapOf(
                "player" to playerAt(
                    (moonPos.first + moonVisual - 1).toInt(),
                    moonPos.second.toInt(),
                )
            ),
        )
        assertTrue(SystemSession(map, "player", nearState).canLand("m1"), "рядом с луной садиться можно")

        // Далеко — нельзя.
        val farState = SystemState(
            systemId = "test_sys",
            ships = mapOf(
                "player" to playerAt(
                    (moonPos.first + moonVisual + 50).toInt(),
                    moonPos.second.toInt(),
                )
            ),
        )
        assertTrue(!SystemSession(map, "player", farState).canLand("m1"), "далеко от луны — нельзя")
    }

    @Test
    @DisplayName("подлёт монотонно приближается к цели")
    fun `approach is monotonic`() {
        val r = visualRadius(planetRadius)
        val startX = (planetX + r * 6).toInt()
        var s = session(startX, planetY)
        val target = s.nearestLandingPoint("p1")
        assertNotNull(target)

        // Ставим автопилот в точку посадки и гоняем тики.
        s.setAutopilotTarget(target)
        var prevDist = distanceTo(s.playerShip()!!.positionFloat, target)
        var sawProgress = false
        repeat(400) {
            s.tick(1)
            val ship = s.playerShip() ?: return@repeat
            val d = distanceTo(ship.positionFloat, target)
            // Не должно быть откатов назад (допуск на инерцию 3 единицы).
            assertTrue(
                d <= prevDist + 3.0,
                "расстояние до цели не должно расти скачком: было $prevDist, стало $d",
            )
            if (d < prevDist - 0.5) sawProgress = true
            prevDist = d
        }
        assertTrue(sawProgress, "корабль должен приближаться, а не стоять")
        assertTrue(prevDist < 8.0, "за 400 тиков автопилот обязан доехать, осталось $prevDist")
    }

    private fun distanceTo(p: Pair<Float, Float>, c: Coordinates): Double {
        val dx = p.first - c.x
        val dy = p.second - c.y
        return kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
    }
}
