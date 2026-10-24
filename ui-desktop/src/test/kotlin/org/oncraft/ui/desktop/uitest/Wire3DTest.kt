package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.Edge
import org.oncraft.ui.desktop.theme.Vertex3D
import org.oncraft.ui.desktop.theme.WireModel
import org.oncraft.ui.desktop.theme.buildFrame
import org.oncraft.ui.desktop.theme.project
import org.oncraft.ui.desktop.theme.rotateY
import org.oncraft.ui.desktop.theme.wireModel
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Математика мини-3D движка голограмм.
 *
 * Отдельно от UI: вращение и перспектива проверяются чистыми числами,
 * без канваса и без мерцания (которое делало пиксельные тесты флаки).
 */
class Wire3DTest {

    @Test
    fun `rotate by 90 degrees swaps x and z`() {
        val v = Vertex3D(1f, 0f, 0f)
        val r = rotateY(v, (Math.PI / 2).toFloat())
        // x' = x·cos − z·sin = 0, z' = x·sin + z·cos = 1
        assertEquals(0f, r.x, 1e-4f)
        assertEquals(1f, r.z, 1e-4f)
        assertEquals(0f, r.y, 1e-4f)
    }

    @Test
    fun `rotation preserves y`() {
        val v = Vertex3D(0.4f, 0.7f, -0.2f)
        assertTrue(abs(rotateY(v, 1.1f).y - v.y) < 1e-5f)
    }

    @Test
    fun `rotation preserves distance from axis`() {
        val v = Vertex3D(0.6f, 0f, 0.8f)
        val r = rotateY(v, 0.9f)
        // Круг вращения: длина в плоскости XZ неизменна.
        val before = v.x * v.x + v.z * v.z
        val after = r.x * r.x + r.z * r.z
        assertTrue(abs(before - after) < 1e-4f)
    }

    @Test
    fun `closer vertex is projected larger`() {
        val near = project(Vertex3D(1f, 0f, 1f), cameraDistance = 3.2f)
        val far = project(Vertex3D(1f, 0f, -1f), cameraDistance = 3.2f)
        assertTrue(near.x > far.x, "Ближняя вершина должна быть дальше от центра: ${near.x} vs ${far.x}")
    }

    @Test
    fun `screen y is inverted`() {
        // Модель смотрит вверх по y, на экране — вниз.
        val p = project(Vertex3D(0f, 1f, 0f), cameraDistance = 3.2f)
        assertTrue(p.y < 0f, "Верх модели должен уходить вверх по экрану: ${p.y}")
    }

    @Test
    fun `model is centred and fits the square`() {
        val model = WireModel(
            vertices = listOf(
                Vertex3D(-1f, -1f, 0f),
                Vertex3D(1f, 1f, 0f),
            ),
            edges = listOf(Edge(0, 1)),
        )
        val frame = buildFrame(model, angleRad = 0f, size = 100f, inset = 0.10f)
        val (a, b) = frame.edges.single()
        // Вписано в 80% от 100 = 80px по большей оси.
        val spanX = abs(b.x - a.x)
        val spanY = abs(b.y - a.y)
        assertTrue(spanX <= 80.5f && spanY <= 80.5f, "Не влезло: $spanX x $spanY")
        // Центр кадра — центр модели.
        val cx = (a.x + b.x) / 2f
        val cy = (a.y + b.y) / 2f
        assertTrue(abs(cx - 50f) < 1f && abs(cy - 50f) < 1f, "Не отцентровано: $cx, $cy")
    }

    @Test
    fun `rotation changes the frame`() {
        val model = wireModel(SlotType.WEAPON)
        val idle = buildFrame(model, 0f, 100f)
        val turned = buildFrame(model, Math.toRadians(45.0).toFloat(), 100f)

        val differ = idle.edges.indices.any { i ->
            abs(idle.edges[i].first.x - turned.edges[i].first.x) > 0.5f ||
                abs(idle.edges[i].second.y - turned.edges[i].second.y) > 0.5f
        }
        assertTrue(differ, "Поворот не меняет проекцию — 3D не работает")
    }

    @Test
    fun `frame exposes vertices and bounds for blueprint details`() {
        val model = wireModel(SlotType.ENGINE)
        val frame = buildFrame(model, 0f, 100f, inset = 0.10f)

        // Детали чертежа (узлы, размерные линии) берут вершины и габариты
        // из кадра, а не пересчитывают их заново.
        assertTrue(frame.vertices.isNotEmpty(), "Нет вершин для узлов чертежа")
        assertTrue(frame.maxX > frame.minX, "Габарит по X вырожден")
        assertTrue(frame.maxY > frame.minY, "Габарит по Y вырожден")
        // Габариты должны совпадать с фактическим разбросом вершин.
        assertTrue(abs(frame.minX - frame.vertices.minOf { it.x }) < 0.01f)
        assertTrue(abs(frame.maxY - frame.vertices.maxOf { it.y }) < 0.01f)
        // Центр кадра — внутри габарита.
        assertTrue(frame.centerX in frame.minX..frame.maxX)
        assertTrue(frame.centerY in frame.minY..frame.maxY)
    }

    @Test
    fun `every slot type has a non-empty wireframe`() {
        SlotType.entries.forEach { type ->
            val m = wireModel(type)
            assertTrue(m.vertices.size >= 8, "$type: вершин ${m.vertices.size}")
            assertTrue(m.edges.isNotEmpty(), "$type: нет рёбер")
            // Каждое ребро ссылается на существующую вершину.
            m.edges.forEach { e ->
                assertTrue(e.start < m.vertices.size && e.end < m.vertices.size, "$type: битое ребро")
            }
        }
    }

    @Test
    fun `distinct types have distinct geometry`() {
        val signatures = SlotType.entries.map { type ->
            val m = wireModel(type)
            "${m.vertices.size}:${m.edges.size}"
        }
        assertTrue(signatures.toSet().size >= 5, "Слишком мало уникальных моделей: $signatures")
    }
}
