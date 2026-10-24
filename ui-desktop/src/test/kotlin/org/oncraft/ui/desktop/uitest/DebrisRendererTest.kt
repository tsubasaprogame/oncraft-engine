package org.oncraft.ui.desktop.uitest

import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.render.DebrisLod
import org.oncraft.ui.desktop.render.debrisGlow
import org.oncraft.ui.desktop.render.debrisLodFor
import org.oncraft.ui.desktop.theme.buildFrame
import org.oncraft.ui.desktop.theme.wireModel
import org.junit.jupiter.api.Test
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Обломки: LOD, детерминированное вращение, пульсация.
 *
 * Отдельно проверяется, что все типы слотов дают валидный каркас —
 * обломок создаётся из любого выпавшего модуля.
 */
class DebrisRendererTest {

    @Test
    fun `debris lod uses a nearer threshold than ships`() {
        // Обломок мельче корабля — силуэт теряется раньше.
        assertEquals(DebrisLod.FRAME, debrisLodFor(399f))
        assertEquals(DebrisLod.DOT, debrisLodFor(401f))
    }

    @Test
    fun `rotation is derived from tick and is deterministic`() {
        fun frameAt(tick: Long) = buildFrame(
            wireModel(SlotType.WEAPON, 1),
            angleRad = ((tick % 720L) / 720f * (2.0 * Math.PI)).toFloat(),
            size = 40f,
        )
        val a = frameAt(100L)
        val b = frameAt(100L)
        assertEquals(a.edges, b.edges, "один тик дал разные каркасы")

        val c = frameAt(300L)
        assertTrue(a.edges != c.edges, "вращение не зависит от тика")
    }

    @Test
    fun `every slot type produces a valid debris frame`() {
        for (type in SlotType.entries) {
            val model = wireModel(type, 2)
            assertTrue(model.vertices.isNotEmpty(), "$type: пустой меш")
            assertTrue(model.edges.isNotEmpty(), "$type: нет рёбер")
            val frame = buildFrame(model, angleRad = 0.7f, size = 40f)
            for ((a, b) in frame.edges) {
                assertTrue(a.x.isFinite() && a.y.isFinite(), "$type: NaN в вершине")
                assertTrue(b.x.isFinite() && b.y.isFinite(), "$type: NaN в конце ребра")
            }
        }
    }

    @Test
    fun `glow pulses within a sane range`() {
        val base = Color(0xFF3FD8FF)
        val samples = (0L until 180L step 10L).map { debrisGlow(it, base).alpha }
        val min = samples.min()
        val max = samples.max()
        assertTrue(max <= base.alpha, "пульсация превысила базовую альфу")
        assertTrue(max - min > 0.05f, "пульсации нет: разброс ${max - min}")
        assertTrue(min > 0f, "обломок полностью погас")
    }

    @Test
    fun `glow is deterministic for the same tick`() {
        val base = Color(0xFF3FD8FF)
        val a = debrisGlow(42L, base).alpha
        val b = debrisGlow(42L, base).alpha
        assertTrue(abs(a - b) < 1e-6f, "пульсация зависит от чего-то кроме тика")
    }
}
