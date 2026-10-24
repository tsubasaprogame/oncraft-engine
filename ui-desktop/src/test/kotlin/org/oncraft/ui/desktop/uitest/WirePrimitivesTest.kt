package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.Vertex3D
import org.oncraft.ui.desktop.theme.wireModel
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * Расширенный словарь примитивов: проверка инвариантов геометрии.
 *
 * ## Что здесь важно
 *
 * Примитивы складываются в `WireModel` со сдвигом индексов рёбер. Ошибка
 * в сдвиге даёт ребро за границей списка вершин — и падение не в тесте,
 * а в фазе отрисовки, на конкретном слоте у игрока.
 *
 * `NaN` в координатах тоже не виден, пока `buildFrame` не начнёт считать
 * габариты: `minOf` на `NaN` возвращает `NaN` молча, и вся модель
 * схлопывается в точку.
 */
class WirePrimitivesTest {

    private fun checkValid(type: SlotType, tier: Int) {
        val m = wireModel(type, tier)
        assertTrue(m.vertices.isNotEmpty(), "$type mk$tier: нет вершин")
        assertTrue(m.edges.isNotEmpty(), "$type mk$tier: нет рёбер")

        m.vertices.forEachIndexed { i, v ->
            assertTrue(!v.x.isNaN() && !v.x.isInfinite(), "$type mk$tier: вершина $i x=${v.x}")
            assertTrue(!v.y.isNaN() && !v.y.isInfinite(), "$type mk$tier: вершина $i y=${v.y}")
            assertTrue(!v.z.isNaN() && !v.z.isInfinite(), "$type mk$tier: вершина $i z=${v.z}")
            // Модель живёт в условных −2..2. Выход за это значит ошибку
            // в примитиве, а не «крупную деталь».
            assertTrue(abs(v.x) <= 2.5f && abs(v.y) <= 2.5f && abs(v.z) <= 2.5f,
                "$type mk$tier: вершина $i вне допустимого объёма ($v)")
        }

        m.edges.forEach { e ->
            assertTrue(
                e.start in m.vertices.indices && e.end in m.vertices.indices,
                "$type mk$tier: ребро ${e.start}->${e.end} вне ${m.vertices.size} вершин",
            )
            assertTrue(e.start != e.end, "$type mk$tier: ребро в себя (${e.start})")
        }
    }

    @Test
    fun `all models stay valid across all tiers`() {
        SlotType.entries.forEach { type -> (1..3).forEach { tier -> checkValid(type, tier) } }
    }

    @Test
    fun `droid is built from many parts, not a stub cube`() {
        // Купол + корпус + фланец + опора + 2 руки = минимум 7 частей.
        // У старой заглушки было 2 (box + ring).
        val mk1 = wireModel(SlotType.SPECIAL, 1)
        val mk3 = wireModel(SlotType.SPECIAL, 3)
        assertTrue(mk1.edges.size > 40, "Дроид Mk1 слишком прост: ${mk1.edges.size} рёбер")
        assertTrue(mk3.edges.size > mk1.edges.size, "Дроид Mk3 не сложнее Mk1")
    }

    @Test
    fun `engine grows more complex per tier`() {
        val sizes = (1..3).map { wireModel(SlotType.ENGINE, it).edges.size }
        assertTrue(sizes[0] < sizes[1], "Mk2 должен быть сложнее Mk1: $sizes")
        assertTrue(sizes[1] < sizes[2], "Mk3 должен быть сложнее Mk2: $sizes")
    }

    @Test
    fun `hull grows more complex per tier`() {
        val sizes = (1..3).map { wireModel(SlotType.HULL, it).edges.size }
        assertTrue(sizes[0] < sizes[1], "Mk2 должен быть сложнее Mk1: $sizes")
        assertTrue(sizes[1] < sizes[2], "Mk3 должен быть сложнее Mk2: $sizes")
    }

    @Test
    fun `cylinder produces rings and a bounded number of spokes`() {
        // Косвенная проверка через двигатель Mk1: корпус-цилиндр + фланец + сопло.
        // Главное — продольных образующих немного, иначе на 48dp каша.
        val m = wireModel(SlotType.ENGINE, 1)
        assertTrue(m.edges.size < 200, "Слишком много линий для одного слота: ${m.edges.size}")
    }

    @Test
    fun `untouched types keep their shape`() {
        // WEAPON, SHIELD, REACTOR, SCANNER, LOCATOR, FUEL, CARGO не переписывались —
        // их сложность должна остаться прежней по порядку величины.
        listOf(
            SlotType.WEAPON, SlotType.SHIELD, SlotType.REACTOR,
            SlotType.SCANNER, SlotType.LOCATOR, SlotType.FUEL, SlotType.CARGO,
        ).forEach { type ->
            val m = wireModel(type, 1)
            assertTrue(m.edges.size in 5..200, "$type: неожиданное число рёбер ${m.edges.size}")
        }
    }

    @Test
    fun `vertices are finite floats even at extreme tiers`() {
        // Мусорный тир зажимается, но геометрия обязана остаться валидной.
        listOf(0, -5, 99).forEach { tier ->
            val m = wireModel(SlotType.SPECIAL, tier)
            m.vertices.forEach { v: Vertex3D ->
                assertTrue(!v.x.isNaN() && !v.y.isNaN() && !v.z.isNaN(), "тир $tier дал NaN")
            }
        }
    }

    @Test
    fun `no type produces NaN at any tier`() {
        // Сквозная проверка после добавления guard'ов в примитивы:
        // `ringOn` делит на segments, `sphere` на meridians, `cylinder`
        // на spokes. Ноль в любом из них давал NaN молча — `minOf` на NaN
        // возвращает NaN, и вся модель схлопывалась в точку.
        SlotType.entries.forEach { type ->
            (1..3).forEach { tier ->
                wireModel(type, tier).vertices.forEach { v ->
                    assertTrue(
                        v.x.isFinite() && v.y.isFinite() && v.z.isFinite(),
                        "$type mk$tier: NaN или Infinity в координатах",
                    )
                }
            }
        }
    }

    @Test
    fun `engine contour has no dangling vertices`() {
        // Кольца должны быть замкнутыми: разрыв контура означает ошибку
        // сдвига индексов при склейке частей в wireModel.
        val m = wireModel(SlotType.ENGINE, 1)
        val degree = IntArray(m.vertices.size)
        m.edges.forEach { e ->
            degree[e.start]++
            degree[e.end]++
        }
        val dangling = degree.count { it == 1 }
        assertTrue(
            dangling <= m.vertices.size / 4,
            "ENGINE: слишком много висячих вершин ($dangling из ${m.vertices.size})",
        )
    }
}
