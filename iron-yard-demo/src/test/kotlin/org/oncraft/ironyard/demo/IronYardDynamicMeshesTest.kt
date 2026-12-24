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
    fun `stock dent bend blends shown mesh each frame then settles on dented mesh`() {
        val sim = IronYardSimulation()
        // reset(false) enters PLAYING so snapshot's renderVisuals advances bends.
        sim.reset(false)
        val car = sim.cars[sim.sel]
        car.active = true
        val part = car.parts.values.first { it.mesh != null && it.objectIndex >= 0 && !it.free && !it.off }
        val mesh = assertNotNull(part.mesh)
        val delta = 20.0f
        mesh.v = mesh.base.copyOf()
        mesh.v[0] = mesh.base[0] + delta
        mesh.dented = true
        mesh.changed = true
        val start = sim.time
        part.bend = CarPart.Bend(
            src = mesh.base.copyOf(),
            shown = mesh.base.copyOf(),
            start = start,
            duration = 0.2,
        )

        val presentation = IronYardPresentation(1280, 720)
        val id = 1_000_000 + part.objectIndex
        // t = 0.5: s = 1-(1-t)^2*(1-3.25t) = 1.15625 (elastic overshoot past the dent).
        sim.time = start + 0.1
        val s1 = presentation.snapshot(sim, 0.0, 2L, 2L).ironYardScene!!.meshes
        val m1 = s1.single { it.id == id }
        assertTrue(m1.positions.isNotEmpty(), "bend shown geometry streams every frame")
        val s = 1 - 0.5 * 0.5 * (1 - 3.25 * 0.5)
        val expected = mesh.base[0] + delta * s
        assertEquals(expected.toDouble(), m1.positions[0], 1e-4)
        assertNotNull(part.bend)

        // Past the duration the bend ends and the settled dented mesh is sent.
        sim.time = start + 0.25
        val s2 = presentation.snapshot(sim, 0.0, 3L, 3L).ironYardScene!!.meshes
        val m2 = s2.single { it.id == id }
        assertTrue(m2.positions.isNotEmpty())
        assertEquals(mesh.v[0].toDouble(), m2.positions[0], 1e-5)
        assertEquals(null, part.bend)
        assertFalse(mesh.changed)

        // Unchanged dent keeps a transform-only dynamic entry.
        val s3 = presentation.snapshot(sim, 0.0, 4L, 4L).ironYardScene!!.meshes
        val m3 = assertNotNull(s3.firstOrNull { it.id == id })
        assertTrue(m3.positions.isEmpty())

        // Heal drops the dynamic entry and restores the base mesh.
        mesh.v = mesh.base.copyOf()
        mesh.dented = false
        val s4 = presentation.snapshot(sim, 0.0, 5L, 5L).ironYardScene!!.meshes
        assertFalse(s4.any { it.id == id })
    }

    @Test
    fun `nitro flame and spark shard FX are procedural dynamic meshes`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        c.active = true
        c.boost = true
        c.spark = IronYardCar.Spark(12.0, -34.0, sim.time, 0.55)
        c.shards = IronYardCar.Shards(5.0, 40.0, -6.0, sim.time, 30.0, -20.0)
        val root = sim.scene.cars[sim.sel].rootObjectIndex

        val presentation = IronYardPresentation(1280, 720)
        val scene = assertNotNull(presentation.snapshot(sim, 0.0, 1L, 1L).ironYardScene)
        // FX pools are no longer object overrides; they arrive as dynamic meshes.
        assertFalse(scene.objects.any { it.index == sim.scene.objectsByName["N2O${c.i}"]!!.index })
        assertFalse(scene.objects.any { it.index == sim.scene.objectsByName["Sparks${c.i}"]!!.index })
        assertFalse(scene.objects.any { it.index == sim.scene.objectsByName["Shards${c.i}"]!!.index })

        val n2o = assertNotNull(scene.meshes.firstOrNull { it.id == 3_000_000 + c.i * 10 })
        assertEquals(root, n2o.objectIndex)
        assertEquals(432, n2o.positions.size)
        assertTrue(n2o.blend)
        assertTrue(n2o.emissive > 0.0)
        assertEquals(0.85, n2o.alpha, 1e-9)

        val sparks = assertNotNull(scene.meshes.firstOrNull { it.id == 3_000_000 + c.i * 10 + 1 })
        assertEquals(-1, sparks.objectIndex)
        assertEquals(26 * 9, sparks.positions.size)
        assertEquals(12.0, sparks.position.x, 1e-9)
        assertEquals(0.0, sparks.position.y, 1e-9)
        assertEquals(-34.0, sparks.position.z, 1e-9)
        assertTrue(sparks.blend)

        val shards = assertNotNull(scene.meshes.firstOrNull { it.id == 3_000_000 + c.i * 10 + 2 })
        assertEquals(-1, shards.objectIndex)
        assertEquals(32 * 9, shards.positions.size)
        assertEquals(5.0, shards.position.x, 1e-9)
        assertEquals(40.0, shards.position.y, 1e-9)
        assertEquals(-6.0, shards.position.z, 1e-9)
        assertTrue(shards.blend)

        // Every active frame rewrites the FX geometry (dirty), never cached-empty.
        sim.clock += 0.02
        sim.time += 0.02
        val scene2 = assertNotNull(presentation.snapshot(sim, 0.0, 2L, 2L).ironYardScene)
        val n2o2 = scene2.meshes.first { it.id == 3_000_000 + c.i * 10 }
        assertEquals(432, n2o2.positions.size)
        assertTrue(n2o2.positions != n2o.positions, "flame length follows the clock")
        assertEquals(26 * 9, scene2.meshes.first { it.id == 3_000_000 + c.i * 10 + 1 }.positions.size)
        assertEquals(32 * 9, scene2.meshes.first { it.id == 3_000_000 + c.i * 10 + 2 }.positions.size)

        // Once boost is off and the spark/shard windows expire, FX meshes vanish.
        c.boost = false
        c.spark = IronYardCar.Spark(12.0, -34.0, sim.time - 0.7, 0.55)
        c.shards = IronYardCar.Shards(5.0, 40.0, -6.0, sim.time - 1.3, 30.0, -20.0)
        val scene3 = assertNotNull(presentation.snapshot(sim, 0.0, 3L, 3L).ironYardScene)
        assertFalse(scene3.meshes.any { it.id >= 3_000_000 })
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
