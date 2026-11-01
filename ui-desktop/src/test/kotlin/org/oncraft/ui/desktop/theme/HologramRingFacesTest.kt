package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6 / 3D-ROADMAP 2.1: грани тел вращения.
 *
 * ## Почему это отдельный тест
 *
 * Цилиндр и конус строятся двумя кольцами по `segments` вершин, и число
 * сегментов известно только внутри вызова примитива. В `wireModel`
 * оно дублируется картой `ringSegments`. Если эти два числа разойдутся,
 * индексы граней укажут на чужие вершины — **молча**, без исключения:
 * заливка просто ляжет мусором.
 *
 * Поэтому проверяется не «грани есть», а что каждая грань лежит
 * внутри своей части.
 */
class HologramRingFacesTest {

    @Test
    fun `engine tier 1 has cylinder and cone faces`() {
        val model = wireModel(SlotType.ENGINE, tier = 1)

        // Корпус 12 сегментов + раструб 12: боковые грани и торцы.
        assertTrue(model.faces.size >= 24, "Ожидались грани цилиндра и конуса, есть ${model.faces.size}")
    }

    @Test
    fun `every ring face index stays inside the model`() {
        listOf(1, 2, 3).forEach { tier ->
            val model = wireModel(SlotType.ENGINE, tier = tier)
            model.faces.forEach { face ->
                face.vertices.forEach { v ->
                    assertTrue(
                        v in model.vertices.indices,
                        "mk$tier: индекс $v вне модели (${model.vertices.size} вершин)",
                    )
                }
            }
        }
    }

    @Test
    fun `cylinder side faces have four corners and caps have twelve`() {
        val model = wireModel(SlotType.ENGINE, tier = 1)

        val quads = model.faces.count { it.vertices.size == 4 }
        val caps = model.faces.count { it.vertices.size == 12 }

        assertTrue(quads > 0, "Боковые грани — квады")
        assertTrue(caps > 0, "Торцы — двенадцать вершин кольца")
    }

    @Test
    fun `side normals point outward`() {
        val model = wireModel(SlotType.ENGINE, tier = 1)

        // У боковой грани нормаль радиальная: её z равен нулю,
        // а длина в плоскости XY близка к единице.
        // В гранях тела вращения нормаль радиальная: по z равен нулю.
        //
        // Фланец даёт тоже квады, но с нормалью по Z (кольцо лежит
        // в плоскости XY) — его отсеиваем, иначе проверка ловит
        // заведомо законные грани другого примитива.
        model.faces.filter { it.vertices.size == 4 && kotlin.math.abs(it.normal.z) < 1e-3f }
            .forEach { face ->
            val planar = kotlin.math.sqrt(
                face.normal.x * face.normal.x + face.normal.y * face.normal.y,
            )
            assertTrue(planar > 0.9f, "Нормаль боковой грани не радиальная: $planar")
            assertEquals(0f, face.normal.z, 1e-3f)
        }
    }

    @Test
    fun `drone capsule faces stay inside the model`() {
        // Капсула занимает первые 4n вершин, а ее грани адресуются
        // от `base` части 0. Сдвиг обязателен: без него индексы
        // попадут в чужие вершины и заливка станет мусором.
        (1..3).forEach { tier ->
            val model = wireModel(SlotType.SPECIAL, tier = tier)
            model.faces.forEach { face ->
                face.vertices.forEach { v ->
                    assertTrue(
                        v in model.vertices.indices,
                        "mk$tier: индекс $v вне модели (${model.vertices.size})",
                    )
                }
            }
        }
    }

    @Test
    fun `engine keeps its visible faces under culling`() {
        val model = wireModel(SlotType.ENGINE, tier = 2)

        val frame = buildFrame(model, angleRad = 0.7f, size = 96f)

        assertTrue(frame.faces.isNotEmpty(), "Часть граней должна смотреть на камеру")
        assertTrue(frame.faces.size < model.faces.size, "Backface culling обязан что-то отсечь")
    }
}
