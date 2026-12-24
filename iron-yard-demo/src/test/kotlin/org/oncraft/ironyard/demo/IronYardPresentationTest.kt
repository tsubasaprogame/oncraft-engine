package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderVector3
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardPresentationTest {
    private val dt = 1.0 / 60.0

    private fun assertVec(expected: RenderVector3, actual: RenderVector3?, eps: Double = 1e-6) {
        val v = assertNotNull(actual)
        assertEquals(expected.x, v.x, eps)
        assertEquals(expected.y, v.y, eps)
        assertEquals(expected.z, v.z, eps)
    }

    @Test
    fun `shop inspect and playing cameras follow scripted modes`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation(1280, 720)

        val shop = presentation.snapshot(sim, 0.0, 0, 0)
        val hud = assertNotNull(shop.ironYardHud)
        assertEquals("shop", hud.mode)
        val cam = assertNotNull(shop.camera)
        assertEquals(RenderCameraMode.FIRST_PERSON, cam.mode)
        assertEquals((PI / 3.0).toFloat(), cam.fov)

        val c = sim.cars[sim.sel]
        val eye = assertNotNull(cam.eyePosition)
        // Horizontal orbit radius d from the band-framed formula and view ray aimed at target.
        val w = 1280.0
        val h = 720.0
        val aspect = w / h
        val tanX = kotlin.math.tan(cam.fov!!.toDouble() / 2.0) * aspect
        val targetFrac = 0.24
        val worldSpan = 0.88 * kotlin.math.hypot(2.17 * c.l, 2.2 * c.w)
        val depth = worldSpan / (2.0 * targetFrac * tanX)
        val d = depth / kotlin.math.hypot(1.0, 0.40)
        val a = sim.angle
        val centerFrac = (352.0 + (w - 316.0)) / (2.0 * w)
        val lat = -(2.0 * centerFrac - 1.0) * depth * tanX
        val tgt = RenderVector3(lat * cos(a), 38.0, -lat * sin(a))
        assertVec(
            RenderVector3(
                d * sin(a) + lat * cos(a),
                d * 0.40 + 38.0,
                d * cos(a) - lat * sin(a),
            ),
            cam.eyePosition,
        )
        val dx = tgt.x - eye.x
        val dy = tgt.y - eye.y
        val dz = tgt.z - eye.z
        assertEquals(kotlin.math.atan2(dx, dz).toFloat(), cam.yaw!!, 1e-5f)
        assertEquals(kotlin.math.atan2(dy, kotlin.math.hypot(dx, dz)).toFloat(), cam.pitch!!, 1e-5f)

        // The crash-test countdown resolves into the inspect lab after 3.6 s.
        sim.launch(false)
        var snapshot = presentation.snapshot(sim, dt, 1, 1)
        assertEquals("test", snapshot.ironYardHud!!.mode)
        var steps = 0
        while (sim.mode != IronYardSimulation.Mode.INSPECT && steps < 400) {
            sim.advance(dt)
            snapshot = presentation.snapshot(sim, dt, steps + 2L, steps + 2L)
            steps += 1
        }
        assertEquals(IronYardSimulation.Mode.INSPECT, sim.mode)
        assertTrue(steps < 400)
        val lab = assertNotNull(snapshot.ironYardHud)
        assertEquals("inspect", lab.mode)
        assertTrue(lab.labVisible)
        val crashed = sim.cars[sim.sel]
        assertEquals(crashed.hp > 0, lab.strikeEnabled)
        assertEquals(
            "№ 1 · " + (IronYardData.damageName[sim.lastZone] ?: "Нет удара") +
                " · " + Math.round(sim.peak * .072) + " км/ч по нормали",
            lab.labInfo,
        )
        assertTrue(sim.lastZone.isNotEmpty())
        assertTrue(sim.peak > 0.0)
        assertEquals(
            listOf("FL", "F", "FR", "L", "", "R", "BL", "B", "BR"),
            lab.labZones.map { it.key },
        )
        assertEquals(
            listOf("ПЛ", "НОС", "ПП", "ЛЕВ", "ЦЕНТР", "ПРАВ", "ЗЛ", "КОРМА", "ЗП"),
            lab.labZones.map { it.label },
        )
        assertTrue(lab.labText.startsWith("Зоны: нагрузка в баллах · Мощность "))
        assertTrue(lab.labText.contains(" · Узлов на петлях: "))
        assertTrue(lab.labText.endsWith(" см"), lab.labText)
        assertEquals(
            "ЛОБ · Потери: ${crashed.loss} · Осталось ${kotlin.math.ceil(crashed.hp).toInt()}%",
            lab.status,
        )
        assertEquals(listOf("FL", "FR", "BL", "BR"), lab.rubber.map { it.key })
        assertEquals(listOf("ПЛ", "ПП", "ЗЛ", "ЗП"), lab.rubber.map { it.label })
        assertTrue(lab.rubber.all { it.pressure in 0.0..1.0 })

        val inspect = assertNotNull(snapshot.camera)
        assertEquals(RenderCameraMode.FIRST_PERSON, inspect.mode)
        val p = sim.cars[sim.sel]
        val rival = sim.cars.firstOrNull { it !== p && it.active }
        val includeRival = rival != null && kotlin.math.hypot(p.X - rival.X, p.Z - rival.Z) < 900.0
        val ax = if (includeRival) 0.5 * (p.X + rival!!.X) else p.X
        val az = if (includeRival) 0.5 * (p.Z + rival!!.Z) else p.Z
        val sep = rival?.let { kotlin.math.hypot(p.X - it.X, p.Z - it.Z) } ?: 0.0
        val iWorldSpan = if (includeRival) max(520.0, sep + 2.17 * p.l) else 2.17 * p.l * 1.9
        val iTanX = kotlin.math.tan(PI / 6.0) * (1280.0 / 720.0)
        val iDepth = iWorldSpan / (2.0 * 0.38 * iTanX)
        val iD = iDepth / kotlin.math.hypot(1.0, 0.40)
        val iLat = -0.34 * iDepth * iTanX
        val ia = sim.angle + p.A
        val tx = ax + iLat * cos(ia)
        val tz = az - iLat * sin(ia)
        assertVec(
            RenderVector3(tx + iD * sin(ia), 30.0 + iD * 0.40, tz + iD * cos(ia)),
            inspect.eyePosition,
            eps = 1e-3,
        )
        // Player car must land in the free right area (ndc_x ~ +0.34, ndc_y ~ 0),
        // well clear of native left panels.
        val iEye = assertNotNull(inspect.eyePosition)
        val iyaw = inspect.yaw!!.toDouble()
        val ipitch = inspect.pitch!!.toDouble()
        val ifx = sin(iyaw) * cos(ipitch)
        val ify = sin(ipitch)
        val ifz = cos(iyaw) * cos(ipitch)
        var irx = -ifz; var iry = 0.0; var irz = ifx
        val irl = kotlin.math.hypot(irx, irz)
        irx /= irl; irz /= irl
        val iux = iry * ifz - irz * ify
        val iuy = irz * ifx - irx * ifz
        val iuz = irx * ify - iry * ifx
        val relx = p.X - iEye.x; val rely = 30.0 - iEye.y; val relz = p.Z - iEye.z
        val idepth = relx * ifx + rely * ify + relz * ifz
        val indcx = (relx * irx + relz * irz) / (idepth * iTanX)
        val indcy = (relx * iux + rely * iuy + relz * iuz) / (idepth * kotlin.math.tan(PI / 6.0))
        assertTrue(indcx in 0.05..0.65, "player car ndc_x=$indcx outside right lab area")
        assertTrue(indcy in -0.35..0.35, "player car ndc_y=$indcy outside vertical center")
    }

    @Test
    fun `shop camera keeps all cars inside native HUD side panels across 360 orbit`() {
        // Native shop panels in logical HUD units: left [16, 352], right [W-316, W-16].
        for ((w, h) in listOf(1024 to 576, 1280 to 720, 1920 to 1080)) {
            val sim = IronYardSimulation()
            val presentation = IronYardPresentation(w, h)
            sim.garage()
            sim.recoil = false
            sim.pulse = null
            var seq = 0L
            for (sel in 0 until 9) {
                sim.sel = sel
                val c = sim.cars[sel]
                val halfW = 1.16 * c.w
                val halfL = 1.16 * c.l
                val maxY = 0.96 * c.l
                for (step in 0 until 36) {
                    val a = 2.0 * PI * step / 36.0
                    sim.angle = a
                    sim.goal = a
                    val cam = assertNotNull(presentation.snapshot(sim, 0.0, seq, seq).camera)
                    seq += 1
                    val eye = assertNotNull(cam.eyePosition)
                    val yaw = cam.yaw!!.toDouble()
                    val pitch = cam.pitch!!.toDouble()
                    val fov = cam.fov!!.toDouble()
                    val fwdX = sin(yaw) * kotlin.math.cos(pitch)
                    val fwdY = sin(pitch)
                    val fwdZ = cos(yaw) * kotlin.math.cos(pitch)
                    // Matches Python/native right-handed basis used in visual check.
                    var rx = fwdY * 0.0 - fwdZ * 1.0
                    var ry = fwdZ * 0.0 - fwdX * 0.0
                    var rz = fwdX * 1.0 - fwdY * 0.0
                    val rLen = kotlin.math.hypot(rx, kotlin.math.hypot(ry, rz))
                    rx /= rLen; ry /= rLen; rz /= rLen
                    val ux = ry * fwdZ - rz * fwdY
                    val uy = rz * fwdX - rx * fwdZ
                    val uz = rx * fwdY - ry * fwdX
                    val tanHalfFov = kotlin.math.tan(fov / 2.0)
                    val aspect = w.toDouble() / h.toDouble()
                    for (x in listOf(-halfW, halfW)) {
                        for (y in listOf(0.0, maxY)) {
                            for (z in listOf(-halfL, halfL)) {
                                val px = c.X + x * cos(c.A) + z * sin(c.A) - eye.x
                                val py = y + (c.hop - c.sink) - eye.y
                                val pz = c.Z - x * sin(c.A) + z * cos(c.A) - eye.z
                                val depthAlong = px * fwdX + py * fwdY + pz * fwdZ
                                assertTrue(depthAlong > 0.0, "point behind camera sel=$sel a=$a")
                                val ndcX = (px * rx + py * ry + pz * rz) / (depthAlong * tanHalfFov * aspect)
                                val ndcY = (px * ux + py * uy + pz * uz) / (depthAlong * tanHalfFov)
                                val screenX = (ndcX + 1.0) * 0.5 * w
                                assertTrue(
                                    screenX >= 352.0 + 8.0 && screenX <= (w - 316.0) - 8.0,
                                    "car $sel outside free HUD band [352, ${w - 316}] at ${w}x$h: screenX=$screenX a=$a",
                                )
                                assertTrue(
                                    ndcY in -0.85..0.85,
                                    "car $sel vertical NDC out of frame: $ndcY at ${w}x$h",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `signal is emitted only during active race or crash test run`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation(1280, 720)

        // Shop: sim.time stays 0, which used to leak signal="СТАРТ".
        assertFalse(sim.busy)
        sim.garage()
        var hud = assertNotNull(presentation.snapshot(sim, dt, 0, 0).ironYardHud)
        assertEquals("", hud.signal)
        assertEquals(0, hud.signalCountdown)
        sim.time = 0.2
        hud = assertNotNull(presentation.snapshot(sim, dt, 1, 1).ironYardHud)
        assertEquals("", hud.signal)

        // Active race: countdown then START then toast.
        sim.newHeat(1)
        sim.ready = 2.4
        hud = assertNotNull(presentation.snapshot(sim, dt, 2, 2).ironYardHud)
        assertEquals("3", hud.signal)
        assertEquals(3, hud.signalCountdown)

        sim.ready = 0.0
        sim.time = 0.2
        hud = assertNotNull(presentation.snapshot(sim, dt, 3, 3).ironYardHud)
        assertEquals("СТАРТ", hud.signal)
        assertEquals(0, hud.signalCountdown)

        sim.toast = "МОЩНЫЙ ТАРАН  +90"
        sim.sub = "BISON"
        sim.until = 5.0
        sim.time = 4.0
        hud = assertNotNull(presentation.snapshot(sim, dt, 4, 4).ironYardHud)
        assertEquals("МОЩНЫЙ ТАРАН  +90", hud.signal)
        assertEquals("BISON", hud.signalSub)

        // Pausing hides race signal behind clean modal.
        sim.handleAction("pause")
        hud = assertNotNull(presentation.snapshot(sim, dt, 5, 5).ironYardHud)
        assertEquals("paused", hud.state)
        assertEquals("", hud.signal)
        assertEquals("", hud.signalSub)

        // Crash-test run (menu + test) can emit START, inspect lab must not.
        sim.garage()
        sim.launch(false)
        sim.ready = 0.0
        sim.time = 0.1
        hud = assertNotNull(presentation.snapshot(sim, dt, 6, 6).ironYardHud)
        assertEquals("test", hud.mode)
        assertEquals("СТАРТ", hud.signal)

        var guard = 0
        while (sim.mode != IronYardSimulation.Mode.INSPECT && guard < 200) {
            sim.advance(0.05)
            guard += 1
        }
        assertEquals(IronYardSimulation.Mode.INSPECT, sim.mode)
        hud = assertNotNull(presentation.snapshot(sim, dt, 7, 7).ironYardHud)
        assertEquals("inspect", hud.mode)
        assertEquals("", hud.signal)

        // Finished round never carries stale toast in signal.
        sim.handleAction("go")
        sim.ready = 0.0
        sim.time = 1.0
        sim.until = 10.0
        sim.toast = "УДАР"
        sim.cars[sim.sel].hp = 0.0
        sim.advance(dt)
        val overHud = assertNotNull(presentation.snapshot(sim, dt, 8, 8).ironYardHud)
        assertEquals("over", overHud.state)
        assertEquals("", overHud.signal)
    }

    @Test
    fun `recoil shifts the camera only while a pulse is fresh and enabled`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        sim.reset(false)
        sim.ready = 0.0
        sim.clock = 1.0
        val player = sim.cars[sim.sel]
        player.x = 0.0; player.z = 0.0; player.yaw = 0.0
        player.X = 0.0; player.Z = 0.0; player.A = 0.0
        player.vx = 0.0; player.vz = 0.0; player.boost = false

        sim.pulse = IronYardSimulation.Pulse(
            t = .95, amp = 1.0, nx = 1.0, nz = 0.0, dx = 0.0, dz = 0.0, graze = false,
        )
        sim.recoil = false
        val calm = assertNotNull(presentation.snapshot(sim, 0.0, 0, 0).camera)
        val calmEye = assertNotNull(calm.eyePosition)

        sim.recoil = true
        val shaken = assertNotNull(presentation.snapshot(sim, 0.0, 1, 0).camera)
        val u = .05
        val e = exp(-9 * u)
        val hit = e * sin(36 * u)
        val rattle = e * sin(107 * u)
        val lateral = hit * 19 + rattle * 2.5
        val vert = hit * 10 + rattle * 2.7
        assertNotEquals(calmEye, shaken.eyePosition)
        assertVec(
            RenderVector3(calmEye.x - lateral, calmEye.y + vert, calmEye.z),
            shaken.eyePosition,
            eps = 1e-5,
        )

        // Past the 0.52 s window the recoil stops contributing.
        sim.clock = 1.6
        val settled = assertNotNull(presentation.snapshot(sim, 0.0, 2, 0).camera)
        assertVec(calmEye, settled.eyePosition, eps = 1e-5)
        assertEquals(calm.yaw!!, settled.yaw!!, 1e-6f)

        // Shop mode ignores the playing/test recoil even with a fresh pulse.
        val shopSim = IronYardSimulation()
        val shopPresentation = IronYardPresentation()
        shopSim.pulse = IronYardSimulation.Pulse(
            t = .95, amp = 1.0, nx = 1.0, nz = 0.0, dx = 0.0, dz = 0.0, graze = false,
        )
        shopSim.clock = 1.0
        val indexed = assertNotNull(shopPresentation.snapshot(shopSim, 0.0, 0, 0).camera)
        shopSim.pulse = null
        val unindexed = assertNotNull(shopPresentation.snapshot(shopSim, 0.0, 1, 0).camera)
        assertVec(assertNotNull(unindexed.eyePosition), indexed.eyePosition)
    }

    @Test
    fun `frame smoothing updates transforms sink and bend lifecycle`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        sim.reset(false)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        c.X = 0.0; c.Z = 0.0; c.A = 0.0
        c.x = 100.0; c.z = -50.0; c.yaw = 0.4
        c.tires["FL"] = 0.0
        c.tires["FR"] = 1.0
        c.tires["BL"] = 1.0
        c.tires["BR"] = 1.0

        val part = c.parts.values.first()
        val src = FloatArray(3)
        val shown = FloatArray(3)
        part.bend = CarPart.Bend(src = src, shown = shown, start = sim.time, duration = 1.0)

        presentation.snapshot(sim, dt, 0, 0)
        val k = 1 - exp(-46 * dt)
        assertEquals(100.0 * k, c.X, 1e-9)
        assertEquals(-50.0 * k, c.Z, 1e-9)
        assertEquals(0.4 * k, c.A, 1e-9)
        assertEquals(c.r * .048, c.sink, 1e-9)
        assertNotNull(part.bend)

        // Once the bend window has elapsed the part drops the animation state.
        part.bend = CarPart.Bend(src = src, shown = shown, start = sim.time - 2.0, duration = 1.0)
        presentation.snapshot(sim, dt, 1, 0)
        assertEquals(null, part.bend)
    }

    @Test
    fun `crash lab reports damage mounts crush and tire chips`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        sim.launch(false)
        sim.lastZone = "F"
        sim.peak = 100.0
        sim.round = 2
        val c = sim.cars[sim.sel]
        c.damage["F"] = 1.2
        c.damage["FL"] = .5
        c.engine = .3
        c.broken = "BL"
        c.crush["F"] = 4.0
        c.crush["B"] = 3.0
        c.tires["FL"] = 0.0
        c.tires["FR"] = .42
        c.tires["BL"] = 1.0
        c.tires["BR"] = .9
        val ram = c.parts["mod_ram"] ?: c.parts["ram"]!!
        ram.free = false
        ram.mount = doubleArrayOf(.25, 0.0)
        val tail = c.parts["mod_tail"] ?: c.parts["tail"]!!
        tail.free = false
        tail.mount = doubleArrayOf(0.0, .3)
        val hinged = c.parts.values.count { it.hinge != null && !it.free }

        sim.reportTest(c)
        val hud = assertNotNull(presentation.snapshot(sim, 0.0, 0, 0).ironYardHud)
        assertTrue(hud.labVisible)
        assertTrue(hud.strikeEnabled)
        assertEquals("№ 2 · Передок · 7 км/ч по нормали", hud.labInfo)

        val byKey = hud.labZones.associateBy { it.key }
        assertEquals("НОС 12", byKey["F"]!!.text)
        assertEquals("ПЛ 5", byKey["FL"]!!.text)
        assertEquals("ЦЕНТР", byKey[""]!!.text)
        assertEquals(1.2, byKey["F"]!!.damage, 1e-9)

        val expectedLab = "Зоны: нагрузка в баллах · Мощность 89% · Отрыв: Заднее Л · " +
            "Узлов на петлях: $hinged · Крепления Л / П: Перед 75% / 100% · Зад 100% / 70% · " +
            "Смятие нос / корма: 8 / 6 см"
        assertEquals(expectedLab, hud.labText)

        val tires = hud.rubber.associateBy { it.key }
        assertEquals("ОТРЫВ", tires["FL"]!!.text)
        assertTrue(tires["FL"]!!.flat)
        assertEquals("42%", tires["FR"]!!.text)
        assertTrue(tires["FR"]!!.flat)
        assertEquals("100%", tires["BL"]!!.text)
        assertFalse(tires["BL"]!!.flat)
        assertEquals("90%", tires["BR"]!!.text)
        assertFalse(tires["BR"]!!.flat)

        c.hp = 0.0
        sim.reportTest(c)
        val wrecked = assertNotNull(presentation.snapshot(sim, 0.0, 1, 0).ironYardHud)
        assertFalse(wrecked.strikeEnabled)
    }

    @Test
    fun `trace writes brake marks and finish fills the standings board`() {
        val sim = IronYardSimulation()
        val presentation = IronYardPresentation()
        sim.reset(false)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        c.skid = true
        c.x = 0.0; c.z = 0.0
        sim.time = 0.0
        sim.trace()
        assertEquals(0, sim.markCursor)
        sim.time = .04
        c.x = 30.0
        sim.trace()
        assertEquals(2, sim.markCursor)
        assertTrue(sim.marks.any { it != 0f })

        // Snapshot the shop view first so OVER reuses the last camera like the script.
        val view = presentation.snapshot(sim, 0.0, 0, 0)
        assertNotNull(view.camera)
        sim.finish()
        val over = presentation.snapshot(sim, 0.0, 1, 0)
        assertNotNull(over.camera)
        val hud = assertNotNull(over.ironYardHud)
        assertEquals("over", hud.state)
        assertEquals("Следующий раунд", hud.againLabel)
        assertEquals(9, hud.board.size)
        assertEquals(List(9) { it + 1 }, hud.board.map { it.place })
        assertEquals(sim.sel, hud.board.single { it.player }.car)
        assertTrue(hud.boardText.isNotBlank())
        assertFalse(hud.labVisible)
    }
}
