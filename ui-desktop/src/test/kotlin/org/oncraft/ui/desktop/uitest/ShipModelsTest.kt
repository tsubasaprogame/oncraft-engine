package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.theme.bomberModel
import org.oncraft.ui.desktop.theme.detailForIconSize
import org.oncraft.ui.desktop.theme.interceptorModel
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Корабли из примитивов `Wire3D` — истребитель и бомбардировщик.
 *
 * Проверяем не красоту, а **валидность геометрии**: битый индекс ребра
 * рисует линию в пустоту, и заметить это на 96dp невозможно —
 * модель просто выглядит «чуть неправильно».
 */
class ShipModelsTest {

    private val ships = listOf(
        "interceptor" to interceptorModel(),
        "bomber" to bomberModel(),
    )

    @Test
    fun `ship models are not empty`() {
        ships.forEach { (name, model) ->
            assertTrue(model.vertices.size > 40, "$name: слишком мало вершин (${model.vertices.size})")
            assertTrue(model.edges.size > 40, "$name: слишком мало рёбер (${model.edges.size})")
        }
    }

    @Test
    fun `all edge indexes are inside the model`() {
        ships.forEach { (name, model) ->
            model.edges.forEach { e ->
                assertTrue(
                    e.start in model.vertices.indices && e.end in model.vertices.indices,
                    "$name: ребро ${e.start}->${e.end} выходит за ${model.vertices.size} вершин",
                )
            }
        }
    }

    @Test
    fun `no edge points to itself`() {
        // Ребро с одинаковыми концами — нулевая линия: невидима, но занимает вызов.
        ships.forEach { (name, model) ->
            assertTrue(model.edges.none { it.start == it.end }, "$name: есть вырожденное ребро")
        }
    }

    @Test
    fun `ships are roughly symmetric in X`() {
        // Оба корабля должны быть симметричны: иначе силуэт читается как «кривой»,
        // а это самый заметный дефект на маленькой иконке.
        ships.forEach { (name, model) ->
            val maxX = model.vertices.maxOf { it.x }
            val minX = model.vertices.minOf { it.x }
            assertTrue(
                kotlin.math.abs(maxX + minX) < 0.35f,
                "$name: несимметричен по X (min=$minX, max=$maxX)",
            )
        }
    }

    @Test
    fun `detail changes vertex count`() {
        // Число сегментов должно реально влиять на геометрию.
        val coarse = interceptorModel(detail = 8)
        val fine = interceptorModel(detail = 14)
        assertTrue(fine.vertices.size > coarse.vertices.size, "detail не влияет на истребитель")

        val coarseBomber = bomberModel(detail = 8)
        val fineBomber = bomberModel(detail = 14)
        assertTrue(fineBomber.vertices.size > coarseBomber.vertices.size, "detail не влияет на бомбер")
    }

    @Test
    fun `detail for icon size is monotonic`() {
        assertTrue(detailForIconSize(40f) < detailForIconSize(70f))
        assertTrue(detailForIconSize(70f) < detailForIconSize(96f))
        assertEquals(20, detailForIconSize(96f))
    }

    @Test
    fun `ships carry faces so the fill is visible`() {
        // Главный дефект до этой правки: mergeShip собирал только вершины
        // и рёбра, поэтому заливки у кораблей не было вообще —
        // ни одной грани.
        ships.forEach { (name, model) ->
            assertTrue(model.faces.isNotEmpty(), "$name: граней нет — заливка не рисуется")
        }
    }

    @Test
    fun `ship face indexes stay inside the model`() {
        // Сдвиг индексов при склейке частей — самое хрупкое место:
        // ошибка даёт заливку по чужим вершинам без исключения.
        ships.forEach { (name, model) ->
            model.faces.forEach { f ->
                f.vertices.forEach { v ->
                    assertTrue(
                        v in model.vertices.indices,
                        "$name: индекс грани $v вышел за ${model.vertices.size} вершин",
                    )
                }
            }
        }
    }

    @Test
    fun `interceptor wings are longer than wide`() {
        // Крыло самолёта вытянуто вдоль корпуса, а не торчит в стороны.
        // До правки было наоборот — читалось как лопата по бокам.
        val wings = interceptorModel().faces
        assertTrue(wings.isNotEmpty(), "у истребителя нет граней")
        val maxZ = interceptorModel().vertices.maxOf { it.z }
        val minZ = interceptorModel().vertices.minOf { it.z }
        val maxX = interceptorModel().vertices.maxOf { it.x }
        assertTrue(maxZ - minZ > maxX * 1.2f, "силуэт шире, чем длиннее — крылья в стороны")
    }

    @Test
    fun `wings carry faces so the fill covers them`() {
        // До `plateFaces()` крылья были чистым каркасом: грани были только
        // у кубов и цилиндров. На референсе крыло — самая крупная плоская
        // часть силуэта, и без заливки корабль читался решёткой.
        //
        // Косвенная проверка: каждая крылатая часть добавляет 6 боковых
        // квадов + 2 шестиугольника = 8 граней. Истребитель имеет два крыла,
        // поэтому разница с бомбером (тоже два) не показательна —
        // проверяем абсолютный признак: у модели есть грани с нормалью по `y`,
        // которые может дать только плита (верх и низ крыла).
        ships.forEach { (name, model) ->
            val topBottom = model.faces.count { f ->
                kotlin.math.abs(f.normal.y) > 0.9f
            }
            assertTrue(
                topBottom >= 4,
                "$name: только $topBottom граней смотрят вверх/вниз — крылья не залиты",
            )
        }
    }

    @Test
    fun `plate faces stay inside the model`() {
        // Сдвиг индексов при склейке — самое хрупкое место: ошибка даёт
        // заливку по чужим вершинам без исключения.
        ships.forEach { (name, model) ->
            model.faces.forEach { f ->
                f.vertices.forEach { v ->
                    assertTrue(
                        v in model.vertices.indices,
                        "$name: индекс грани $v вышел за ${model.vertices.size} вершин",
                    )
                }
            }
        }
    }

    @Test
    fun `both ships differ from each other`() {
        // Защита от копипасты: если модели случайно одинаковые, стенд
        // покажет один и тот же корабль под двумя кнопками.
        val a = interceptorModel()
        val b = bomberModel()
        assertTrue(a.vertices.size != b.vertices.size, "модели совпали по числу вершин")
    }

    @Test
    fun `wings are mirrored not copied`() {
        // Симптом «два левых крыла»: форма плиты асимметрична по X (срез только
        // с одной стороны), и без `mirrorX = true` оба крыла смотрят одинаково.
        //
        // Проверяем попарно: для КАЖДОЙ вершины модели должна найтись зеркальная
        // по X с теми же `y` и `z`. Без порогов по стороне — иначе вершины
        // у самой оси (двигатели в `cx = ±0.15` при радиусе `0.11`) теряются
        // из обеих выборок и тест начинает врать.
        ships.forEach { (name, model) ->
            model.vertices.forEach { v ->
                val mirrorFound = model.vertices.any { p ->
                    kotlin.math.abs(p.x + v.x) < 0.001f &&
                        kotlin.math.abs(p.z - v.z) < 0.001f &&
                        kotlin.math.abs(p.y - v.y) < 0.001f
                }
                assertTrue(
                    mirrorFound,
                    "$name: у вершины (${v.x}, ${v.y}, ${v.z}) нет зеркальной — крылья скопированы, а не отражены",
                )
            }
        }
    }
}
