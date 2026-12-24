package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class IronYardPaletteTest {
    @Test
    fun `colorForPart prefers paint color then falls back to key rules`() {
        val sim = IronYardSimulation()
        val car = sim.cars[0]
        // Stock body keys resolve through IronYardCar.paintColor (native car color).
        assertEquals(IronYardData.native[0], IronYardPalette.colorForPart(car, "hood"))
        // Painted body override flows through as well.
        car.cfg[0] = 4
        assertEquals("#2779dc", IronYardPalette.colorForPart(car, "doorL"))
        // Wheel parts hit the fallback table.
        assertEquals("#15171a", IronYardPalette.colorForPart(car, "wheelFL"))
        assertEquals("#e0203a", IronYardPalette.colorForPart(car, "tail"))
        assertEquals("#ffc128", IronYardPalette.colorForPart(car, "lampL"))
        assertEquals("#2b2f33", IronYardPalette.colorForPart(car, "mystery"))
        // Material keys are matched case-insensitively (scene keys are camelCase).
        assertEquals("#9aa3ab", IronYardPalette.colorForPart(car, "frameAlloy"))
        assertEquals("#9aa3ab", IronYardPalette.colorForPart(car, "frameMotorAlloy"))
        assertEquals("#2b2f33", IronYardPalette.colorForPart(car, "frameGraphite"))
        assertEquals("#8a6a3f", IronYardPalette.colorForPart(car, "frameBronze"))
        assertEquals("#e0203a", IronYardPalette.colorForPart(car, "redL"))
        assertEquals("#9aa3ab", IronYardPalette.colorForPart(car, "tip1"))
        // Glass resolves through paintColor with the tinted-glass table.
        assertEquals("#182a36", IronYardPalette.colorForPart(car, "wind"))
        car.cfg[12] = 2
        assertEquals("#65727c", IronYardPalette.colorForPart(car, "portL"))
    }

    @Test
    fun `emissiveForPart lights lamps and boost exhaust only`() {
        val sim = IronYardSimulation()
        val car = sim.cars[0]
        assertEquals(1.0, IronYardPalette.emissiveForPart(car, "lampL"), 0.0)
        assertEquals(1.0, IronYardPalette.emissiveForPart(car, "tail"), 0.0)
        assertEquals(0.0, IronYardPalette.emissiveForPart(car, "hood"), 0.0)
        assertEquals(0.0, IronYardPalette.emissiveForPart(car, "tip1"), 0.0)
        car.boost = true
        assertEquals(0.8, IronYardPalette.emissiveForPart(car, "tip1"), 0.0)
        assertEquals(0.8, IronYardPalette.emissiveForPart(car, "exhaust"), 0.0)
    }

    @Test
    fun `colorForProp maps material keywords with a green default`() {
        assertEquals("#15171a", IronYardPalette.colorForProp("Rubber Pile"))
        assertEquals("#f3ead6", IronYardPalette.colorForProp("Paper Sheets"))
        assertEquals("#9aa3ab", IronYardPalette.colorForProp("Scrap Heap"))
        assertEquals("#c43421", IronYardPalette.colorForProp("Bricks"))
        assertEquals("#626f46", IronYardPalette.colorForProp("Cone"))
    }

    @Test
    fun `colorForFx maps fx prefixes and keywords`() {
        assertEquals("#ff7a1f", IronYardPalette.colorForFx("FX Fire 1"))
        assertEquals("#6b6b6b", IronYardPalette.colorForFx("FX Smoke 2"))
        assertEquals("#17191c", IronYardPalette.colorForFx("FX Oil 0"))
        assertEquals("#ffc329", IronYardPalette.colorForFx("Sparks burst"))
        assertEquals("#17191c", IronYardPalette.colorForFx("BrakeTrails"))
        assertEquals("#2b2f33", IronYardPalette.colorForFx("Unknown"))
    }
}