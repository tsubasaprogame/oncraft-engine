package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * 3D-ROADMAP 2.2: число сегментов зависит от размера иконки.
 *
 * ## Зачем
 *
 * На 48dp двенадцать сегментов цилиндра дают кашу: линии сливаются
 * в пятно. На 96dp, наоборот, шесть сегментов читаются как гранёный
 * брусок. Поэтому детализация — параметр, а не константа.
 *
 * ## Главное свойство
 *
 * Грани считаются по тем же сегментам, что и вершины. Если детализация
 * меняет вершины, но не карты `ringSegments` / `sphereParts` /
 * `capsuleParts`, индексы граней уедут — молча.
 */
class HologramDetailTest {

    @Test
    fun `low detail uses fewer vertices than high`() {
        val coarse = wireModel(SlotType.ENGINE, tier = 1, detail = 8)
        val fine = wireModel(SlotType.ENGINE, tier = 1, detail = 14)

        assertTrue(
            coarse.vertices.size < fine.vertices.size,
            "Упрощённая модель должна быть легче: ${coarse.vertices.size} против ${fine.vertices.size}",
        )
    }

    @Test
    fun `default detail keeps the previous geometry`() {
        // Дефолт 12 — то, что было до появления параметра.
        val implicit = wireModel(SlotType.ENGINE, tier = 1)
        val explicit = wireModel(SlotType.ENGINE, tier = 1, detail = 12)

        assertEquals(implicit.vertices.size, explicit.vertices.size)
        assertEquals(implicit.faces.size, explicit.faces.size)
    }

    @Test
    fun `faces stay valid at every detail level`() {
        // Индексы граней обязаны попадать в вершины при любой детализации:
        // карты сегментов масштабируются вместе с примитивами.
        listOf(8, 10, 12, 14).forEach { detail ->
            listOf(SlotType.ENGINE, SlotType.SPECIAL, SlotType.REACTOR).forEach { type ->
                val model = wireModel(type, tier = 2, detail = detail)
                model.faces.forEach { face ->
                    face.vertices.forEach { v ->
                        assertTrue(
                            v in model.vertices.indices,
                            "$type detail=$detail: индекс $v вне ${model.vertices.size}",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `extreme detail is clamped`() {
        // Защита от мусора в параметре: слишком мелко и слишком крупно
        // зажимаются, а не роняют отрисовку.
        val tiny = wireModel(SlotType.REACTOR, tier = 1, detail = 1)
        val huge = wireModel(SlotType.REACTOR, tier = 1, detail = 999)

        assertTrue(tiny.vertices.isNotEmpty())
        assertTrue(huge.vertices.isNotEmpty())
    }
}
