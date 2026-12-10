package org.oncraft.template

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TemplateSimulationTest {

    @Test
    fun `same seed and tick count produce identical state checksums`() {
        val first = TemplateSimulation.new(seed = 42L)
        val second = TemplateSimulation.new(seed = 42L)
        repeat(600) {
            first.stepTick()
            second.stepTick()
        }

        assertEquals(first.diagnostics(), second.diagnostics())
        assertEquals(first.stateChecksum(), second.stateChecksum())
        assertEquals(600L, first.tickCount)
    }

    @Test
    fun `different seeds produce different pickup layouts`() {
        val first = TemplateSimulation.new(seed = 1L)
        val second = TemplateSimulation.new(seed = 2L)

        assertNotEquals(first.pickups(), second.pickups())
        assertNotEquals(first.stateChecksum(), second.stateChecksum())
    }

    @Test
    fun `pickups spawn collect and respawn deterministically`() {
        val simulation = TemplateSimulation.new()
        assertEquals(TemplateSimulation.INITIAL_PICKUPS, simulation.pickups().size)
        assertEquals(
            listOf(1L, 2L, 3L),
            simulation.pickups().map { it.serial },
        )

        repeat(240) { simulation.stepTick() }
        val diagnostics = simulation.diagnostics()

        assertTrue(diagnostics.score > 0, "expected a collected pickup: $diagnostics")
        assertTrue(diagnostics.collected > 0, "expected collection events: $diagnostics")
        assertTrue(
            diagnostics.spawned >= TemplateSimulation.INITIAL_PICKUPS + diagnostics.collected,
            "collections must respawn pickups: $diagnostics",
        )
        assertTrue(
            diagnostics.pickups in 1..TemplateSimulation.MAX_PICKUPS,
            "pickup count must stay bounded: $diagnostics",
        )
        assertTrue(
            simulation.pickups().any { it.serial > TemplateSimulation.INITIAL_PICKUPS },
            "expected a scheduled or respawned pickup",
        )

        val serials = simulation.pickups().map { it.serial }
        assertEquals(serials.sorted(), serials)
        assertEquals(serials.distinct(), serials)
        assertTrue(simulation.pickups().all { it.value in 1..TemplateSimulation.MAX_PICKUP_VALUE })
    }

    @Test
    fun `snapshots are published at thirty hertz`() {
        val simulation = TemplateSimulation.new()
        val published = mutableListOf<Long>()
        repeat(120) {
            simulation.stepTick()?.let { snapshot -> published += snapshot.tick }
        }

        assertEquals((2L..120L step 2L).toList(), published)
        assertEquals(60, published.size)
    }
}
