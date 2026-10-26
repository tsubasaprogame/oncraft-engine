package org.oncraft.ui.desktop.theme

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Формула деформации каркаса.
 *
 * Тесты пишутся **до** визуальной проверки в sandbox: если математика
 * неверна, ползунки покажут красивую картинку, но перенести её в игру
 * будет нельзя — параметры окажутся привязаны к ошибке.
 */
class DeformationTest {

    private val cube = listOf(
        Vertex3D(-0.5f, -0.5f, -0.5f),
        Vertex3D(+0.5f, -0.5f, -0.5f),
        Vertex3D(-0.5f, +0.5f, -0.5f),
        Vertex3D(+0.5f, +0.5f, -0.5f),
        Vertex3D(-0.5f, -0.5f, +0.5f),
        Vertex3D(+0.5f, -0.5f, +0.5f),
        Vertex3D(-0.5f, +0.5f, +0.5f),
        Vertex3D(+0.5f, +0.5f, +0.5f),
    )

    @Test
    fun `zero amplitude returns vertices untouched`() {
        val result = deform(cube, time = 1.5f, amplitude = 0f, frequency = 3f, phase = 2f)
        assertEquals(cube, result)
    }

    @Test
    fun `empty input does not crash`() {
        val result = deform(emptyList(), 1f, 1f, 1f, 1f)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `time zero with zero phase gives zero offset`() {
        val result = deform(cube, time = 0f, amplitude = 1f, frequency = 3f, phase = 0f)
        // sin(0) = 0, значит смещения нет
        result.forEachIndexed { i, v ->
            assertEquals(cube[i].y, v.y, 1e-6f, "vertex $i must not move at t=0")
        }
    }

    @Test
    fun `only y changes - x and z are stable`() {
        val result = deform(cube, time = 0.7f, amplitude = 0.3f, frequency = 2f, phase = 4f)
        result.forEachIndexed { i, v ->
            assertEquals(cube[i].x, v.x, 1e-6f)
            assertEquals(cube[i].z, v.z, 1e-6f)
        }
    }

    @Test
    fun `offset matches the formula exactly`() {
        val amplitude = 0.25f
        val frequency = 3.3f
        val phase = 5f
        val time = 0.9f

        val result = deform(cube, time, amplitude, frequency, phase)

        result.forEachIndexed { i, v ->
            val expected = cube[i].y + sin(time * frequency + cube[i].x * phase) * amplitude
            assertEquals(expected, v.y, 1e-5f, "vertex $i")
        }
    }

    @Test
    fun `phase zero makes all vertices move in sync`() {
        val result = deform(cube, time = 0.4f, amplitude = 0.2f, frequency = 5f, phase = 0f)
        // при phase=0 аргумент синуса одинаков для всех вершин
        val firstDelta = result[0].y - cube[0].y
        result.forEachIndexed { i, v ->
            assertEquals(firstDelta, v.y - cube[i].y, 1e-5f, "vertex $i must move like vertex 0")
        }
    }

    @Test
    fun `large phase makes wave travel along x`() {
        val result = deform(cube, time = 0.6f, amplitude = 0.2f, frequency = 2f, phase = 8f)
        // nose (+0.5) и tail (-0.5) получают разный знак при phase=8
        val tailIndex = cube.indexOfFirst { it.x < 0f && it.z < 0f }
        val noseIndex = cube.indexOfFirst { it.x > 0f && it.z < 0f }
        val tailDelta = result[tailIndex].y - cube[tailIndex].y
        val noseDelta = result[noseIndex].y - cube[noseIndex].y
        assertTrue(
            abs(tailDelta - noseDelta) > 0.01f,
            "with phase=8 the wave must differ between tail ($tailDelta) and nose ($noseDelta)",
        )
    }

    // ── pivot ──────────────────────────────────────────────────────────

    @Test
    fun `root pivot keeps every vertex lever at one`() {
        listOf(-1f, -0.5f, 0f, 0.5f, 1f).forEach { x ->
            assertEquals(1f, DeformPivot.ROOT.leverAt(x), 1e-6f)
        }
    }

    @Test
    fun `nose pivot is stronger at nose than at tail`() {
        assertTrue(DeformPivot.NOSE.leverAt(0.5f) > DeformPivot.NOSE.leverAt(-0.5f))
        assertEquals(0f, DeformPivot.NOSE.leverAt(-0.5f), 1e-6f)
        assertEquals(1f, DeformPivot.NOSE.leverAt(0.5f), 1e-6f)
    }

    @Test
    fun `center pivot is strongest at middle and zero at ends`() {
        assertEquals(1f, DeformPivot.CENTER.leverAt(0f), 1e-6f)
        assertEquals(0f, DeformPivot.CENTER.leverAt(-0.5f), 1e-6f)
        assertEquals(0f, DeformPivot.CENTER.leverAt(0.5f), 1e-6f)
        assertTrue(DeformPivot.CENTER.leverAt(0.25f) > 0f)
    }

    @Test
    fun `tail pivot is opposite to nose`() {
        assertEquals(1f, DeformPivot.TAIL.leverAt(-0.5f), 1e-6f)
        assertEquals(0f, DeformPivot.TAIL.leverAt(0.5f), 1e-6f)
    }

    @Test
    fun `pivot scales the deformation`() {
        val time = 0.8f
        val amp = 0.3f
        val freq = 2f
        val phase = 3f

        val root = deform(cube, time, amp, freq, phase, DeformPivot.ROOT)
        val nose = deform(cube, time, amp, freq, phase, DeformPivot.NOSE)

        // У кормы (x=-0.5) nose-вариант не должен двигаться вовсе
        val tailIdx = cube.indexOfFirst { it.x < 0f && it.z < 0f }
        assertEquals(cube[tailIdx].y, nose[tailIdx].y, 1e-5f)

        // А у root — двигается
        val rootTailDelta = abs(root[tailIdx].y - cube[tailIdx].y)
        assertTrue(rootTailDelta > 0.001f, "root pivot must move the tail too")
    }

    @Test
    fun `deformation is deterministic for same input`() {
        val a = deform(cube, 1.234f, 0.2f, 3f, 4f, DeformPivot.CENTER)
        val b = deform(cube, 1.234f, 0.2f, 3f, 4f, DeformPivot.CENTER)
        assertEquals(a, b, "same inputs must give same result — replay depends on it")
    }

    @Test
    fun `amplitude scales linearly`() {
        val time = 0.5f
        val freq = 2f
        val phase = 3f

        val half = deform(cube, time, 0.1f, freq, phase)
        val full = deform(cube, time, 0.2f, freq, phase)

        cube.indices.forEach { i ->
            val halfDelta = half[i].y - cube[i].y
            val fullDelta = full[i].y - cube[i].y
            assertEquals(fullDelta, halfDelta * 2f, 1e-5f, "vertex $i must scale linearly")
        }
    }
}
