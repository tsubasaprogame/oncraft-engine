package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardObject
import org.oncraft.render.api.RenderVector3
import java.util.LinkedHashMap
import kotlin.math.atan2
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** Трансформы объектов сцены IRON YARD по render(dt) из JS-эталона. */
object IronYardVisuals {
    val WHEELS = listOf("wheelFL", "wheelFR", "wheelBL", "wheelBR")

    fun buildObjects(sim: IronYardSimulation): List<RenderIronYardObject> {
        val out = ArrayList<RenderIronYardObject>()
        for (c in sim.cars) {
            if (!c.active) continue
            val ca = cos(c.A)
            val sa = sin(c.A)
            val cp = cos(c.pitch / IronYardMath.DEG)
            val sp = sin(c.pitch / IronYardMath.DEG)
            out += RenderIronYardObject(
                index = c.sceneCar.rootObjectIndex,
                position = RenderVector3(c.X, c.hop - c.sink, c.Z),
                rotation = RenderVector3(
                    atan2(sp, ca * cp),
                    asin(IronYardMath.clip(sa * cp, -1.0, 1.0)),
                    atan2(-sa * sp, ca) + c.roll / IronYardMath.DEG,
                ),
                scale = RenderVector3(1.0, 1.0, 1.0),
                visible = true,
                color = c.paintColor("hood") ?: IronYardData.native[c.i],
                emissive = 0.0,
                alpha = 1.0,
                blend = false,
            )
            for (w in WHEELS) {
                val part = c.parts[w] ?: continue
                if (part.free) continue
                val code = w.substring(5)
                val air = c.tires[code] ?: 1.0
                val a = c.susp[code] ?: 0.0
                val side = if (w.endsWith("L")) 1.0 else -1.0
                val front = w[5] == 'F'
                val size = 1 - .185 * (1 - air)
                val steerDeg = (if (front) c.steering * 12 else 0.0) + side * a * 3
                val steer = steerDeg / IronYardMath.DEG
                val camberDeg = side * a * (3.4 + 1.7 * sin(c.spin))
                val camber = camberDeg / IronYardMath.DEG
                val cy = cos(steer)
                val sy = sin(steer)
                val sb = sin(camber)
                val cb = cos(camber)
                val st = sin(c.spin)
                val ct = cos(c.spin)
                out += RenderIronYardObject(
                    index = part.objectIndex,
                    position = RenderVector3(
                        part.px - side * a * 1.35,
                        c.r * size + c.sink +
                            IronYardMath.clip(part.pz * sp - part.px * sin(c.roll / IronYardMath.DEG), -8.0, 8.0),
                        part.pz - sign(part.pz) * a * 1.6,
                    ),
                    rotation = RenderVector3(
                        atan2(cb * st, cy * ct - sy * sb * st),
                        asin(IronYardMath.clip(sy * ct + cy * sb * st, -1.0, 1.0)),
                        atan2(cy * sb * ct - sy * st, cy * cb),
                    ),
                    scale = RenderVector3(1 + .04 * (1 - air), size, size),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, w),
                    emissive = IronYardPalette.emissiveForPart(c, w),
                    alpha = 1.0,
                    blend = false,
                )
            }
            // Hinged parts: doors, hood/deck with hitch, bumpers/rams — all in car-local space.
            for (p in c.parts.values) {
                val t = p.hinge ?: continue
                if (p.free || p.off) continue
                val a = t.a / IronYardMath.DEG
                val k = p.key.removePrefix("mod_")
                val door = k.startsWith("door")
                val front = k == "hood"
                val side = if (k.endsWith("L")) 1.0 else -1.0
                var x = p.px
                var y = p.py
                var z = p.pz
                var rx = 0.0
                var ry = 0.0
                var rz = 0.0
                when {
                    door -> {
                        x += side * 31.6 * sin(a)
                        z += 31.6 * (1 - cos(a))
                        ry = -side * a
                    }
                    front || k == "deck" -> {
                        val len = if (front) c.l - z else c.l + z
                        y += len * sin(a)
                        z += (if (front) -1.0 else 1.0) * len * (cos(a) - 1)
                        rx = (if (front) -1.0 else 1.0) * a
                        val hitch = if (front) "boost" else "spoiler"
                        for (key in listOf(hitch, "mod_$hitch")) {
                            val m = c.parts[key] ?: continue
                            if (m.off || m.free || (!front && m.py > c.dims[0] + 18)) continue
                            m.changed = true
                            val dz = m.pz - p.pz
                            val dy = m.py - p.py
                            val sa = sin(rx)
                            val ca = cos(rx)
                            out += RenderIronYardObject(
                                index = m.objectIndex,
                                position = RenderVector3(m.px, y + dy * ca - dz * sa, z + dz * ca + dy * sa),
                                rotation = RenderVector3(rx, 0.0, 0.0),
                                scale = RenderVector3(1.0, 1.0, 1.0),
                                visible = true,
                                color = IronYardPalette.colorForPart(c, m.key),
                                emissive = IronYardPalette.emissiveForPart(c, m.key),
                                alpha = 1.0,
                                blend = false,
                            )
                        }
                    }
                    else -> {
                        val one = p.mount != null && max(p.mount!![0], p.mount!![1]) >= 1.0
                        val dir = if (k == "ram") 1.0 else -1.0
                        val arm = c.w * .71
                        val theta = if (one) min(a, .155) else a * .45
                        val wave = if (one) sin(sim.time * 13) * min(1.0, hypot(c.vx, c.vz) / 400.0) else 0.0
                        y -= arm * sin(theta) + wave
                        z += dir * (if (one) arm * sin(theta) * .78 else -sin(a) * 14)
                        x -= t.side * arm * (1 - cos(theta))
                        rz = -t.side * (theta + wave / IronYardMath.DEG)
                        ry = -dir * t.side * (if (one) theta * .82 else -a * .32)
                    }
                }
                p.lastPose = doubleArrayOf(x, y, z)
                out += RenderIronYardObject(
                    index = p.objectIndex,
                    position = RenderVector3(x, y, z),
                    rotation = RenderVector3(rx, ry, rz),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, p.key),
                    emissive = IronYardPalette.emissiveForPart(c, p.key),
                    alpha = 1.0,
                    blend = false,
                )
            }
        }
        // Loose flying debris: world transform relative to the owning car.
        for (j in sim.props.loose.indices) {
            val f = sim.props.loose[j]
            if (f.age > 5.5 || j < sim.props.loose.size - 42) continue
            val c = f.car
            val x = f.x - c.X
            val z = f.z - c.Z
            val s = sin(c.A)
            val b = cos(c.A)
            val flat = if (Regex("door|fender|quarter").containsMatchIn(f.piece.key)) 90.0 else 0.0
            val Y = f.y - c.hop + c.sink
            val sp = sin(c.pitch / IronYardMath.DEG)
            val cp = cos(c.pitch / IronYardMath.DEG)
            val sr = sin(c.roll / IronYardMath.DEG)
            val cr = cos(c.roll / IronYardMath.DEG)
            val U = x * b - z * s
            val V = x * s + z * b
            val W = Y * cp + V * sp
            val tilt = if (f.tire) f.spinX else if (f.rest != 0) 0.0 else
                sin(f.age * 4) * 1.34 * IronYardMath.clip((f.y - 5) / 28, 0.0, 1.0)
            val ang = f.angle - c.A
            out += RenderIronYardObject(
                index = f.piece.objectIndex,
                position = RenderVector3(U * cr + W * sr, W * cr - U * sr, V * cp - Y * sp),
                rotation = RenderVector3(
                    atan2(sin(tilt), cos(ang) * cos(tilt)) - c.pitch / IronYardMath.DEG,
                    asin(IronYardMath.clip(sin(ang) * cos(tilt), -1.0, 1.0)),
                    atan2(-sin(ang) * sin(tilt), cos(ang)) +
                        ((if (f.tire) 0.0 else if (f.rest != 0) flat else
                            flat + sin(f.age * 6) * 130 * IronYardMath.clip((f.y - 4) / 30, 0.0, 1.0)) - c.roll) /
                        IronYardMath.DEG,
                ),
                scale = RenderVector3(1.0, 1.0, 1.0),
                visible = true,
                color = IronYardPalette.colorForPart(c, f.piece.key),
                emissive = IronYardPalette.emissiveForPart(c, f.piece.key),
                alpha = 1.0,
                blend = false,
            )
        }
        // Prop roots: only props displaced by physics or broken (drawProps writes
        // posX/posY/posZ/rotX/rotY/rotZ and sets moved; resetProps clears moved).
        if (sim.props.propRootVisible) {
            for (p in sim.props.props) {
                if (!p.moved) continue
                val obj = sim.scene.objects[p.sceneProp.objectIndex]
                out += RenderIronYardObject(
                    index = obj.index,
                    position = RenderVector3(p.posX, p.posY, p.posZ),
                    rotation = RenderVector3(
                        p.rotX / IronYardMath.DEG,
                        p.rotY / IronYardMath.DEG,
                        p.rotZ / IronYardMath.DEG,
                    ),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForProp(obj.name),
                    emissive = 0.0,
                    alpha = 1.0,
                    blend = false,
                )
            }
        }
        // Broken prop pieces: poses written by drawProps after physics integration.
        for (b in sim.props.live) {
            val so = b.sceneObject ?: continue
            // The prop root itself is already rendered from PropRuntime.moved.
            if (b.kind == "prop") continue
            out += RenderIronYardObject(
                index = so.index,
                position = RenderVector3(b.posX, b.posY, b.posZ),
                rotation = RenderVector3(
                    b.rotX / IronYardMath.DEG,
                    b.rotY / IronYardMath.DEG,
                    b.rotZ / IronYardMath.DEG,
                ),
                scale = RenderVector3(1.0, 1.0, 1.0),
                visible = true,
                color = IronYardPalette.colorForProp(so.name),
                emissive = 0.0,
                alpha = 1.0,
                blend = false,
            )
        }
        // FX pool objects driven by blasts and oil slicks.
        for ((index, d) in sim.props.fxState) {
            if (!d.visible) continue
            val obj = sim.scene.objects.getOrNull(index) ?: continue
            val isFire = obj.name.startsWith("FX Fire")
            out += RenderIronYardObject(
                index = index,
                position = RenderVector3(d.x, d.y, d.z),
                rotation = RenderVector3(
                    d.rx / IronYardMath.DEG,
                    d.ry / IronYardMath.DEG,
                    d.rz / IronYardMath.DEG,
                ),
                scale = RenderVector3(d.sx, d.sy, d.sz),
                visible = true,
                color = IronYardPalette.colorForFx(obj.name),
                emissive = if (isFire) 1.0 else 0.0,
                alpha = (d.alpha / 100.0).coerceIn(0.0, 1.0),
                blend = true,
            )
        }
        // Explicitly hide detached (`free`) and disabled (`off`) part nodes for
        // active cars so the client never draws their base-pose mesh in addition
        // to flying debris. Real poses emitted above win over the hide marker.
        val merged = LinkedHashMap<Int, RenderIronYardObject>()
        for (c in sim.cars) {
            if (!c.active) continue
            for (p in c.parts.values) {
                if (!p.off && !p.free) continue
                merged[p.objectIndex] = RenderIronYardObject(
                    index = p.objectIndex,
                    visible = false,
                    color = IronYardPalette.colorForPart(c, p.key),
                )
            }
        }
        for (o in out) merged[o.index] = o
        return merged.values.toList()
    }
}