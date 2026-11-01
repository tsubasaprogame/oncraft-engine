package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6: грани составных моделей.
 *
 * ## Главный риск
 *
 * Индекс вершины в грани должен попадать **в свою часть**, а не в чужую.
 * Сдвиг `base` считается тем же проходом, что у рёбер, но ошибка здесь
 * невидима: заливка просто ляжет на чужие вершины и рисунок станет
 * мусором без единого исключения.
 *
 * ## Почему явный список частей, а не признак «8 вершин»
 *
 * `plate()` тоже даёт восемь вершин, но его грани — шестиугольники.
 * Признак по размеру отличил бы не куб от куба, а совпадение по числу.
 */
class HologramCompositeFacesTest {

    @Test
    fun `cargo tier 1 has two cube parts`() {
        val model = wireModel(SlotType.CARGO, tier = 1)

        // Два куба по шесть граней.
        assertEquals(12, model.faces.size)
    }

    @Test
    fun `cargo faces grow with tier`() {
        assertEquals(12, wireModel(SlotType.CARGO, tier = 1).faces.size)
        assertEquals(18, wireModel(SlotType.CARGO, tier = 2).faces.size)
        assertEquals(24, wireModel(SlotType.CARGO, tier = 3).faces.size)
    }

    @Test
    fun `fuel tier 3 fills both blocks`() {
        // Куб-бак и дополнительный куб сверху: 12 граней.
        assertEquals(12, wireModel(SlotType.FUEL, tier = 3).faces.size)
        // У мк1 куб один.
        assertEquals(6, wireModel(SlotType.FUEL, tier = 1).faces.size)
    }

    @Test
    fun `every face index points inside the model`() {
        // Самая частая ошибка сдвига: индекс вылезает за пределы.
        listOf(SlotType.CARGO, SlotType.FUEL, SlotType.REACTOR, SlotType.LOCATOR).forEach { type ->
            (1..3).forEach { tier ->
                val model = wireModel(type, tier)
                model.faces.forEach { face ->
                    face.vertices.forEach { v ->
                        assertTrue(
                            v in model.vertices.indices,
                            "$type mk$tier: индекс $v вне модели (${model.vertices.size} вершин)",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `a face never spans two parts`() {
        // Куб — 8 вершин подряд. Грань из четырёх вершин обязана
        // лежать внутри одного восьмивершинного окна.
        listOf(SlotType.CARGO, SlotType.FUEL).forEach { type ->
            (1..3).forEach { tier ->
                val model = wireModel(type, tier)
                model.faces.forEach { face ->
                    val min = face.vertices.min()
                    val max = face.vertices.max()
                    assertTrue(
                        min / 8 == max / 8,
                        "$type mk$tier: грань $face пересекает границу частей",
                    )
                }
            }
        }
    }

    @Test
    fun `models without cubes have no faces`() {
        // Дрон теперь имеет грани: купол-сфера, сенсор и цилиндр
        // антиграва. Без граней остались модели, где только кольца
        // и спицы без толщины.
        assertTrue(wireModel(SlotType.SCANNER, tier = 1).faces.isEmpty())
    }
}
