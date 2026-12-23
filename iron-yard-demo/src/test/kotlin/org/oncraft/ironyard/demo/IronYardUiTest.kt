package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IronYardUiTest {
    @Test
    fun `garage shows stock spec bars and paint panel`() {
        val sim = IronYardSimulation()
        sim.selectCar(7)
        assertEquals("Дрэг · V8  /  1770 кг  /  63 км/ч  /  N2O 3.1 с", sim.specText)
        assertEquals(listOf("Разгон", "Сцепление", "Защита", "Нитро"), sim.specBars.map { it.label })
        assertEquals(listOf("88", "106", "46", "x1.64"), sim.specBars.map { it.value })
        assertEquals(0.673145, sim.specBars[0].fraction, 1e-4)
        assertEquals(0.756786, sim.specBars[1].fraction, 1e-4)
        assertEquals(0.462400, sim.specBars[2].fraction, 1e-4)
        assertEquals(0.886486, sim.specBars[3].fraction, 1e-4)
        assertTrue(sim.presetActive.none { it })
        assertEquals("#76  /  REDLINE", sim.statusText)
        assertEquals("СТОК", sim.optionIndexText)
        assertTrue(sim.paintVisible)
        assertEquals("#c43421", sim.paintValue)
        assertEquals(10, sim.shopOptions.size)
        assertEquals("Магма", sim.shopOptions[0].label)
        assertEquals("#f0442b", sim.shopOptions[0].swatch)
        assertTrue(sim.shopOptions.none { it.chosen })
        assertTrue(sim.hintText.isNotEmpty())
    }

    @Test
    fun `tuning a preset rebuilds parts and activates its button`() {
        val sim = IronYardSimulation()
        sim.selectCar(7)
        val preset = IronYardData.presets[0]
        sim.tune(preset.mapIndexed { id, value -> id to value })
        assertEquals("Дрэг · V8  /  1961 кг  /  63 км/ч  /  N2O 3.5 с", sim.specText)
        assertTrue(sim.presetActive[0])
        assertFalse(sim.presetActive[1])
        assertFalse(sim.presetActive[2])
        val c = sim.cars[7]
        assertEquals(preset[1] / 9.0, c.setup.F, 1e-9)
        assertTrue(c.parts["ram"]!!.off)
        assertTrue(c.parts.containsKey("mod_ram"))
        assertTrue(c.parts["mod_ram"]!!.built.isNotEmpty())
        assertEquals("Установлено · потяни для обзора", sim.noteText)
    }

    @Test
    fun `option grid labels match category tables`() {
        val sim = IronYardSimulation()
        sim.selectCar(7)
        sim.setCategory(17)
        assertFalse(sim.paintVisible)
        assertEquals(
            listOf(
                "01\u30004.5 сек", "02\u30004.1 сек", "03\u30003.8 сек", "04\u30003.5 сек", "05\u30003.2 сек",
                "06\u30003.0 сек", "07\u30002.8 сек", "08\u30002.7 сек", "09\u30002.5 сек", "10\u30002.4 сек",
            ),
            sim.shopOptions.map { it.label },
        )
        assertTrue(sim.shopOptions.all { it.swatch == null })
        sim.setCategory(15)
        assertEquals("01\u3000Мягкая", sim.shopOptions[0].label)
        assertEquals("10\u3000Жёсткая", sim.shopOptions[9].label)
        sim.setCategory(16)
        assertEquals("01\u3000Старт", sim.shopOptions[0].label)
        assertEquals("10\u3000Макс.", sim.shopOptions[9].label)
        sim.setCategory(18)
        assertEquals("01\u3000Лайт", sim.shopOptions[0].label)
        assertEquals("10\u3000Броня", sim.shopOptions[9].label)
        sim.setCategory(1)
        assertEquals("01\u3000Club", sim.shopOptions[0].label)
        assertEquals("10\u3000Outlaw", sim.shopOptions[9].label)
    }

    @Test
    fun `custom rgb paint is remembered and resets to stock`() {
        val sim = IronYardSimulation()
        sim.selectCar(7)
        sim.setCategory(0)
        sim.setColor("#123456")
        val c = sim.cars[7]
        assertEquals(10, c.cfg[0])
        assertEquals("#123456", sim.paintValue)
        assertEquals("RGB", sim.optionIndexText)
        assertTrue(sim.shopOptions.none { it.chosen })
        assertEquals("#123456", c.paintColor("hood"))
        sim.tune(listOf(0 to -1))
        assertEquals("СТОК", sim.optionIndexText)
        assertEquals("#123456", sim.paintValue)
        assertEquals("#c43421", c.paintColor("hood"))
    }

    @Test
    fun `reset updates status and skips prop bodies while dry`() {
        val sim = IronYardSimulation()
        sim.angleTestIndex = 3
        sim.launch(false)
        assertEquals("Дрэг · V8   /   1770 кг   /   63 км/ч", sim.specText)
        assertEquals("ИСПЫТАНИЕ  /  ПРАВАЯ ДВЕРЬ", sim.statusText)
        assertEquals(46, sim.props.props.size)
        val before = sim.props.live.size
        assertEquals(before, sim.props.live.size)
        sim.dry = true
        sim.props.live.clear()
        sim.reset(true)
        assertEquals(0, sim.props.live.size)
        sim.dry = false
        sim.reset(true)
        assertEquals(sim.props.props.size, sim.props.live.size)
    }
}
