package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardMarksTest {
    private val dt = 1.0 / 60.0

    /** MARK_SLOTS is private: 240 quad slots x 12 floats, like the JS `marks`. */
    private val MARK_FLOATS = 240 * 12

    private fun skidOneTrace(sim: IronYardSimulation) {
        sim.reset(false)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        c.skid = true
        c.x = 0.0; c.z = 0.0
        sim.time = 0.0
        sim.trace()
        sim.time = .04
        c.x = 30.0
        sim.trace()
    }

    @Test
    fun `dirty marks are sent once with the brake trail object`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        skidOneTrace(sim)
        assertTrue(sim.marksDirty)
        assertTrue(sim.marks.any { it != 0f })

        val scene = assertNotNull(presentation.snapshot(sim, dt, 1, 1).ironYardScene)
        assertTrue(scene.marksChanged)
        assertEquals(MARK_FLOATS, scene.marks.size)
        val trail = assertNotNull(sim.scene.objectsByName["BrakeTrails"])
        val trailObj = scene.objects.single { it.index == trail.index }
        assertEquals(trail.px, trailObj.position.x, 1e-9)
        assertEquals(trail.py, trailObj.position.y, 1e-9)
        assertEquals(trail.pz, trailObj.position.z, 1e-9)
        assertEquals(IronYardPalette.colorForFx("BrakeTrails"), trailObj.color)
        assertTrue(trailObj.blend)

        // No new trace: the dirty flag was consumed and marks are not resent.
        val scene2 = assertNotNull(presentation.snapshot(sim, dt, 2, 2).ironYardScene)
        assertFalse(scene2.marksChanged)
        assertTrue(scene2.marks.isEmpty())
        assertTrue(scene2.objects.any { it.index == trail.index })
    }

    @Test
    fun `reconnect resends the full marks buffer once`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        skidOneTrace(sim)

        val first = assertNotNull(presentation.snapshot(sim, dt, 1, 1).ironYardScene)
        assertTrue(first.marksChanged)
        assertEquals(MARK_FLOATS, first.marks.size)

        // No new trace: ordinary frame stays cache-only.
        val second = assertNotNull(presentation.snapshot(sim, dt, 2, 2).ironYardScene)
        assertFalse(second.marksChanged)
        assertTrue(second.marks.isEmpty())

        // A new client (onClientConnected -> requestFullGeometrySync) gets the
        // whole buffer again, even though marksDirty was already consumed.
        val reconnect = assertNotNull(
            presentation.snapshot(sim, dt, 3, 3, forceFullGeometry = true).ironYardScene,
        )
        assertTrue(reconnect.marksChanged)
        assertEquals(MARK_FLOATS, reconnect.marks.size)
        assertEquals(sim.marks.map { it.toDouble() }, reconnect.marks)
        val trail = assertNotNull(sim.scene.objectsByName["BrakeTrails"])
        assertTrue(reconnect.objects.any { it.index == trail.index })

        // The forced resend is one-shot.
        val after = assertNotNull(presentation.snapshot(sim, dt, 4, 4).ironYardScene)
        assertFalse(after.marksChanged)
        assertTrue(after.marks.isEmpty())
    }

    @Test
    fun `reset clears marks and flags a full overwrite for the client`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        skidOneTrace(sim)
        assertTrue(sim.marks.any { it != 0f })

        sim.reset(false)
        assertTrue(sim.marksDirty)
        assertTrue(sim.marks.all { it == 0f })

        // trace() runs inside renderVisuals while playing, but skid is cleared
        // by reset, so nothing overwrites the zeroed buffer here.
        val scene = assertNotNull(presentation.snapshot(sim, 0.0, 3, 3).ironYardScene)
        assertTrue(scene.marksChanged)
        assertEquals(MARK_FLOATS, scene.marks.size)
        assertTrue(scene.marks.all { it == 0.0 })
        val trail = assertNotNull(sim.scene.objectsByName["BrakeTrails"])
        assertTrue(scene.objects.any { it.index == trail.index })
    }
}