package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6: заливка граней голограммы.
 *
 * ## Почему на числах, а не на пикселях
 *
 * Пиксельные тесты анимированного контента флаки: мерцание меняет
 * `alpha` каждый кадр, абсолютные яркости несравнимы. Поэтому проверяется
 * **геометрия** — сколько граней выжило после culling и в каком порядке
 * они идут, — а до канваса доходит только «не падает и что-то рисует».
 *
 * ## Главное свойство
 *
 * У замкнутой выпуклой модели при любом повороте видна **ровно половина**
 * граней. Если видно все — culling не работает; если ни одной — знак
 * нормали перевёрнут (та самая ловушка, которую документ поймал).
 */
class HologramFacesTest {

    private val size = 96f

    // ── 1. Грани есть только там, где объявлены ──────────────────────────

    @Test
    fun `reactor mk1 carries six faces`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)
        assertEquals(6, model.faces.size, "У куба шесть граней")
    }

    @Test
    fun `all reactor tiers carry faces`() {
        // У всех тиров куб идёт первой частью (вершины 0..7),
        // дальше кольца — грани на них не ссылаются.
        listOf(1, 2, 3).forEach { tier ->
            val model = wireModel(SlotType.REACTOR, tier = tier)
            assertEquals(6, model.faces.size, "У реактора mk$tier шесть граней куба")
        }
    }

    @Test
    fun `weapon fills its cube body`() {
        // Корпус пушки — куб, он заливается; стволы и приклад — тоже кубы.
        val model = wireModel(SlotType.WEAPON, tier = 1)
        assertTrue(model.faces.isNotEmpty(), "У корпуса-куба есть грани")
    }

    // ── 2. Backface culling ──────────────────────────────────────────────

    @Test
    fun `culling keeps part of the faces and drops the rest`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)

        // «Ровно половина» — неверное ожидание: при повороте вокруг Y
        // боковые грани куба видны то ребром, то плоскостью, и число
        // видимых меняется. Честное утверждение — часть отсеяна,
        // часть осталась, и никогда не видны все шесть.
        listOf(0f, 0.5f, 1.2f, 2.7f, 4.1f).forEach { angle ->
            val frame = buildFrame(model, angleRad = angle, size = size)
            val visible = frame.faces.size

            assertTrue(visible in 1..5, "При угле $angle видно $visible граней")
            assertTrue(visible < 6, "При угле $angle видны все грани — culling не работает")
        }
    }

    @Test
    fun `models without cubes cull nothing`() {
        // Щит и двигатель собраны из цилиндров и колец — кубов нет.
        listOf(SlotType.SHIELD, SlotType.ENGINE).forEach { type ->
            val model = wireModel(type, tier = 1)
            val frame = buildFrame(model, angleRad = 1f, size = size)
            assertTrue(frame.faces.isEmpty(), "$type: граней быть не должно")
        }
    }

    // ── 3. Painter's algorithm ───────────────────────────────────────────

    @Test
    fun `faces are ordered far to near`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)
        val frame = buildFrame(model, angleRad = 0.7f, size = size)

        // Второй элемент пары — нормаль.z: чем больше, тем прямее
        // грань смотрит на камеру, тем она ближе.
        val depths = frame.faces.map { it.second }
        assertEquals(depths.sorted(), depths, "Ближние грани рисуются последними")
    }

    @Test
    fun `face polygons keep four points`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)
        val frame = buildFrame(model, angleRad = 0.3f, size = size)

        frame.faces.forEach { (points, _) ->
            assertEquals(4, points.size, "Грань куба — четыре точки")
        }
    }

    // ── 4. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `frame without faces still builds edges`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)
        val frame = buildFrame(model, angleRad = 0f, size = size)

        assertEquals(model.edges.size, frame.edges.size, "Рёбра не потерялись")
        assertTrue(frame.vertices.isNotEmpty())
    }
}
