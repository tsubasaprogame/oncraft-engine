package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardVisualsTest {
    @Test
    fun `active cars produce root and wheel objects with JS transform math`() {
        val sim = IronYardSimulation()
        // The default garage activates only the selected car; enable car 0 explicitly.
        val c = sim.cars[0]
        c.active = true
        val presentation = IronYardPresentation(1280, 720)

        val snap = presentation.snapshot(sim, 0.0, 1, 1)
        val scene = assertNotNull(snap.ironYardScene)
        val root = scene.objects.single { it.index == c.sceneCar.rootObjectIndex }
        assertEquals(c.X, root.position.x, 1e-9)
        assertEquals(c.hop - c.sink, root.position.y, 1e-9)
        assertEquals(c.Z, root.position.z, 1e-9)
        // Stock hood paint falls through to the car's native colour.
        assertEquals(IronYardData.native[0], root.color)
        assertEquals(0.0, root.emissive, 0.0)
        assertTrue(root.visible)

        // Manual pose: A = 90 deg with no pitch/roll -> a yaw-only rotation.
        c.X = 10.0; c.Z = -20.0; c.hop = 2.0; c.sink = 0.5
        c.A = PI / 2; c.pitch = 0.0; c.roll = 0.0
        val snap2 = presentation.snapshot(sim, 0.0, 2, 2)
        val scene2 = assertNotNull(snap2.ironYardScene)
        val root2 = scene2.objects.single { it.index == c.sceneCar.rootObjectIndex }
        assertEquals(10.0, root2.position.x, 1e-9)
        assertEquals(1.5, root2.position.y, 1e-9)
        assertEquals(-20.0, root2.position.z, 1e-9)
        assertEquals(0.0, root2.rotation.x, 1e-9)
        assertEquals(PI / 2, root2.rotation.y, 1e-9)
        assertEquals(0.0, root2.rotation.z, 1e-9)

        // The FL wheel stays at its part anchor with stock tires and full size.
        val part = c.parts["wheelFL"]!!
        val wheel = scene2.objects.single { it.index == part.objectIndex }
        assertEquals("#15171a", wheel.color)
        assertEquals(0.0, wheel.emissive, 0.0)
        assertEquals(1.0, wheel.scale.x, 1e-9)
        assertEquals(1.0, wheel.scale.y, 1e-9)
        assertEquals(part.px, wheel.position.x, 1e-9)
        assertEquals(part.pz, wheel.position.z, 1e-9)
        assertEquals(c.r + 0.5, wheel.position.y, 1e-9)
        // Idle suspension and steering leave the wheel unrotated.
        assertEquals(0.0, wheel.rotation.x, 1e-9)
        assertEquals(0.0, wheel.rotation.y, 1e-9)
        assertEquals(0.0, wheel.rotation.z, 1e-9)
        assertTrue(scene2.objects.size >= 5)
    }

    @Test
    fun `hinged door swings around its hinge and caches lastPose`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        val p = c.parts["doorL"]!!
        p.hinge = CarPart.Hinge(a = 30.0, side = 1.0)
        val objs = IronYardVisuals.buildObjects(sim)
        val a = 30.0 / IronYardMath.DEG
        val o = objs.single { it.index == p.objectIndex }
        assertEquals(p.px + 31.6 * sin(a), o.position.x, 1e-9)
        assertEquals(p.pz + 31.6 * (1 - cos(a)), o.position.z, 1e-9)
        assertEquals(-a, o.rotation.y, 1e-9)
        assertEquals(0.0, o.rotation.x, 1e-9)
        assertEquals(0.0, o.rotation.z, 1e-9)
        assertEquals(o.position.x, p.lastPose!![0], 1e-9)
        assertEquals(o.position.y, p.lastPose!![1], 1e-9)
        assertEquals(o.position.z, p.lastPose!![2], 1e-9)
        assertTrue(o.color.isNotEmpty())
    }

    @Test
    fun `hood hinge rotates about the front edge and carries the nitro hitch`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        val p = c.parts["hood"]!!
        p.hinge = CarPart.Hinge(a = 20.0, side = 1.0)
        val objs = IronYardVisuals.buildObjects(sim)
        val a = 20.0 / IronYardMath.DEG
        val len = c.l - p.pz
        val y = p.py + len * sin(a)
        val z = p.pz + len * (1 - cos(a))
        val o = objs.single { it.index == p.objectIndex }
        assertEquals(p.px, o.position.x, 1e-9)
        assertEquals(y, o.position.y, 1e-9)
        assertEquals(z, o.position.z, 1e-9)
        assertEquals(-a, o.rotation.x, 1e-9)
        val hitch = listOf("boost", "mod_boost").mapNotNull { c.parts[it] }.firstOrNull { !it.off && !it.free }
        if (hitch != null) {
            val ho = objs.single { it.index == hitch.objectIndex }
            val dy = hitch.py - p.py
            val dz = hitch.pz - p.pz
            assertEquals(hitch.px, ho.position.x, 1e-9)
            assertEquals(y + dy * cos(-a) - dz * sin(-a), ho.position.y, 1e-9)
            assertEquals(z + dz * cos(-a) + dy * sin(-a), ho.position.z, 1e-9)
            assertEquals(-a, ho.rotation.x, 1e-9)
        }
    }

    @Test
    fun `loose debris renders in the car-local frame with palette colour`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        c.X = 0.0; c.Z = 0.0; c.A = 0.0; c.hop = 0.0; c.sink = 0.0; c.pitch = 0.0; c.roll = 0.0
        // A non-wheel part, so the loose object's index stays unique in buildObjects output.
        val piece = c.parts.values.first { !IronYardVisuals.WHEELS.contains(it.key) }
        val f = IronYardProps.Loose(
            piece = piece, car = c, tire = false, panel = false,
            x = 10.0, z = 20.0, y = 5.0,
            vx = 0.0, vz = 0.0, vy = 0.0, angle = 0.0, spin = 0.0,
        )
        f.age = 1.0
        f.rest = 1
        sim.props.loose += f
        val objs = IronYardVisuals.buildObjects(sim)
        val o = objs.single { it.index == piece.objectIndex }
        assertEquals(10.0, o.position.x, 1e-9)
        assertEquals(5.0, o.position.y, 1e-9)
        assertEquals(20.0, o.position.z, 1e-9)
        assertEquals(0.0, o.rotation.x, 1e-9)
        assertEquals(0.0, o.rotation.y, 1e-9)
        assertEquals(0.0, o.rotation.z, 1e-9)
        assertTrue(o.color.isNotEmpty())
    }

    @Test
    fun `moved props render roots and broken pieces with draw poses`() {
        val sim = IronYardSimulation()
        // Root: drawProps leaves the pose in PropRuntime; buildObjects only reads it.
        val p = sim.props.props.first()
        p.moved = true
        p.posX = 1.0; p.posY = 2.0; p.posZ = 3.0
        p.rotX = 0.0; p.rotY = 90.0; p.rotZ = 0.0
        val objs = IronYardVisuals.buildObjects(sim)
        val o = objs.single { it.index == p.sceneProp.objectIndex }
        assertEquals(1.0, o.position.x, 1e-9)
        assertEquals(2.0, o.position.y, 1e-9)
        assertEquals(3.0, o.position.z, 1e-9)
        assertEquals(0.0, o.rotation.x, 1e-9)
        assertEquals(PI / 2, o.rotation.y, 1e-9)
        assertEquals(0.0, o.rotation.z, 1e-9)
        assertEquals(1.0, o.scale.x, 1e-9)
        assertEquals(IronYardPalette.colorForProp(sim.scene.objects[p.sceneProp.objectIndex].name), o.color)
        assertFalse(o.blend)

        // A piece body from live renders; prop-kind bodies never duplicate the root.
        val pieceObj = sim.scene.props.first { it.pieces.isNotEmpty() }.pieces.first()
        val piece = IronYardProps.Body(
            kind = "piece",
            sceneObject = sim.scene.objects[pieceObj.objectIndex],
            C = doubleArrayOf(0.0, 0.0, 0.0),
            Q = IronYardMath.eul(0.0, 0.0, 0.0),
            he = doubleArrayOf(1.0, 1.0, 1.0),
            off = doubleArrayOf(0.0, 0.0, 0.0),
            m = 1.0,
        )
        piece.posX = 4.0; piece.posY = 5.0; piece.posZ = 6.0
        piece.rotX = 0.0; piece.rotY = 180.0; piece.rotZ = 0.0
        sim.props.live += piece
        val objs2 = IronYardVisuals.buildObjects(sim)
        val po = objs2.single { it.index == pieceObj.objectIndex }
        assertEquals(4.0, po.position.x, 1e-9)
        assertEquals(5.0, po.position.y, 1e-9)
        assertEquals(6.0, po.position.z, 1e-9)
        assertEquals(PI, po.rotation.y, 1e-9)
        assertEquals(IronYardPalette.colorForProp(sim.scene.objects[pieceObj.objectIndex].name), po.color)
    }

    @Test
    fun `visible fx entries render blended with palette colour and fire emissive`() {
        val sim = IronYardSimulation()
        val entry = sim.props.fxState.entries.first { it.value.sceneObject.name.startsWith("FX Fire") }
        val d = entry.value
        d.visible = true
        d.x = 5.0; d.y = 6.0; d.z = 7.0
        d.sx = 2.0; d.sy = 3.0; d.sz = 4.0
        d.rx = 0.0; d.ry = 180.0; d.rz = 0.0
        d.alpha = 50.0
        val objs = IronYardVisuals.buildObjects(sim)
        val o = objs.single { it.index == entry.key }
        assertEquals(5.0, o.position.x, 1e-9)
        assertEquals(6.0, o.position.y, 1e-9)
        assertEquals(7.0, o.position.z, 1e-9)
        assertEquals(0.0, o.rotation.x, 1e-9)
        assertEquals(PI, o.rotation.y, 1e-9)
        assertEquals(0.0, o.rotation.z, 1e-9)
        assertEquals(2.0, o.scale.x, 1e-9)
        assertEquals(3.0, o.scale.y, 1e-9)
        assertEquals(4.0, o.scale.z, 1e-9)
        assertEquals(0.5, o.alpha, 1e-9)
        assertEquals(1.0, o.emissive, 1e-9)
        assertEquals("#ff7a1f", o.color)
        assertTrue(o.blend)

        // Hidden fx entries are dropped from the snapshot.
        d.visible = false
        val objs2 = IronYardVisuals.buildObjects(sim)
        assertTrue(objs2.none { it.index == entry.key })
    }

    @Test
    fun `playing snapshot refreshes prop bodies via draw before building objects`() {
        val sim = IronYardSimulation()
        sim.reset(false)
        val body = sim.props.live.first()
        val owner = body.ownerProp!!
        body.C[0] = 10.0; body.C[1] = 5.0; body.C[2] = -2.0
        body.Q = IronYardMath.eul(0.0, 90.0, 0.0)
        body.dirty = true

        val presentation = IronYardPresentation()
        val snap = presentation.snapshot(sim, 0.0, 0, 0)
        // drawProps wrote the render pose from the physics body (minus the center offset).
        val off = IronYardMath.app(body.Q, body.off)
        assertEquals(10.0 - off[0], body.posX, 1e-9)
        assertEquals(5.0 - off[1], body.posY, 1e-9)
        assertEquals(-2.0 - off[2], body.posZ, 1e-9)
        // Body poses are kept in degrees (toE); buildObjects converts to radians.
        assertEquals(90.0, body.rotY, 1e-9)
        assertFalse(body.dirty)
        // The displaced root reached the snapshot built after renderVisuals.
        val scene = assertNotNull(snap.ironYardScene)
        val root = scene.objects.single { it.index == owner.sceneProp.objectIndex }
        assertEquals(body.posX, root.position.x, 1e-9)
        assertEquals(body.posZ, root.position.z, 1e-9)
        assertEquals(PI / 2, root.rotation.y, 1e-9)
    }

    @Test
    fun `painted panels and tinted glass emit color alpha and blend overrides`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        val objs = IronYardVisuals.buildObjects(sim)

        // Painted body panel: opaque, colour from paintColor, keeps authored anchor.
        val hood = c.parts["hood"]!!
        val ho = objs.single { it.index == hood.objectIndex }
        assertEquals(c.paintColor("hood"), ho.color)
        assertEquals(1.0, ho.alpha, 1e-9)
        assertFalse(ho.blend)
        assertEquals(hood.px, ho.position.x, 1e-9)
        assertEquals(hood.rz / IronYardMath.DEG, ho.rotation.z, 1e-9)

        // Tinted glass: blended with paintAlpha/100 and the glass paint color.
        val wind = c.parts["wind"]!!
        val wo = objs.single { it.index == wind.objectIndex }
        assertEquals("#182a36", wo.color)
        assertEquals(0.92, wo.alpha, 1e-9)
        assertTrue(wo.blend)
        assertEquals(0.92, objs.single { it.index == c.parts["portL"]!!.objectIndex }.alpha, 1e-9)

        // Paint config flows through: enamel 4 -> #2779dc, glass 2 -> #65727c / 0.76.
        c.cfg[0] = 4
        c.cfg[12] = 2
        val objs2 = IronYardVisuals.buildObjects(sim)
        assertEquals("#2779dc", objs2.single { it.index == hood.objectIndex }.color)
        assertEquals(1.0, objs2.single { it.index == hood.objectIndex }.alpha, 1e-9)
        val wo2 = objs2.single { it.index == wind.objectIndex }
        assertEquals("#65727c", wo2.color)
        assertEquals(0.76, wo2.alpha, 1e-9)
        assertTrue(wo2.blend)

        // Non-painted stock parts stay with the client's base mesh (no override object).
        assertTrue(objs.none { it.index == c.parts["frameAlloy"]!!.objectIndex })
    }

    @Test
    fun `impact shift offsets part pose adds twist and yields to hinge`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        val p = c.parts["lampL"]!!
        p.shift = CarPart.Shift(x = 1.0, y = 2.0, z = 3.0, twist = 12.0)
        val o = IronYardVisuals.buildObjects(sim).single { it.index == p.objectIndex }
        assertEquals(p.px + 1.0, o.position.x, 1e-9)
        assertEquals(p.py + 2.0, o.position.y, 1e-9)
        assertEquals(p.pz + 3.0, o.position.z, 1e-9)
        assertEquals(p.rx / IronYardMath.DEG, o.rotation.x, 1e-9)
        assertEquals(p.ry / IronYardMath.DEG, o.rotation.y, 1e-9)
        assertEquals((p.rz + 12.0) / IronYardMath.DEG, o.rotation.z, 1e-9)
        assertEquals(IronYardPalette.colorForPart(c, "lampL"), o.color)

        // Hinge wins over shift and uses the shared hinge pose without the twist.
        p.hinge = CarPart.Hinge(a = 15.0, side = 1.0)
        val o2 = IronYardVisuals.buildObjects(sim).single { it.index == p.objectIndex }
        val pose = with(IronYardVisuals) { computePartLocalPose(sim, c, p) }
        assertEquals(pose.pos.x, o2.position.x, 1e-9)
        assertEquals(pose.pos.y, o2.position.y, 1e-9)
        assertEquals(pose.pos.z, o2.position.z, 1e-9)
        assertEquals(pose.rot.z, o2.rotation.z, 1e-9)
    }

    @Test
    fun `loose glass debris keeps tinted alpha and blend`() {
        val sim = IronYardSimulation()
        val c = sim.cars[0]
        c.active = true
        c.X = 0.0; c.Z = 0.0; c.A = 0.0; c.hop = 0.0; c.sink = 0.0; c.pitch = 0.0; c.roll = 0.0
        val piece = c.parts["wind"]!!
        val f = IronYardProps.Loose(
            piece = piece, car = c, tire = false, panel = false,
            x = 4.0, z = 8.0, y = 6.0,
            vx = 0.0, vz = 0.0, vy = 0.0, angle = 0.0, spin = 0.0,
        )
        f.age = 1.0
        f.rest = 1
        sim.props.loose += f
        val o = IronYardVisuals.buildObjects(sim).single { it.index == piece.objectIndex }
        assertEquals("#182a36", o.color)
        assertEquals(0.92, o.alpha, 1e-9)
        assertTrue(o.blend)
        assertEquals(4.0, o.position.x, 1e-9)
        assertEquals(8.0, o.position.z, 1e-9)
    }

    @Test
    fun `car root carries stop intensity from braking state and drive updates braking flag`() {
        val sim = IronYardSimulation(seed = 42L)
        val c = sim.cars[sim.sel]
        c.braking = true
        assertEquals(0.0, rootEmissive(sim), 1e-9, "brake channel off in garage menu")

        sim.reset(false) // PLAYING with ready countdown
        c.braking = false
        assertEquals(0.25, rootEmissive(sim), 1e-9, "running tail glow in race")
        c.braking = true
        assertEquals(1.0, rootEmissive(sim), 1e-9, "brake bright intensity when braking")

        // Real drive(): Space handbrake lights braking flag, release turns it off.
        sim.ready = 0.0
        sim.keyDown("Space")
        repeat(10) { sim.advance(1.0 / 60.0) }
        assertTrue(sim.cars[sim.sel].braking, "Space brake sets car.braking")
        assertEquals(1.0, rootEmissive(sim), 1e-9)
        sim.keyUp("Space")
        sim.keys.remove("Space")
        repeat(5) { sim.advance(1.0 / 60.0) }
        assertFalse(sim.cars[sim.sel].braking, "releasing brake clears car.braking when coasting")
    }

    private fun rootEmissive(sim: IronYardSimulation): Double {
        val rootIdx = sim.cars[sim.sel].sceneCar.rootObjectIndex
        return IronYardVisuals.buildObjects(sim).single { it.index == rootIdx }.emissive
    }

    @Test
    fun `fx meshes use local root or world placement and stay in alpha emissive contract`() {
        val sim = IronYardSimulation()
        val c = sim.cars[sim.sel]
        c.active = true
        sim.setState(IronYardSimulation.State.PLAYING)
        c.X = 100.0; c.Z = 50.0; c.A = 0.0
        c.boost = true
        c.nos = 50.0
        sim.time = 1.0
        sim.clock = 1.0
        c.spark = IronYardCar.Spark(
            x = 100.0, z = 50.0, t = 0.9, f = 0.8,
            nx = 0.0, nz = 1.0, slide = 0.0, graze = false, low = false,
        )
        c.shards = IronYardCar.Shards(x = 130.0, y = 0.0, z = 80.0, t = 0.8, vx = 20.0, vz = 0.0)

        val meshes = with(IronYardVisuals) {
            buildMeshes(sim, IronYardMeshTracker(), tick = 10L, sequence = 1L, forceFullGeometry = true)
        }
        val n2o = meshes.single { it.id == 3_000_000 + c.i * 10 }
        assertEquals(c.sceneCar.rootObjectIndex, n2o.objectIndex)
        assertTrue(n2o.blend)
        assertEquals(1.0, n2o.emissive, 1e-9)
        assertTrue(n2o.positions.isNotEmpty())
        // Active stock jet must span a visible cone along Z (base -> apex ~45-75 units).
        val nz = n2o.positions.filterIndexed { idx, _ -> idx % 3 == 2 }
        assertTrue(nz.max() - nz.min() > 40.0, "N2O cone too short to be visible: ${nz.max() - nz.min()}")

        val sparks = meshes.single { it.id == 3_000_000 + c.i * 10 + 1 }
        assertEquals(-1, sparks.objectIndex)
        assertEquals(100.0, sparks.position.x, 1e-9)
        assertEquals(50.0, sparks.position.z, 1e-9)
        assertEquals(1.0, sparks.emissive, 1e-9)
        assertTrue(sparks.blend)
        // Spark vertices are origin-relative offsets (streak length ~20-60 units at u=0.1),
        // never carrying the +100/+50 world epicenter baked inside positions.
        val xs = sparks.positions.filterIndexed { idx, _ -> idx % 3 == 0 }
        assertTrue(xs.max() - xs.min() < 250.0, "spark local x spread out of expected range: ${xs.max() - xs.min()}")

        val shards = meshes.single { it.id == 3_000_000 + c.i * 10 + 2 }
        assertEquals(-1, shards.objectIndex)
        assertEquals(130.0, shards.position.x, 1e-9)
        assertEquals(80.0, shards.position.z, 1e-9)
        assertTrue(shards.blend)

        for (m in meshes) {
            assertTrue(m.alpha in 0.0..1.0, "mesh ${m.id} alpha out of 0..1: ${m.alpha}")
            assertTrue(m.emissive in 0.0..1.0, "mesh ${m.id} emissive out of 0..1: ${m.emissive}")
            assertTrue(m.positions.all { it.isFinite() })
        }
        for (o in IronYardVisuals.buildObjects(sim)) {
            assertTrue(o.alpha in 0.0..1.0, "object ${o.index} alpha out of 0..1: ${o.alpha}")
            assertTrue(o.emissive in 0.0..1.0, "object ${o.index} emissive out of 0..1: ${o.emissive}")
        }
    }
}