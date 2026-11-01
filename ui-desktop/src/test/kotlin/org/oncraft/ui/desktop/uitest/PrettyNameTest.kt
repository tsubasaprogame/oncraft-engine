package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.market.prettyName
import kotlin.test.assertEquals

/**
 * Идентификатор шаблона — техническая строка, в тултипе нужен человеческий вид.
 *
 * Без преобразования игрок читает `reactor_mk1` вместо `Reactor Mk1`, что
 * выглядит как debug-вывод, а не как название предмета.
 */
class PrettyNameTest {

    @Test
    fun `underscores become spaces with capitalised parts`() {
        assertEquals("Reactor Mk1", prettyName("reactor_mk1"))
        assertEquals("Laser Mk3", prettyName("laser_mk3"))
        assertEquals("Hull Courier Mk1", prettyName("hull_courier_mk1"))
    }

    @Test
    fun `single word is capitalised`() {
        assertEquals("Plasma", prettyName("plasma"))
    }

    @Test
    fun `empty string stays empty`() {
        assertEquals("", prettyName(""))
    }

    @Test
    fun `already formatted name is not broken`() {
        assertEquals("Reactor Mk1", prettyName("Reactor Mk1"))
    }
}
