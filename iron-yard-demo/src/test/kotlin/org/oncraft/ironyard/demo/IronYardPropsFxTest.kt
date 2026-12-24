package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardPropsFxTest {
    @Test
    fun `90s derby battle breaks props via physics contact and drives bounded FX pools`() {
        val host = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = host.simulation
        val scene = sim.scene
        val firePoolSize = scene.fxPools["Fire"]?.size ?: 0
        val smokePoolSize = scene.fxPools["Smoke"]?.size ?: 0
        val scorchPoolSize = scene.fxPools["Scorch"]?.size ?: 0
        val oilPoolSize = scene.fxPools["Oil"]?.size ?: 0

        var maxBrokenAtOnce = 0
        var sawBlast = false
        var sawSlick = false
        var explosionSoundCount = 0
        var target = -1
        var targetAge = 0

        for (tick in 1..5400) {
            if (sim.state != IronYardSimulation.State.PLAYING) {
                if (sim.state == IronYardSimulation.State.PAUSED) {
                    host.handleCommand(RenderCommand(commandId = "bt-resume-$tick", kind = RenderCommandKind.SET_IRON_YARD_INPUT, ironYardAction = "again"))
                } else {
                    host.handleCommand(RenderCommand(commandId = "bt-go-$tick", kind = RenderCommandKind.SET_IRON_YARD_INPUT, ironYardAction = "go"))
                }
            }

            if (sim.state == IronYardSimulation.State.PLAYING && tick % 6 == 0) {
                val player = sim.cars[sim.sel]
                // Choose a nearby unbroken barrel target (boom or oil preferred).
                val candidates = sim.props.props.filter { !it.broken && (it.t.kind == "boom" || it.t.kind == "oil") }
                    .ifEmpty { sim.props.props.filter { !it.broken } }
                if (candidates.isNotEmpty()) {
                    if (target !in candidates.indices || targetAge > 120) {
                        target = candidates.indices.minByOrNull { i ->
                            val b = candidates[i].body
                            if (b == null) Double.MAX_VALUE else kotlin.math.hypot(b.C[0] - player.x, b.C[2] - player.z)
                        } ?: 0
                        targetAge = 0
                    }
                    targetAge += 6
                    val chosen = candidates[target.coerceIn(candidates.indices)]
                    val b = chosen.body
                    if (b != null) {
                        val desired = kotlin.math.atan2(b.C[0] - player.x, b.C[2] - player.z)
                        val err = IronYardMath.wrap(desired - player.yaw)
                        val keys = mutableListOf("KeyW")
                        if (err > 0.12) keys += "KeyA" else if (err < -0.12) keys += "KeyD"
                        if (tick % 45 == 0) keys += "ShiftLeft"
                        keys.sort()
                        host.handleCommand(
                            RenderCommand(
                                commandId = "bt-keys-$tick",
                                kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                                ironYardKeys = keys,
                            ),
                        )
                    }
                }
            }

            val snap = host.stepTick() ?: continue
            val simScene = snap.ironYardScene
            val objIndices = simScene?.objects.orEmpty().map { it.index }
            assertEquals(objIndices.size, objIndices.toSet().size, "duplicate object override index at tick $tick")
            val meshIds = simScene?.meshes.orEmpty().map { it.id }
            assertEquals(meshIds.size, meshIds.toSet().size, "duplicate mesh id at tick $tick")

            if (tick % 10 == 0) {
                maxBrokenAtOnce = maxOf(maxBrokenAtOnce, sim.props.props.count { it.broken })
                if (sim.props.blasts.isNotEmpty()) sawBlast = true
                if (sim.props.slicks.isNotEmpty()) sawSlick = true
                for (p in sim.props.props) {
                    val b = p.body ?: continue
                    val r = kotlin.math.hypot(b.C[0], b.C[2])
                    assertTrue(r.isFinite() && b.C[1].isFinite(), "non-finite prop body position ${p.type}")
                    if (!p.broken) {
                        assertTrue(r < 1150.0, "unbroken prop body outside arena at tick $tick: r=$r (${b.C[0]}, ${b.C[2]})")
                    }
                }
                var fireVis = 0; var smokeVis = 0; var scorchVis = 0; var oilVis = 0
                for ((idx, d) in sim.props.fxState) {
                    if (!d.visible) continue
                    when {
                        scene.objects[idx].name.startsWith("FX Fire") -> fireVis++
                        scene.objects[idx].name.startsWith("FX Smoke") -> smokeVis++
                        scene.objects[idx].name.startsWith("FX Scorch") -> scorchVis++
                        scene.objects[idx].name.startsWith("FX Oil") -> oilVis++
                    }
                }
                assertTrue(fireVis <= firePoolSize, "fire pool overflow: $fireVis > $firePoolSize")
                assertTrue(smokeVis <= smokePoolSize, "smoke pool overflow: $smokeVis > $smokePoolSize")
                assertTrue(scorchVis <= scorchPoolSize, "scorch pool overflow: $scorchVis > $scorchPoolSize")
                assertTrue(oilVis <= oilPoolSize, "oil pool overflow: $oilVis > $oilPoolSize")
                assertTrue(sim.soundEvents.size <= 256)
            }
            explosionSoundCount += snap.ironYardHud?.sound.orEmpty().count { it.kind == "explosion" }
        }

        println("IRON YARD prop battle soak: maxBrokenAtOnce=$maxBrokenAtOnce sawBlast=$sawBlast sawSlick=$sawSlick explosionSounds=$explosionSoundCount")
        assertTrue(maxBrokenAtOnce > 0, "physics driving in derby must break props, not only direct breakProp calls")
        assertTrue(sawBlast, "barrel explosions (blasts) must occur during battle")
        assertTrue(sawSlick, "oil spills (slicks) must occur during battle")
        assertTrue(explosionSoundCount > 0, "explosion sound events must reach HUD snapshots in battle")
    }

    @Test
    fun `sound drain emits at most 32 oldest events and preserves overflow`() {
        val sim = IronYardSimulation(seed = 7L)
        for (i in 0 until 40) {
            sim.soundEvents += org.oncraft.render.api.RenderIronYardSound(
                kind = "hit", x = i.toDouble(), y = 0.0, z = 0.0, strength = 1.0,
            )
        }
        val first = sim.drainSoundEvents()
        assertEquals(32, first.size)
        assertEquals(0.0, first.first().x, 1e-9)
        assertEquals(31.0, first.last().x, 1e-9)
        assertEquals(8, sim.soundEvents.size, "overflow events must stay buffered, not be cleared away")

        val second = sim.drainSoundEvents()
        assertEquals(8, second.size)
        assertEquals(32.0, second.first().x, 1e-9)
        assertTrue(sim.soundEvents.isEmpty())
        assertTrue(sim.drainSoundEvents().isEmpty())
    }

    @Test
    fun `every intact prop physics body center sits at visual prop position inside arena`() {
        val sim = IronYardSimulation(seed = 42L)
        sim.garage()
        for (p in sim.props.props) {
            val b = p.body ?: error("missing body for prop ${p.sceneProp.code}")
            val dFromRoot = kotlin.math.hypot(b.C[0] - p.p0[0], b.C[2] - p.p0[2])
            assertTrue(
                dFromRoot < b.he[0] + b.he[2] + 5.0,
                "prop ${p.sceneProp.code} body center ${b.C[0]},${b.C[2]} displaced from visual root ${p.p0[0]},${p.p0[2]} by $dFromRoot",
            )
            val r = kotlin.math.hypot(b.C[0], b.C[2])
            assertTrue(r < 1100.0, "prop ${p.sceneProp.code} physics body outside arena wall: r=$r at ${b.C[0]},${b.C[2]}")
            assertTrue(p.off[0].let { kotlin.math.abs(it) } < 500.0 && kotlin.math.abs(p.off[2]) < 500.0, "prop local off must not contain scene p0: ${p.off.toList()}")
        }
    }

    @Test
    fun `fuel drum and oil barrel emit fire smoke scorch oil decals and explosion sound`() {
        val sim = IronYardSimulation(seed = 1234567L)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.mode = IronYardSimulation.Mode.NONE
        sim.ready = 0.0
        sim.advance(1.0 / 60.0)
        val player = sim.cars[sim.sel]
        val startScore = player.score

        val boom = sim.props.props.first { it.t.kind == "boom" }
        val oil = sim.props.props.first { it.t.kind == "oil" }
        sim.props.breakProp(boom, nx = 0.0, nz = 1.0, vn = 300.0, src = player)
        sim.props.breakProp(oil, nx = 0.0, nz = 1.0, vn = 300.0, src = player)
        assertTrue(boom.broken && oil.broken)
        assertTrue(player.score >= startScore + 60 + 25, "boom + drum score awarded: ${player.score - startScore}")

        val presentation = IronYardPresentation(1280, 720)
        // Drain early sound (none explosive yet) before queue fires.
        presentation.snapshot(sim, 0.016, 1L, 1L)

        repeat(20) { sim.advance(1.0 / 60.0) } // ~0.33s into blast: fire & smoke alive
        val snapshot = presentation.snapshot(sim, 0.05, 2L, 2L)
        assertEquals("playing", snapshot.ironYardHud?.state, "race still running after blast")

        val objects = assertNotNull(snapshot.ironYardScene).objects.associateBy { it.index }
        val fire = sim.scene.fxPools["Fire"].orEmpty().mapNotNull { objects[it.index] }
        val smoke = sim.scene.fxPools["Smoke"].orEmpty().mapNotNull { objects[it.index] }
        val scorch = sim.scene.fxPools["Scorch"].orEmpty().mapNotNull { objects[it.index] }
        val slicks = sim.scene.fxPools["Oil"].orEmpty().mapNotNull { objects[it.index] }

        assertTrue(fire.isNotEmpty(), "active fire FX emitted in scene objects")
        assertTrue(smoke.isNotEmpty(), "active smoke FX emitted in scene objects")
        assertTrue(scorch.isNotEmpty(), "scorch decal emitted in scene objects")
        assertTrue(slicks.isNotEmpty(), "oil slick decal emitted in scene objects")

        for (f in fire) {
            assertTrue(f.visible && f.blend)
            assertEquals(1.0, f.emissive, 1e-9)
            assertTrue(f.alpha in 0.05..1.0, "fire alpha fraction in 0..1: ${f.alpha}")
            assertTrue(f.scale.x > 10.0, "fire scaled up from unit IYS1 mesh: ${f.scale.x}")
        }
        for (s in smoke) {
            assertTrue(s.visible && s.blend)
            assertEquals(0.0, s.emissive, 1e-9)
            assertTrue(s.alpha in 0.01..1.0, "smoke alpha fraction in 0..1: ${s.alpha}")
        }
        for (o in slicks) {
            assertTrue(o.visible && o.blend)
            assertTrue(o.alpha in 0.0..1.0)
            assertTrue(o.scale.x > 1.0, "slick radius expands from unit mesh")
        }
        for (sc in scorch) {
            assertTrue(sc.visible)
            assertTrue(sc.scale.x >= 50.0)
        }

        val sounds = snapshot.ironYardHud?.sound.orEmpty()
        assertTrue(sounds.any { it.kind == "explosion" }, "explosion sound delivered in HUD sound channel: $sounds")
        val nextSnap = presentation.snapshot(sim, 0.0, 3L, 3L)
        assertEquals(0, nextSnap.ironYardHud?.sound?.size ?: 0, "sound buffer drained per snapshot")
    }

    @Test
    fun `fx pools stay hidden when idle and scorch persists after fire fades`() {
        val sim = IronYardSimulation(seed = 99L)
        val presentation = IronYardPresentation(1280, 720)
        // Idle garage snapshot must not emit FX pool objects.
        val idle = assertNotNull(presentation.snapshot(sim, 0.016, 1L, 1L).ironYardScene)
        val fxIndices = sim.props.fxState.keys
        assertTrue(idle.objects.none { it.index in fxIndices }, "no FX pool objects visible in idle garage")

        // Long run: fire ends at 0.95s, smoke at 2.6s, scorch and oil stay visible.
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.mode = IronYardSimulation.Mode.NONE
        sim.ready = 0.0
        sim.time = 10.0
        sim.props.explode(x = 400.0, z = 400.0, src = null)
        sim.props.spill(x = 430.0, z = 410.0)
        // Keep car far from blast so player HP unaffected and state stays PLAYING.
        repeat(260) { sim.advance(1.0 / 60.0) } // ~4.3s > smoke lifetime
        val snap = presentation.snapshot(sim, 0.05, 2L, 2L)
        assertEquals("playing", snap.ironYardHud?.state)
        val objs = assertNotNull(snap.ironYardScene).objects.associateBy { it.index }
        for ((idx, d) in sim.props.fxState) {
            val o = objs[idx]
            assertEquals(d.visible, o?.visible == true, "scene override visibility must match fxState for $idx")
        }
        val scorchVisible = sim.scene.fxPools["Scorch"].orEmpty().count { fx -> sim.props.fxState[fx.index]?.visible == true }
        assertTrue(scorchVisible >= 1, "scorch mark persists after fire and smoke fade")
        val oilVisible = sim.scene.fxPools["Oil"].orEmpty().count { fx -> sim.props.fxState[fx.index]?.visible == true }
        assertTrue(oilVisible >= 1, "oil slick persists on ground")
    }
}
