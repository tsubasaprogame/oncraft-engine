package org.oncraft.ironyard.demo

import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderIronYardHud
import org.oncraft.render.api.RenderIronYardObject
import org.oncraft.render.api.RenderIronYardRadarDot
import org.oncraft.render.api.RenderIronYardRankRow
import org.oncraft.render.api.RenderIronYardScene
import org.oncraft.render.api.RenderIronYardShopOption
import org.oncraft.render.api.RenderIronYardSpecBar
import org.oncraft.render.api.RenderIronYardTire
import org.oncraft.render.api.RenderIronYardZone
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase

/**
 * Presentation step of the IRON YARD port: mirrors the original script's
 * per-frame render-loop side effects (smoothed transforms, FX aging, loose
 * cleanup, camera `aim`, recoil) and builds the additive `ironYardHud` payload.
 */
class IronYardPresentation(
    var width: Int = DEFAULT_WIDTH,
    var height: Int = DEFAULT_HEIGHT,
) {
    private var camera: RenderCamera? = null
    internal val meshTracker = IronYardMeshTracker()

    fun snapshot(
        sim: IronYardSimulation,
        dtRaw: Double,
        sequence: Long,
        tick: Long,
        forceFullGeometry: Boolean = false,
    ): RenderSnapshot {
        val dt = IronYardMath.clip(dtRaw, 0.0, 0.05)
        camera = cameraFor(sim, dt)
        val objects = IronYardVisuals.buildObjects(sim).toMutableList()
        val marksDirty = sim.marksDirty
        // A newly connected client needs the whole skid-mark buffer even when
        // no new trace was written since the last publication. Coalescing already
        // merges marks via `mergeIronYardSnapshots`; the 120-tick resend is an extra
        // cheap idempotent self-heal. Client applies marks as full replacement.
        val periodicFull = tick > 0L && tick % 120L == 0L
        val marksChanged = marksDirty || forceFullGeometry || periodicFull
        val marks = if (marksChanged) sim.marks.map { it.toDouble() } else emptyList()
        sim.marksDirty = false
        if (marksDirty || sim.marks.any { it != 0f }) {
            // The BrakeTrails object itself is only meaningful next to marks.
            val trail = sim.scene.objectsByName["BrakeTrails"]
            if (trail != null && objects.none { it.index == trail.index }) {
                objects += RenderIronYardObject(
                    index = trail.index,
                    position = RenderVector3(trail.px, trail.py, trail.pz),
                    rotation = RenderVector3(
                        trail.rx / IronYardMath.DEG,
                        trail.ry / IronYardMath.DEG,
                        trail.rz / IronYardMath.DEG,
                    ),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForFx("BrakeTrails"),
                    emissive = 0.0,
                    alpha = 1.0,
                    blend = true,
                )
            }
        }
        return RenderSnapshot(
            sequence = sequence,
            tick = tick,
            systemId = "iron-yard",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            camera = camera,
            ironYardHud = buildHud(sim),
            ironYardScene = run {
                val meshes = IronYardVisuals.buildMeshes(sim, meshTracker, tick, sequence, forceFullGeometry)
                if (objects.isEmpty() && marks.isEmpty() && meshes.isEmpty()) null
                else RenderIronYardScene(objects = objects, meshes = meshes, marks = marks, marksChanged = marksChanged)
            },
        )
    }

    // --------------------------------------------------------------- visuals

    private fun cameraFor(sim: IronYardSimulation, dt: Double): RenderCamera? {
        return when {
            sim.state == IronYardSimulation.State.MENU && sim.mode == IronYardSimulation.Mode.INSPECT ->
                inspectCamera(sim)
            sim.state == IronYardSimulation.State.MENU && sim.mode == IronYardSimulation.Mode.SHOP ->
                viewCamera(sim)
            sim.state == IronYardSimulation.State.MENU -> {
                renderVisuals(sim, dt)
                impactCamera(sim)
            }
            sim.state == IronYardSimulation.State.PLAYING -> {
                renderVisuals(sim, dt)
                playingCamera(sim, dt)
            }
            else -> camera
        }
    }

    private fun renderVisuals(sim: IronYardSimulation, dt: Double) {
        if (sim.state == IronYardSimulation.State.PLAYING) {
            sim.trace()
            // JS drawProps runs each render frame while playing: writes body poses,
            // prop roots, trash deformation and blast/slick FX before buildObjects.
            sim.props.draw()
        }
        val k = 1 - exp(-46 * dt)
        for (c in sim.cars) {
            if (!c.active) continue
            if (!sim.dry) c.lit = c.boost
            if (c.broken != null && hypot(c.vx, c.vz) > 170 &&
                (c.spark == null || sim.time - c.spark!!.t > .29)
            ) {
                val w = c.parts["wheel${c.broken}"]
                if (w != null) {
                    c.spark = IronYardCar.Spark(
                        x = c.x + w.px * cos(c.A) + w.pz * sin(c.A),
                        z = c.z + w.pz * cos(c.A) - w.px * sin(c.A),
                        t = sim.time,
                        f = .55,
                        low = true,
                    )
                }
            }
            c.shards?.let { if (sim.time - it.t > 1.25) c.shards = null }
            c.spark?.let { if (sim.time - it.t > .56) c.spark = null }
            c.X = IronYardMath.mix(c.X, c.x, k)
            c.Z = IronYardMath.mix(c.Z, c.z, k)
            c.A += k * IronYardMath.wrap(c.yaw - c.A)
            val totalTires = TIRE_KEYS.sumOf { c.tires[it] ?: 1.0 }
            val strutSink = if (sim.state == IronYardSimulation.State.PLAYING) min(2.4, c.susp.values.sum() * .18) else 0.0
            c.sink = min(4.2, c.r * .048 * (4 - totalTires)) + strutSink
            for (p in c.parts.values) {
                val bend = p.bend ?: continue
                val t = IronYardMath.clip((sim.time - bend.start) / bend.duration, 0.0, 1.0)
                val s = if (p.free) 1.0 else 1 - (1 - t) * (1 - t) * (1 - 3.25 * t)
                val v = p.mesh?.v
                if (v != null && v.size == bend.shown.size && v.size == bend.src.size) {
                    for (i in v.indices) {
                        bend.shown[i] = IronYardMath.mix(bend.src[i].toDouble(), v[i].toDouble(), s).toFloat()
                    }
                }
                if (t >= 1 || p.free) p.bend = null
            }
        }
        var j = sim.props.loose.size - 1
        while (j >= 0) {
            val f = sim.props.loose[j]
            if (f.age > 5.5 || j < sim.props.loose.size - 42) {
                sim.props.loose.removeAt(j)
            }
            j--
        }
    }

    private fun aim(
        sim: IronYardSimulation,
        x: Double,
        y: Double,
        z: Double,
        tx: Double,
        ty: Double,
        tz: Double,
    ): RenderCamera {
        var ex = x
        var ey = y
        var ez = z
        var lx = tx
        var ly = ty
        var lz = tz
        val pulse = sim.pulse
        if (sim.recoil && pulse != null && sim.clock - pulse.t < .52 &&
            (sim.state == IronYardSimulation.State.PLAYING || sim.mode == IronYardSimulation.Mode.TEST)
        ) {
            val u = sim.clock - pulse.t
            val e = pulse.amp * exp(-9 * u)
            val hit = e * sin(36 * u)
            val rattle = e * sin(107 * u)
            val lateral = hit * 19 + rattle * 2.5
            val vert = hit * 10 + rattle * 2.7
            ex -= lateral * pulse.nx
            ez -= lateral * pulse.nz
            ey += vert
            lx += pulse.nx * hit * 4
            lz += pulse.nz * hit * 4
            ly -= vert * .32
        }
        val dx = lx - ex
        val dz = lz - ez
        val yaw = atan2(dx, dz)
        val pitch = atan2(ly - ey, hypot(dx, dz))
        return RenderCamera(
            mode = RenderCameraMode.FIRST_PERSON,
            eyePosition = RenderVector3(ex, ey, ez),
            yaw = yaw.toFloat(),
            pitch = pitch.toFloat(),
            fov = FOV_Y,
        )
    }

    /**
     * Shop camera framed for the native garage HUD, which has panels on BOTH sides
     * (left card ends at logical x=352, right category/options card starts at W-316;
     * see `build_iron_yard_hud` in `wgpu-renderer/src/overlay.rs`). The Spline script
     * shifted the car left by `d*ar*.13` for a single right-hand sidebar, which pushed
     * half the car behind the native left panel. IYS1 meshes are ~2.17x longer and
     * ~2.2x wider than physics `l`/`w`, so distance is derived from scene-space size.
     */
    private fun viewCamera(sim: IronYardSimulation): RenderCamera {
        val w = width.coerceAtLeast(1).toDouble()
        val h = height.coerceAtLeast(1).toDouble()
        val a = sim.angle
        val c = sim.cars[sim.sel]
        val small = width <= 720 || height <= 510

        val margin = 16.0
        val leftEnd = min(margin + min(336.0, w - 2.0 * margin), w - margin)
        val optLeft = max(w - margin - 300.0, margin)
        val (bandLeft, bandRight) = when {
            optLeft - leftEnd >= 140.0 -> leftEnd to optLeft
            w - margin - leftEnd >= 140.0 -> leftEnd to (w - margin)
            else -> margin to (w - margin)
        }
        val bandWFrac = max(0.15, (bandRight - bandLeft) / w)
        val targetFrac = min(if (small) 0.30 else 0.24, bandWFrac * 0.74)
        val aspect = (w / h).coerceIn(1.05, 1.85)
        val tanX = tan(FOV_Y.toDouble() / 2.0) * aspect
        val worldSpan = 0.88 * hypot(2.17 * c.l, 2.2 * c.w)
        val depth = worldSpan / (2.0 * targetFrac * tanX)
        val pitchSlope = if (small) 0.36 else 0.40
        val d = depth / hypot(1.0, pitchSlope)

        // Translating eye+target by lat along camera-right (cos a, 0, -sin a) keeps the
        // view direction parallel and places the car at desiredNdcX; with ty at car
        // mid-height the car center also lands on ndc_y = 0.
        val centerFrac = (bandLeft + bandRight) / (2.0 * w)
        val desiredNdcX = 2.0 * centerFrac - 1.0
        val lat = -desiredNdcX * depth * tanX
        val ty = 38.0
        val rightX = cos(a)
        val rightZ = -sin(a)
        return aim(
            sim,
            c.X + d * sin(a) + lat * rightX,
            d * pitchSlope + ty,
            c.Z + d * cos(a) + lat * rightZ,
            c.X + lat * rightX,
            ty,
            c.Z + lat * rightZ,
        )
    }

    private fun inspectCamera(sim: IronYardSimulation): RenderCamera {
        val w = width.coerceAtLeast(1).toDouble()
        val h = height.coerceAtLeast(1).toDouble()
        val c = sim.cars[sim.sel]
        val a = sim.angle + c.A
        val compact = width <= 720 || height <= 510
        // Native lab HUD occupies the left column (top card, speed/angle panel and
        // bottom-left lab report reaching x≈556 logical px). The Spline camera
        // offset=d*.12 pushed the car further left behind those panels; frame the
        // car (and nearby rival) in the free right half instead.
        val rival = sim.cars.firstOrNull { it !== c && it.active }
        val sep = rival?.let { hypot(c.X - it.X, c.Z - it.Z) } ?: Double.POSITIVE_INFINITY
        val includeRival = !compact && rival != null && sep < 900.0
        val ax = if (includeRival) 0.5 * (c.X + rival!!.X) else c.X
        val az = if (includeRival) 0.5 * (c.Z + rival!!.Z) else c.Z
        val worldSpan = if (includeRival) max(520.0, sep + 2.17 * c.l) else 2.17 * c.l * 1.9
        val aspect = (w / h).coerceIn(1.05, 1.85)
        val tanX = tan(FOV_Y.toDouble() / 2.0) * aspect
        val targetWFrac = if (compact) 0.62 else 0.38
        val depth = worldSpan / (2.0 * targetWFrac * tanX)
        val pitchSlope = 0.40
        val d = depth / hypot(1.0, pitchSlope)
        val desiredNdcX = if (compact) 0.0 else 0.34
        val lat = -desiredNdcX * depth * tanX
        val ty = 30.0
        val tx = ax + lat * cos(a)
        val tz = az - lat * sin(a)
        return aim(
            sim,
            tx + d * sin(a),
            ty + d * pitchSlope,
            tz + d * cos(a),
            tx,
            ty,
            tz,
        )
    }

    private fun impactCamera(sim: IronYardSimulation): RenderCamera {
        val w = width.coerceAtLeast(1).toDouble()
        val h = height.coerceAtLeast(1).toDouble()
        val testID = sim.angleTestIndex
        val side = if (testID >= 2 && testID < 8) (if (testID % 2 != 0) -1.0 else 1.0) else 1.0
        val a = (if (testID == 8) 1.15 else if (testID < 2) .28 else side * (if (testID >= 6) 2.38 else .82)) +
            .24 * sim.time
        val d = (475 + max(0.0, 1 - sim.time * 1.22) * 630) * max(1.0, 1.29 * h / w)
        val p = sim.cars[sim.sel]
        val baseX = if (sim.impactTime < 0) 0.0 else p.X * .74
        val baseZ = if (sim.impactTime < 0) 0.0 else p.Z * .74
        // Nudge view slightly left of the action (ndc_x +0.14 -> x_frac 0.57) so the
        // line-up clears the left crash-test panel (logical x <= 376).
        val aspect = (w / h).coerceIn(1.05, 1.85)
        val tanX = tan(FOV_Y.toDouble() / 2.0) * aspect
        val depth = hypot(d, d * .57)
        val lat = -0.14 * depth * tanX
        val tx = baseX + lat * cos(a)
        val tz = baseZ - lat * sin(a)
        return aim(
            sim,
            tx + d * sin(a),
            d * .57 + 32.0,
            tz + d * cos(a),
            tx,
            32.0,
            tz,
        )
    }

    private fun playingCamera(sim: IronYardSimulation, dt: Double): RenderCamera {
        val p = sim.cars[sim.sel]
        val k = 1 - exp(-6 * dt)
        sim.boostPull = IronYardMath.mix(sim.boostPull, if (p.boost) 1.0 else 0.0, k)
        val follow = 490 + sim.boostPull * 65
        sim.cx = IronYardMath.mix(sim.cx, p.X - sin(p.A) * follow, k)
        sim.cz = IronYardMath.mix(sim.cz, p.Z - cos(p.A) * follow, k)
        val height = 270 + 85 * IronYardMath.clip((hypot(sim.cx, sim.cz) - 980) / 370.0, 0.0, 1.0)
        val cam = aim(
            sim,
            sim.cx,
            height,
            sim.cz,
            p.X + sin(p.A) * 85,
            28.0,
            p.Z + cos(p.A) * 85,
        )
        sim.shake *= exp(-8 * dt)
        return cam
    }

    // ------------------------------------------------------------------- HUD

    private fun buildHud(sim: IronYardSimulation): RenderIronYardHud {
        val p = sim.cars[sim.sel]
        val speed = hypot(p.vx, p.vz)
        val km = Math.round(speed * .072).toInt()
        val forward = p.vx * sin(p.yaw) + p.vz * cos(p.yaw)
        val gear = if (km < 2) "N" else if (forward < 0) "R" else "D" + min(6, 1 + floor(km / 18.0).toInt())
        val remaining = max(0.0, ceil(120.0 - sim.time)).toInt()
        val timer = String.format(Locale.ROOT, "%d:%02d", remaining / 60, remaining % 60)
        val alive = sim.cars.count { it.hp > 0 }
        val stats = "#" + IronYardData.numbers[sim.sel] + "  /  " + alive + " из 9   •   " +
            ceil(p.hp).toInt() + "%"
        val tireWarn = TIRE_KEYS.filter { (p.tires[it] ?: 1.0) < .65 }.joinToString(" · ") { key ->
            val v = p.tires[key] ?: 0.0
            IronYardData.damageName[key] + ": " + (if (v != 0.0) Math.round(100 * v).toString() + "%" else "отрыв")
        }
        val susp = p.susp.values.sum()
        val heatTag = if (sim.state == IronYardSimulation.State.PLAYING && p.heat > .85) " · ПЕРЕГРЕВ" else ""
        val fireTag = if (sim.state == IronYardSimulation.State.PLAYING && p.tankIntegrity < .35 && p.tankFuel > 0.0) " · ПОЖАР В БАКЕ" else ""
        val spoilerPart = p.parts["mod_spoiler"] ?: p.parts["spoiler"]
        val wingLost = spoilerPart == null || spoilerPart.free || spoilerPart.off
        val wingTag = if (sim.state == IronYardSimulation.State.PLAYING && p.setup.wing >= .2 && wingLost) " · БЕЗ АНТИКРЫЛА" else ""
        val brakeTag = if (sim.state == IronYardSimulation.State.PLAYING && p.brakeHeat > .48) " · ТОРМОЗА ПЕРЕГРЕТЫ" else ""
        val damage = (if (sim.time - p.lastTime < 2) p.lastHit + " / " else "") +
            "Двиг " + Math.round(100 - 37 * p.engine) + "%" + heatTag + fireTag + wingTag + brakeTag + " · Подв " +
            Math.round(100 - 10 * susp) + "% · Потери " + p.loss

        // Signal is only meaningful while a race or crash-test run is actually
        // executing; in shop `sim.time` stays 0 so an unguarded check emitted
        // "СТАРТ" into shop HUD JSON (only hidden by the native early return).
        val signalActive = sim.state == IronYardSimulation.State.PLAYING ||
            (sim.state == IronYardSimulation.State.MENU && sim.mode == IronYardSimulation.Mode.TEST)
        val signal: String
        val signalSub: String
        val countdown: Int
        if (!signalActive) {
            countdown = 0
            signal = ""
            signalSub = ""
        } else if (sim.ready > 0) {
            countdown = ceil(sim.ready).toInt()
            signal = countdown.toString()
            signalSub = ""
        } else if (sim.time < .68) {
            countdown = 0
            signal = "СТАРТ"
            signalSub = ""
        } else if (sim.time < sim.until) {
            countdown = 0
            signal = sim.toast
            signalSub = sim.sub
        } else {
            countdown = 0
            signal = ""
            signalSub = ""
        }

        return RenderIronYardHud(
            state = sim.state.name.lowercase(Locale.ROOT),
            mode = sim.mode.name.lowercase(Locale.ROOT),
            selectedCar = sim.sel,
            category = sim.catID,
            angleDegrees = sim.angle * IronYardMath.DEG,
            status = sim.statusText,
            specText = sim.specText,
            hint = sim.hintText,
            note = sim.noteText,
            optionIndex = sim.optionIndexText,
            paintVisible = sim.paintVisible,
            paintValue = sim.paintValue,
            testLabel = sim.testButtonText,
            againLabel = sim.againText,
            message = sim.messageText,
            summary = sim.summaryText,
            boardText = sim.boardText,
            board = sim.boardRows.map {
                RenderIronYardRankRow(
                    place = it.place,
                    car = it.car,
                    name = it.name,
                    hp = it.hp,
                    wrecked = it.wrecked,
                    score = it.score,
                    total = it.total,
                    player = it.player,
                )
            },
            specBars = sim.specBars.map { RenderIronYardSpecBar(it.label, it.fraction, it.value) },
            presetActive = sim.presetActive.toList(),
            options = sim.shopOptions.map {
                RenderIronYardShopOption(it.index, it.label, it.swatch, it.chosen)
            },
            speedKmh = km,
            gear = gear,
            nos = p.nos,
            boosting = p.boost,
            timer = timer,
            heatLabel = "РАУНД ${sim.heat} / 3",
            signal = signal,
            signalSub = signalSub,
            signalCountdown = countdown,
            stats = stats,
            damage = damage,
            tireWarn = tireWarn,
            hpFraction = (p.hp / 100.0).coerceIn(0.0, 1.0),
            rankTitle = "ОБЩИЙ ЗАЧЁТ",
            rankRows = liveRankRows(sim),
            labVisible = sim.labVisible,
            labInfo = sim.labInfo,
            labText = sim.labText,
            labZones = sim.labZones.map {
                RenderIronYardZone(it.key, it.label, it.damage, it.text)
            },
            rubber = sim.rubber.map {
                RenderIronYardTire(it.key, it.label, it.pressure, it.text, it.flat)
            },
            strikeEnabled = sim.strikeEnabled,
            radar = radar(sim),
            muted = sim.muted,
            soundLabel = if (sim.muted) "Звук: выкл" else "Звук: вкл",
            recoil = sim.recoil,
            kickLabel = if (sim.recoil) "Тряска: вкл" else "Тряска: выкл",
            velocityKmh = sim.velocityKmh,
            angleTest = sim.angleTestIndex,
            sound = sim.drainSoundEvents(),
            carNames = IronYardData.names,
        )
    }

    private fun liveRankRows(sim: IronYardSimulation): List<RenderIronYardRankRow> {
        val rows = sim.ranked(true)
        val out = ArrayList<RenderIronYardRankRow>()
        rows.forEachIndexed { index, c ->
            if (index < 3 || c.i == sim.sel) {
                out += RenderIronYardRankRow(
                    place = index + 1,
                    car = c.i,
                    name = sim.fmt(c),
                    hp = c.hp,
                    wrecked = c.hp <= 0,
                    score = c.score,
                    total = sim.totals[c.i] + c.score,
                    player = c.i == sim.sel,
                )
            }
        }
        return out
    }

    private fun radar(sim: IronYardSimulation): List<RenderIronYardRadarDot> {
        val p = sim.cars[sim.sel]
        val co = cos(p.A)
        val si = sin(p.A)
        return sim.cars.map { c ->
            val dx = c.X - p.X
            val dz = c.Z - p.Z
            val dist = hypot(dx, dz)
            val k = 44 / max(960.0, dist)
            RenderIronYardRadarDot(
                car = c.i,
                x = 50 - (dx * co - dz * si) * k,
                y = 50 - (dx * si + dz * co) * k,
                player = c === p,
                danger = c !== p && dist < 340,
                visible = !(c !== p && c.hp <= 0),
            )
        }
    }

    companion object {
        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720

        /** Vertical FOV matching the native renderer default (60 degrees). */
        val FOV_Y: Float = (PI / 3.0).toFloat()

        val TIRE_KEYS = listOf("FL", "FR", "BL", "BR")
    }
}
