package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardDynamicMeshesTest {
    @Test
    fun `tuning part emits geometry once and reuses cache until rebuilt`() {
        val sim = IronYardSimulation()
        sim.handleAction("tune:1:4") // bumper category 1, level 4 -> fit(c, 1, 4)
        val presentation = IronYardPresentation(1280, 720)

        val first = presentation.snapshot(sim, 1.0 / 60.0, 1L, 1L)
            .ironYardScene?.meshes.orEmpty()
            .filter { it.id in 1000..999999 }
        assertTrue(first.isNotEmpty(), "built bumper meshes must be exported")
        assertTrue(first.all { it.positions.isNotEmpty() && it.indices.isNotEmpty() }, "first frame sends geometry")
        assertTrue(first.all { it.objectIndex == sim.scene.cars[sim.sel].rootObjectIndex }, "attached to car root")
        assertTrue(first.all { it.color.startsWith("#") && it.color.length == 7 })

        // Second snapshot: unchanged geometry omitted from wire lists.
        val second = presentation.snapshot(sim, 1.0 / 60.0, 2L, 2L)
            .ironYardScene?.meshes.orEmpty()
            .filter { it.id in 1000..999999 }
        assertEquals(first.map { it.id }, second.map { it.id })
        assertTrue(second.all { it.positions.isEmpty() && it.normals.isEmpty() && it.indices.isEmpty() })
        assertEquals(
            first.map { it.positions.size }.sum() > 0,
            true,
        )

        // Re-tune to another level rebuilds CarParts and sends geometry for new ids/entries.
        sim.handleAction("tune:1:7")
        val third = presentation.snapshot(sim, 1.0 / 60.0, 3L, 3L)
            .ironYardScene?.meshes.orEmpty()
            .filter { it.id in 1000..999999 }
        assertTrue(third.isNotEmpty())
        assertTrue(third.any { it.positions.isNotEmpty() }, "re-tuned geometry is sent")
    }

    @Test
    fun `stock dented panel is streamed while dented and base returns on heal`() {
        val sim = IronYardSimulation()
        val car = sim.cars[sim.sel]
        car.active = true
        val part = car.parts.values.first { it.mesh != null }
        val mesh = assertNotNull(part.mesh)
        mesh.v[0] += 5.0f
        mesh.dented = true
        mesh.changed = true

        val presentation = IronYardPresentation(1280, 720)
        val s1 = presentation.snapshot(sim, 0.01, 10L, 10L)
            .ironYardScene?.meshes.orEmpty()
            .filter { it.id >= 1_000_000 }
        val entry = assertNotNull(s1.firstOrNull { it.objectIndex == part.objectIndex })
        assertTrue(entry.positions.isNotEmpty())

        // Unchanged dent next frame still emits transform entry without positions.
        val s2 = presentation.snapshot(sim, 0.01, 11L, 11L)
            .ironYardScene?.meshes.orEmpty()
            .first { it.objectIndex == part.objectIndex }
        assertTrue(s2.positions.isEmpty())

        // Heal/reset clears dented -> host stops emitting stock override.
        mesh.v = mesh.base.copyOf()
        mesh.dented = false
        val s3 = presentation.snapshot(sim, 0.01, 12L, 12L)
            .ironYardScene?.meshes.orEmpty()
        assertFalse(s3.any { it.id == 1_000_000 + part.objectIndex })
    }

    @Test
    fun `nitro flame and spark FX objects appear while active`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        c.active = true
        c.lit = true
        c.boost = true
        val spIdx = sim.scene.objectsByName["Sparks${c.i}"]!!.index
        c.spark = IronYardCar.Spark(c.x, c.z, sim.time, 0.55)

        val presentation = IronYardPresentation(1280, 720)
        val scene = assertNotNull(presentation.snapshot(sim, 0.0, 1L, 1L).ironYardScene)
        val n2oObj = assertNotNull(scene.objects.firstOrNull { it.index == sim.scene.objectsByName["N2O${c.i}"]!!.index })
        assertTrue(n2oObj.visible)
        assertTrue(n2oObj.emissive > 0.0)
        assertTrue(scene.objects.any { it.index == spIdx && it.visible })

        c.boost = false
        c.lit = false
        c.spark = null
        val scene2 = assertNotNull(presentation.snapshot(sim, 0.0, 2L, 2L).ironYardScene)
        assertFalse(scene2.objects.any { it.index == sim.scene.objectsByName["N2O${c.i}"]!!.index && it.visible })
        assertFalse(scene2.objects.any { it.index == spIdx && it.visible })
    }

    @Test
    fun `requested full geometry sync bypasses 120 tick cache window`() {
        val host = IronYardDemoSimulation()
        host.simulation.handleAction("tune:1:4")
        host.stepTick()
        val s1 = host.lastRenderSnapshot()!!.ironYardScene!!.meshes.filter { it.id in 1000..999999 }
        assertTrue(s1.isNotEmpty() && s1.all { it.positions.isNotEmpty() })

        host.stepTick()
        host.stepTick()
        val s3 = host.lastRenderSnapshot()!!.ironYardScene!!.meshes.filter { it.id in 1000..999999 }
        assertTrue(s3.isNotEmpty() && s3.all { it.positions.isEmpty() })

        host.requestFullGeometrySync()
        val s4 = host.stepTick()!!
        val meshes4 = s4.ironYardScene!!.meshes.filter { it.id in 1000..999999 }
        assertTrue(host.tick % 120L != 0L)
        assertTrue(meshes4.isNotEmpty() && meshes4.all { it.positions.isNotEmpty() })

        host.stepTick()
        val s5 = host.lastRenderSnapshot()!!.ironYardScene!!.meshes.filter { it.id in 1000..999999 }
        assertTrue(s5.all { it.positions.isEmpty() })
    }

    @Test
    fun `hit and eject emit bounded sound events that drain once into hud`() {
        val sim = IronYardSimulation()
        sim.dry = false
        val c = sim.cars[sim.sel]
        c.active = true
        sim.hit(c, 0.0, 1.0, 10.0, 120.0, 500.0, 0.0, 300.0)
        val part = c.parts.entries.first { it.value.objectIndex >= 0 }.value
        sim.eject(c, part.key, 1.0, 1.0)
        assertTrue(sim.soundEvents.any { it.kind == "hit" })
        assertTrue(sim.soundEvents.any { it.kind == "break" })

        val presentation = IronYardPresentation(1280, 720)
        val snap1 = presentation.snapshot(sim, 0.016, 1L, 1L)
        val sounds = snap1.ironYardHud!!.sound
        assertTrue(sounds.any { it.kind == "hit" })
        assertTrue(sounds.any { it.kind == "break" })
        // Buffer consumed: next snapshot has no sound field entries.
        val snap2 = presentation.snapshot(sim, 0.016, 2L, 2L)
        assertTrue(snap2.ironYardHud!!.sound.isEmpty())
    }

    @Test
    fun `built boost follows hood hinge and built hinged lamp uses arm pose`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        c.active = true
        sim.fit(c, 6, 4)
        val hood = c.parts["hood"]!!
        val boost = c.parts["mod_boost"]!!
        assertTrue(boost.built.isNotEmpty())

        val presentation = IronYardPresentation(1280, 720)
        hood.hinge = CarPart.Hinge(a = 0.0, side = 1.0)
        val s0 = presentation.snapshot(sim, 0.016, 1L, 1L)
        val b0 = s0.ironYardScene!!.meshes.filter { m -> m.objectIndex == c.sceneCar.rootObjectIndex }
        assertTrue(b0.isNotEmpty())
        assertEquals(boost.px, b0.first().position.x, 1e-9)
        assertEquals(boost.py, b0.first().position.y, 1e-6)
        assertEquals(boost.pz, b0.first().position.z, 1e-9)
        assertEquals(0.0, b0.first().rotation.x, 1e-9)

        hood.hinge!!.a = 25.0
        val s1 = presentation.snapshot(sim, 0.016, 2L, 2L)
        val ids0 = b0.map { it.id }.toSet()
        val b1 = s1.ironYardScene!!.meshes.filter { it.id in ids0 }
        assertTrue(b1.isNotEmpty())
        assertTrue(b1.all { it.rotation.x < -0.3 }, "built boost inherits hood rx: ${b1.first().rotation.x}")
        assertTrue(b1.all { kotlin.math.abs(it.position.y - boost.py) > 1.0 || kotlin.math.abs(it.position.z - boost.pz) > 1.0 })
        assertTrue(b1.all { it.positions.isEmpty() }, "geometry cached: hinge changes only transform")

        sim.fit(c, 1, 3)
        val ram = c.parts["mod_ram"]!!
        ram.hinge = CarPart.Hinge(a = 20.0, side = 1.0)
        val s2 = presentation.snapshot(sim, 0.016, 3L, 3L)
        val ref = IronYardVisuals.computePartLocalPose(sim, c, ram)
        assertTrue(s2.ironYardScene!!.meshes.any {
            it.position.x == ref.pos.x && it.position.y == ref.pos.y && it.rotation.y == ref.rot.y
        })
    }

    @Test
    fun `paint hex action repaints car root in scene objects`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        assertTrue(sim.handleAction("paint:#2adfdf"))
        assertEquals("#2adfdf", c.paintColor("hood"))
        val root = IronYardVisuals.buildObjects(sim).single { it.index == c.sceneCar.rootObjectIndex }
        assertEquals("#2adfdf", root.color)
        assertFalse(sim.handleAction("paint:not-a-color"))
    }

    @Test
    fun `tuned rims attach to their wheel groups not car root`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        c.active = true
        sim.fit(c, 8, 5) // wheel rims category 8
        val presentation = IronYardPresentation(1280, 720)
        val snap = presentation.snapshot(sim, 0.016, 1L, 1L)
        val meshes = snap.ironYardScene!!.meshes

        for (wk in listOf("wheelFL", "wheelFR", "wheelBL", "wheelBR")) {
            val wheelPart = c.parts[wk]!!
            val rimPart = c.parts["mod_rim$wk"] ?: error("missing mod_rim$wk")
            assertTrue(rimPart.built.isNotEmpty())
            val rimIds = rimPart.built.indices.map { j -> /* resolve via first mesh count below */ j }
            // Each built mesh of this rim is exported with parent = this wheel's objectIndex.
            val mine = meshes.filter { it.objectIndex == wheelPart.objectIndex }
            assertEquals(rimPart.built.size, mine.size, "rim mesh count for $wk")
            assertTrue(mine.all { it.positions.isNotEmpty() && it.indices.isNotEmpty() })
            assertTrue(mine.all { kotlin.math.abs(it.position.y - 0.0) < 1e-9 && kotlin.math.abs(it.position.z - 0.0) < 1e-9 })
            assertTrue(mine.all { it.position.x == rimPart.px })
            assertTrue(rimIds.size == mine.size)
        }
        // Four different parent wheel groups for four rims.
        val parentIndices = listOf("wheelFL", "wheelFR", "wheelBL", "wheelBR").map { c.parts[it]!!.objectIndex }
        assertEquals(4, parentIndices.toSet().size)
        assertTrue(meshes.filter { it.objectIndex in parentIndices }.all { it.objectIndex != c.sceneCar.rootObjectIndex })
    }
}
